package com.example.dnova.data.db.dao;

import androidx.lifecycle.LiveData;
import androidx.room.Dao;
import androidx.room.Insert;
import androidx.room.OnConflictStrategy;
import androidx.room.Query;

import com.example.dnova.data.db.entity.LocalIdentityEntity;

@Dao
public interface LocalIdentityDao {

    @Query("SELECT * FROM local_identity WHERE id = 1 LIMIT 1")
    LocalIdentityEntity getSync();

    @Query("SELECT * FROM local_identity WHERE id = 1 LIMIT 1")
    LiveData<LocalIdentityEntity> observe();

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    void upsert(LocalIdentityEntity identity);

    @Query("DELETE FROM local_identity")
    void clear();
}
