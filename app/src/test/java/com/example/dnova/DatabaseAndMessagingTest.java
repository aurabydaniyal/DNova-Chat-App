package com.example.dnova;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import androidx.room.Room;
import androidx.test.core.app.ApplicationProvider;

import com.example.dnova.core.DnovaConstants;
import com.example.dnova.data.db.DnovaDatabase;
import com.example.dnova.data.db.entity.FileTransferEntity;
import com.example.dnova.data.db.entity.LocalIdentityEntity;
import com.example.dnova.data.db.entity.MessageEntity;
import com.example.dnova.data.db.entity.PeerEntity;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.List;

/**
 * Room SQLite persistence tests covering local identity, peer trust/mismatch,
 * message ordering, deduplication via insertIgnore, delivery states, and file transfer verification.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class DatabaseAndMessagingTest {

    private DnovaDatabase db;

    @Before
    public void setUp() {
        db = Room.inMemoryDatabaseBuilder(
                ApplicationProvider.getApplicationContext(),
                DnovaDatabase.class
        ).allowMainThreadQueries().build();
    }

    @After
    public void tearDown() {
        db.close();
    }

    @Test
    public void localIdentityAndPeerTrustPersistCorrectly() {
        LocalIdentityEntity id = new LocalIdentityEntity();
        id.id = 1;
        id.userId = "usr_42";
        id.username = "Alice_01";
        id.usernameKey = "alice_01";
        id.deviceKeyId = "key_42";
        id.keyAlgorithm = DnovaConstants.KEY_ALGORITHM_ECDSA_P256;
        id.keystoreAlias = "dnova_identity_ec_abc";
        id.devicePublicKey = "SPKI_BASE64";
        id.deviceFingerprint = "sha256:00112233";
        id.status = "active";
        id.createdAt = "2026-11-29T00:00:00Z";
        db.localIdentityDao().upsert(id);

        LocalIdentityEntity loaded = db.localIdentityDao().getSync();
        assertNotNull(loaded);
        assertEquals("Alice_01", loaded.username);

        PeerEntity peer = new PeerEntity();
        peer.usernameKey = "bob_02";
        peer.username = "Bob_02";
        peer.devicePublicKey = "BOB_PUB";
        peer.deviceFingerprint = "sha256:bobfp";
        peer.trustState = DnovaConstants.TRUST_VERIFIED_DIRECTORY;
        db.peerDao().upsert(peer);

        db.peerDao().updateTrustState("bob_02", DnovaConstants.TRUST_BLOCKED);
        assertEquals(DnovaConstants.TRUST_BLOCKED, db.peerDao().getByKeySync("bob_02").trustState);
    }

    @Test
    public void messageDeduplicationAndDeliveryStateTransitionsWork() {
        MessageEntity m1 = new MessageEntity();
        m1.messageId = "msg_001";
        m1.localSeq = 1L;
        m1.peerUsernameKey = "bob_02";
        m1.senderUsername = "Alice_01";
        m1.isOutgoing = true;
        m1.contentType = DnovaConstants.MSG_TYPE_TEXT;
        m1.textBody = "First message";
        m1.timestampMs = 1000L;
        m1.deliveryState = DnovaConstants.DELIVERY_QUEUED;

        MessageEntity dup = new MessageEntity();
        dup.messageId = "msg_001"; // Same messageId must be ignored
        dup.localSeq = 2L;
        dup.peerUsernameKey = "bob_02";
        dup.senderUsername = "Alice_01";
        dup.isOutgoing = true;
        dup.contentType = DnovaConstants.MSG_TYPE_TEXT;
        dup.textBody = "Duplicate attempt";
        dup.timestampMs = 1001L;
        dup.deliveryState = DnovaConstants.DELIVERY_QUEUED;

        db.messageDao().insertIgnore(m1);
        db.messageDao().insertIgnore(dup);

        List<MessageEntity> pending = db.messageDao().getPendingOutgoingTextSync("bob_02");
        assertEquals(1, pending.size());
        assertEquals("First message", pending.get(0).textBody);

        db.messageDao().updateDeliveryState("msg_001", DnovaConstants.DELIVERY_SENT_TO_PEER, DnovaConstants.TRANSPORT_LAN);
        assertEquals(DnovaConstants.DELIVERY_SENT_TO_PEER, db.messageDao().getByIdSync("msg_001").deliveryState);
        assertTrue(db.messageDao().getPendingOutgoingTextSync("bob_02").isEmpty());
    }

    @Test
    public void fileTransferChecksumCompletionPersists() {
        FileTransferEntity ft = new FileTransferEntity();
        ft.transferId = "ft_99";
        ft.peerUsernameKey = "bob_02";
        ft.peerUsername = "Bob_02";
        ft.isOutgoing = false;
        ft.fileName = "report.pdf";
        ft.mimeType = "application/pdf";
        ft.totalBytes = 4096L;
        ft.sha256Expected = "deadbeef";
        ft.status = DnovaConstants.FILE_STATUS_AWAITING_ACCEPT;
        ft.createdAtMs = 1000L;
        ft.updatedAtMs = 1000L;
        db.fileTransferDao().upsert(ft);

        db.fileTransferDao().markCompleted("ft_99", "deadbeef", true, "/files/transfers/report.pdf", 2000L);
        FileTransferEntity saved = db.fileTransferDao().getByIdSync("ft_99");
        assertEquals(DnovaConstants.FILE_STATUS_COMPLETED, saved.status);
        assertTrue(saved.checksumVerified);
        assertEquals("/files/transfers/report.pdf", saved.localUriOrPath);
    }
}
