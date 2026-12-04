package com.example.dnova.network.transport;

import com.example.dnova.core.DnovaConstants;
import com.example.dnova.core.SafeLogger;
import com.example.dnova.core.UsernameValidator;
import com.example.dnova.security.DeviceIdentityCrypto;
import com.example.dnova.security.PeerCryptoHandshake;
import com.google.gson.Gson;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.util.Base64;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Authenticated, forward-secret AES-256-GCM peer TCP session shared identically
 * by LAN (NsdManager) and Wi-Fi Direct (WifiP2pManager) connections.
 */
public class PeerSession {

    public interface IdentitySigner {
        String getUsername();
        String getUsernameKey();
        String getPublicKeySpkiBase64();
        byte[] signTranscript(byte[] transcriptHash) throws Exception;
    }

    public interface PeerTrustVerifier {
        /**
         * Verifies whether the remote peer's authenticated identity key is acceptable.
         * Returns null if trusted/accepted, or a rejection reason (e.g., "KEY_MISMATCH", "BLOCKED").
         */
        String verifyPeerIdentity(String peerUsername, String peerUsernameKey,
                                  String peerPublicKeySpki, String peerFingerprint,
                                  String transportType);
    }

    public interface SessionListener {
        void onSessionAuthenticated(PeerSession session);
        void onPayloadReceived(PeerSession session, P2pPayload payload);
        void onSessionClosed(PeerSession session, String reason);
        void onHandshakeRejected(String peerUsername, String reason);
    }

    public static class HelloMessage {
        public int protocolVersion;
        public String username;
        public String usernameKey;
        public String algorithm;
        public String identityPublicKey;
        public String ephemeralPublicKey;
        public String nonce;
        public String transportType;
    }

    public static class AuthMessage {
        public String signatureBase64;
    }

    private static final Gson GSON = new Gson();

    private final Socket socket;
    private final boolean isInitiator;
    private final String transportType;
    private final IdentitySigner signer;
    private final PeerTrustVerifier trustVerifier;
    private final SessionListener listener;
    private final ExecutorService ioExecutor;

    private final BlockingQueue<P2pPayload> outboundQueue =
            new LinkedBlockingQueue<>(DnovaConstants.MAX_OUTBOUND_QUEUE_SIZE);
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private final AtomicBoolean authenticated = new AtomicBoolean(false);

    private DataInputStream in;
    private DataOutputStream out;
    private PeerCryptoHandshake.SessionCipher sessionCipher;
    private byte[] callRootKey;

    private volatile String peerUsername;
    private volatile String peerUsernameKey;
    private volatile String peerPublicKeySpki;
    private volatile String peerFingerprint;
    private volatile long connectedAtMs;
    private volatile long lastActivityMs;

    public PeerSession(Socket socket,
                       boolean isInitiator,
                       String transportType,
                       IdentitySigner signer,
                       PeerTrustVerifier trustVerifier,
                       SessionListener listener,
                       ExecutorService ioExecutor) {
        this.socket = socket;
        this.isInitiator = isInitiator;
        this.transportType = transportType;
        this.signer = signer;
        this.trustVerifier = trustVerifier;
        this.listener = listener;
        this.ioExecutor = ioExecutor;
    }

    public void start() {
        ioExecutor.execute(this::runSessionLoop);
    }

    private void runSessionLoop() {
        String closeReason = "Disconnected";
        try {
            socket.setTcpNoDelay(true);
            socket.setSoTimeout(DnovaConstants.SOCKET_HANDSHAKE_TIMEOUT_MS);
            in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
            out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));

            performHandshake();

            socket.setSoTimeout(DnovaConstants.SOCKET_READ_TIMEOUT_MS);
            connectedAtMs = System.currentTimeMillis();
            lastActivityMs = connectedAtMs;
            authenticated.set(true);

            listener.onSessionAuthenticated(this);

            // Launch dedicated outbound writer loop
            ioExecutor.execute(this::runWriterLoop);

            // Reader loop on current thread
            while (!closed.get()) {
                FrameCodec.Frame frame = FrameCodec.readFrame(in);
                if (frame == null) {
                    closeReason = "Peer closed connection";
                    break;
                }
                lastActivityMs = System.currentTimeMillis();
                if (frame.type == FrameCodec.TYPE_ENCRYPTED) {
                    byte[] plain = sessionCipher.decrypt(frame.payload);
                    String json = new String(plain, StandardCharsets.UTF_8);
                    P2pPayload payload = GSON.fromJson(json, P2pPayload.class);
                    if (payload == null || payload.kind == null) {
                        throw new IOException("Malformed encrypted P2P payload.");
                    }
                    if (P2pPayload.KIND_PING.equals(payload.kind)) {
                        enqueue(P2pPayload.pong(payload.timestampMs));
                    } else if (!P2pPayload.KIND_PONG.equals(payload.kind)) {
                        listener.onPayloadReceived(this, payload);
                    }
                } else if (frame.type == FrameCodec.TYPE_ERROR) {
                    closeReason = new String(frame.payload, StandardCharsets.UTF_8);
                    break;
                } else {
                    throw new IOException("Unexpected frame type after handshake: " + frame.type);
                }
            }
        } catch (SecurityException se) {
            closeReason = se.getMessage() != null ? se.getMessage() : "Security verification failed";
            SafeLogger.w("PeerSession", "Session rejected: " + closeReason);
            if (!authenticated.get()) {
                listener.onHandshakeRejected(peerUsername, closeReason);
            }
        } catch (Exception e) {
            if (!closed.get()) {
                closeReason = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                SafeLogger.w("PeerSession", "Session ended: " + closeReason);
                if (!authenticated.get()) {
                    listener.onHandshakeRejected(peerUsername, closeReason);
                }
            }
        } finally {
            closeInternal(closeReason);
        }
    }

    private void performHandshake() throws Exception {
        KeyPair ephPair = PeerCryptoHandshake.generateEphemeralEcKeyPair();
        byte[] nonce = PeerCryptoHandshake.generateNonce32();

        HelloMessage localHello = new HelloMessage();
        localHello.protocolVersion = DnovaConstants.P2P_PROTOCOL_VERSION;
        localHello.username = signer.getUsername();
        localHello.usernameKey = signer.getUsernameKey();
        localHello.algorithm = DnovaConstants.KEY_ALGORITHM_ECDSA_P256;
        localHello.identityPublicKey = signer.getPublicKeySpkiBase64();
        localHello.ephemeralPublicKey = PeerCryptoHandshake.encodePublicKey(ephPair.getPublic());
        localHello.nonce = Base64.getEncoder().encodeToString(nonce);
        localHello.transportType = transportType;

        String localHelloCanonical = PeerCryptoHandshake.canonicalHello(
                localHello.protocolVersion, localHello.usernameKey,
                localHello.identityPublicKey, localHello.ephemeralPublicKey, localHello.nonce);

        HelloMessage remoteHello;
        if (isInitiator) {
            FrameCodec.writeFrame(out, FrameCodec.TYPE_HELLO,
                    GSON.toJson(localHello).getBytes(StandardCharsets.UTF_8));
            remoteHello = readHelloFrame();
        } else {
            remoteHello = readHelloFrame();
            FrameCodec.writeFrame(out, FrameCodec.TYPE_HELLO,
                    GSON.toJson(localHello).getBytes(StandardCharsets.UTF_8));
        }

        validateRemoteHello(remoteHello);

        String remoteHelloCanonical = PeerCryptoHandshake.canonicalHello(
                remoteHello.protocolVersion, remoteHello.usernameKey,
                remoteHello.identityPublicKey, remoteHello.ephemeralPublicKey, remoteHello.nonce);

        byte[] transcriptHash = isInitiator
                ? PeerCryptoHandshake.computeTranscriptHash(localHelloCanonical, remoteHelloCanonical)
                : PeerCryptoHandshake.computeTranscriptHash(remoteHelloCanonical, localHelloCanonical);

        byte[] mySig = signer.signTranscript(transcriptHash);
        AuthMessage localAuth = new AuthMessage();
        localAuth.signatureBase64 = Base64.getEncoder().encodeToString(mySig);

        AuthMessage remoteAuth;
        if (isInitiator) {
            FrameCodec.writeFrame(out, FrameCodec.TYPE_AUTH,
                    GSON.toJson(localAuth).getBytes(StandardCharsets.UTF_8));
            remoteAuth = readAuthFrame();
        } else {
            remoteAuth = readAuthFrame();
            FrameCodec.writeFrame(out, FrameCodec.TYPE_AUTH,
                    GSON.toJson(localAuth).getBytes(StandardCharsets.UTF_8));
        }

        if (remoteAuth == null || remoteAuth.signatureBase64 == null) {
            throw new SecurityException("Missing peer authentication signature.");
        }

        byte[] remoteSigBytes = Base64.getDecoder().decode(remoteAuth.signatureBase64);
        boolean verified = DeviceIdentityCrypto.verifySignature(
                remoteHello.identityPublicKey, transcriptHash, remoteSigBytes);
        if (!verified) {
            sendErrorBestEffort("INVALID_SIGNATURE");
            throw new SecurityException("Peer cryptographic signature verification failed.");
        }

        String computedFp = DeviceIdentityCrypto.computeFingerprintFromSpkiBase64(remoteHello.identityPublicKey);
        this.peerUsername = remoteHello.username;
        this.peerUsernameKey = remoteHello.usernameKey;
        this.peerPublicKeySpki = remoteHello.identityPublicKey;
        this.peerFingerprint = computedFp;

        if (peerUsernameKey.equals(signer.getUsernameKey())) {
            sendErrorBestEffort("SELF_CONNECTION");
            throw new SecurityException("Cannot connect to own device identity.");
        }

        String rejectReason = trustVerifier.verifyPeerIdentity(
                peerUsername, peerUsernameKey, peerPublicKeySpki, peerFingerprint, transportType);
        if (rejectReason != null) {
            sendErrorBestEffort(rejectReason);
            throw new SecurityException(rejectReason);
        }

        byte[] sharedSecret = PeerCryptoHandshake.computeEcdhSharedSecret(
                ephPair.getPrivate(), remoteHello.ephemeralPublicKey);
        this.sessionCipher = PeerCryptoHandshake.deriveSessionCipher(
                sharedSecret, transcriptHash, isInitiator);
        this.callRootKey = PeerCryptoHandshake.deriveCallRootKey(sharedSecret, transcriptHash);
        java.util.Arrays.fill(sharedSecret, (byte) 0);
    }

    private HelloMessage readHelloFrame() throws IOException {
        FrameCodec.Frame frame = FrameCodec.readFrame(in);
        if (frame == null) {
            throw new IOException("Connection closed during HELLO.");
        }
        if (frame.type == FrameCodec.TYPE_ERROR) {
            throw new SecurityException(new String(frame.payload, StandardCharsets.UTF_8));
        }
        if (frame.type != FrameCodec.TYPE_HELLO) {
            throw new IOException("Expected HELLO frame, got: " + frame.type);
        }
        return GSON.fromJson(new String(frame.payload, StandardCharsets.UTF_8), HelloMessage.class);
    }

    private AuthMessage readAuthFrame() throws IOException {
        FrameCodec.Frame frame = FrameCodec.readFrame(in);
        if (frame == null) {
            throw new IOException("Connection closed during AUTH.");
        }
        if (frame.type == FrameCodec.TYPE_ERROR) {
            throw new SecurityException(new String(frame.payload, StandardCharsets.UTF_8));
        }
        if (frame.type != FrameCodec.TYPE_AUTH) {
            throw new IOException("Expected AUTH frame, got: " + frame.type);
        }
        return GSON.fromJson(new String(frame.payload, StandardCharsets.UTF_8), AuthMessage.class);
    }

    private void validateRemoteHello(HelloMessage hello) {
        if (hello == null
                || hello.protocolVersion != DnovaConstants.P2P_PROTOCOL_VERSION
                || !UsernameValidator.isValidSyntaxOnly(hello.username)
                || hello.usernameKey == null
                || !hello.usernameKey.equals(UsernameValidator.toKey(hello.username))
                || !DnovaConstants.KEY_ALGORITHM_ECDSA_P256.equals(hello.algorithm)
                || hello.identityPublicKey == null
                || hello.ephemeralPublicKey == null
                || hello.nonce == null) {
            throw new SecurityException("Malformed peer HELLO handshake message.");
        }
    }

    private void runWriterLoop() {
        try {
            while (!closed.get()) {
                P2pPayload next = outboundQueue.poll(DnovaConstants.KEEPALIVE_INTERVAL_MS, TimeUnit.MILLISECONDS);
                if (closed.get()) {
                    break;
                }
                if (next == null) {
                    next = P2pPayload.ping();
                }
                byte[] plain = GSON.toJson(next).getBytes(StandardCharsets.UTF_8);
                byte[] encrypted = sessionCipher.encrypt(plain);
                FrameCodec.writeFrame(out, FrameCodec.TYPE_ENCRYPTED, encrypted);
            }
        } catch (Exception e) {
            if (!closed.get()) {
                SafeLogger.w("PeerSession", "Writer loop terminated: " + e.getMessage());
                closeInternal("Write error");
            }
        }
    }

    public boolean enqueue(P2pPayload payload) {
        if (closed.get() || !authenticated.get()) {
            return false;
        }
        return outboundQueue.offer(payload);
    }

    /**
     * Blocking backpressure-aware enqueue for streaming file chunks so RAM stays strictly bounded.
     */
    public boolean enqueueBlocking(P2pPayload payload, long timeoutMs) throws InterruptedException {
        if (closed.get() || !authenticated.get()) {
            return false;
        }
        return outboundQueue.offer(payload, timeoutMs, TimeUnit.MILLISECONDS);
    }

    private void sendErrorBestEffort(String code) {
        try {
            if (out != null) {
                FrameCodec.writeFrame(out, FrameCodec.TYPE_ERROR, code.getBytes(StandardCharsets.UTF_8));
            }
        } catch (Exception ignored) {
        }
    }

    public void close(String reason) {
        closeInternal(reason);
    }

    private void closeInternal(String reason) {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        outboundQueue.clear();
        try {
            socket.close();
        } catch (Exception ignored) {
        }
        if (authenticated.get()) {
            listener.onSessionClosed(this, reason);
        }
    }

    public boolean isActive() {
        return authenticated.get() && !closed.get();
    }

    public String getPeerUsername() {
        return peerUsername;
    }

    public String getPeerUsernameKey() {
        return peerUsernameKey;
    }

    public String getPeerPublicKeySpki() {
        return peerPublicKeySpki;
    }

    public String getPeerFingerprint() {
        return peerFingerprint;
    }

    public String getTransportType() {
        return transportType;
    }

    public String getRemoteHost() {
        return socket.getInetAddress() != null ? socket.getInetAddress().getHostAddress() : "";
    }

    public java.net.InetAddress getRemoteInetAddress() {
        return socket.getInetAddress();
    }

    public PeerCryptoHandshake.VoiceFrameCipher deriveVoiceCipher(String callId) throws Exception {
        if (callRootKey == null) {
            throw new IllegalStateException("Session call root key unavailable.");
        }
        return PeerCryptoHandshake.deriveVoiceFrameCipher(callRootKey, callId, isInitiator);
    }

    public long getConnectedAtMs() {
        return connectedAtMs;
    }
}
