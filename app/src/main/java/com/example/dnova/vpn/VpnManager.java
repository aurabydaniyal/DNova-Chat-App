package com.example.dnova.vpn;

import android.content.Context;
import android.content.Intent;
import android.net.VpnService;

import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import com.example.dnova.core.AppExecutors;
import com.example.dnova.core.SafeLogger;
import com.example.dnova.network.transport.PeerConnectionManager;
import com.example.dnova.security.SecureVault;
import com.wireguard.android.backend.GoBackend;
import com.wireguard.android.backend.Statistics;
import com.wireguard.android.backend.Tunnel;
import com.wireguard.config.Config;
import com.wireguard.config.Peer;

import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Genuine WireGuard VPN subsystem backed by Android VpnService and WireGuard GoBackend.
 * Truthful state machine: NEVER reports CONNECTED unless GoBackend confirms Tunnel.State.UP
 * for a real, validated WireGuard gateway profile.
 */
public class VpnManager {

    public enum Status {
        NOT_CONFIGURED,
        PERMISSION_REQUIRED,
        DISCONNECTED,
        CONNECTING,
        CONNECTED,
        ERROR
    }

    public static final class VpnUiState {
        public final Status status;
        public final String profileName;
        public final String endpoint;
        public final String addresses;
        public final String dns;
        public final String routingMode;
        public final long rxBytes;
        public final long txBytes;
        public final long lastHandshakeMs;
        public final String detailMessage;

        public VpnUiState(Status status, String profileName, String endpoint,
                          String addresses, String dns, String routingMode,
                          long rxBytes, long txBytes, long lastHandshakeMs,
                          String detailMessage) {
            this.status = status;
            this.profileName = profileName;
            this.endpoint = endpoint;
            this.addresses = addresses;
            this.dns = dns;
            this.routingMode = routingMode;
            this.rxBytes = rxBytes;
            this.txBytes = txBytes;
            this.lastHandshakeMs = lastHandshakeMs;
            this.detailMessage = detailMessage;
        }
    }

    private final Context context;
    private final SecureVault vault;
    private final AppExecutors executors;
    private final PeerConnectionManager connectionManager;
    private final DnovaWireGuardTunnel tunnel;

    private volatile GoBackend goBackend;
    private volatile Config activeConfig;
    private ScheduledFuture<?> statsPollTask;

    private final MutableLiveData<VpnUiState> uiStateLive = new MutableLiveData<>();

    public VpnManager(Context context,
                      SecureVault vault,
                      AppExecutors executors,
                      PeerConnectionManager connectionManager) {
        this.context = context.getApplicationContext();
        this.vault = vault;
        this.executors = executors;
        this.connectionManager = connectionManager;
        this.tunnel = new DnovaWireGuardTunnel("dnova_wg0", this::onBackendStateChanged);
        refreshStoredProfileState();
    }

    private synchronized GoBackend getBackend() {
        if (goBackend == null) {
            goBackend = new GoBackend(context);
        }
        return goBackend;
    }

    public LiveData<VpnUiState> observeState() {
        return uiStateLive;
    }

    public Intent prepareVpnConsent() {
        return VpnService.prepare(context);
    }

    public boolean isConfigured() {
        String raw = vault.getSecret(SecureVault.KEY_WIREGUARD_CONF);
        return raw != null && !raw.trim().isEmpty();
    }

    public boolean isSplitLanEnabled() {
        return vault.isWireGuardSplitLanEnabled();
    }

    public void setSplitLanEnabled(boolean enabled) {
        vault.setWireGuardSplitLanEnabled(enabled);
        refreshStoredProfileState();
    }

    public WireGuardConfigValidator.ValidationResult importConfig(String profileName, String rawConf) {
        WireGuardConfigValidator.ValidationResult res = WireGuardConfigValidator.parseAndValidate(rawConf);
        if (!res.valid) {
            return res;
        }
        String safeLabel = (profileName == null || profileName.trim().isEmpty())
                ? "WireGuard Gateway (" + res.endpointSummary + ")"
                : profileName.trim();
        vault.putSecret(SecureVault.KEY_WIREGUARD_CONF, rawConf.trim());
        vault.setWireGuardProfileName(safeLabel);
        connectionManager.logDiagnostic("VPN", "INFO",
                "Imported encrypted WireGuard profile '" + safeLabel + "' -> " + res.endpointSummary);
        refreshStoredProfileState();
        return res;
    }

    public void removeProfile() {
        disconnect();
        vault.clearVpnSecrets();
        activeConfig = null;
        connectionManager.logDiagnostic("VPN", "INFO", "Removed stored WireGuard VPN profile.");
        refreshStoredProfileState();
    }

    public void markPermissionDenied() {
        publishWithProfile(Status.PERMISSION_REQUIRED,
                "Android VPN consent is required before a real WireGuard tunnel can start.", 0, 0, 0);
    }

    public void connect() {
        if (!isConfigured()) {
            publishWithProfile(Status.NOT_CONFIGURED,
                    "VPN setup required: import a valid WireGuard (.conf) gateway profile.", 0, 0, 0);
            return;
        }
        if (VpnService.prepare(context) != null) {
            publishWithProfile(Status.PERMISSION_REQUIRED,
                    "Tap Connect to grant Android system VPN permission.", 0, 0, 0);
            return;
        }

        publishWithProfile(Status.CONNECTING, "Starting WireGuard GoBackend tunnel...", 0, 0, 0);
        executors.networkIO().execute(() -> {
            try {
                String raw = vault.getSecret(SecureVault.KEY_WIREGUARD_CONF);
                WireGuardConfigValidator.ValidationResult parsed = WireGuardConfigValidator.parseAndValidate(raw);
                if (!parsed.valid) {
                    publishWithProfile(Status.ERROR, parsed.errorMessage, 0, 0, 0);
                    return;
                }
                Config effective = WireGuardConfigValidator.applyLanExclusionIfNeeded(
                        parsed.config, vault.isWireGuardSplitLanEnabled());
                activeConfig = effective;

                Tunnel.State result = getBackend().setState(tunnel, Tunnel.State.UP, effective);
                if (result == Tunnel.State.UP) {
                    connectionManager.logDiagnostic("VPN", "INFO",
                            "WireGuard tunnel UP -> " + parsed.endpointSummary
                                    + (vault.isWireGuardSplitLanEnabled() ? " (Split-Tunnel LAN-safe)" : " (Full-Tunnel)"));
                    startStatsPolling();
                    pollStatsOnce();
                } else {
                    publishWithProfile(Status.DISCONNECTED,
                            "WireGuard tunnel did not reach UP state.", 0, 0, 0);
                }
            } catch (Exception e) {
                SafeLogger.e("VpnManager", "WireGuard connect failed", e);
                String err = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                connectionManager.logDiagnostic("VPN", "ERROR", "WireGuard connect error: " + err);
                publishWithProfile(Status.ERROR, "Tunnel failed: " + err, 0, 0, 0);
            }
        });
    }

    public void disconnect() {
        stopStatsPolling();
        executors.networkIO().execute(() -> {
            try {
                if (goBackend != null) {
                    goBackend.setState(tunnel, Tunnel.State.DOWN, null);
                }
            } catch (Exception e) {
                SafeLogger.w("VpnManager", "Disconnect warning: " + e.getMessage());
            }
            connectionManager.logDiagnostic("VPN", "INFO", "WireGuard tunnel disconnected.");
            refreshStoredProfileState();
        });
    }

    private void onBackendStateChanged(Tunnel.State newState) {
        if (newState == Tunnel.State.UP) {
            startStatsPolling();
            pollStatsOnce();
        } else {
            stopStatsPolling();
            refreshStoredProfileState();
        }
    }

    private synchronized void startStatsPolling() {
        stopStatsPolling();
        statsPollTask = executors.scheduler().scheduleWithFixedDelay(
                this::pollStatsOnce, 0L, 2L, TimeUnit.SECONDS);
    }

    private synchronized void stopStatsPolling() {
        if (statsPollTask != null) {
            statsPollTask.cancel(false);
            statsPollTask = null;
        }
    }

    private void pollStatsOnce() {
        try {
            if (goBackend == null || goBackend.getState(tunnel) != Tunnel.State.UP) {
                stopStatsPolling();
                refreshStoredProfileState();
                return;
            }
            Statistics stats = goBackend.getStatistics(tunnel);
            long rx = stats.totalRx();
            long tx = stats.totalTx();
            long lastHandshake = 0L;
            Config cfg = activeConfig;
            if (cfg != null && !cfg.getPeers().isEmpty()) {
                Peer p = cfg.getPeers().get(0);
                Statistics.PeerStats ps = stats.peer(p.getPublicKey());
                if (ps != null) {
                    lastHandshake = ps.latestHandshakeEpochMillis();
                }
            }
            String detail = lastHandshake > 0
                    ? "WireGuard tunnel active & handshake verified with gateway."
                    : "WireGuard interface UP — awaiting gateway handshake (check gateway reachability & keys).";
            publishWithProfile(Status.CONNECTED, detail, rx, tx, lastHandshake);
        } catch (Exception e) {
            SafeLogger.w("VpnManager", "Stats poll error: " + e.getMessage());
        }
    }

    public void refreshStoredProfileState() {
        String raw = vault.getSecret(SecureVault.KEY_WIREGUARD_CONF);
        if (raw == null || raw.trim().isEmpty()) {
            uiStateLive.postValue(new VpnUiState(
                    Status.NOT_CONFIGURED,
                    "Not configured",
                    "No gateway configured",
                    "-",
                    "-",
                    vault.isWireGuardSplitLanEnabled() ? "Split-Tunnel (Exclude Local LAN)" : "Full-Tunnel",
                    0, 0, 0,
                    "VPN setup required. Import a real WireGuard (.conf) gateway profile to enable the tunnel. Local P2P messaging and file transfer remain fully usable without VPN."
            ));
            return;
        }
        boolean isUp = false;
        try {
            isUp = goBackend != null && goBackend.getState(tunnel) == Tunnel.State.UP;
        } catch (Exception ignored) {
        }
        publishWithProfile(
                isUp ? Status.CONNECTED : Status.DISCONNECTED,
                isUp ? "WireGuard tunnel active." : "Profile ready. Tap Connect to start WireGuard tunnel.",
                0, 0, 0
        );
    }

    private void publishWithProfile(Status status, String detail, long rx, long tx, long handshakeMs) {
        String raw = vault.getSecret(SecureVault.KEY_WIREGUARD_CONF);
        String name = vault.getWireGuardProfileName();
        String mode = vault.isWireGuardSplitLanEnabled()
                ? "Split-Tunnel (Local LAN & Wi-Fi Direct excluded)"
                : "Full-Tunnel (May block local LAN P2P)";

        if (raw == null || raw.trim().isEmpty()) {
            uiStateLive.postValue(new VpnUiState(
                    status, "Not configured", "No gateway configured", "-", "-", mode,
                    rx, tx, handshakeMs, detail));
            return;
        }
        WireGuardConfigValidator.ValidationResult parsed = WireGuardConfigValidator.parseAndValidate(raw);
        uiStateLive.postValue(new VpnUiState(
                status,
                name != null ? name : "WireGuard Profile",
                parsed.valid ? parsed.endpointSummary : "Invalid profile",
                parsed.valid ? parsed.addressesSummary : "-",
                parsed.valid ? parsed.dnsSummary : "-",
                mode,
                rx, tx, handshakeMs,
                detail
        ));
    }
}
