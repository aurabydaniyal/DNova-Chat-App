package com.example.dnova;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.example.dnova.core.DnovaConstants;
import com.example.dnova.network.call.VoiceCallEngine;
import com.example.dnova.network.transport.FrameCodec;
import com.example.dnova.network.transport.P2pPayload;
import com.example.dnova.network.transport.PeerSession;
import com.example.dnova.security.DeviceIdentityCrypto;
import com.example.dnova.security.PeerCryptoHandshake;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;
import java.util.Base64;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Tests DNOVA's canonical backend signing formats, ECDSA P-256 verification,
 * length-prefixed FrameCodec limits, ephemeral ECDH + HKDF + AES-256-GCM transport security,
 * replay protection, and full loopback PeerSession authentication / mismatch / block rejection.
 */
public class CryptoAndProtocolTest {

    @Test
    public void canonicalSigningPayloadsMatchBackendContract() {
        String reg = DeviceIdentityCrypto.buildRegistrationPayload(
                "ch_1", "nonce123", "Alice_01", "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEtest");
        assertEquals(
                "DNOVA-REGISTER-V1\n"
                        + "challengeId:ch_1\n"
                        + "challenge:nonce123\n"
                        + "username:alice_01\n"
                        + "publicKey:MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEtest",
                reg
        );

        String auth = DeviceIdentityCrypto.buildAuthPayload("ch_2", "nonce456", "Bob_99");
        assertEquals(
                "DNOVA-AUTH-V1\n"
                        + "challengeId:ch_2\n"
                        + "challenge:nonce456\n"
                        + "username:bob_99",
                auth
        );

        String rot = DeviceIdentityCrypto.buildKeyRotationPayload(
                "ch_3", "nonce789", "Alice_01", "OLD_SPKI", "NEW_SPKI");
        assertEquals(
                "DNOVA-ROTATE-KEY-V1\n"
                        + "challengeId:ch_3\n"
                        + "challenge:nonce789\n"
                        + "username:alice_01\n"
                        + "currentPublicKey:OLD_SPKI\n"
                        + "newPublicKey:NEW_SPKI",
                rot
        );
    }

    @Test
    public void ecdsaP256SignVerifyAndFingerprintFormatting() throws Exception {
        KeyPair kp = generateEcKeyPair();
        String spki = Base64.getEncoder().encodeToString(kp.getPublic().getEncoded());
        String fp = DeviceIdentityCrypto.computeFingerprintFromSpkiBase64(spki);
        assertTrue(fp.startsWith("sha256:"));
        assertEquals(7 + 64, fp.length());

        String safety = DeviceIdentityCrypto.formatReadableSafetyCode(fp);
        assertEquals(19, safety.length()); // XXXX-XXXX-XXXX-XXXX

        byte[] data = "DNOVA-TEST-PAYLOAD".getBytes(StandardCharsets.UTF_8);
        Signature sig = Signature.getInstance("SHA256withECDSA");
        sig.initSign(kp.getPrivate());
        sig.update(data);
        byte[] derSig = sig.sign();

        assertTrue(DeviceIdentityCrypto.verifySignature(spki, data, derSig));
        assertFalse(DeviceIdentityCrypto.verifySignature(spki, "TAMPERED".getBytes(StandardCharsets.UTF_8), derSig));
    }

    @Test
    public void frameCodecRoundTripsAndRejectsOversizedOrBadVersionFrames() throws Exception {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        DataOutputStream dos = new DataOutputStream(baos);
        byte[] payload = "hello-dnova-frame".getBytes(StandardCharsets.UTF_8);
        FrameCodec.writeFrame(dos, FrameCodec.TYPE_HELLO, payload);

        DataInputStream dis = new DataInputStream(new ByteArrayInputStream(baos.toByteArray()));
        FrameCodec.Frame frame = FrameCodec.readFrame(dis);
        assertNotNull(frame);
        assertEquals(DnovaConstants.P2P_PROTOCOL_VERSION, frame.version);
        assertEquals(FrameCodec.TYPE_HELLO, frame.type);
        assertArrayEquals(payload, frame.payload);

        // Oversized outbound frame rejected
        try {
            FrameCodec.writeFrame(dos, FrameCodec.TYPE_ENCRYPTED,
                    new byte[DnovaConstants.MAX_FRAME_SIZE_BYTES + 1]);
            fail("Expected IOException for oversized frame");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("exceeds"));
        }

        // Oversized inbound frame length rejected before allocation
        ByteArrayOutputStream malicious = new ByteArrayOutputStream();
        DataOutputStream mdos = new DataOutputStream(malicious);
        mdos.writeInt(DnovaConstants.MAX_FRAME_SIZE_BYTES + 100);
        mdos.writeByte(DnovaConstants.P2P_PROTOCOL_VERSION);
        mdos.writeByte(FrameCodec.TYPE_ENCRYPTED);
        try {
            FrameCodec.readFrame(new DataInputStream(new ByteArrayInputStream(malicious.toByteArray())));
            fail("Expected IOException for malicious oversized frame");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("oversized"));
        }
    }

    @Test
    public void ecdhHkdfAesGcmTransportEncryptsDecryptsAndDetectsReplayAndTamper() throws Exception {
        KeyPair ephA = PeerCryptoHandshake.generateEphemeralEcKeyPair();
        KeyPair ephB = PeerCryptoHandshake.generateEphemeralEcKeyPair();

        byte[] secretA = PeerCryptoHandshake.computeEcdhSharedSecret(
                ephA.getPrivate(), PeerCryptoHandshake.encodePublicKey(ephB.getPublic()));
        byte[] secretB = PeerCryptoHandshake.computeEcdhSharedSecret(
                ephB.getPrivate(), PeerCryptoHandshake.encodePublicKey(ephA.getPublic()));
        assertArrayEquals(secretA, secretB);

        byte[] transcript = PeerCryptoHandshake.computeTranscriptHash("helloA", "helloB");
        PeerCryptoHandshake.SessionCipher cipherA =
                PeerCryptoHandshake.deriveSessionCipher(secretA, transcript, true);
        PeerCryptoHandshake.SessionCipher cipherB =
                PeerCryptoHandshake.deriveSessionCipher(secretB, transcript, false);

        byte[] plain1 = "Direct encrypted message #1".getBytes(StandardCharsets.UTF_8);
        byte[] enc1 = cipherA.encrypt(plain1);
        assertArrayEquals(plain1, cipherB.decrypt(enc1));

        // Replay of frame #1 must be rejected immediately
        try {
            cipherB.decrypt(enc1);
            fail("Expected SecurityException on replayed frame");
        } catch (SecurityException expected) {
            assertTrue(expected.getMessage().toLowerCase().contains("replay"));
        }

        // Tampered ciphertext must fail GCM authentication tag check
        byte[] enc2 = cipherA.encrypt("Message #2".getBytes(StandardCharsets.UTF_8));
        enc2[enc2.length - 1] ^= 0x01;
        try {
            cipherB.decrypt(enc2);
            fail("Expected GCM AEAD verification failure");
        } catch (Exception expected) {
            // Expected AEADBadTagException
        }
    }

    @Test
    public void loopbackPeerSessionAuthenticatesAndExchangesEncryptedChatPayload() throws Exception {
        KeyPair aliceId = generateEcKeyPair();
        KeyPair bobId = generateEcKeyPair();
        ExecutorService exec = Executors.newCachedThreadPool();

        try (ServerSocket server = new ServerSocket(0)) {
            int port = server.getLocalPort();
            CountDownLatch bothAuth = new CountDownLatch(2);
            CountDownLatch msgReceived = new CountDownLatch(1);
            AtomicReference<P2pPayload> bobReceivedPayload = new AtomicReference<>();
            AtomicReference<PeerSession> aliceSessionRef = new AtomicReference<>();
            AtomicReference<PeerSession> bobSessionRef = new AtomicReference<>();

            exec.execute(() -> {
                try {
                    Socket s = server.accept();
                    PeerSession bobSession = new PeerSession(
                            s, false, DnovaConstants.TRANSPORT_LAN,
                            makeSigner("Bob_02", bobId),
                            (u, k, pk, fp, t) -> null,
                            new PeerSession.SessionListener() {
                                @Override
                                public void onSessionAuthenticated(PeerSession session) {
                                    bobSessionRef.set(session);
                                    bothAuth.countDown();
                                }

                                @Override
                                public void onPayloadReceived(PeerSession session, P2pPayload payload) {
                                    if (P2pPayload.KIND_CHAT_TEXT.equals(payload.kind)) {
                                        bobReceivedPayload.set(payload);
                                        msgReceived.countDown();
                                    }
                                }

                                @Override
                                public void onSessionClosed(PeerSession session, String reason) {
                                }

                                @Override
                                public void onHandshakeRejected(String peerUsername, String reason) {
                                }
                            },
                            exec
                    );
                    bobSession.start();
                } catch (Exception ignored) {
                }
            });

            Socket clientSocket = new Socket("127.0.0.1", port);
            PeerSession aliceSession = new PeerSession(
                    clientSocket, true, DnovaConstants.TRANSPORT_LAN,
                    makeSigner("Alice_01", aliceId),
                    (u, k, pk, fp, t) -> null,
                    new PeerSession.SessionListener() {
                        @Override
                        public void onSessionAuthenticated(PeerSession session) {
                            aliceSessionRef.set(session);
                            bothAuth.countDown();
                        }

                        @Override
                        public void onPayloadReceived(PeerSession session, P2pPayload payload) {
                        }

                        @Override
                        public void onSessionClosed(PeerSession session, String reason) {
                        }

                        @Override
                        public void onHandshakeRejected(String peerUsername, String reason) {
                        }
                    },
                    exec
            );
            aliceSession.start();

            assertTrue("Both peers should authenticate", bothAuth.await(5, TimeUnit.SECONDS));
            assertEquals("Bob_02", aliceSessionRef.get().getPeerUsername());
            assertEquals("Alice_01", bobSessionRef.get().getPeerUsername());

            assertTrue(aliceSession.enqueue(P2pPayload.chatText("msg_101", "Hello from Alice over LAN!", 123456L)));
            assertTrue("Bob should receive decrypted payload", msgReceived.await(5, TimeUnit.SECONDS));
            assertEquals("msg_101", bobReceivedPayload.get().messageId);
            assertEquals("Hello from Alice over LAN!", bobReceivedPayload.get().text);

            aliceSession.close("Test done");
            if (bobSessionRef.get() != null) {
                bobSessionRef.get().close("Test done");
            }
        } finally {
            exec.shutdownNow();
        }
    }

    @Test
    public void loopbackPeerSessionRejectsKeyMismatch() throws Exception {
        KeyPair aliceId = generateEcKeyPair();
        KeyPair bobId = generateEcKeyPair();
        ExecutorService exec = Executors.newCachedThreadPool();

        try (ServerSocket server = new ServerSocket(0)) {
            int port = server.getLocalPort();
            CountDownLatch rejectedLatch = new CountDownLatch(1);
            AtomicReference<String> rejectionReason = new AtomicReference<>();

            exec.execute(() -> {
                try {
                    Socket s = server.accept();
                    PeerSession bobSession = new PeerSession(
                            s, false, DnovaConstants.TRANSPORT_LAN,
                            makeSigner("Bob_02", bobId),
                            (u, k, pk, fp, t) -> "KEY_MISMATCH",
                            new PeerSession.SessionListener() {
                                @Override
                                public void onSessionAuthenticated(PeerSession session) {
                                }

                                @Override
                                public void onPayloadReceived(PeerSession session, P2pPayload payload) {
                                }

                                @Override
                                public void onSessionClosed(PeerSession session, String reason) {
                                }

                                @Override
                                public void onHandshakeRejected(String peerUsername, String reason) {
                                    rejectionReason.set(reason);
                                    rejectedLatch.countDown();
                                }
                            },
                            exec
                    );
                    bobSession.start();
                } catch (Exception ignored) {
                }
            });

            Socket clientSocket = new Socket("127.0.0.1", port);
            PeerSession aliceSession = new PeerSession(
                    clientSocket, true, DnovaConstants.TRANSPORT_LAN,
                    makeSigner("Alice_01", aliceId),
                    (u, k, pk, fp, t) -> null,
                    new PeerSession.SessionListener() {
                        @Override
                        public void onSessionAuthenticated(PeerSession session) {
                        }

                        @Override
                        public void onPayloadReceived(PeerSession session, P2pPayload payload) {
                        }

                        @Override
                        public void onSessionClosed(PeerSession session, String reason) {
                        }

                        @Override
                        public void onHandshakeRejected(String peerUsername, String reason) {
                        }
                    },
                    exec
            );
            aliceSession.start();

            assertTrue("Handshake must be rejected on key mismatch", rejectedLatch.await(5, TimeUnit.SECONDS));
            assertEquals("KEY_MISMATCH", rejectionReason.get());
            aliceSession.close("Cleanup");
        } finally {
            exec.shutdownNow();
        }
    }

    @Test
    public void loopbackTwoPeerChatAckReadAndChunkedFileTransferWithSha256() throws Exception {
        KeyPair aliceId = generateEcKeyPair();
        KeyPair bobId = generateEcKeyPair();
        ExecutorService exec = Executors.newCachedThreadPool();

        // Prepare a 90 KiB payload (3 chunks at 32 KiB) to exercise multi-chunk streaming + SHA-256
        byte[] sampleFile = new byte[90_000];
        for (int i = 0; i < sampleFile.length; i++) {
            sampleFile[i] = (byte) ((i * 31 + 7) & 0xFF);
        }
        String expectedSha256 = DeviceIdentityCrypto.sha256Hex(sampleFile);

        try (ServerSocket server = new ServerSocket(0)) {
            int port = server.getLocalPort();
            CountDownLatch bothAuth = new CountDownLatch(2);
            CountDownLatch ackReceived = new CountDownLatch(1);
            CountDownLatch readReceived = new CountDownLatch(1);
            CountDownLatch fileVerified = new CountDownLatch(1);

            ByteArrayOutputStream bobReceivedFile = new ByteArrayOutputStream();
            AtomicReference<String> bobVerifiedSha = new AtomicReference<>();
            AtomicReference<PeerSession> aliceRef = new AtomicReference<>();
            AtomicReference<PeerSession> bobRef = new AtomicReference<>();

            exec.execute(() -> {
                try {
                    Socket s = server.accept();
                    PeerSession bob = new PeerSession(
                            s, false, DnovaConstants.TRANSPORT_WIFI_DIRECT,
                            makeSigner("Bob_02", bobId),
                            (u, k, pk, fp, t) -> null,
                            new PeerSession.SessionListener() {
                                @Override
                                public void onSessionAuthenticated(PeerSession session) {
                                    bobRef.set(session);
                                    bothAuth.countDown();
                                }

                                @Override
                                public void onPayloadReceived(PeerSession session, P2pPayload payload) {
                                    if (P2pPayload.KIND_CHAT_TEXT.equals(payload.kind)) {
                                        session.enqueue(P2pPayload.msgAck(payload.messageId));
                                        session.enqueue(P2pPayload.msgRead(java.util.Collections.singletonList(payload.messageId)));
                                    } else if (P2pPayload.KIND_FILE_OFFER.equals(payload.kind)) {
                                        session.enqueue(P2pPayload.fileAccept(payload.transferId));
                                    } else if (P2pPayload.KIND_FILE_CHUNK.equals(payload.kind)) {
                                        byte[] chunk = Base64.getDecoder().decode(payload.chunkDataBase64);
                                        bobReceivedFile.write(chunk, 0, chunk.length);
                                    } else if (P2pPayload.KIND_FILE_COMPLETE.equals(payload.kind)) {
                                        try {
                                            String actual = DeviceIdentityCrypto.sha256Hex(bobReceivedFile.toByteArray());
                                            bobVerifiedSha.set(actual);
                                            fileVerified.countDown();
                                        } catch (Exception ignored) {
                                        }
                                    }
                                }

                                @Override
                                public void onSessionClosed(PeerSession session, String reason) {
                                }

                                @Override
                                public void onHandshakeRejected(String peerUsername, String reason) {
                                }
                            },
                            exec
                    );
                    bob.start();
                } catch (Exception ignored) {
                }
            });

            Socket clientSocket = new Socket("127.0.0.1", port);
            PeerSession alice = new PeerSession(
                    clientSocket, true, DnovaConstants.TRANSPORT_WIFI_DIRECT,
                    makeSigner("Alice_01", aliceId),
                    (u, k, pk, fp, t) -> null,
                    new PeerSession.SessionListener() {
                        @Override
                        public void onSessionAuthenticated(PeerSession session) {
                            aliceRef.set(session);
                            bothAuth.countDown();
                        }

                        @Override
                        public void onPayloadReceived(PeerSession session, P2pPayload payload) {
                            if (P2pPayload.KIND_MSG_ACK.equals(payload.kind)) {
                                ackReceived.countDown();
                            } else if (P2pPayload.KIND_MSG_READ.equals(payload.kind)) {
                                readReceived.countDown();
                            } else if (P2pPayload.KIND_FILE_ACCEPT.equals(payload.kind)) {
                                try {
                                    int offset = 0;
                                    int chunkIdx = 0;
                                    while (offset < sampleFile.length) {
                                        int len = Math.min(DnovaConstants.FILE_CHUNK_SIZE_BYTES, sampleFile.length - offset);
                                        byte[] slice = java.util.Arrays.copyOfRange(sampleFile, offset, offset + len);
                                        session.enqueueBlocking(
                                                P2pPayload.fileChunk(payload.transferId, chunkIdx++,
                                                        Base64.getEncoder().encodeToString(slice)),
                                                5_000L);
                                        offset += len;
                                    }
                                    session.enqueueBlocking(
                                            P2pPayload.fileComplete(payload.transferId, expectedSha256),
                                            5_000L);
                                } catch (InterruptedException ignored) {
                                }
                            }
                        }

                        @Override
                        public void onSessionClosed(PeerSession session, String reason) {
                        }

                        @Override
                        public void onHandshakeRejected(String peerUsername, String reason) {
                        }
                    },
                    exec
            );
            alice.start();

            assertTrue("Peers authenticate over Wi-Fi Direct transport", bothAuth.await(5, TimeUnit.SECONDS));

            // 1. Direct message -> ACK -> READ
            alice.enqueue(P2pPayload.chatText("m_e2e_1", "Hey Bob! Fast direct chat.", System.currentTimeMillis()));
            assertTrue("MSG_ACK received", ackReceived.await(5, TimeUnit.SECONDS));
            assertTrue("MSG_READ received", readReceived.await(5, TimeUnit.SECONDS));

            // 2. Chunked 90 KiB file transfer with SHA-256 verification
            alice.enqueue(P2pPayload.fileOffer("ft_e2e_1", "sample.bin", "application/octet-stream",
                    sampleFile.length, expectedSha256));
            assertTrue("File transfer completed", fileVerified.await(5, TimeUnit.SECONDS));
            assertEquals(expectedSha256, bobVerifiedSha.get());
            assertArrayEquals(sampleFile, bobReceivedFile.toByteArray());

            alice.close("Done");
            if (bobRef.get() != null) {
                bobRef.get().close("Done");
            }
        } finally {
            exec.shutdownNow();
        }
    }

    @Test
    public void voiceFrameCipherAllowsReorderedPacketsAndRejectsReplayAndTamper() throws Exception {
        byte[] sharedSecret = new byte[32];
        byte[] transcript = "voice-test-transcript".getBytes(StandardCharsets.UTF_8);
        java.util.Arrays.fill(sharedSecret, (byte) 0x5A);

        byte[] initiatorRoot = PeerCryptoHandshake.deriveCallRootKey(sharedSecret, transcript);
        byte[] responderRoot = PeerCryptoHandshake.deriveCallRootKey(sharedSecret, transcript);
        assertArrayEquals(initiatorRoot, responderRoot);

        String callId = "call_unit_001";
        PeerCryptoHandshake.VoiceFrameCipher aliceCipher =
                PeerCryptoHandshake.deriveVoiceFrameCipher(initiatorRoot, callId, true);
        PeerCryptoHandshake.VoiceFrameCipher bobCipher =
                PeerCryptoHandshake.deriveVoiceFrameCipher(responderRoot, callId, false);

        // Encrypt 5 sequential PCM frames from Alice -> Bob
        byte[][] frames = new byte[5][];
        byte[][] encrypted = new byte[5][];
        for (int i = 0; i < 5; i++) {
            frames[i] = ("PCM_FRAME_" + i + "_640BYTES").getBytes(StandardCharsets.UTF_8);
            encrypted[i] = aliceCipher.encryptAudio(frames[i]);
        }

        // Simulate UDP packet reordering: 0, 2, 1, 4, 3
        assertArrayEquals(frames[0], bobCipher.decryptAudio(encrypted[0]));
        assertArrayEquals(frames[2], bobCipher.decryptAudio(encrypted[2]));
        assertArrayEquals(frames[1], bobCipher.decryptAudio(encrypted[1]));
        assertArrayEquals(frames[4], bobCipher.decryptAudio(encrypted[4]));
        assertArrayEquals(frames[3], bobCipher.decryptAudio(encrypted[3]));

        // Duplicate replay MUST fail
        try {
            bobCipher.decryptAudio(encrypted[2]);
            fail("Duplicate voice packet replay should throw SecurityException");
        } catch (SecurityException expected) {
            assertTrue(expected.getMessage().contains("Replayed"));
        }

        // Tampered ciphertext MUST fail GCM authentication
        byte[] freshEnc = aliceCipher.encryptAudio("FRESH_FRAME".getBytes(StandardCharsets.UTF_8));
        freshEnc[freshEnc.length - 1] ^= 0x01;
        try {
            bobCipher.decryptAudio(freshEnc);
            fail("Tampered voice packet should fail GCM verification");
        } catch (Exception expected) {
            assertNotNull(expected);
        }

        // Reverse direction Bob -> Alice works with separate directional keys
        byte[] bobReply = "BOB_AUDIO_REPLY".getBytes(StandardCharsets.UTF_8);
        assertArrayEquals(bobReply, aliceCipher.decryptAudio(bobCipher.encryptAudio(bobReply)));
    }

    @Test
    public void voiceUdpPacketFramingValidatesMagicAndPayload() {
        byte[] encrypted = new byte[48];
        java.util.Arrays.fill(encrypted, (byte) 0x2B);
        byte[] packet = VoiceCallEngine.buildUdpPacket(encrypted);
        assertEquals(4 + encrypted.length, packet.length);
        assertArrayEquals(encrypted, VoiceCallEngine.unwrapUdpPacket(packet, packet.length));

        byte[] badMagic = packet.clone();
        badMagic[0] = 'X';
        assertNull(VoiceCallEngine.unwrapUdpPacket(badMagic, badMagic.length));
        assertNull(VoiceCallEngine.unwrapUdpPacket(packet, 10));
    }

    @Test
    public void twoPeerVoiceCallSignalingAndVoiceNotePayloadLoopback() throws Exception {
        KeyPair aliceId = generateEcKeyPair();
        KeyPair bobId = generateEcKeyPair();
        ExecutorService exec = Executors.newCachedThreadPool();

        try (ServerSocket server = new ServerSocket(0)) {
            int port = server.getLocalPort();
            CountDownLatch bothAuth = new CountDownLatch(2);
            CountDownLatch ringingRx = new CountDownLatch(1);
            CountDownLatch acceptRx = new CountDownLatch(1);
            CountDownLatch audioRx = new CountDownLatch(1);
            CountDownLatch voiceNoteOfferRx = new CountDownLatch(1);
            CountDownLatch endRx = new CountDownLatch(1);

            AtomicReference<PeerSession> bobRef = new AtomicReference<>();
            AtomicReference<String> bobDecryptedAudio = new AtomicReference<>();
            AtomicReference<P2pPayload> bobVoiceOffer = new AtomicReference<>();

            exec.execute(() -> {
                try {
                    Socket s = server.accept();
                    PeerSession bob = new PeerSession(
                            s, false, DnovaConstants.TRANSPORT_LAN,
                            makeSigner("Bob_02", bobId),
                            (u, k, pk, fp, t) -> null,
                            new PeerSession.SessionListener() {
                                @Override
                                public void onSessionAuthenticated(PeerSession session) {
                                    bobRef.set(session);
                                    bothAuth.countDown();
                                }

                                @Override
                                public void onPayloadReceived(PeerSession session, P2pPayload payload) {
                                    try {
                                        if (P2pPayload.KIND_CALL_INVITE.equals(payload.kind)) {
                                            session.enqueue(P2pPayload.callRinging(payload.callId));
                                            session.enqueue(P2pPayload.callAccept(payload.callId, 52002));
                                        } else if (P2pPayload.KIND_CALL_AUDIO.equals(payload.kind)) {
                                            PeerCryptoHandshake.VoiceFrameCipher bobCipher =
                                                    session.deriveVoiceCipher(payload.callId);
                                            byte[] enc = Base64.getDecoder().decode(payload.audioDataBase64);
                                            bobDecryptedAudio.set(new String(bobCipher.decryptAudio(enc), StandardCharsets.UTF_8));
                                            audioRx.countDown();
                                        } else if (P2pPayload.KIND_CALL_END.equals(payload.kind)) {
                                            endRx.countDown();
                                        } else if (P2pPayload.KIND_FILE_OFFER.equals(payload.kind)) {
                                            bobVoiceOffer.set(payload);
                                            voiceNoteOfferRx.countDown();
                                        }
                                    } catch (Exception e) {
                                        fail("Bob payload failure: " + e.getMessage());
                                    }
                                }

                                @Override
                                public void onSessionClosed(PeerSession session, String reason) {}

                                @Override
                                public void onHandshakeRejected(String peerUsername, String reason) {}
                            },
                            exec
                    );
                    bob.start();
                } catch (Exception ignored) {
                }
            });

            Socket clientSocket = new Socket("127.0.0.1", port);
            PeerSession alice = new PeerSession(
                    clientSocket, true, DnovaConstants.TRANSPORT_LAN,
                    makeSigner("Alice_01", aliceId),
                    (u, k, pk, fp, t) -> null,
                    new PeerSession.SessionListener() {
                        @Override
                        public void onSessionAuthenticated(PeerSession session) {
                            bothAuth.countDown();
                        }

                        @Override
                        public void onPayloadReceived(PeerSession session, P2pPayload payload) {
                            if (P2pPayload.KIND_CALL_RINGING.equals(payload.kind)) {
                                ringingRx.countDown();
                            } else if (P2pPayload.KIND_CALL_ACCEPT.equals(payload.kind)) {
                                acceptRx.countDown();
                            }
                        }

                        @Override
                        public void onSessionClosed(PeerSession session, String reason) {}

                        @Override
                        public void onHandshakeRejected(String peerUsername, String reason) {}
                    },
                    exec
            );
            alice.start();

            assertTrue(bothAuth.await(5, TimeUnit.SECONDS));

            String callId = "call_e2e_77";
            alice.enqueue(P2pPayload.callInvite(callId, 52001));
            assertTrue("CALL_RINGING received", ringingRx.await(5, TimeUnit.SECONDS));
            assertTrue("CALL_ACCEPT received", acceptRx.await(5, TimeUnit.SECONDS));

            PeerCryptoHandshake.VoiceFrameCipher aliceVoice = alice.deriveVoiceCipher(callId);
            byte[] encryptedAudio = aliceVoice.encryptAudio("HELLO_VOICE_CALL_FRAME".getBytes(StandardCharsets.UTF_8));
            alice.enqueue(P2pPayload.callAudio(callId, Base64.getEncoder().encodeToString(encryptedAudio)));
            assertTrue("Encrypted CALL_AUDIO decrypted by Bob", audioRx.await(5, TimeUnit.SECONDS));
            assertEquals("HELLO_VOICE_CALL_FRAME", bobDecryptedAudio.get());

            alice.enqueue(P2pPayload.fileOffer("voice_e2e_1", "voice_note.m4a", "audio/mp4", 4096L, "abcd", true, 3200L));
            assertTrue("Voice note FILE_OFFER received", voiceNoteOfferRx.await(5, TimeUnit.SECONDS));
            assertTrue(bobVoiceOffer.get().isVoiceNote);
            assertEquals(3200L, bobVoiceOffer.get().durationMs);

            alice.enqueue(P2pPayload.callEnd(callId, "Ended", 12));
            assertTrue("CALL_END received", endRx.await(5, TimeUnit.SECONDS));

            alice.close("Done");
            if (bobRef.get() != null) {
                bobRef.get().close("Done");
            }
        } finally {
            exec.shutdownNow();
        }
    }

    private static KeyPair generateEcKeyPair() throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("EC");
        kpg.initialize(new ECGenParameterSpec("secp256r1"));
        return kpg.generateKeyPair();
    }

    private static PeerSession.IdentitySigner makeSigner(String username, KeyPair kp) {
        String spki = Base64.getEncoder().encodeToString(kp.getPublic().getEncoded());
        return new PeerSession.IdentitySigner() {
            @Override
            public String getUsername() {
                return username;
            }

            @Override
            public String getUsernameKey() {
                return username.toLowerCase();
            }

            @Override
            public String getPublicKeySpkiBase64() {
                return spki;
            }

            @Override
            public byte[] signTranscript(byte[] transcriptHash) throws Exception {
                Signature sig = Signature.getInstance("SHA256withECDSA");
                sig.initSign(kp.getPrivate());
                sig.update(transcriptHash);
                return sig.sign();
            }
        };
    }
}
