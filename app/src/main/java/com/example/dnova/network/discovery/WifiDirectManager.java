package com.example.dnova.network.discovery;

import android.annotation.SuppressLint;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.net.NetworkInfo;
import android.net.wifi.WpsInfo;
import android.net.wifi.p2p.WifiP2pConfig;
import android.net.wifi.p2p.WifiP2pDevice;
import android.net.wifi.p2p.WifiP2pDeviceList;
import android.net.wifi.p2p.WifiP2pInfo;
import android.net.wifi.p2p.WifiP2pManager;
import android.os.Build;
import android.os.Looper;

import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import com.example.dnova.core.DnovaConstants;
import com.example.dnova.core.PermissionHelper;
import com.example.dnova.core.SafeLogger;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Wi-Fi Direct peer discovery and P2P group connection manager via Android WifiP2pManager.
 * Feeds the established Group Owner IP directly into DNOVA's single shared encrypted TCP transport.
 */
public class WifiDirectManager {

    public interface GroupConnectionCallback {
        void onWifiDirectConnectedAsClient(String groupOwnerIp);
        void onWifiDirectConnectedAsGroupOwner();
        void onWifiDirectDisconnected();
    }

    public interface DiagnosticsCallback {
        void log(String category, String level, String message);
    }

    private final Context context;
    private final boolean supported;
    private final WifiP2pManager manager;
    private final WifiP2pManager.Channel channel;
    private final GroupConnectionCallback groupCallback;
    private final DiagnosticsCallback diagnostics;

    private final MutableLiveData<String> statusLiveData = new MutableLiveData<>("Idle");
    private final MutableLiveData<String> roleLiveData = new MutableLiveData<>("No active group");
    private final MutableLiveData<Boolean> p2pEnabledLiveData = new MutableLiveData<>(false);
    private final MutableLiveData<List<DiscoveredPeer>> peersLiveData = new MutableLiveData<>(Collections.emptyList());

    private boolean receiverRegistered = false;

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @SuppressWarnings("deprecation")
        @Override
        public void onReceive(Context ctx, Intent intent) {
            String action = intent.getAction();
            if (WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION.equals(action)) {
                int state = intent.getIntExtra(WifiP2pManager.EXTRA_WIFI_STATE, -1);
                boolean enabled = state == WifiP2pManager.WIFI_P2P_STATE_ENABLED;
                p2pEnabledLiveData.postValue(enabled);
                if (!enabled) {
                    statusLiveData.postValue("Wi-Fi Direct disabled (enable Wi-Fi)");
                }
            } else if (WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION.equals(action)) {
                requestPeersInternal();
            } else if (WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION.equals(action)) {
                NetworkInfo netInfo = intent.getParcelableExtra(WifiP2pManager.EXTRA_NETWORK_INFO);
                if (netInfo != null && netInfo.isConnected()) {
                    requestConnectionInfoInternal();
                } else {
                    roleLiveData.postValue("No active group");
                    groupCallback.onWifiDirectDisconnected();
                }
            }
        }
    };

    public WifiDirectManager(Context context,
                             GroupConnectionCallback groupCallback,
                             DiagnosticsCallback diagnostics) {
        this.context = context.getApplicationContext();
        this.groupCallback = groupCallback;
        this.diagnostics = diagnostics;
        boolean hwSupported = this.context.getPackageManager()
                .hasSystemFeature(PackageManager.FEATURE_WIFI_DIRECT);
        WifiP2pManager tmpMgr = null;
        WifiP2pManager.Channel tmpChan = null;
        if (hwSupported) {
            try {
                tmpMgr = (WifiP2pManager) this.context.getSystemService(Context.WIFI_P2P_SERVICE);
                tmpChan = tmpMgr != null
                        ? tmpMgr.initialize(this.context, Looper.getMainLooper(),
                        () -> statusLiveData.postValue("Wi-Fi Direct channel disconnected"))
                        : null;
            } catch (Throwable t) {
                SafeLogger.w("WifiDirect", "Wi-Fi Direct initialization unavailable: " + t.getMessage());
                tmpMgr = null;
                tmpChan = null;
            }
        }
        this.supported = hwSupported && tmpMgr != null && tmpChan != null;
        this.manager = tmpMgr;
        this.channel = tmpChan;
        if (!this.supported) {
            this.statusLiveData.postValue("Wi-Fi Direct not supported on this device");
        }
    }

    public boolean isSupported() {
        return supported && manager != null && channel != null;
    }

    public LiveData<String> observeStatus() {
        return statusLiveData;
    }

    public LiveData<String> observeRole() {
        return roleLiveData;
    }

    public LiveData<Boolean> observeP2pEnabled() {
        return p2pEnabledLiveData;
    }

    public LiveData<List<DiscoveredPeer>> observePeers() {
        return peersLiveData;
    }

    public synchronized void registerReceiver() {
        if (!isSupported() || receiverRegistered) {
            return;
        }
        IntentFilter filter = new IntentFilter();
        filter.addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION);
        filter.addAction(WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION);
        filter.addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION);
        filter.addAction(WifiP2pManager.WIFI_P2P_THIS_DEVICE_CHANGED_ACTION);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            context.registerReceiver(receiver, filter);
        }
        receiverRegistered = true;
    }

    public synchronized void unregisterReceiver() {
        if (!receiverRegistered) {
            return;
        }
        try {
            context.unregisterReceiver(receiver);
        } catch (Exception ignored) {
        }
        receiverRegistered = false;
    }

    @SuppressLint("MissingPermission")
    public void discoverPeers() {
        if (!isSupported()) {
            statusLiveData.postValue("Wi-Fi Direct unsupported on this device");
            return;
        }
        if (!PermissionHelper.hasNearbyDiscoveryPermissions(context)) {
            statusLiveData.postValue("Permission required for Wi-Fi Direct discovery");
            return;
        }
        registerReceiver();
        statusLiveData.postValue("Scanning for nearby Wi-Fi Direct peers...");
        manager.discoverPeers(channel, new WifiP2pManager.ActionListener() {
            @Override
            public void onSuccess() {
                statusLiveData.postValue("Wi-Fi Direct discovery active");
                diagnostics.log("WIFI_DIRECT", "INFO", "Wi-Fi Direct peer discovery started.");
            }

            @Override
            public void onFailure(int reasonCode) {
                String reason = mapFailureReason(reasonCode);
                statusLiveData.postValue("Discovery failed: " + reason);
                diagnostics.log("WIFI_DIRECT", "WARN", "discoverPeers failed: " + reason);
            }
        });
    }

    @SuppressLint("MissingPermission")
    public void stopDiscovery() {
        if (!isSupported()) {
            return;
        }
        manager.stopPeerDiscovery(channel, new WifiP2pManager.ActionListener() {
            @Override
            public void onSuccess() {
                statusLiveData.postValue("Discovery stopped");
            }

            @Override
            public void onFailure(int reason) {
                // Ignore
            }
        });
    }

    @SuppressLint("MissingPermission")
    public void connectToPeer(String deviceAddress, String deviceName) {
        if (!isSupported()) {
            statusLiveData.postValue("Wi-Fi Direct unsupported on this device");
            return;
        }
        if (!PermissionHelper.hasNearbyDiscoveryPermissions(context)) {
            statusLiveData.postValue("Permission required to connect via Wi-Fi Direct");
            return;
        }
        WifiP2pConfig config = new WifiP2pConfig();
        config.deviceAddress = deviceAddress;
        config.wps.setup = WpsInfo.PBC;

        statusLiveData.postValue("Connecting Wi-Fi Direct to " + deviceName + "...");
        manager.connect(channel, config, new WifiP2pManager.ActionListener() {
            @Override
            public void onSuccess() {
                statusLiveData.postValue("Wi-Fi Direct invitation sent to " + deviceName);
                diagnostics.log("WIFI_DIRECT", "INFO", "Wi-Fi Direct connect initiated to " + deviceName);
            }

            @Override
            public void onFailure(int reasonCode) {
                String reason = mapFailureReason(reasonCode);
                statusLiveData.postValue("Wi-Fi Direct connect failed: " + reason);
                diagnostics.log("WIFI_DIRECT", "WARN", "Wi-Fi Direct connect failed: " + reason);
            }
        });
    }

    public void disconnectGroup() {
        if (!isSupported()) {
            return;
        }
        manager.cancelConnect(channel, null);
        manager.removeGroup(channel, new WifiP2pManager.ActionListener() {
            @Override
            public void onSuccess() {
                roleLiveData.postValue("No active group");
                statusLiveData.postValue("Wi-Fi Direct group disconnected");
                diagnostics.log("WIFI_DIRECT", "INFO", "Wi-Fi Direct group removed.");
                groupCallback.onWifiDirectDisconnected();
            }

            @Override
            public void onFailure(int reason) {
                roleLiveData.postValue("No active group");
            }
        });
    }

    @SuppressLint("MissingPermission")
    private void requestPeersInternal() {
        if (!isSupported() || !PermissionHelper.hasNearbyDiscoveryPermissions(context)) {
            return;
        }
        manager.requestPeers(channel, (WifiP2pDeviceList peerList) -> {
            List<DiscoveredPeer> out = new ArrayList<>();
            long now = System.currentTimeMillis();
            for (WifiP2pDevice dev : peerList.getDeviceList()) {
                out.add(new DiscoveredPeer(
                        "wfd:" + dev.deviceAddress,
                        DnovaConstants.TRANSPORT_WIFI_DIRECT,
                        dev.deviceName != null && !dev.deviceName.isEmpty() ? dev.deviceName : dev.deviceAddress,
                        dev.deviceName,
                        "",
                        null,
                        0,
                        dev.deviceAddress,
                        dev.status,
                        now
                ));
            }
            peersLiveData.postValue(out);
        });
    }

    private void requestConnectionInfoInternal() {
        if (!isSupported()) {
            return;
        }
        manager.requestConnectionInfo(channel, (WifiP2pInfo info) -> {
            if (info == null || !info.groupFormed) {
                return;
            }
            if (info.isGroupOwner) {
                roleLiveData.postValue("Group Owner (waiting for peer TCP handshake)");
                statusLiveData.postValue("Wi-Fi Direct group formed (Owner)");
                diagnostics.log("WIFI_DIRECT", "INFO", "Wi-Fi Direct Group Owner ready for incoming TCP.");
                groupCallback.onWifiDirectConnectedAsGroupOwner();
            } else if (info.groupOwnerAddress != null && info.groupOwnerAddress.getHostAddress() != null) {
                String goIp = info.groupOwnerAddress.getHostAddress();
                roleLiveData.postValue("Group Client -> GO " + goIp);
                statusLiveData.postValue("Wi-Fi Direct group formed (Client)");
                diagnostics.log("WIFI_DIRECT", "INFO", "Wi-Fi Direct client connecting TCP to GO " + goIp);
                groupCallback.onWifiDirectConnectedAsClient(goIp);
            }
        });
    }

    private static String mapFailureReason(int code) {
        switch (code) {
            case WifiP2pManager.P2P_UNSUPPORTED:
                return "Hardware unsupported";
            case WifiP2pManager.BUSY:
                return "Wi-Fi Direct framework busy (retry shortly)";
            case WifiP2pManager.ERROR:
                return "Internal Wi-Fi P2P error";
            default:
                return "Code " + code;
        }
    }

    public static String deviceStatusLabel(int status) {
        switch (status) {
            case WifiP2pDevice.CONNECTED:
                return "Connected";
            case WifiP2pDevice.INVITED:
                return "Invited";
            case WifiP2pDevice.AVAILABLE:
                return "Available";
            case WifiP2pDevice.FAILED:
                return "Failed";
            case WifiP2pDevice.UNAVAILABLE:
                return "Unavailable";
            default:
                return "Nearby";
        }
    }
}
