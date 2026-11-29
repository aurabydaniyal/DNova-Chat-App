package com.example.dnova.data.db.dao;

import androidx.lifecycle.LiveData;
import androidx.room.Dao;
import androidx.room.Insert;
import androidx.room.OnConflictStrategy;
import androidx.room.Query;

import com.example.dnova.data.db.entity.PeerEntity;

import java.util.List;

@Dao
public interface PeerDao {

    @Query("SELECT * FROM peers WHERE usernameKey = :usernameKey LIMIT 1")
    PeerEntity getByKeySync(String usernameKey);

    @Query("SELECT * FROM peers WHERE usernameKey = :usernameKey LIMIT 1")
    LiveData<PeerEntity> observeByKey(String usernameKey);

    @Query("SELECT * FROM peers ORDER BY usernameKey ASC")
    LiveData<List<PeerEntity>> observeAll();

    @Query("SELECT * FROM peers ORDER BY usernameKey ASC")
    List<PeerEntity> getAllSync();

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    void upsert(PeerEntity peer);

    @Query("UPDATE peers SET trustState = :trustState, mismatchedFingerprint = NULL WHERE usernameKey = :usernameKey")
    void updateTrustState(String usernameKey, String trustState);

    @Query("DELETE FROM peers WHERE usernameKey = :usernameKey")
    void deleteByKey(String usernameKey);

    @Query("DELETE FROM peers")
    void deleteAll();
}
