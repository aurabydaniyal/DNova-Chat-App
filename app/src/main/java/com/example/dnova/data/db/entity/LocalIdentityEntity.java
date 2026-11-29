package com.example.dnova.data.db.entity;

import androidx.annotation.NonNull;
import androidx.room.Entity;
import androidx.room.PrimaryKey;

/**
 * Singleton local enrolled identity metadata (id = 1).
 * Private key never leaves Android Keystore; only public key, fingerprint,
 * keystore alias, and non-secret enrollment metadata are stored here.
 */
@Entity(tableName = "local_identity")
public class LocalIdentityEntity {

    @PrimaryKey
    public int id = 1;

    @NonNull
    public String userId = "";

    @NonNull
    public String username = "";

    @NonNull
    public String usernameKey = "";

    @NonNull
    public String deviceKeyId = "";

    @NonNull
    public String keyAlgorithm = "ECDSA_P256_SHA256";

    @NonNull
    public String keystoreAlias = "";

    @NonNull
    public String devicePublicKey = "";

    @NonNull
    public String deviceFingerprint = "";

    @NonNull
    public String status = "active";

    @NonNull
    public String createdAt = "";
}
