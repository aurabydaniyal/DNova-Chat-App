package com.example.dnova.data.db.entity;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.room.Entity;
import androidx.room.Index;
import androidx.room.PrimaryKey;

/**
 * Metadata for direct peer-to-peer file transfers.
 * File bytes are never stored in SQLite; only SAF content URIs or app-managed file paths are stored.
 */
@Entity(
        tableName = "file_transfers",
        indices = {@Index(value = {"peerUsernameKey", "createdAtMs"})}
)
public class FileTransferEntity {

    @PrimaryKey
    @NonNull
    public String transferId = "";

    @NonNull
    public String peerUsernameKey = "";

    @NonNull
    public String peerUsername = "";

    public boolean isOutgoing;

    @NonNull
    public String fileName = "";

    @NonNull
    public String mimeType = "application/octet-stream";

    public long totalBytes;
    public long bytesTransferred;
    public long speedBytesPerSec;

    @Nullable
    public String sha256Expected;

    @Nullable
    public String sha256Actual;

    public boolean checksumVerified;

    @Nullable
    public String localUriOrPath;

    @Nullable
    public String tempPartialPath;

    /**
     * OFFERED, AWAITING_ACCEPT, TRANSFERRING, COMPLETED, DECLINED, CANCELLED, FAILED
     */
    @NonNull
    public String status = "OFFERED";

    @Nullable
    public String errorMessage;

    @Nullable
    public String transportUsed;

    public long createdAtMs;
    public long updatedAtMs;
}
