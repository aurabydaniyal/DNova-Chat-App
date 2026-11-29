package com.example.dnova.network.discovery;

import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.net.wifi.WifiManager;

import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import com.example.dnova.core.DnovaConstants;
import com.example.dnova.core.SafeLogger;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * LAN peer advertisement and discovery via Android NsdManager (DNS-SD / mDNS).
 * Broadcasts only non-sensitive discovery hints (username hint, 16-char fingerprint hint, protocol version).
 * Never broadcasts tokens, private keys, or message content.
 */
public class LanDiscoveryManager {

    public interface DiagnosticsCallback {
        void log(String category, String level, String message);
    }

    private final Context context;
    private final NsdManager nsdManager;
    private final DiagnosticsCallback diagnostics;

    private final MutableLiveData<String> statusLiveData = new MutableLiveData<>("Idle");
    private final MutableLiveData<Boolean> runningLiveData = new MutableLiveData<>(false);
    private final MutableLiveData<List<DiscoveredPeer>> peersLiveData = new MutableLiveData<>(Collections.emptyList());

    private final ConcurrentHashMap<String, DiscoveredPeer> peerMap = new ConcurrentHashMap<>();
    private final Object lock = new Object();

    private WifiManager.MulticastLock multicastLock;
    private NsdManager.RegistrationListener registrationListener;
    private NsdManager.DiscoveryListener discoveryListener;
    private volatile String registeredServiceName;
    private volatile String selfUsername;
    private volatile boolean running;

    public LanDiscoveryManager(Context context, DiagnosticsCallback diagnostics) {
        this.context = context.getApplicationContext();
        this.nsdManager = (NsdManager) this.context.getSystemService(Context.NSD_SERVICE);
        this.diagnostics = diagnostics;
    }

    public LiveData<String> observeStatus() {
        return statusLiveData;
    }

    public LiveData<Boolean> observeRunning() {
        return runningLiveData;
    }

    public LiveData<List<DiscoveredPeer>> observePeers() {
        return peersLiveData;
    }

    public synchronized void start(String username, String fingerprintHint, int listenPort) {
        if (nsdManager == null) {
            statusLiveData.postValue("NSD unsupported on this device");
            diagnostics.log("LAN", "WARN", "Android NsdManager unavailable.");
            return;
        }
        if (running) {
            stop();
        }
        this.selfUsername = username;
        this.running = true;
        runningLiveData.postValue(true);
        statusLiveData.postValue("Starting LAN DNS-SD on port " + listenPort + "...");

        acquireMulticastLock();
        registerService(username, fingerprintHint, listenPort);
        discoverServices();
    }

    public synchronized void stop() {
        running = false;
        runningLiveData.postValue(false);
        if (nsdManager != null) {
            if (discoveryListener != null) {
                try {
                    nsdManager.stopServiceDiscovery(discoveryListener);
                } catch (Exception ignored) {
                }
                discoveryListener = null;
            }
            if (registrationListener != null) {
                try {
                    nsdManager.unregisterService(registrationListener);
                } catch (Exception ignored) {
                }
                registrationListener = null;
            }
        }
        releaseMulticastLock();
        peerMap.clear();
        publishPeers();
        statusLiveData.postValue("Stopped");
    }

    private void registerService(String username, String fingerprintHint, int port) {
        NsdServiceInfo info = new NsdServiceInfo();
        String serviceName = DnovaConstants.NSD_SERVICE_NAME_PREFIX + username;
        info.setServiceName(serviceName);
        info.setServiceType(DnovaConstants.NSD_SERVICE_TYPE);
        info.setPort(port);
        info.setAttribute("u", username);
        info.setAttribute("fp", fingerprintHint != null ? fingerprintHint : "");
        info.setAttribute("v", String.valueOf(DnovaConstants.P2P_PROTOCOL_VERSION));

        registrationListener = new NsdManager.RegistrationListener() {
            @Override
            public void onServiceRegistered(NsdServiceInfo nsdServiceInfo) {
                registeredServiceName = nsdServiceInfo.getServiceName();
                statusLiveData.postValue("Advertising & scanning on LAN (port " + port + ")");
                diagnostics.log("LAN", "INFO", "NSD registered as " + registeredServiceName + " on port " + port);
            }

            @Override
            public void onRegistrationFailed(NsdServiceInfo serviceInfo, int errorCode) {
                statusLiveData.postValue("LAN advertise failed (code " + errorCode + ")");
                diagnostics.log("LAN", "WARN", "NSD registration failed: error " + errorCode);
            }

            @Override
            public void onServiceUnregistered(NsdServiceInfo arg0) {
                registeredServiceName = null;
            }

            @Override
            public void onUnregistrationFailed(NsdServiceInfo serviceInfo, int errorCode) {
                diagnostics.log("LAN", "WARN", "NSD unregister failed: error " + errorCode);
            }
        };

        try {
            nsdManager.registerService(info, NsdManager.PROTOCOL_DNS_SD, registrationListener);
        } catch (Exception e) {
            SafeLogger.e("LanDiscovery", "NSD registerService exception", e);
            statusLiveData.postValue("LAN start failed: " + e.getMessage());
        }
    }

    private void discoverServices() {
        discoveryListener = new NsdManager.DiscoveryListener() {
            @Override
            public void onDiscoveryStarted(String regType) {
                diagnostics.log("LAN", "INFO", "LAN mDNS discovery active for " + regType);
            }

            @Override
            public void onServiceFound(NsdServiceInfo service) {
                if (!running) {
                    return;
                }
                if (!service.getServiceType().contains("_dnova._tcp")) {
                    return;
                }
                String name = service.getServiceName();
                if (name == null || name.equals(registeredServiceName)
                        || (selfUsername != null && name.equals(DnovaConstants.NSD_SERVICE_NAME_PREFIX + selfUsername))) {
                    return;
                }
                resolveService(service);
            }

            @Override
            public void onServiceLost(NsdServiceInfo service) {
                if (service.getServiceName() != null) {
                    peerMap.remove(service.getServiceName());
                    publishPeers();
                }
            }

            @Override
            public void onDiscoveryStopped(String serviceType) {
                diagnostics.log("LAN", "INFO", "LAN discovery stopped.");
            }

            @Override
            public void onStartDiscoveryFailed(String serviceType, int errorCode) {
                statusLiveData.postValue("LAN scan failed (code " + errorCode + ")");
                diagnostics.log("LAN", "WARN", "NSD startDiscoveryFailed: " + errorCode);
            }

            @Override
            public void onStopDiscoveryFailed(String serviceType, int errorCode) {
                diagnostics.log("LAN", "WARN", "NSD stopDiscoveryFailed: " + errorCode);
            }
        };

        try {
            nsdManager.discoverServices(DnovaConstants.NSD_SERVICE_TYPE,
                    NsdManager.PROTOCOL_DNS_SD, discoveryListener);
        } catch (Exception e) {
            SafeLogger.e("LanDiscovery", "discoverServices exception", e);
        }
    }

    @SuppressWarnings("deprecation")
    private void resolveService(NsdServiceInfo serviceInfo) {
        synchronized (lock) {
            try {
                nsdManager.resolveService(serviceInfo, new NsdManager.ResolveListener() {
                    @Override
                    public void onResolveFailed(NsdServiceInfo info, int errorCode) {
                        diagnostics.log("LAN", "WARN", "Resolve failed for " + info.getServiceName() + " (code " + errorCode + ")");
                    }

                    @Override
                    public void onServiceResolved(NsdServiceInfo resolved) {
                        InetAddress host = resolved.getHost();
                        if (host == null || host.getHostAddress() == null) {
                            return;
                        }
                        String ip = host.getHostAddress();
                        if (ip.equals(getLocalIpv4Address())) {
                            return;
                        }

                        Map<String, byte[]> attrs = resolved.getAttributes();
                        String uHint = readAttr(attrs, "u");
                        String fpHint = readAttr(attrs, "fp");
                        if (uHint == null || uHint.isEmpty()) {
                            String rawName = resolved.getServiceName();
                            uHint = rawName != null && rawName.startsWith(DnovaConstants.NSD_SERVICE_NAME_PREFIX)
                                    ? rawName.substring(DnovaConstants.NSD_SERVICE_NAME_PREFIX.length())
                                    : rawName;
                        }

                        if (selfUsername != null && selfUsername.equalsIgnoreCase(uHint)) {
                            return;
                        }

                        DiscoveredPeer peer = new DiscoveredPeer(
                                "lan:" + resolved.getServiceName(),
                                DnovaConstants.TRANSPORT_LAN,
                                uHint,
                                uHint,
                                fpHint,
                                ip,
                                resolved.getPort(),
                                null,
                                0,
                                System.currentTimeMillis()
                        );
                        peerMap.put(resolved.getServiceName(), peer);
                        publishPeers();
                        diagnostics.log("LAN", "INFO", "Discovered LAN peer hint @" + uHint + " at " + ip + ":" + resolved.getPort());
                    }
                });
            } catch (Exception e) {
                SafeLogger.w("LanDiscovery", "resolveService busy/error: " + e.getMessage());
            }
        }
    }

    private static String readAttr(Map<String, byte[]> attrs, String key) {
        if (attrs == null || !attrs.containsKey(key) || attrs.get(key) == null) {
            return "";
        }
        return new String(attrs.get(key), StandardCharsets.UTF_8);
    }

    private void publishPeers() {
        List<DiscoveredPeer> list = new ArrayList<>(peerMap.values());
        peersLiveData.postValue(list);
    }

    private void acquireMulticastLock() {
        try {
            WifiManager wm = (WifiManager) context.getSystemService(Context.WIFI_SERVICE);
            if (wm != null) {
                multicastLock = wm.createMulticastLock("dnova_nsd_lock");
                multicastLock.setReferenceCounted(false);
                multicastLock.acquire();
            }
        } catch (Exception ignored) {
        }
    }

    private void releaseMulticastLock() {
        try {
            if (multicastLock != null && multicastLock.isHeld()) {
                multicastLock.release();
            }
        } catch (Exception ignored) {
        }
    }

    public static String getLocalIpv4Address() {
        try {
            Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            while (interfaces != null && interfaces.hasMoreElements()) {
                NetworkInterface nif = interfaces.nextElement();
                if (!nif.isUp() || nif.isLoopback() || nif.isVirtual()) {
                    continue;
                }
                Enumeration<InetAddress> addrs = nif.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress addr = addrs.nextElement();
                    if (addr instanceof Inet4Address && !addr.isLoopbackAddress()) {
                        return addr.getHostAddress();
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return "Unavailable";
    }
}
