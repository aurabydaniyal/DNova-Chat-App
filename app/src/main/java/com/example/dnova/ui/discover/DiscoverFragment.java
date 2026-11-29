package com.example.dnova.ui.discover;

import android.os.Bundle;
import android.text.InputType;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.example.dnova.BuildConfig;
import com.example.dnova.DnovaApplication;
import com.example.dnova.R;
import com.example.dnova.ServiceLocator;
import com.example.dnova.core.DnovaConstants;
import com.example.dnova.core.PermissionHelper;
import com.example.dnova.core.UsernameValidator;
import com.example.dnova.data.db.entity.PeerEntity;
import com.example.dnova.data.remote.ApiModels;
import com.example.dnova.data.repository.IdentityRepository;
import com.example.dnova.network.discovery.DiscoveredPeer;
import com.example.dnova.network.transport.PeerConnectionManager;
import com.example.dnova.security.DeviceIdentityCrypto;
import com.example.dnova.ui.chat.ChatActivity;
import com.example.dnova.ui.common.DnovaLoaderView;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.tabs.TabLayout;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Strictly separates Nearby Direct P2P discovery (LAN + Wi-Fi Direct, works offline)
 * from the Online Directory (internet presence search & public-key verification, no chat relay).
 */
public class DiscoverFragment extends Fragment implements
        NearbyPeerAdapter.Listener,
        DirectoryUserAdapter.Listener {

    private ServiceLocator services;

    private View panelNearby;
    private View panelDirectory;
    private LinearLayout layoutEmptyNearby;
    private DnovaLoaderView nearbyLoader;
    private NearbyPeerAdapter nearbyAdapter;

    private EditText etDirectoryQuery;
    private DnovaLoaderView directoryLoader;
    private TextView tvDirectoryStatus;
    private MaterialButton btnLoadMoreDirectory;
    private DirectoryUserAdapter directoryAdapter;

    private List<DiscoveredPeer> lanPeers = new ArrayList<>();
    private List<DiscoveredPeer> wfdPeers = new ArrayList<>();
    private Set<String> connectedKeys = new HashSet<>();

    private String lastQuery = "";
    private String nextCursor = null;

    private final ActivityResultLauncher<String[]> nearbyPermLauncher = registerForActivityResult(
            new ActivityResultContracts.RequestMultiplePermissions(),
            result -> {
                if (PermissionHelper.hasNearbyDiscoveryPermissions(requireContext())) {
                    services.wifiDirectManager.discoverPeers();
                } else {
                    Toast.makeText(requireContext(),
                            "Nearby discovery permission denied. LAN discovery and Connect-by-IP remain available.",
                            Toast.LENGTH_LONG).show();
                }
            }
    );

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_discover, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        services = DnovaApplication.getInstance().getServices();

        panelNearby = view.findViewById(R.id.panelNearby);
        panelDirectory = view.findViewById(R.id.panelDirectory);
        layoutEmptyNearby = view.findViewById(R.id.layoutEmptyNearby);
        nearbyLoader = view.findViewById(R.id.nearbyLoader);

        etDirectoryQuery = view.findViewById(R.id.etDirectoryQuery);
        directoryLoader = view.findViewById(R.id.directoryLoader);
        tvDirectoryStatus = view.findViewById(R.id.tvDirectoryStatus);
        btnLoadMoreDirectory = view.findViewById(R.id.btnLoadMoreDirectory);

        RecyclerView rvNearby = view.findViewById(R.id.rvNearbyPeers);
        rvNearby.setLayoutManager(new LinearLayoutManager(requireContext()));
        nearbyAdapter = new NearbyPeerAdapter(this);
        rvNearby.setAdapter(nearbyAdapter);

        RecyclerView rvDirectory = view.findViewById(R.id.rvDirectoryUsers);
        rvDirectory.setLayoutManager(new LinearLayoutManager(requireContext()));
        directoryAdapter = new DirectoryUserAdapter(this);
        rvDirectory.setAdapter(directoryAdapter);

        TabLayout tabs = view.findViewById(R.id.tabDiscoverMode);
        tabs.addOnTabSelectedListener(new TabLayout.OnTabSelectedListener() {
            @Override
            public void onTabSelected(TabLayout.Tab tab) {
                boolean nearby = tab.getPosition() == 0;
                panelNearby.setVisibility(nearby ? View.VISIBLE : View.GONE);
                panelDirectory.setVisibility(nearby ? View.GONE : View.VISIBLE);
                if (!nearby && directoryAdapter.getItemCount() == 0) {
                    runDirectorySearch("", null);
                }
            }

            @Override
            public void onTabUnselected(TabLayout.Tab tab) {
            }

            @Override
            public void onTabReselected(TabLayout.Tab tab) {
            }
        });

        view.findViewById(R.id.btnRefreshDiscover).setOnClickListener(v -> {
            if (tabs.getSelectedTabPosition() == 0) {
                services.restartLanDiscovery();
                if (PermissionHelper.hasNearbyDiscoveryPermissions(requireContext())
                        && services.wifiDirectManager.isSupported()) {
                    services.wifiDirectManager.discoverPeers();
                }
                Toast.makeText(requireContext(), "Refreshing local discovery...", Toast.LENGTH_SHORT).show();
            } else {
                String q = etDirectoryQuery.getText() != null ? etDirectoryQuery.getText().toString().trim() : "";
                runDirectorySearch(q, null);
            }
        });

        view.findViewById(R.id.btnScanWifiDirect).setOnClickListener(v -> requestOrStartWifiDirectScan());
        view.findViewById(R.id.btnManualLanConnect).setOnClickListener(v -> showManualIpDialog());

        view.findViewById(R.id.btnSearchDirectory).setOnClickListener(v -> {
            String q = etDirectoryQuery.getText() != null ? etDirectoryQuery.getText().toString().trim() : "";
            runDirectorySearch(q, null);
        });

        etDirectoryQuery.setOnEditorActionListener((tv, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                String q = etDirectoryQuery.getText() != null ? etDirectoryQuery.getText().toString().trim() : "";
                runDirectorySearch(q, null);
                return true;
            }
            return false;
        });

        btnLoadMoreDirectory.setOnClickListener(v -> {
            if (nextCursor != null) {
                runDirectorySearch(lastQuery, nextCursor);
            }
        });

        services.lanDiscoveryManager.observePeers().observe(getViewLifecycleOwner(), peers -> {
            lanPeers = peers != null ? peers : new ArrayList<>();
            renderNearbyList();
        });

        services.wifiDirectManager.observePeers().observe(getViewLifecycleOwner(), peers -> {
            wfdPeers = peers != null ? peers : new ArrayList<>();
            renderNearbyList();
        });

        services.connectionManager.observeActiveSessions().observe(getViewLifecycleOwner(), sessions -> {
            connectedKeys.clear();
            if (sessions != null) {
                for (PeerConnectionManager.ActiveSessionSummary s : sessions) {
                    connectedKeys.add(s.peerUsernameKey);
                }
            }
            renderNearbyList();
        });
    }

    private void renderNearbyList() {
        List<DiscoveredPeer> combined = new ArrayList<>();
        combined.addAll(lanPeers);
        combined.addAll(wfdPeers);
        nearbyAdapter.submitData(combined, connectedKeys);

        boolean empty = combined.isEmpty();
        layoutEmptyNearby.setVisibility(empty ? View.VISIBLE : View.GONE);
        if (empty) {
            nearbyLoader.startAnimation();
        } else {
            nearbyLoader.stopAnimation();
        }
    }

    private void requestOrStartWifiDirectScan() {
        if (!services.wifiDirectManager.isSupported()) {
            Toast.makeText(requireContext(),
                    "Wi-Fi Direct hardware is not supported on this device.",
                    Toast.LENGTH_LONG).show();
            return;
        }
        if (PermissionHelper.hasNearbyDiscoveryPermissions(requireContext())) {
            services.wifiDirectManager.discoverPeers();
            Toast.makeText(requireContext(), "Scanning for Wi-Fi Direct peers...", Toast.LENGTH_SHORT).show();
            return;
        }
        new AlertDialog.Builder(requireContext())
                .setTitle("Nearby Wi-Fi Permission")
                .setMessage(PermissionHelper.getNearbyPermissionRationale())
                .setPositiveButton("Continue", (d, w) ->
                        nearbyPermLauncher.launch(PermissionHelper.getNearbyDiscoveryPermissions()))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showManualIpDialog() {
        LinearLayout container = new LinearLayout(requireContext());
        container.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        container.setPadding(pad, pad / 2, pad, 0);

        EditText etIp = new EditText(requireContext());
        etIp.setHint("Peer LAN IP (e.g. 192.168.1.42)");
        etIp.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        container.addView(etIp);

        EditText etPort = new EditText(requireContext());
        etPort.setHint("Port (default " + BuildConfig.DEFAULT_P2P_PORT + ")");
        etPort.setText(String.valueOf(BuildConfig.DEFAULT_P2P_PORT));
        etPort.setInputType(InputType.TYPE_CLASS_NUMBER);
        container.addView(etPort);

        new AlertDialog.Builder(requireContext())
                .setTitle("Direct LAN Connection")
                .setMessage("Connect directly by IP & port when mDNS is filtered on your router. Cryptographic identity verification still runs automatically.")
                .setView(container)
                .setPositiveButton("Connect", (d, w) -> {
                    String host = etIp.getText().toString().trim();
                    int port = BuildConfig.DEFAULT_P2P_PORT;
                    try {
                        port = Integer.parseInt(etPort.getText().toString().trim());
                    } catch (Exception ignored) {
                    }
                    if (host.isEmpty() || port <= 0 || port > 65535) {
                        Toast.makeText(requireContext(), "Enter a valid IP address and port.", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    services.connectionManager.connectToHost(host, port, DnovaConstants.TRANSPORT_LAN);
                    Toast.makeText(requireContext(), "Connecting to " + host + ":" + port + "...", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    @Override
    public void onNearbyPeerAction(DiscoveredPeer peer, boolean isAlreadyConnected) {
        if (isAlreadyConnected && peer.usernameHint != null) {
            startActivity(ChatActivity.createIntent(
                    requireContext(), peer.usernameHint, peer.usernameHint.toLowerCase(Locale.US)));
            return;
        }
        if (DnovaConstants.TRANSPORT_LAN.equals(peer.transportType)) {
            if (peer.hostAddress == null || peer.port <= 0) {
                Toast.makeText(requireContext(), "Peer endpoint not resolved yet.", Toast.LENGTH_SHORT).show();
                return;
            }
            Toast.makeText(requireContext(),
                    "Starting authenticated encrypted handshake with @" + peer.displayName + "...",
                    Toast.LENGTH_SHORT).show();
            services.connectionManager.connectToHost(peer.hostAddress, peer.port, DnovaConstants.TRANSPORT_LAN);
        } else {
            if (peer.wifiDirectAddress == null) return;
            services.wifiDirectManager.connectToPeer(peer.wifiDirectAddress, peer.displayName);
            Toast.makeText(requireContext(),
                    "Wi-Fi Direct invitation sent to " + peer.displayName,
                    Toast.LENGTH_SHORT).show();
        }
    }

    private void runDirectorySearch(String query, String cursor) {
        if (!UsernameValidator.isValidSearchQuery(query)) {
            Toast.makeText(requireContext(),
                    "Search supports ASCII letters, digits, and underscores only.",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        lastQuery = query;
        if (cursor == null) {
            directoryAdapter.setItems(new ArrayList<>());
            btnLoadMoreDirectory.setVisibility(View.GONE);
            tvDirectoryStatus.setVisibility(View.GONE);
            directoryLoader.setVisibility(View.VISIBLE);
        }

        services.identityRepository.searchOnlineUsers(query, 20, cursor,
                new IdentityRepository.Callback<ApiModels.UserSearchResponse>() {
                    @Override
                    public void onSuccess(ApiModels.UserSearchResponse result) {
                        if (!isAdded()) return;
                        directoryLoader.setVisibility(View.GONE);
                        List<ApiModels.OnlineSearchUserItem> items = result.items != null
                                ? result.items : new ArrayList<>();
                        if (cursor == null) {
                            directoryAdapter.setItems(items);
                        } else {
                            directoryAdapter.appendItems(items);
                        }
                        nextCursor = result.nextCursor;
                        btnLoadMoreDirectory.setVisibility(nextCursor != null ? View.VISIBLE : View.GONE);

                        if (directoryAdapter.getItemCount() == 0) {
                            tvDirectoryStatus.setVisibility(View.VISIBLE);
                            tvDirectoryStatus.setText(query.isEmpty()
                                    ? "No other active online users right now. Nearby LAN and Wi-Fi Direct work offline."
                                    : "No online user matched '" + query + "'.");
                        } else {
                            tvDirectoryStatus.setVisibility(View.GONE);
                        }
                    }

                    @Override
                    public void onError(String code, String message) {
                        if (!isAdded()) return;
                        directoryLoader.setVisibility(View.GONE);
                        tvDirectoryStatus.setVisibility(View.VISIBLE);
                        tvDirectoryStatus.setText("Directory unavailable (" + code + "): " + message
                                + "\n\nDirect LAN and Wi-Fi Direct still work offline.");
                    }
                });
    }

    @Override
    public void onVerifyDirectoryUser(ApiModels.OnlineSearchUserItem user) {
        directoryLoader.setVisibility(View.VISIBLE);
        services.identityRepository.lookupAndVerifyPeer(user.username,
                new IdentityRepository.Callback<>() {
                    @Override
                    public void onSuccess(PeerEntity peer) {
                        if (!isAdded()) return;
                        directoryLoader.setVisibility(View.GONE);
                        String safetyCode = DeviceIdentityCrypto.formatReadableSafetyCode(peer.deviceFingerprint);
                        boolean connected = services.connectionManager.isConnected(peer.usernameKey);

                        new AlertDialog.Builder(requireContext())
                                .setTitle("@" + peer.username + " · Key Verified")
                                .setMessage("Public key pinned from DNOVA directory.\n\n"
                                        + "Algorithm: " + peer.keyAlgorithm + "\n"
                                        + "Safety Code: " + safetyCode + "\n"
                                        + "SHA-256: " + peer.deviceFingerprint + "\n\n"
                                        + (connected
                                        ? "Direct P2P session is currently active."
                                        : "Note: Directory presence only confirms online status, NOT local reachability. Connect on the same LAN or via Wi-Fi Direct to exchange messages directly."))
                                .setPositiveButton("Open Chat", (d, w) ->
                                        startActivity(ChatActivity.createIntent(
                                                requireContext(), peer.username, peer.usernameKey)))
                                .setNegativeButton("Close", null)
                                .show();
                    }

                    @Override
                    public void onError(String code, String message) {
                        if (!isAdded()) return;
                        directoryLoader.setVisibility(View.GONE);
                        Toast.makeText(requireContext(),
                                "Key verification failed: " + message,
                                Toast.LENGTH_LONG).show();
                    }
                });
    }
}
