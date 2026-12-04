package com.example.dnova.core;

public final class DnovaConstants {

    private DnovaConstants() {
    }

    public static final String KEY_ALGORITHM_ECDSA_P256 = "ECDSA_P256_SHA256";
    public static final String KEYSTORE_PROVIDER = "AndroidKeyStore";
    public static final String IDENTITY_KEY_ALIAS_PREFIX = "dnova_identity_ec_";
    public static final String VAULT_KEY_ALIAS = "dnova_vault_aes256_gcm";

    public static final String SIGNING_DOMAIN_REGISTER = "DNOVA-REGISTER-V1";
    public static final String SIGNING_DOMAIN_AUTH = "DNOVA-AUTH-V1";
    public static final String SIGNING_DOMAIN_ROTATE = "DNOVA-ROTATE-KEY-V1";
    public static final String P2P_HANDSHAKE_DOMAIN = "DNOVA-P2P-V1";
    public static final String P2P_SESSION_HKDF_INFO = "DNOVA-P2P-SESSION-V1";
    public static final String P2P_CALL_HKDF_INFO = "DNOVA-VOICE-CALL-V1";

    public static final int P2P_PROTOCOL_VERSION = 1;
    public static final int MAX_FRAME_SIZE_BYTES = 131_072; // 128 KiB strict wire limit
    public static final int FILE_CHUNK_SIZE_BYTES = 32_768; // 32 KiB bounded streaming chunks
    public static final long MAX_VOICE_NOTE_BYTES = 10_485_760L; // 10 MiB auto-accept cap for voice notes
    public static final int VOICE_SAMPLE_RATE_HZ = 16_000;
    public static final int VOICE_FRAME_BYTES = 640; // 20 ms @ 16 kHz mono 16-bit PCM
    public static final int MAX_OUTBOUND_QUEUE_SIZE = 256;
    public static final int SOCKET_CONNECT_TIMEOUT_MS = 10_000;
    public static final int SOCKET_HANDSHAKE_TIMEOUT_MS = 12_000;
    public static final int SOCKET_READ_TIMEOUT_MS = 45_000;
    public static final int KEEPALIVE_INTERVAL_MS = 15_000;
    public static final long CALL_RING_TIMEOUT_MS = 35_000L;

    public static final String NSD_SERVICE_TYPE = "_dnova._tcp.";
    public static final String NSD_SERVICE_NAME_PREFIX = "DNOVA-";

    public static final String TRANSPORT_LAN = "LAN";
    public static final String TRANSPORT_WIFI_DIRECT = "WIFI_DIRECT";

    public static final long PRESENCE_HEARTBEAT_INTERVAL_MS = 30_000L;
    public static final int DEFAULT_SEARCH_LIMIT = 20;

    public static final String TRUST_VERIFIED_DIRECTORY = "VERIFIED_DIRECTORY";
    public static final String TRUST_VERIFIED_MANUAL = "VERIFIED_MANUAL";
    public static final String TRUST_TOFU = "TOFU_UNVERIFIED";
    public static final String TRUST_MISMATCH = "KEY_MISMATCH";
    public static final String TRUST_BLOCKED = "BLOCKED";

    public static final String MSG_TYPE_TEXT = "TEXT";
    public static final String MSG_TYPE_FILE = "FILE";
    public static final String MSG_TYPE_VOICE = "VOICE";
    public static final String MSG_TYPE_CALL = "CALL";

    public static final String DELIVERY_QUEUED = "QUEUED";
    public static final String DELIVERY_SENDING = "SENDING";
    public static final String DELIVERY_SENT_TO_PEER = "SENT_TO_PEER";
    public static final String DELIVERY_READ = "READ";
    public static final String DELIVERY_FAILED = "FAILED";

    public static final String FILE_STATUS_OFFERED = "OFFERED";
    public static final String FILE_STATUS_AWAITING_ACCEPT = "AWAITING_ACCEPT";
    public static final String FILE_STATUS_TRANSFERRING = "TRANSFERRING";
    public static final String FILE_STATUS_COMPLETED = "COMPLETED";
    public static final String FILE_STATUS_DECLINED = "DECLINED";
    public static final String FILE_STATUS_CANCELLED = "CANCELLED";
    public static final String FILE_STATUS_FAILED = "FAILED";

    public static final String THEME_DARK = "DARK";
    public static final String THEME_LIGHT = "LIGHT";
    public static final String THEME_SYSTEM = "SYSTEM";
}
