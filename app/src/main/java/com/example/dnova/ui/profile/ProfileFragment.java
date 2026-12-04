package com.example.dnova.ui.profile;

import android.Manifest;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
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

import com.example.dnova.BuildConfig;
import com.example.dnova.DnovaApplication;
import com.example.dnova.MainActivity;
import com.example.dnova.R;
import com.example.dnova.ServiceLocator;
import com.example.dnova.core.DnovaConstants;
import com.example.dnova.core.PermissionHelper;
import com.example.dnova.data.db.entity.LocalIdentityEntity;
import com.example.dnova.data.db.entity.PeerEntity;
import com.example.dnova.data.repository.IdentityRepository;
import com.example.dnova.security.DeviceIdentityCrypto;
import com.example.dnova.ui.about.AboutHelpActivity;
import com.example.dnova.ui.auth.UsernameSetupActivity;
import com.example.dnova.ui.common.TimeFormatter;
import com.example.dnova.vpn.VpnManager;
import com.google.android.material.materialswitch.MaterialSwitch;

import java.util.List;

/**
 * Profile, Identity, Privacy, Cryptographic Security, Theme, Storage & About screen.
 * No admin UI, no approval state, no server secrets.
 */
public class ProfileFragment extends Fragment {

    private ServiceLocator services;

    private TextView tvProfileUsername;
    private TextView tvProfileStatusBadge;
    private TextView tvProfileFingerprint;
    private TextView tvProfilePresence;
    private TextView tvProfileVpnBadge;
    private TextView tvProfileVpnEndpoint;
    private TextView tvProfileVpnDetail;
    private TextView tvStorageSummary;
    private TextView tvAppVersion;

    private MaterialSwitch switchPresence;
    private MaterialSwitch switchNotifications;

    private LocalIdentityEntity currentIdentity;
    private boolean bindingSwitches = false;

    private final ActivityResultLauncher<String> notificationPermLauncher = registerForActivityResult(
            new ActivityResultContracts.RequestPermission(),
            granted -> {
                if (granted) {
                    services.vault.setNotificationsEnabled(true);
                    Toast.makeText(requireContext(), "Notifications enabled", Toast.LENGTH_SHORT).show();
                } else {
                    bindingSwitches = true;
                    switchNotifications.setChecked(false);
                    bindingSwitches = false;
                    services.vault.setNotificationsEnabled(false);
                    Toast.makeText(requireContext(), "Notification permission denied", Toast.LENGTH_SHORT).show();
                }
            }
    );

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_profile, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        services = DnovaApplication.getInstance().getServices();

        tvProfileUsername = view.findViewById(R.id.tvProfileUsername);
        tvProfileStatusBadge = view.findViewById(R.id.tvProfileStatusBadge);
        tvProfileFingerprint = view.findViewById(R.id.tvProfileFingerprint);
        tvProfilePresence = view.findViewById(R.id.tvProfilePresence);
        tvProfileVpnBadge = view.findViewById(R.id.tvProfileVpnBadge);
        tvProfileVpnEndpoint = view.findViewById(R.id.tvProfileVpnEndpoint);
        tvProfileVpnDetail = view.findViewById(R.id.tvProfileVpnDetail);
        tvStorageSummary = view.findViewById(R.id.tvStorageSummary);
        tvAppVersion = view.findViewById(R.id.tvAppVersion);
        switchPresence = view.findViewById(R.id.switchPresence);
        switchNotifications = view.findViewById(R.id.switchNotifications);

        view.findViewById(R.id.btnProfileManageVpn).setOnClickListener(v -> {
            if (getActivity() instanceof MainActivity) {
                ((MainActivity) getActivity()).navigateToVpnTab();
            }
        });
        view.findViewById(R.id.cardProfileVpn).setOnClickListener(v -> {
            if (getActivity() instanceof MainActivity) {
                ((MainActivity) getActivity()).navigateToVpnTab();
            }
        });

        tvAppVersion.setText("DNOVA v" + BuildConfig.VERSION_NAME
                + " · Native Java · " + BuildConfig.API_BASE_URL);

        bindingSwitches = true;
        switchPresence.setChecked(services.vault.isPresenceEnabled());
        switchNotifications.setChecked(services.vault.isNotificationsEnabled()
                && PermissionHelper.hasNotificationPermission(requireContext()));
        bindingSwitches = false;

        view.findViewById(R.id.layoutCopyFingerprint).setOnClickListener(v -> copyFingerprint());

        switchPresence.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (bindingSwitches) return;
            services.vault.setPresenceEnabled(isChecked);
            if (isChecked) {
                services.identityRepository.startPresenceHeartbeat();
            } else {
                services.identityRepository.stopPresenceHeartbeat(true);
            }
        });

        switchNotifications.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (bindingSwitches) return;
            if (isChecked && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                    && !PermissionHelper.hasNotificationPermission(requireContext())) {
                notificationPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS);
                return;
            }
            services.vault.setNotificationsEnabled(isChecked);
        });

        view.findViewById(R.id.btnThemeDark).setOnClickListener(v -> applyTheme(DnovaConstants.THEME_DARK));
        view.findViewById(R.id.btnThemeLight).setOnClickListener(v -> applyTheme(DnovaConstants.THEME_LIGHT));
        view.findViewById(R.id.btnThemeSystem).setOnClickListener(v -> applyTheme(DnovaConstants.THEME_SYSTEM));

        view.findViewById(R.id.btnManagePeers).setOnClickListener(v -> showPeersManagerDialog());
        view.findViewById(R.id.btnRotateKey).setOnClickListener(v -> confirmKeyRotation());
        view.findViewById(R.id.btnRefreshToken).setOnClickListener(v -> refreshToken());
        view.findViewById(R.id.btnRevokeToken).setOnClickListener(v -> confirmRevokeToken());

        view.findViewById(R.id.btnClearCache).setOnClickListener(v ->
                services.fileTransferRepository.clearCacheFiles(() -> {
                    if (!isAdded()) return;
                    refreshStorageSummary();
                    Toast.makeText(requireContext(), "Temporary cache cleared", Toast.LENGTH_SHORT).show();
                }));

        view.findViewById(R.id.btnClearChats).setOnClickListener(v ->
                new AlertDialog.Builder(requireContext())
                        .setTitle("Delete All Local Chats?")
                        .setMessage("Clears all local conversations and messages from this device. Your enrolled username and Android Keystore key remain intact.")
                        .setPositiveButton("Delete Chats", (d, w) -> {
                            services.messagingRepository.clearAllMessages();
                            Toast.makeText(requireContext(), "Local chat history cleared", Toast.LENGTH_SHORT).show();
                        })
                        .setNegativeButton("Cancel", null)
                        .show());

        view.findViewById(R.id.btnOpenAbout).setOnClickListener(v ->
                startActivity(new Intent(requireContext(), AboutHelpActivity.class)));

        view.findViewById(R.id.btnResetIdentity).setOnClickListener(v -> confirmIdentityReset());

        services.identityRepository.observeIdentity().observe(getViewLifecycleOwner(), id -> {
            currentIdentity = id;
            if (id != null && !id.username.isEmpty()) {
                tvProfileUsername.setText("@" + id.username);
                tvProfileStatusBadge.setText("ACTIVE · " + id.keyAlgorithm);
                tvProfileFingerprint.setText(id.deviceFingerprint);
            }
        });

        services.identityRepository.observePresenceStatus().observe(getViewLifecycleOwner(), status -> {
            if (status != null) {
                tvProfilePresence.setText("Directory presence: " + status);
            }
        });

        services.vpnManager.observeState().observe(getViewLifecycleOwner(), this::renderVpnCard);

        refreshStorageSummary();
    }

    private void renderVpnCard(VpnManager.VpnUiState state) {
        if (state == null || !isAdded()) return;
        switch (state.status) {
            case CONNECTED:
                tvProfileVpnBadge.setText("CONNECTED");
                tvProfileVpnBadge.setBackgroundResource(R.drawable.bg_badge_solid);
                tvProfileVpnBadge.setTextColor(requireContext().getColor(R.color.dnova_on_accent));
                tvProfileVpnEndpoint.setText("Gateway: " + (state.endpoint != null && !state.endpoint.isEmpty()
                        ? state.endpoint : state.profileName));
                tvProfileVpnDetail.setText(state.routingMode
                        + " · Rx " + TimeFormatter.formatBytes(state.rxBytes)
                        + " · Tx " + TimeFormatter.formatBytes(state.txBytes));
                break;
            case CONNECTING:
                tvProfileVpnBadge.setText("CONNECTING");
                tvProfileVpnBadge.setBackgroundResource(R.drawable.bg_pill_input);
                tvProfileVpnBadge.setTextColor(requireContext().getColor(R.color.dnova_text_primary));
                tvProfileVpnEndpoint.setText("Gateway: " + (state.endpoint != null ? state.endpoint : state.profileName));
                tvProfileVpnDetail.setText(state.detailMessage);
                break;
            case DISCONNECTED:
                tvProfileVpnBadge.setText("DISCONNECTED");
                tvProfileVpnBadge.setBackgroundResource(R.drawable.bg_pill_input);
                tvProfileVpnBadge.setTextColor(requireContext().getColor(R.color.dnova_text_primary));
                tvProfileVpnEndpoint.setText("Profile ready: " + state.profileName
                        + (state.endpoint != null && !state.endpoint.isEmpty() ? " (" + state.endpoint + ")" : ""));
                tvProfileVpnDetail.setText(state.routingMode + " · Tap Manage WireGuard Tunnel to connect.");
                break;
            case PERMISSION_REQUIRED:
                tvProfileVpnBadge.setText("CONSENT NEEDED");
                tvProfileVpnBadge.setBackgroundResource(R.drawable.bg_pill_input);
                tvProfileVpnBadge.setTextColor(requireContext().getColor(R.color.dnova_text_primary));
                tvProfileVpnEndpoint.setText("Profile ready: " + state.profileName);
                tvProfileVpnDetail.setText("Android VpnService consent is required before starting the tunnel.");
                break;
            case ERROR:
                tvProfileVpnBadge.setText("ERROR");
                tvProfileVpnBadge.setBackgroundResource(R.drawable.bg_pill_input);
                tvProfileVpnBadge.setTextColor(requireContext().getColor(R.color.dnova_text_primary));
                tvProfileVpnEndpoint.setText("WireGuard tunnel error");
                tvProfileVpnDetail.setText(state.detailMessage);
                break;
            default:
                tvProfileVpnBadge.setText("NOT CONFIGURED");
                tvProfileVpnBadge.setBackgroundResource(R.drawable.bg_pill_input);
                tvProfileVpnBadge.setTextColor(requireContext().getColor(R.color.dnova_text_primary));
                tvProfileVpnEndpoint.setText("No WireGuard gateway imported");
                tvProfileVpnDetail.setText("Import a valid WireGuard (.conf) profile in the VPN tab to activate TUN routing.");
                break;
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        refreshStorageSummary();
    }

    private void refreshStorageSummary() {
        services.executors.diskIO().execute(() -> {
            long receivedBytes = services.fileTransferRepository.getTransfersFolderSizeBytes();
            long availBytes = services.fileTransferRepository.getAvailableStorageBytes();
            services.executors.mainThread().execute(() -> {
                if (!isAdded()) return;
                tvStorageSummary.setText("Received files: " + TimeFormatter.formatBytes(receivedBytes)
                        + "  ·  Device free: " + TimeFormatter.formatBytes(availBytes));
            });
        });
    }

    private void copyFingerprint() {
        if (currentIdentity == null || currentIdentity.deviceFingerprint.isEmpty()) {
            return;
        }
        ClipboardManager cm = (ClipboardManager) requireContext().getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            String safety = DeviceIdentityCrypto.formatReadableSafetyCode(currentIdentity.deviceFingerprint);
            cm.setPrimaryClip(ClipData.newPlainText(
                    "DNOVA Device Fingerprint",
                    "@" + currentIdentity.username + " | Safety Code: " + safety
                            + " | " + currentIdentity.deviceFingerprint));
            Toast.makeText(requireContext(), "Device fingerprint copied", Toast.LENGTH_SHORT).show();
        }
    }

    private void applyTheme(String mode) {
        services.vault.setThemeMode(mode);
        DnovaApplication.applySavedTheme(mode);
    }

    private void showPeersManagerDialog() {
        services.executors.diskIO().execute(() -> {
            List<PeerEntity> peers = services.database.peerDao().getAllSync();
            services.executors.mainThread().execute(() -> {
                if (!isAdded()) return;
                if (peers == null || peers.isEmpty()) {
                    new AlertDialog.Builder(requireContext())
                            .setTitle("Trusted & Blocked Peers")
                            .setMessage("No peers have been connected or pinned yet.")
                            .setPositiveButton("OK", null)
                            .show();
                    return;
                }
                String[] labels = new String[peers.size()];
                for (int i = 0; i < peers.size(); i++) {
                    PeerEntity p = peers.get(i);
                    labels[i] = "@" + p.username + "  [" + p.trustState + "]";
                }
                new AlertDialog.Builder(requireContext())
                        .setTitle("Trusted & Blocked Peers")
                        .setItems(labels, (d, which) -> showSinglePeerTrustDialog(peers.get(which)))
                        .setNegativeButton("Close", null)
                        .show();
            });
        });
    }

    private void showSinglePeerTrustDialog(PeerEntity peer) {
        boolean blocked = DnovaConstants.TRUST_BLOCKED.equals(peer.trustState);
        String safety = DeviceIdentityCrypto.formatReadableSafetyCode(peer.deviceFingerprint);
        new AlertDialog.Builder(requireContext())
                .setTitle("@" + peer.username)
                .setMessage("Trust state: " + peer.trustState + "\n"
                        + "Safety code: " + safety + "\n"
                        + "Fingerprint: " + peer.deviceFingerprint)
                .setPositiveButton(blocked ? "Unblock Peer" : "Block Peer", (d, w) -> {
                    String nextState = blocked
                            ? DnovaConstants.TRUST_TOFU
                            : DnovaConstants.TRUST_BLOCKED;
                    services.executors.diskIO().execute(() ->
                            services.database.peerDao().updateTrustState(peer.usernameKey, nextState));
                    if (!blocked) {
                        services.connectionManager.disconnectPeer(peer.usernameKey, "Blocked by user");
                    }
                    Toast.makeText(requireContext(),
                            blocked ? "Unblocked @" + peer.username : "Blocked @" + peer.username,
                            Toast.LENGTH_SHORT).show();
                })
                .setNeutralButton("Forget Key", (d, w) -> {
                    services.executors.diskIO().execute(() ->
                            services.database.peerDao().deleteByKey(peer.usernameKey));
                    services.connectionManager.disconnectPeer(peer.usernameKey, "Peer forgotten");
                    Toast.makeText(requireContext(), "Removed local pin for @" + peer.username, Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Close", null)
                .show();
    }

    private void confirmKeyRotation() {
        new AlertDialog.Builder(requireContext())
                .setTitle("Rotate Device Identity Key?")
                .setMessage("Generates a fresh Android Keystore EC P-256 keypair, dual-signs DNOVA-ROTATE-KEY-V1 with both old and new keys, updates the DNOVA directory, and rotates your Bearer token. Peers who pinned your old key will be alerted to re-verify your new key.")
                .setPositiveButton("Rotate Key", (d, w) -> {
                    Toast.makeText(requireContext(), "Rotating Android Keystore key...", Toast.LENGTH_SHORT).show();
                    services.identityRepository.rotateDeviceKey(new IdentityRepository.Callback<>() {
                        @Override
                        public void onSuccess(LocalIdentityEntity result) {
                            if (!isAdded()) return;
                            Toast.makeText(requireContext(),
                                    "Device key rotated successfully",
                                    Toast.LENGTH_LONG).show();
                        }

                        @Override
                        public void onError(String code, String message) {
                            if (!isAdded()) return;
                            Toast.makeText(requireContext(),
                                    "Key rotation failed (" + code + "): " + message,
                                    Toast.LENGTH_LONG).show();
                        }
                    });
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void refreshToken() {
        Toast.makeText(requireContext(), "Signing auth challenge...", Toast.LENGTH_SHORT).show();
        services.identityRepository.refreshAccessToken(new IdentityRepository.Callback<>() {
            @Override
            public void onSuccess(String token) {
                if (!isAdded()) return;
                Toast.makeText(requireContext(), "Device session token refreshed", Toast.LENGTH_SHORT).show();
                services.identityRepository.startPresenceHeartbeat();
            }

            @Override
            public void onError(String code, String message) {
                if (!isAdded()) return;
                Toast.makeText(requireContext(),
                        "Refresh failed (" + code + "): " + message,
                        Toast.LENGTH_LONG).show();
            }
        });
    }

    private void confirmRevokeToken() {
        new AlertDialog.Builder(requireContext())
                .setTitle("Revoke Current Session Token?")
                .setMessage("Calls POST /api/v1/auth/revoke and pauses online directory presence. You can re-authenticate anytime using Refresh Token because your Android Keystore key stays on this device.")
                .setPositiveButton("Revoke", (d, w) ->
                        services.identityRepository.revokeCurrentSession(new IdentityRepository.Callback<>() {
                            @Override
                            public void onSuccess(Boolean result) {
                                if (!isAdded()) return;
                                Toast.makeText(requireContext(), "Session revoked", Toast.LENGTH_SHORT).show();
                            }

                            @Override
                            public void onError(String code, String message) {
                                if (!isAdded()) return;
                                Toast.makeText(requireContext(),
                                        "Revoke failed (" + code + "): " + message,
                                        Toast.LENGTH_LONG).show();
                            }
                        }))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void confirmIdentityReset() {
        new AlertDialog.Builder(requireContext())
                .setTitle("Reset Device Identity?")
                .setMessage("WARNING: This deletes your local Android Keystore private key, all chats, peer pins, and local transfers.\n\n"
                        + "Because DNOVA usernames are cryptographically bound to their device key with no insecure takeover, you will NOT be able to reclaim your old username and must register a new available username.")
                .setPositiveButton("Reset & Re-Register", (d, w) -> {
                    services.stopP2pServices();
                    services.vpnManager.disconnect();
                    services.identityRepository.resetLocalIdentity(() -> {
                        if (!isAdded()) return;
                        Intent i = new Intent(requireContext(), UsernameSetupActivity.class);
                        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
                        startActivity(i);
                    });
                })
                .setNegativeButton("Cancel", null)
                .show();
    }
}
