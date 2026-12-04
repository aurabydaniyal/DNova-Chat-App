package com.example.dnova;

import android.content.Context;

import com.example.dnova.core.AppExecutors;
import com.example.dnova.core.DnovaConstants;
import com.example.dnova.data.db.DnovaDatabase;
import com.example.dnova.data.db.entity.LocalIdentityEntity;
import com.example.dnova.data.remote.DnovaApiClient;
import com.example.dnova.data.repository.FileTransferRepository;
import com.example.dnova.data.repository.IdentityRepository;
import com.example.dnova.data.repository.MessagingRepository;
import com.example.dnova.network.call.VoiceCallManager;
import com.example.dnova.network.discovery.LanDiscoveryManager;
import com.example.dnova.network.discovery.WifiDirectManager;
import com.example.dnova.network.transport.PeerConnectionManager;
import com.example.dnova.security.DeviceIdentityCrypto;
import com.example.dnova.security.SecureVault;
import com.example.dnova.ui.common.NotificationHelper;
import com.example.dnova.vpn.VpnManager;

/**
 * Clean application-scoped dependency container for DNOVA's services, repositories,
 * discovery managers, shared encrypted P2P engine, Voice Call manager, and genuine WireGuard VPN manager.
 */
public final class ServiceLocator {

    private final Context appContext;
    public final AppExecutors executors;
    public final SecureVault vault;
    public final DnovaDatabase database;
    public final DnovaApiClient apiClient;
    public final NotificationHelper notificationHelper;
    public final PeerConnectionManager connectionManager;
    public final LanDiscoveryManager lanDiscoveryManager;
    public final WifiDirectManager wifiDirectManager;
    public final IdentityRepository identityRepository;
    public final MessagingRepository messagingRepository;
    public final FileTransferRepository fileTransferRepository;
    public final VoiceCallManager voiceCallManager;
    public final VpnManager vpnManager;

    private volatile boolean p2pStarted = false;

    public ServiceLocator(Context context) {
        this.appContext = context.getApplicationContext();
        this.executors = new AppExecutors();
        this.vault = new SecureVault(appContext);
        this.database = DnovaDatabase.create(appContext);
        this.apiClient = new DnovaApiClient(BuildConfig.API_BASE_URL);
        this.notificationHelper = new NotificationHelper(appContext, vault);

        this.connectionManager = new PeerConnectionManager(database, apiClient, vault, executors);
        this.lanDiscoveryManager = new LanDiscoveryManager(appContext, connectionManager::logDiagnostic);
        this.wifiDirectManager = new WifiDirectManager(
                appContext,
                new WifiDirectManager.GroupConnectionCallback() {
                    @Override
                    public void onWifiDirectConnectedAsClient(String groupOwnerIp) {
                        int port = vault.getP2pListenPort(BuildConfig.DEFAULT_P2P_PORT);
                        connectionManager.connectToHost(groupOwnerIp, port, DnovaConstants.TRANSPORT_WIFI_DIRECT);
                    }

                    @Override
                    public void onWifiDirectConnectedAsGroupOwner() {
                        connectionManager.setInboundTransportHint(DnovaConstants.TRANSPORT_WIFI_DIRECT);
                    }

                    @Override
                    public void onWifiDirectDisconnected() {
                        connectionManager.setInboundTransportHint(DnovaConstants.TRANSPORT_LAN);
                    }
                },
                connectionManager::logDiagnostic
        );

        this.identityRepository = new IdentityRepository(
                database, apiClient, vault, executors, connectionManager);
        this.messagingRepository = new MessagingRepository(
                database, connectionManager, executors, notificationHelper);
        this.fileTransferRepository = new FileTransferRepository(
                appContext, database, connectionManager, messagingRepository, executors, notificationHelper);
        this.voiceCallManager = new VoiceCallManager(
                appContext, connectionManager, messagingRepository, executors, notificationHelper);
        this.vpnManager = new VpnManager(appContext, vault, executors, connectionManager);
    }

    /**
     * Starts local P2P TCP server + LAN NSD discovery + Wi-Fi Direct receiver once an identity is registered.
     * Continues working offline without internet after enrollment.
     */
    public void ensureP2pServicesStarted() {
        executors.diskIO().execute(() -> {
            LocalIdentityEntity id = database.localIdentityDao().getSync();
            if (id == null || id.username.isEmpty()) {
                return;
            }
            int preferredPort = vault.getP2pListenPort(BuildConfig.DEFAULT_P2P_PORT);
            connectionManager.startServer(preferredPort);

            // Wait briefly for ServerSocket to bind its actual port
            int waitMs = 0;
            while (connectionManager.getActualListenPort() == 0 && waitMs < 1500) {
                try {
                    Thread.sleep(50);
                } catch (InterruptedException ignored) {
                    break;
                }
                waitMs += 50;
            }

            int actualPort = connectionManager.getActualListenPort();
            if (actualPort > 0 && vault.isLanDiscoveryEnabled() && !p2pStarted) {
                lanDiscoveryManager.start(
                        id.username,
                        DeviceIdentityCrypto.fingerprintHint(id.deviceFingerprint),
                        actualPort
                );
            }
            if (wifiDirectManager.isSupported()) {
                wifiDirectManager.registerReceiver();
            }
            p2pStarted = true;
            identityRepository.startPresenceHeartbeat();
        });
    }

    public void restartLanDiscovery() {
        executors.diskIO().execute(() -> {
            LocalIdentityEntity id = database.localIdentityDao().getSync();
            if (id == null) return;
            lanDiscoveryManager.stop();
            if (vault.isLanDiscoveryEnabled()) {
                int port = connectionManager.getActualListenPort();
                if (port <= 0) {
                    port = vault.getP2pListenPort(BuildConfig.DEFAULT_P2P_PORT);
                    connectionManager.startServer(port);
                }
                lanDiscoveryManager.start(
                        id.username,
                        DeviceIdentityCrypto.fingerprintHint(id.deviceFingerprint),
                        port > 0 ? port : BuildConfig.DEFAULT_P2P_PORT
                );
            }
        });
    }

    public void stopP2pServices() {
        p2pStarted = false;
        lanDiscoveryManager.stop();
        wifiDirectManager.unregisterReceiver();
        connectionManager.stopServer();
    }
}
