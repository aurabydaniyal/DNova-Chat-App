package com.example.dnova.data.db.entity;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.room.Entity;
import androidx.room.PrimaryKey;

@Entity(tableName = "conversations")
public class ConversationEntity {

    @PrimaryKey
    @NonNull
    public String peerUsernameKey = "";

    @NonNull
    public String peerUsername = "";

    @NonNull
    public String lastMessagePreview = "";

    public long lastMessageTimestampMs;

    public int unreadCount;

    @Nullable
    public String lastTransport;
}
