package com.example.dnova.data.db.dao;

import androidx.lifecycle.LiveData;
import androidx.room.Dao;
import androidx.room.Insert;
import androidx.room.OnConflictStrategy;
import androidx.room.Query;

import com.example.dnova.data.db.entity.MessageEntity;

import java.util.List;

@Dao
public interface MessageDao {

    @Query("SELECT * FROM messages WHERE peerUsernameKey = :peerKey ORDER BY timestampMs ASC, localSeq ASC")
    LiveData<List<MessageEntity>> observeForPeer(String peerKey);

    @Query("SELECT * FROM messages WHERE peerUsernameKey = :peerKey ORDER BY timestampMs ASC, localSeq ASC")
    List<MessageEntity> getForPeerSync(String peerKey);

    @Query("SELECT * FROM messages WHERE messageId = :messageId LIMIT 1")
    MessageEntity getByIdSync(String messageId);

    @Query("SELECT COALESCE(MAX(localSeq), 0) FROM messages")
    long getMaxLocalSeqSync();

    @Query("SELECT * FROM messages WHERE peerUsernameKey = :peerKey AND isOutgoing = 1 AND contentType = 'TEXT' AND deliveryState IN ('QUEUED', 'FAILED') ORDER BY timestampMs ASC, localSeq ASC")
    List<MessageEntity> getPendingOutgoingTextSync(String peerKey);

    @Query("SELECT messageId FROM messages WHERE peerUsernameKey = :peerKey AND isOutgoing = 0 AND deliveryState != 'READ'")
    List<String> getUnreadIncomingIdsSync(String peerKey);

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    long insertIgnore(MessageEntity message);

    @Query("UPDATE messages SET deliveryState = :state, transportUsed = COALESCE(:transport, transportUsed) WHERE messageId = :messageId")
    void updateDeliveryState(String messageId, String state, String transport);

    @Query("UPDATE messages SET deliveryState = 'READ' WHERE peerUsernameKey = :peerKey AND isOutgoing = 0")
    void markIncomingRead(String peerKey);

    @Query("DELETE FROM messages WHERE peerUsernameKey = :peerKey")
    void deleteForPeer(String peerKey);

    @Query("DELETE FROM messages")
    void deleteAll();
}
