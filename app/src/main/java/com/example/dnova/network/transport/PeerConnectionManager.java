package com.example.dnova.network.transport;

import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import com.example.dnova.core.AppExecutors;
import com.example.dnova.core.DnovaConstants;
import com.example.dnova.core.SafeLogger;
import com.example.dnova.data.db.DnovaDatabase;
import com.example.dnova.data.db.entity.DiagnosticLogEntity;
import com.example.dnova.data.db.entity.LocalIdentityEntity;
import com.example.dnova.data.db.entity.PeerEntity;
import com.example.dnova.data.remote.ApiModels;
import com.example.dnova.data.remote.DnovaApiClient;
import com.example.dnova.security.DeviceIdentityCrypto;
import com.example.dnova.security.SecureVault;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Unified direct P2P session engine shared by LAN (NsdManager) and Wi-Fi Direct (WifiP2pManager).
 * Manages the inbound TCP ServerSocket, outbound connections, cryptographic identity verification,
 * key-mismatch protection, and routing of decrypted payloads to Messaging & FileTransfer engines.
 */
public class PeerConnectionManager implements PeerSession.SessionListener, PeerSession.PeerTrustVerifier {

    public interface PayloadHandler {
        void onPeerConnected(PeerSession session);
        void onPayload(PeerSession session, P2pPayload payload);
        void onPeerDisconnected(String peerUsernameKey, String reason);
    }

    public static final class ActiveSessionSummary {
        public final String peerUsername;
        public final String peerUsernameKey;
        public final String peerFingerprint;
        public final String transportType;
        public final String remoteHost;
        public final long connectedAtMs;

        public ActiveSessionSummary(PeerSession s) {
            this.peerUsername = s.getPeerUsername();
            this.peerUsernameKey = s.getPeerUsernameKey();
            this.peerFingerprint = s.getPeerFingerprint();
            this.transportType = s.getTransportType();
            this.remoteHost = s.getRemoteHost();
            this.connectedAtMs = s.getConnectedAtMs();
        }
    }

    private final DnovaDatabase db;
    private final DnovaApiClient apiClient;
    private final SecureVault vault;
    private final AppExecutors executors;

    private final ConcurrentHashMap<String, PeerSession> activeSessions = new ConcurrentHashMap<>();
    private final CopyOnWriteArrayList<PayloadHandler> handlers = new CopyOnWriteArrayList<>();

    private final MutableLiveData<List<ActiveSessionSummary>> activeSessionsLive =
            new MutableLiveData<>(Collections.emptyList());
    private final MutableLiveData<Integer> listeningPortLive = new MutableLiveData<>(0);
    private final MutableLiveData<String> lastAlertLive = new MutableLiveData<>(null);

    private volatile ServerSocket serverSocket;
    private volatile int actualListenPort = 0;
    private volatile boolean serverRunning = false;
    private volatile String currentInboundTransportHint = DnovaConstants.TRANSPORT_LAN;

    public PeerConnectionManager(DnovaDatabase db,
                                 DnovaApiClient apiClient,
                                 SecureVault vault,
                                 AppExecutors executors) {
        this.db = db;
        this.apiClient = apiClient;
        this.vault = vault;
        this.executors = executors;
    }

    public void addPayloadHandler(PayloadHandler handler) {
        handlers.addIfAbsent(handler);
    }

    public LiveData<List<ActiveSessionSummary>> observeActiveSessions() {
        return activeSessionsLive;
    }

    public LiveData<Integer> observeListeningPort() {
        return listeningPortLive;
    }

    public LiveData<String> observeLastAlert() {
        return lastAlertLive;
    }

    public void clearLastAlert() {
        lastAlertLive.postValue(null);
    }

    public int getActualListenPort() {
        return actualListenPort;
    }

    public void setInboundTransportHint(String transportType) {
        this.currentInboundTransportHint = transportType;
    }

    public synchronized void startServer(int preferredPort) {
        if (serverRunning && serverSocket != null && !serverSocket.isClosed()) {
            return;
        }
        serverRunning = true;
        executors.p2pIO().execute(() -> {
            try {
                try {
                    serverSocket = new ServerSocket(preferredPort);
                } catch (IOException busy) {
                    serverSocket = new ServerSocket(0);
                }
                actualListenPort = serverSocket.getLocalPort();
                listeningPortLive.postValue(actualListenPort);
                logDiagnostic("TRANSPORT", "INFO", "Encrypted P2P TCP server listening on port " + actualListenPort);

                while (serverRunning && !serverSocket.isClosed()) {
                    Socket incoming = serverSocket.accept();
                    PeerSession.IdentitySigner signer = buildLocalSigner();
                    if (signer == null) {
                        incoming.close();
                        continue;
                    }
                    String transport = currentInboundTransportHint;
                    PeerSession session = new PeerSession(
                            incoming, false, transport, signer, this, this, executors.p2pIO());
                    session.start();
                }
            } catch (Exception e) {
                if (serverRunning) {
                    SafeLogger.e("PeerConnMgr", "TCP server stopped unexpectedly", e);
                    logDiagnostic("TRANSPORT", "WARN", "TCP server error: " + e.getMessage());
                }
            } finally {
                serverRunning = false;
            }
        });
    }

    public synchronized void stopServer() {
        serverRunning = false;
        if (serverSocket != null) {
            try {
                serverSocket.close();
            } catch (Exception ignored) {
            }
            serverSocket = null;
        }
        disconnectAll("Service stopped");
    }

    public void connectToHost(String host, int port, String transportType) {
        executors.p2pIO().execute(() -> {
            PeerSession.IdentitySigner signer = buildLocalSigner();
            if (signer == null) {
                lastAlertLive.postValue("Register a DNOVA username before connecting to peers.");
                return;
            }
            try {
                logDiagnostic("TRANSPORT", "INFO",
                        "Connecting via " + transportType + " to " + host + ":" + port);
                Socket socket = new Socket();
                socket.connect(new InetSocketAddress(host, port), DnovaConstants.SOCKET_CONNECT_TIMEOUT_MS);
                PeerSession session = new PeerSession(
                        socket, true, transportType, signer, this, this, executors.p2pIO());
                session.start();
            } catch (Exception e) {
                String msg = "Could not reach peer at " + host + ":" + port
                        + ". On guest Wi-Fi, router client isolation may block LAN connections.";
                SafeLogger.w("PeerConnMgr", msg + " (" + e.getMessage() + ")");
                logDiagnostic("TRANSPORT", "WARN", msg);
                lastAlertLive.postValue(msg);
            }
        });
    }

    public PeerSession getActiveSession(String peerUsernameKey) {
        if (peerUsernameKey == null) {
            return null;
        }
        PeerSession s = activeSessions.get(peerUsernameKey);
        return (s != null && s.isActive()) ? s : null;
    }

    public boolean isConnected(String peerUsernameKey) {
        return getActiveSession(peerUsernameKey) != null;
    }

    public boolean sendToPeer(String peerUsernameKey, P2pPayload payload) {
        PeerSession session = getActiveSession(peerUsernameKey);
        return session != null && session.enqueue(payload);
    }

    public void disconnectPeer(String peerUsernameKey, String reason) {
        PeerSession session = activeSessions.remove(peerUsernameKey);
        if (session != null) {
            session.close(reason);
        }
        publishSessions();
    }

    public void disconnectAll(String reason) {
        for (Map.Entry<String, PeerSession> entry : activeSessions.entrySet()) {
            entry.getValue().close(reason);
        }
        activeSessions.clear();
        publishSessions();
    }

    private PeerSession.IdentitySigner buildLocalSigner() {
        LocalIdentityEntity id = db.localIdentityDao().getSync();
        if (id == null || id.username.isEmpty() || id.keystoreAlias.isEmpty()) {
            return null;
        }
        return new PeerSession.IdentitySigner() {
            @Override
            public String getUsername() {
                return id.username;
            }

            @Override
            public String getUsernameKey() {
                return id.usernameKey;
            }

            @Override
            public String getPublicKeySpkiBase64() {
                return id.devicePublicKey;
            }

            @Override
            public byte[] signTranscript(byte[] transcriptHash) throws Exception {
                return DeviceIdentityCrypto.signBytesWithKeystore(id.keystoreAlias, transcriptHash);
            }
        };
    }

    @Override
    public String verifyPeerIdentity(String peerUsername, String peerUsernameKey,
                                     String peerPublicKeySpki, String peerFingerprint,
                                     String transportType) {
        PeerEntity existing = db.peerDao().getByKeySync(peerUsernameKey);
        if (existing != null && DnovaConstants.TRUST_BLOCKED.equals(existing.trustState)) {
            logDiagnostic("SECURITY", "WARN", "Blocked connection attempt from @" + peerUsername);
            return "Peer is blocked on this device.";
        }

        // Pin check against locally stored identity
        if (existing != null && existing.deviceFingerprint != null
                && !existing.deviceFingerprint.isEmpty()
                && !existing.deviceFingerprint.equals(peerFingerprint)) {
            existing.trustState = DnovaConstants.TRUST_MISMATCH;
            existing.mismatchedFingerprint = peerFingerprint;
            db.peerDao().upsert(existing);
            String alert = "SECURITY WARNING: @" + peerUsername
                    + " presented a different device key than pinned! Connection rejected.";
            logDiagnostic("SECURITY", "ERROR", alert);
            lastAlertLive.postValue(alert);
            return "KEY_MISMATCH: Device identity key does not match previously pinned key.";
        }

        // Keep local trust state instant (< 1ms) so offline/captive-portal LAN & Wi-Fi Direct
        // handshakes NEVER stall on WAN timeouts. Online directory cross-verification runs
        // asynchronously right after and immediately disconnects on any key mismatch.
        String trustState = existing != null ? existing.trustState : DnovaConstants.TRUST_TOFU;

        PeerEntity updated = existing != null ? existing : new PeerEntity();
        updated.usernameKey = peerUsernameKey;
        updated.username = peerUsername;
        updated.keyAlgorithm = DnovaConstants.KEY_ALGORITHM_ECDSA_P256;
        updated.devicePublicKey = peerPublicKeySpki;
        updated.deviceFingerprint = peerFingerprint;
        updated.fingerprintHint = DeviceIdentityCrypto.fingerprintHint(peerFingerprint);
        updated.trustState = trustState;
        updated.mismatchedFingerprint = null;
        updated.lastSeenNearbyMs = System.currentTimeMillis();
        updated.lastTransport = transportType;
        db.peerDao().upsert(updated);

        String token = vault.getSecret(SecureVault.KEY_ACCESS_TOKEN);
        if (token != null && !token.isEmpty() && !DnovaConstants.TRUST_VERIFIED_DIRECTORY.equals(trustState)) {
            verifyPeerWithDirectoryAsync(token, peerUsername, peerUsernameKey, peerFingerprint);
        }
        return null;
    }

    private void verifyPeerWithDirectoryAsync(String token, String peerUsername,
                                              String peerUsernameKey, String peerFingerprint) {
        executors.networkIO().execute(() -> {
            try {
                ApiModels.PublicUserProfileResponse resp = apiClient.getUserByUsername(token, peerUsername);
                if (resp == null || resp.user == null || resp.user.deviceFingerprint == null) {
                    return;
                }
                PeerEntity current = db.peerDao().getByKeySync(peerUsernameKey);
                if (!resp.user.deviceFingerprint.equals(peerFingerprint)) {
                    PeerEntity mismatch = current != null ? current : new PeerEntity();
                    mismatch.usernameKey = peerUsernameKey;
                    mismatch.username = peerUsername;
                    mismatch.devicePublicKey = resp.user.devicePublicKey;
                    mismatch.deviceFingerprint = resp.user.deviceFingerprint;
                    mismatch.fingerprintHint = resp.user.fingerprintHint;
                    mismatch.trustState = DnovaConstants.TRUST_MISMATCH;
                    mismatch.mismatchedFingerprint = peerFingerprint;
                    db.peerDao().upsert(mismatch);

                    disconnectPeer(peerUsernameKey, "Directory key mismatch");
                    String alert = "SECURITY WARNING: @" + peerUsername
                            + " failed directory public-key verification! Connection terminated.";
                    logDiagnostic("SECURITY", "ERROR", alert);
                    lastAlertLive.postValue(alert);
                } else if (current != null && !DnovaConstants.TRUST_BLOCKED.equals(current.trustState)) {
                    db.peerDao().updateTrustState(peerUsernameKey, DnovaConstants.TRUST_VERIFIED_DIRECTORY);
                    logDiagnostic("SECURITY", "INFO",
                            "Verified @" + peerUsername + " public key against DNOVA directory.");
                }
            } catch (Exception offlineOrUnavailable) {
                // Offline P2P remains usable after registration; keep existing trust state or TOFU
            }
        });
    }

    @Override
    public void onSessionAuthenticated(PeerSession session) {
        String key = session.getPeerUsernameKey();
        PeerSession prior = activeSessions.put(key, session);
        if (prior != null && prior != session) {
            prior.close("Replaced by newer connection");
        }
        publishSessions();
        logDiagnostic("TRANSPORT", "INFO",
                "Authenticated encrypted session with @" + session.getPeerUsername()
                        + " via " + session.getTransportType());
        for (PayloadHandler h : handlers) {
            h.onPeerConnected(session);
        }
    }

    @Override
    public void onPayloadReceived(PeerSession session, P2pPayload payload) {
        for (PayloadHandler h : handlers) {
            h.onPayload(session, payload);
        }
    }

    @Override
    public void onSessionClosed(PeerSession session, String reason) {
        String key = session.getPeerUsernameKey();
        if (key != null) {
            activeSessions.remove(key, session);
            publishSessions();
            logDiagnostic("TRANSPORT", "INFO",
                    "Disconnected from @" + session.getPeerUsername() + " (" + reason + ")");
            for (PayloadHandler h : handlers) {
                h.onPeerDisconnected(key, reason);
            }
        }
    }

    @Override
    public void onHandshakeRejected(String peerUsername, String reason) {
        String label = peerUsername != null ? "@" + peerUsername : "unknown peer";
        logDiagnostic("SECURITY", "WARN", "Handshake rejected for " + label + ": " + reason);
        lastAlertLive.postValue("Connection rejected (" + label + "): " + reason);
    }

    private void publishSessions() {
        List<ActiveSessionSummary> list = new ArrayList<>();
        for (PeerSession s : activeSessions.values()) {
            if (s.isActive()) {
                list.add(new ActiveSessionSummary(s));
            }
        }
        activeSessionsLive.postValue(list);
    }

    public void logDiagnostic(String category, String level, String message) {
        executors.diskIO().execute(() -> {
            DiagnosticLogEntity entity = new DiagnosticLogEntity();
            entity.timestampMs = System.currentTimeMillis();
            entity.category = category;
            entity.level = level;
            entity.message = SafeLogger.sanitize(message);
            db.diagnosticLogDao().insert(entity);
            db.diagnosticLogDao().trimOld();
        });
    }
}
