package com.example.dnova.data.db.entity;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.room.Entity;
import androidx.room.PrimaryKey;

/**
 * Known peer public identity & trust record.
 * Used to pin public keys across LAN / Wi-Fi Direct sessions and detect key mismatches.
 */
@Entity(tableName = "peers")
public class PeerEntity {

    @PrimaryKey
    @NonNull
    public String usernameKey = "";

    @NonNull
    public String username = "";

    @Nullable
    public String keyAlgorithm;

    @Nullable
    public String devicePublicKey;

    @Nullable
    public String deviceFingerprint;

    @Nullable
    public String fingerprintHint;

    /**
     * VERIFIED_DIRECTORY, VERIFIED_MANUAL, TOFU_UNVERIFIED, KEY_MISMATCH, BLOCKED
     */
    @NonNull
    public String trustState = "TOFU_UNVERIFIED";

    @Nullable
    public String mismatchedFingerprint;

    public long lastSeenOnlineMs;
    public long lastSeenNearbyMs;

    @Nullable
    public String lastTransport;
}
