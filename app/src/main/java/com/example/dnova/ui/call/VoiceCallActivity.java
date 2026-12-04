package com.example.dnova.ui.call;

import android.Manifest;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

import com.example.dnova.DnovaApplication;
import com.example.dnova.R;
import com.example.dnova.ServiceLocator;
import com.example.dnova.core.PermissionHelper;
import com.example.dnova.network.call.VoiceCallManager;
import com.example.dnova.security.DeviceIdentityCrypto;

/**
 * Monochrome Instagram/WhatsApp-style encrypted voice call screen.
 * Prominently shows the peer's verified @username as caller/callee identity.
 */
public class VoiceCallActivity extends AppCompatActivity {

    private ServiceLocator services;
    private TextView tvCallSecurityTag;
    private TextView tvCallRoleLabel;
    private TextView tvCallUsername;
    private TextView tvCallTimerOrState;
    private TextView tvCallFingerprint;
    private LinearLayout layoutIncomingControls;
    private LinearLayout layoutActiveControls;
    private ImageButton btnToggleMute;
    private TextView tvMuteLabel;
    private ImageButton btnToggleSpeaker;
    private TextView tvSpeakerLabel;

    private final Handler timerHandler = new Handler(Looper.getMainLooper());
    private VoiceCallManager.CallUiState latestState;

    private final Runnable timerTick = new Runnable() {
        @Override
        public void run() {
            if (latestState != null && latestState.status == VoiceCallManager.Status.ACTIVE
                    && latestState.connectedAtMs > 0) {
                long sec = Math.max(0L, (System.currentTimeMillis() - latestState.connectedAtMs) / 1000L);
                String timer = VoiceCallManager.formatDurationSec(sec);
                String extra = latestState.peerMuted ? " · Peer muted" : " · " + latestState.transportLabel;
                tvCallTimerOrState.setText(timer + extra);
                timerHandler.postDelayed(this, 1000L);
            }
        }
    };

    private final ActivityResultLauncher<String> micPermissionLauncher = registerForActivityResult(
            new ActivityResultContracts.RequestPermission(),
            granted -> {
                if (granted) {
                    services.voiceCallManager.acceptIncomingCall();
                } else {
                    Toast.makeText(this,
                            "Microphone permission is required for encrypted voice calls.",
                            Toast.LENGTH_LONG).show();
                    services.voiceCallManager.rejectIncomingCall();
                }
            }
    );

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        WindowCompat.enableEdgeToEdge(getWindow());
        setContentView(R.layout.activity_voice_call);

        View root = findViewById(R.id.voiceCallRoot);
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            int pad = (int) (24 * getResources().getDisplayMetrics().density);
            v.setPadding(pad + bars.left, pad + bars.top, pad + bars.right, pad + bars.bottom);
            return insets;
        });

        services = DnovaApplication.getInstance().getServices();

        tvCallSecurityTag = findViewById(R.id.tvCallSecurityTag);
        tvCallRoleLabel = findViewById(R.id.tvCallRoleLabel);
        tvCallUsername = findViewById(R.id.tvCallUsername);
        tvCallTimerOrState = findViewById(R.id.tvCallTimerOrState);
        tvCallFingerprint = findViewById(R.id.tvCallFingerprint);
        layoutIncomingControls = findViewById(R.id.layoutIncomingControls);
        layoutActiveControls = findViewById(R.id.layoutActiveControls);
        btnToggleMute = findViewById(R.id.btnToggleMute);
        tvMuteLabel = findViewById(R.id.tvMuteLabel);
        btnToggleSpeaker = findViewById(R.id.btnToggleSpeaker);
        tvSpeakerLabel = findViewById(R.id.tvSpeakerLabel);

        findViewById(R.id.btnAcceptCall).setOnClickListener(v -> {
            if (!PermissionHelper.hasAudioPermission(this)) {
                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO);
            } else {
                services.voiceCallManager.acceptIncomingCall();
            }
        });
        findViewById(R.id.btnDeclineCall).setOnClickListener(v ->
                services.voiceCallManager.rejectIncomingCall());
        findViewById(R.id.btnEndCall).setOnClickListener(v ->
                services.voiceCallManager.endActiveCall());
        btnToggleMute.setOnClickListener(v ->
                services.voiceCallManager.toggleMute());
        btnToggleSpeaker.setOnClickListener(v ->
                services.voiceCallManager.toggleSpeaker());

        services.voiceCallManager.observeCallState().observe(this, this::renderState);
    }

    private void renderState(VoiceCallManager.CallUiState state) {
        if (state == null) return;
        this.latestState = state;
        timerHandler.removeCallbacks(timerTick);

        if (state.status == VoiceCallManager.Status.IDLE) {
            finish();
            return;
        }

        if (!state.peerUsername.isEmpty()) {
            tvCallUsername.setText("@" + state.peerUsername);
        }
        if (state.peerFingerprint != null && !state.peerFingerprint.isEmpty()) {
            tvCallFingerprint.setText("Safety Code · "
                    + DeviceIdentityCrypto.formatReadableSafetyCode(state.peerFingerprint));
        }

        tvCallSecurityTag.setText("DNOVA ENCRYPTED CALL · "
                + (state.transportLabel.isEmpty() ? "AES-256-GCM" : state.transportLabel));

        if (state.status == VoiceCallManager.Status.INCOMING_RINGING) {
            tvCallRoleLabel.setText("INCOMING VOICE CALL");
            tvCallTimerOrState.setText("Tap Accept to answer encrypted P2P call");
            layoutIncomingControls.setVisibility(View.VISIBLE);
            layoutActiveControls.setVisibility(View.GONE);
        } else {
            layoutIncomingControls.setVisibility(View.GONE);
            layoutActiveControls.setVisibility(View.VISIBLE);
            if (state.status == VoiceCallManager.Status.OUTGOING_RINGING) {
                tvCallRoleLabel.setText("OUTGOING VOICE CALL");
                tvCallTimerOrState.setText(state.detailMessage);
            } else if (state.status == VoiceCallManager.Status.CONNECTING) {
                tvCallRoleLabel.setText("CONNECTING");
                tvCallTimerOrState.setText(state.detailMessage);
            } else if (state.status == VoiceCallManager.Status.ACTIVE) {
                tvCallRoleLabel.setText("DIRECT P2P CALL");
                timerHandler.post(timerTick);
            } else if (state.status == VoiceCallManager.Status.ENDED) {
                tvCallRoleLabel.setText("CALL ENDED");
                tvCallTimerOrState.setText(state.detailMessage);
            }
        }

        btnToggleMute.setImageResource(state.muted ? R.drawable.ic_mic_off : R.drawable.ic_mic);
        btnToggleMute.setBackgroundResource(state.muted ? R.drawable.bg_badge_solid : R.drawable.bg_badge_outline);
        btnToggleMute.setColorFilter(state.muted ? 0xFF000000 : 0xFFFFFFFF);
        tvMuteLabel.setText(state.muted ? "Muted" : "Mute");

        btnToggleSpeaker.setBackgroundResource(state.speakerOn ? R.drawable.bg_badge_solid : R.drawable.bg_badge_outline);
        btnToggleSpeaker.setColorFilter(state.speakerOn ? 0xFF000000 : 0xFFFFFFFF);
        tvSpeakerLabel.setText(state.speakerOn ? "Speaker ON" : "Speaker");
    }

    @Override
    protected void onDestroy() {
        timerHandler.removeCallbacks(timerTick);
        super.onDestroy();
    }
}
