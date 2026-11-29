package com.example.dnova.ui.vpn;

import android.app.Activity;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.text.InputType;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.Fragment;

import com.example.dnova.DnovaApplication;
import com.example.dnova.R;
import com.example.dnova.ServiceLocator;
import com.example.dnova.ui.common.DnovaLoaderView;
import com.example.dnova.ui.common.TimeFormatter;
import com.example.dnova.vpn.VpnManager;
import com.example.dnova.vpn.WireGuardConfigValidator;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.materialswitch.MaterialSwitch;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/**
 * Genuine WireGuard VPN management screen backed by Android VpnService + GoBackend.
 * Strictly enforces truthful states: never fakes CONNECTED, never ships invented keys/endpoints,
 * and supports optional split-tunnel RFC1918 LAN exclusion so nearby P2P keeps working.
 */
public class VpnFragment extends Fragment {

    private ServiceLocator services;

    private ImageView ivVpnLogoStatic;
    private DnovaLoaderView vpnLoader;
    private TextView tvVpnStateBadge;
    private TextView tvVpnProfileName;
    private TextView tvVpnDetail;
    private MaterialButton btnVpnToggle;
    private MaterialButton btnRemoveVpnProfile;
    private MaterialSwitch switchSplitLan;
    private TextView tvVpnDiagnostics;

    private VpnManager.VpnUiState latestState;
    private boolean bindingSplitSwitch = false;

    private final ActivityResultLauncher<Intent> vpnConsentLauncher = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(),
            result -> {
                if (result.getResultCode() == Activity.RESULT_OK) {
                    services.vpnManager.connect();
                } else {
                    services.vpnManager.markPermissionDenied();
                    Toast.makeText(requireContext(),
                            "Android VPN permission was denied.",
                            Toast.LENGTH_LONG).show();
                }
            }
    );

    private final ActivityResultLauncher<String[]> confPickerLauncher = registerForActivityResult(
            new ActivityResultContracts.OpenDocument(),
            uri -> {
                if (uri != null) {
                    importConfigFromUri(uri);
                }
            }
    );

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_vpn, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        services = DnovaApplication.getInstance().getServices();

        ivVpnLogoStatic = view.findViewById(R.id.ivVpnLogoStatic);
        vpnLoader = view.findViewById(R.id.vpnLoader);
        tvVpnStateBadge = view.findViewById(R.id.tvVpnStateBadge);
        tvVpnProfileName = view.findViewById(R.id.tvVpnProfileName);
        tvVpnDetail = view.findViewById(R.id.tvVpnDetail);
        btnVpnToggle = view.findViewById(R.id.btnVpnToggle);
        btnRemoveVpnProfile = view.findViewById(R.id.btnRemoveVpnProfile);
        switchSplitLan = view.findViewById(R.id.switchSplitLan);
        tvVpnDiagnostics = view.findViewById(R.id.tvVpnDiagnostics);

        bindingSplitSwitch = true;
        switchSplitLan.setChecked(services.vpnManager.isSplitLanEnabled());
        bindingSplitSwitch = false;

        switchSplitLan.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (bindingSplitSwitch) return;
            services.vpnManager.setSplitLanEnabled(isChecked);
            if (latestState != null && latestState.status == VpnManager.Status.CONNECTED) {
                Toast.makeText(requireContext(),
                        "Reconnect the tunnel to apply updated split-tunnel LAN routing.",
                        Toast.LENGTH_LONG).show();
            }
        });

        btnVpnToggle.setOnClickListener(v -> handleToggleClick());

        view.findViewById(R.id.btnImportConfFile).setOnClickListener(v ->
                confPickerLauncher.launch(new String[]{"*/*"}));

        view.findViewById(R.id.btnPasteConf).setOnClickListener(v -> showPasteConfigDialog());

        btnRemoveVpnProfile.setOnClickListener(v ->
                new AlertDialog.Builder(requireContext())
                        .setTitle("Delete Saved WireGuard Profile?")
                        .setMessage("Disconnects any active tunnel and wipes the encrypted WireGuard configuration from Android Keystore vault.")
                        .setPositiveButton("Delete", (d, w) -> {
                            services.vpnManager.removeProfile();
                            Toast.makeText(requireContext(), "WireGuard profile deleted", Toast.LENGTH_SHORT).show();
                        })
                        .setNegativeButton("Cancel", null)
                        .show());

        services.vpnManager.observeState().observe(getViewLifecycleOwner(), this::renderState);
    }

    private void handleToggleClick() {
        if (latestState == null || latestState.status == VpnManager.Status.NOT_CONFIGURED) {
            Toast.makeText(requireContext(),
                    "Import or paste a valid WireGuard (.conf) gateway profile first.",
                    Toast.LENGTH_LONG).show();
            showPasteConfigDialog();
            return;
        }
        if (latestState.status == VpnManager.Status.CONNECTED
                || latestState.status == VpnManager.Status.CONNECTING) {
            services.vpnManager.disconnect();
            return;
        }

        Intent consentIntent = services.vpnManager.prepareVpnConsent();
        if (consentIntent != null) {
            vpnConsentLauncher.launch(consentIntent);
        } else {
            services.vpnManager.connect();
        }
    }

    private void renderState(VpnManager.VpnUiState state) {
        if (state == null) return;
        latestState = state;

        boolean connecting = state.status == VpnManager.Status.CONNECTING;
        ivVpnLogoStatic.setVisibility(connecting ? View.GONE : View.VISIBLE);
        vpnLoader.setVisibility(connecting ? View.VISIBLE : View.GONE);

        tvVpnProfileName.setText(state.profileName != null && !state.profileName.isEmpty()
                ? state.profileName : "Not configured");
        tvVpnDetail.setText(state.detailMessage != null ? state.detailMessage : "");

        boolean hasProfile = state.status != VpnManager.Status.NOT_CONFIGURED;
        btnRemoveVpnProfile.setVisibility(hasProfile ? View.VISIBLE : View.GONE);

        switch (state.status) {
            case NOT_CONFIGURED:
                tvVpnStateBadge.setText("VPN SETUP REQUIRED");
                tvVpnStateBadge.setBackgroundResource(R.drawable.bg_badge_outline);
                btnVpnToggle.setText("Import WireGuard Config to Connect");
                break;
            case PERMISSION_REQUIRED:
                tvVpnStateBadge.setText("PERMISSION REQUIRED");
                tvVpnStateBadge.setBackgroundResource(R.drawable.bg_badge_outline);
                btnVpnToggle.setText("Grant Android VPN Permission & Connect");
                break;
            case CONNECTING:
                tvVpnStateBadge.setText("CONNECTING...");
                tvVpnStateBadge.setBackgroundResource(R.drawable.bg_badge_outline);
                btnVpnToggle.setText("Cancel / Disconnect");
                break;
            case CONNECTED:
                tvVpnStateBadge.setText("CONNECTED · WIREGUARD UP");
                tvVpnStateBadge.setBackgroundResource(R.drawable.bg_badge_solid);
                btnVpnToggle.setText("Disconnect WireGuard VPN");
                break;
            case ERROR:
                tvVpnStateBadge.setText("ERROR");
                tvVpnStateBadge.setBackgroundResource(R.drawable.bg_badge_outline);
                btnVpnToggle.setText("Retry WireGuard Connect");
                break;
            case DISCONNECTED:
            default:
                tvVpnStateBadge.setText("DISCONNECTED");
                tvVpnStateBadge.setBackgroundResource(R.drawable.bg_badge_outline);
                btnVpnToggle.setText("Connect WireGuard VPN");
                break;
        }

        String handshakeStr = state.lastHandshakeMs > 0
                ? TimeFormatter.formatFullTimestamp(state.lastHandshakeMs)
                : (state.status == VpnManager.Status.CONNECTED ? "Awaiting peer handshake" : "-");

        String diag = "State:      " + state.status.name() + "\n"
                + "Endpoint:   " + (state.endpoint != null && !state.endpoint.isEmpty() ? state.endpoint : "-") + "\n"
                + "Address:    " + (state.addresses != null && !state.addresses.isEmpty() ? state.addresses : "-") + "\n"
                + "DNS:        " + (state.dns != null && !state.dns.isEmpty() ? state.dns : "-") + "\n"
                + "Routing:    " + (state.routingMode != null && !state.routingMode.isEmpty() ? state.routingMode : "-") + "\n"
                + "Traffic:    RX " + TimeFormatter.formatBytes(state.rxBytes)
                + "  /  TX " + TimeFormatter.formatBytes(state.txBytes) + "\n"
                + "Handshake:  " + handshakeStr;
        tvVpnDiagnostics.setText(diag);
    }

    private void importConfigFromUri(Uri uri) {
        try {
            String displayName = resolveDisplayName(uri);
            StringBuilder sb = new StringBuilder();
            try (InputStream is = requireContext().getContentResolver().openInputStream(uri);
                 BufferedReader reader = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
                String line;
                int totalChars = 0;
                while ((line = reader.readLine()) != null) {
                    totalChars += line.length();
                    if (totalChars > 65_536) {
                        Toast.makeText(requireContext(), "Configuration file is too large.", Toast.LENGTH_LONG).show();
                        return;
                    }
                    sb.append(line).append('\n');
                }
            }
            applyImportedConfig(displayName, sb.toString());
        } catch (Exception e) {
            Toast.makeText(requireContext(),
                    "Unable to read selected file: " + e.getMessage(),
                    Toast.LENGTH_LONG).show();
        }
    }

    private String resolveDisplayName(Uri uri) {
        try (Cursor c = requireContext().getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0 && !c.isNull(idx)) {
                    String name = c.getString(idx);
                    if (name.endsWith(".conf")) {
                        return name.substring(0, name.length() - 5);
                    }
                    return name;
                }
            }
        } catch (Exception ignored) {
        }
        return "Imported WireGuard";
    }

    private void showPasteConfigDialog() {
        LinearLayout box = new LinearLayout(requireContext());
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (18 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad / 2, pad, 0);

        EditText etName = new EditText(requireContext());
        etName.setHint("Profile label (e.g. Home WireGuard)");
        box.addView(etName);

        EditText etConf = new EditText(requireContext());
        etConf.setHint("[Interface]\nPrivateKey = ...\nAddress = 10.0.0.2/32\n\n[Peer]\nPublicKey = ...\nEndpoint = host:51820\nAllowedIPs = 0.0.0.0/0");
        etConf.setMinLines(8);
        etConf.setMaxLines(14);
        etConf.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        etConf.setTextSize(12f);
        box.addView(etConf);

        new AlertDialog.Builder(requireContext())
                .setTitle("Paste WireGuard Configuration")
                .setMessage("Your WireGuard config (including PrivateKey) is encrypted at rest inside Android Keystore and never sent to DNOVA servers.")
                .setView(box)
                .setPositiveButton("Validate & Save", (d, w) -> {
                    String label = etName.getText().toString().trim();
                    String raw = etConf.getText().toString();
                    applyImportedConfig(label, raw);
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void applyImportedConfig(String label, String rawConf) {
        WireGuardConfigValidator.ValidationResult res = services.vpnManager.importConfig(label, rawConf);
        if (res.valid) {
            Toast.makeText(requireContext(),
                    "Validated & encrypted WireGuard profile (" + res.endpointSummary + ")",
                    Toast.LENGTH_LONG).show();
        } else {
            new AlertDialog.Builder(requireContext())
                    .setTitle("Invalid WireGuard Config")
                    .setMessage(res.errorMessage)
                    .setPositiveButton("OK", null)
                    .show();
        }
    }
}
