package com.example.dnova.data.db.entity;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.room.Entity;
import androidx.room.Index;
import androidx.room.PrimaryKey;

@Entity(
        tableName = "messages",
        indices = {
                @Index(value = {"peerUsernameKey", "timestampMs", "localSeq"}),
                @Index(value = {"fileTransferId"})
        }
)
public class MessageEntity {

    @PrimaryKey
    @NonNull
    public String messageId = "";

    public long localSeq;

    @NonNull
    public String peerUsernameKey = "";

    @NonNull
    public String senderUsername = "";

    public boolean isOutgoing;

    /**
     * TEXT or FILE
     */
    @NonNull
    public String contentType = "TEXT";

    @NonNull
    public String textBody = "";

    @Nullable
    public String fileTransferId;

    public long timestampMs;

    /**
     * QUEUED, SENDING, SENT_TO_PEER, READ, FAILED
     */
    @NonNull
    public String deliveryState = "QUEUED";

    @Nullable
    public String transportUsed;
}
