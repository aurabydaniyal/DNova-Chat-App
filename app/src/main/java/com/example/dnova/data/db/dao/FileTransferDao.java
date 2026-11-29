package com.example.dnova.data.db.dao;

import androidx.lifecycle.LiveData;
import androidx.room.Dao;
import androidx.room.Insert;
import androidx.room.OnConflictStrategy;
import androidx.room.Query;

import com.example.dnova.data.db.entity.FileTransferEntity;

import java.util.List;

@Dao
public interface FileTransferDao {

    @Query("SELECT * FROM file_transfers ORDER BY createdAtMs DESC")
    LiveData<List<FileTransferEntity>> observeAll();

    @Query("SELECT * FROM file_transfers WHERE peerUsernameKey = :peerKey ORDER BY createdAtMs DESC")
    LiveData<List<FileTransferEntity>> observeForPeer(String peerKey);

    @Query("SELECT * FROM file_transfers WHERE transferId = :transferId LIMIT 1")
    FileTransferEntity getByIdSync(String transferId);

    @Query("SELECT * FROM file_transfers WHERE status = 'AWAITING_ACCEPT' AND isOutgoing = 0 ORDER BY createdAtMs DESC")
    LiveData<List<FileTransferEntity>> observePendingIncoming();

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    void upsert(FileTransferEntity entity);

    @Query("UPDATE file_transfers SET bytesTransferred = :bytes, speedBytesPerSec = :speed, status = :status, updatedAtMs = :updatedAt WHERE transferId = :transferId")
    void updateProgress(String transferId, long bytes, long speed, String status, long updatedAt);

    @Query("UPDATE file_transfers SET status = :status, errorMessage = :errorMessage, updatedAtMs = :updatedAt WHERE transferId = :transferId")
    void updateStatus(String transferId, String status, String errorMessage, long updatedAt);

    @Query("UPDATE file_transfers SET status = 'COMPLETED', bytesTransferred = totalBytes, sha256Actual = :sha256, checksumVerified = :verified, localUriOrPath = :finalPath, tempPartialPath = NULL, errorMessage = NULL, updatedAtMs = :updatedAt WHERE transferId = :transferId")
    void markCompleted(String transferId, String sha256, boolean verified, String finalPath, long updatedAt);

    @Query("DELETE FROM file_transfers WHERE peerUsernameKey = :peerKey")
    void deleteForPeer(String peerKey);

    @Query("DELETE FROM file_transfers")
    void deleteAll();
}
