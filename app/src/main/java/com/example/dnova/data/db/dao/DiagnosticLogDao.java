package com.example.dnova.data.db.dao;

import androidx.lifecycle.LiveData;
import androidx.room.Dao;
import androidx.room.Insert;
import androidx.room.Query;

import com.example.dnova.data.db.entity.DiagnosticLogEntity;

import java.util.List;

@Dao
public interface DiagnosticLogDao {

    @Query("SELECT * FROM diagnostic_logs ORDER BY timestampMs DESC, id DESC LIMIT 150")
    LiveData<List<DiagnosticLogEntity>> observeRecent();

    @Insert
    void insert(DiagnosticLogEntity log);

    @Query("DELETE FROM diagnostic_logs WHERE id NOT IN (SELECT id FROM diagnostic_logs ORDER BY timestampMs DESC, id DESC LIMIT 200)")
    void trimOld();

    @Query("DELETE FROM diagnostic_logs")
    void deleteAll();
}
