package com.example.dnova.data.db.dao;

import androidx.lifecycle.LiveData;
import androidx.room.Dao;
import androidx.room.Insert;
import androidx.room.OnConflictStrategy;
import androidx.room.Query;

import com.example.dnova.data.db.entity.ConversationEntity;

import java.util.List;

@Dao
public interface ConversationDao {

    @Query("SELECT * FROM conversations ORDER BY lastMessageTimestampMs DESC")
    LiveData<List<ConversationEntity>> observeAll();

    @Query("SELECT * FROM conversations WHERE peerUsernameKey = :peerKey LIMIT 1")
    ConversationEntity getSync(String peerKey);

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    void upsert(ConversationEntity conversation);

    @Query("UPDATE conversations SET unreadCount = 0 WHERE peerUsernameKey = :peerKey")
    void clearUnread(String peerKey);

    @Query("DELETE FROM conversations WHERE peerUsernameKey = :peerKey")
    void deleteByPeer(String peerKey);

    @Query("DELETE FROM conversations")
    void deleteAll();
}
