package com.example.dnova.ui.connections;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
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

import com.example.dnova.DnovaApplication;
import com.example.dnova.R;
import com.example.dnova.ServiceLocator;
import com.example.dnova.core.PermissionHelper;
import com.example.dnova.network.discovery.LanDiscoveryManager;
import com.example.dnova.network.transport.PeerConnectionManager;
import com.example.dnova.ui.chat.ChatActivity;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.materialswitch.MaterialSwitch;

import java.util.ArrayList;
import java.util.List;

/**
 * Network & Connections control center for LAN DNS-SD, Wi-Fi Direct, active encrypted sessions,
 * and privacy-redacted local diagnostic logs.
 */
public class ConnectionsFragment extends Fragment implements ActiveSessionAdapter.Listener {

    private ServiceLocator services;

    private TextView tvLanStatus;
    private TextView tvLanEndpointInfo;
    private MaterialSwitch switchLan;

    private TextView tvWifiDirectStatus;
    private TextView tvWifiDirectRole;
    private MaterialButton btnWfdDiscover;
    private MaterialButton btnWfdDisconnect;
    private MaterialButton btnGrantNearbyPermission;

    private TextView tvNoActiveSessions;
    private ActiveSessionAdapter sessionAdapter;
    private DiagnosticLogAdapter diagnosticAdapter;

    private boolean bindingLanSwitch = false;

    private final ActivityResultLauncher<String[]> permissionLauncher = registerForActivityResult(
            new ActivityResultContracts.RequestMultiplePermissions(),
            res -> {
                updatePermissionButtonVisibility();
                if (PermissionHelper.hasNearbyDiscoveryPermissions(requireContext())) {
                    services.wifiDirectManager.discoverPeers();
                } else {
                    Toast.makeText(requireContext(),
                            "Nearby permission denied. LAN discovery still functions without it.",
                            Toast.LENGTH_LONG).show();
                }
            }
    );

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_connections, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        services = DnovaApplication.getInstance().getServices();

        tvLanStatus = view.findViewById(R.id.tvLanStatus);
        tvLanEndpointInfo = view.findViewById(R.id.tvLanEndpointInfo);
        switchLan = view.findViewById(R.id.switchLan);

        tvWifiDirectStatus = view.findViewById(R.id.tvWifiDirectStatus);
        tvWifiDirectRole = view.findViewById(R.id.tvWifiDirectRole);
        btnWfdDiscover = view.findViewById(R.id.btnWfdDiscover);
        btnWfdDisconnect = view.findViewById(R.id.btnWfdDisconnect);
        btnGrantNearbyPermission = view.findViewById(R.id.btnGrantNearbyPermission);

        tvNoActiveSessions = view.findViewById(R.id.tvNoActiveSessions);

        RecyclerView rvSessions = view.findViewById(R.id.rvActiveSessions);
        rvSessions.setLayoutManager(new LinearLayoutManager(requireContext()));
        sessionAdapter = new ActiveSessionAdapter(this);
        rvSessions.setAdapter(sessionAdapter);

        RecyclerView rvDiag = view.findViewById(R.id.rvDiagnostics);
        rvDiag.setLayoutManager(new LinearLayoutManager(requireContext()));
        diagnosticAdapter = new DiagnosticLogAdapter();
        rvDiag.setAdapter(diagnosticAdapter);

        bindingLanSwitch = true;
        switchLan.setChecked(services.vault.isLanDiscoveryEnabled());
        bindingLanSwitch = false;

        switchLan.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (bindingLanSwitch) return;
            services.vault.setLanDiscoveryEnabled(isChecked);
            services.restartLanDiscovery();
            Toast.makeText(requireContext(),
                    isChecked ? "LAN DNS-SD enabled" : "LAN DNS-SD paused",
                    Toast.LENGTH_SHORT).show();
        });

        boolean wfdSupported = services.wifiDirectManager.isSupported();
        btnWfdDiscover.setEnabled(wfdSupported);
        btnWfdDisconnect.setEnabled(wfdSupported);

        btnWfdDiscover.setOnClickListener(v -> {
            if (!PermissionHelper.hasNearbyDiscoveryPermissions(requireContext())) {
                requestNearbyPermissionsWithRationale();
                return;
            }
            services.wifiDirectManager.discoverPeers();
            Toast.makeText(requireContext(), "Wi-Fi Direct scan started", Toast.LENGTH_SHORT).show();
        });

        btnWfdDisconnect.setOnClickListener(v -> {
            services.wifiDirectManager.disconnectGroup();
            Toast.makeText(requireContext(), "Disconnecting Wi-Fi Direct group...", Toast.LENGTH_SHORT).show();
        });

        btnGrantNearbyPermission.setOnClickListener(v -> requestNearbyPermissionsWithRationale());

        view.findViewById(R.id.btnClearDiagnostics).setOnClickListener(v ->
                services.executors.diskIO().execute(() -> services.database.diagnosticLogDao().deleteAll()));

        updatePermissionButtonVisibility();
        refreshLocalEndpointInfo(services.connectionManager.getActualListenPort());

        services.lanDiscoveryManager.observeStatus().observe(getViewLifecycleOwner(), status -> {
            if (status != null) {
                tvLanStatus.setText(status);
            }
        });

        services.connectionManager.observeListeningPort().observe(getViewLifecycleOwner(), this::refreshLocalEndpointInfo);

        services.wifiDirectManager.observeStatus().observe(getViewLifecycleOwner(), status -> {
            if (status != null) {
                tvWifiDirectStatus.setText(status);
            }
        });

        services.wifiDirectManager.observeRole().observe(getViewLifecycleOwner(), role -> {
            if (role != null) {
                tvWifiDirectRole.setText("Group role: " + role);
            }
        });

        services.connectionManager.observeActiveSessions().observe(getViewLifecycleOwner(), sessions -> {
            List<PeerConnectionManager.ActiveSessionSummary> list =
                    sessions != null ? sessions : new ArrayList<>();
            sessionAdapter.submitList(list);
            tvNoActiveSessions.setVisibility(list.isEmpty() ? View.VISIBLE : View.GONE);
        });

        services.database.diagnosticLogDao().observeRecent().observe(getViewLifecycleOwner(), logs ->
                diagnosticAdapter.submitList(logs));
    }

    @Override
    public void onResume() {
        super.onResume();
        updatePermissionButtonVisibility();
        refreshLocalEndpointInfo(services.connectionManager.getActualListenPort());
    }

    private void refreshLocalEndpointInfo(Integer port) {
        String ip = LanDiscoveryManager.getLocalIpv4Address();
        String portStr = (port != null && port > 0) ? String.valueOf(port) : "starting...";
        tvLanEndpointInfo.setText("Local IP: " + ip + "  |  TCP Port: " + portStr);
    }

    private void updatePermissionButtonVisibility() {
        boolean needsPerm = services.wifiDirectManager.isSupported()
                && !PermissionHelper.hasNearbyDiscoveryPermissions(requireContext());
        btnGrantNearbyPermission.setVisibility(needsPerm ? View.VISIBLE : View.GONE);
    }

    private void requestNearbyPermissionsWithRationale() {
        new AlertDialog.Builder(requireContext())
                .setTitle("Nearby Wi-Fi Discovery Permission")
                .setMessage(PermissionHelper.getNearbyPermissionRationale())
                .setPositiveButton("Grant Permission", (d, w) ->
                        permissionLauncher.launch(PermissionHelper.getNearbyDiscoveryPermissions()))
                .setNegativeButton("Cancel", null)
                .show();
    }

    @Override
    public void onOpenSessionChat(PeerConnectionManager.ActiveSessionSummary session) {
        startActivity(ChatActivity.createIntent(
                requireContext(), session.peerUsername, session.peerUsernameKey));
    }

    @Override
    public void onDisconnectSession(PeerConnectionManager.ActiveSessionSummary session) {
        services.connectionManager.disconnectPeer(session.peerUsernameKey, "User disconnected");
        Toast.makeText(requireContext(), "Disconnected @" + session.peerUsername, Toast.LENGTH_SHORT).show();
    }
}
