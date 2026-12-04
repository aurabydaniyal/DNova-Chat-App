package com.example.dnova.ui.chat;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.media.MediaPlayer;
import android.media.MediaRecorder;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.FileProvider;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.example.dnova.DnovaApplication;
import com.example.dnova.R;
import com.example.dnova.ServiceLocator;
import com.example.dnova.core.DnovaConstants;
import com.example.dnova.core.PermissionHelper;
import com.example.dnova.core.SafeLogger;
import com.example.dnova.core.UsernameValidator;
import com.example.dnova.data.db.entity.FileTransferEntity;
import com.example.dnova.data.db.entity.MessageEntity;
import com.example.dnova.data.db.entity.PeerEntity;
import com.example.dnova.data.repository.FileTransferRepository;
import com.example.dnova.data.repository.IdentityRepository;
import com.example.dnova.network.transport.PeerConnectionManager;
import com.example.dnova.security.DeviceIdentityCrypto;
import com.example.dnova.ui.common.TimeFormatter;
import com.example.dnova.ui.files.FileTransferActivity;

import java.io.File;
import java.util.List;
import java.util.Locale;

public class ChatActivity extends AppCompatActivity implements MessageAdapter.Listener {

    private static final String EXTRA_PEER_USERNAME = "peer_username";
    private static final String EXTRA_PEER_KEY = "peer_key";

    private static final int PENDING_AUDIO_NONE = 0;
    private static final int PENDING_AUDIO_CALL = 1;
    private static final int PENDING_AUDIO_VOICE_NOTE = 2;

    public static Intent createIntent(Context context, String peerUsername, String peerKey) {
        Intent i = new Intent(context, ChatActivity.class);
        i.putExtra(EXTRA_PEER_USERNAME, peerUsername);
        i.putExtra(EXTRA_PEER_KEY, peerKey);
        return i;
    }

    private ServiceLocator services;
    private String peerUsername;
    private String peerUsernameKey;

    private FrameLayout avatarRingContainer;
    private TextView tvPeerInitial;
    private TextView tvPeerUsername;
    private TextView tvPeerStatus;
    private LinearLayout bannerOfflineQueue;
    private RecyclerView rvMessages;
    private LinearLayout layoutEmptyChat;
    private EditText etMessage;
    private ImageButton btnMic;
    private ImageButton btnSend;
    private LinearLayout layoutNormalComposer;
    private LinearLayout layoutRecordingBar;
    private View viewRecDot;
    private TextView tvRecTimer;
    private MessageAdapter adapter;

    private PeerEntity currentPeerRecord;

    private int pendingAudioAction = PENDING_AUDIO_NONE;
    private MediaRecorder mediaRecorder;
    private File recordingFile;
    private long recordingStartMs;
    private boolean isRecordingVoice;

    private MediaPlayer mediaPlayer;
    private String playingTransferId;
    private boolean isPlayerPaused;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Runnable recTimerRunnable = new Runnable() {
        @Override
        public void run() {
            if (!isRecordingVoice) return;
            long elapsed = System.currentTimeMillis() - recordingStartMs;
            tvRecTimer.setText("Recording  " + FileTransferRepository.formatDurationMs(elapsed));
            viewRecDot.setAlpha(viewRecDot.getAlpha() > 0.6f ? 0.25f : 1.0f);
            mainHandler.postDelayed(this, 250L);
        }
    };

    private final Runnable playbackProgressRunnable = new Runnable() {
        @Override
        public void run() {
            if (mediaPlayer == null || playingTransferId == null) return;
            try {
                if (mediaPlayer.isPlaying()) {
                    int dur = Math.max(1, mediaPlayer.getDuration());
                    int pos = Math.max(0, mediaPlayer.getCurrentPosition());
                    int pct = Math.min(100, (pos * 100) / dur);
                    adapter.setActiveVoicePlayback(playingTransferId, true, pct);
                    mainHandler.postDelayed(this, 150L);
                }
            } catch (IllegalStateException ignored) {
            }
        }
    };

    private final ActivityResultLauncher<String[]> safFilePicker = registerForActivityResult(
            new ActivityResultContracts.OpenDocument(),
            uri -> {
                if (uri != null) {
                    confirmAndSendFile(uri);
                }
            }
    );

    private final ActivityResultLauncher<String> audioPermLauncher = registerForActivityResult(
            new ActivityResultContracts.RequestPermission(),
            granted -> {
                int action = pendingAudioAction;
                pendingAudioAction = PENDING_AUDIO_NONE;
                if (!granted) {
                    Toast.makeText(this,
                            "Microphone permission is required for voice messages and encrypted calls.",
                            Toast.LENGTH_LONG).show();
                    return;
                }
                if (action == PENDING_AUDIO_CALL) {
                    initiateVoiceCall();
                } else if (action == PENDING_AUDIO_VOICE_NOTE) {
                    startVoiceRecording();
                }
            }
    );

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        WindowCompat.enableEdgeToEdge(getWindow());
        setContentView(R.layout.activity_chat);

        View root = findViewById(R.id.chatRoot);
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.ime());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });

        services = DnovaApplication.getInstance().getServices();
        peerUsername = getIntent().getStringExtra(EXTRA_PEER_USERNAME);
        peerUsernameKey = getIntent().getStringExtra(EXTRA_PEER_KEY);
        if (peerUsername == null || peerUsername.isEmpty()) {
            finish();
            return;
        }
        if (peerUsernameKey == null || peerUsernameKey.isEmpty()) {
            peerUsernameKey = UsernameValidator.toKey(peerUsername);
        }

        avatarRingContainer = findViewById(R.id.avatarRingContainer);
        tvPeerInitial = findViewById(R.id.tvPeerInitial);
        tvPeerUsername = findViewById(R.id.tvPeerUsername);
        tvPeerStatus = findViewById(R.id.tvPeerStatus);
        bannerOfflineQueue = findViewById(R.id.bannerOfflineQueue);
        rvMessages = findViewById(R.id.rvMessages);
        layoutEmptyChat = findViewById(R.id.layoutEmptyChat);
        etMessage = findViewById(R.id.etMessage);
        btnMic = findViewById(R.id.btnMic);
        btnSend = findViewById(R.id.btnSend);
        layoutNormalComposer = findViewById(R.id.layoutNormalComposer);
        layoutRecordingBar = findViewById(R.id.layoutRecordingBar);
        viewRecDot = findViewById(R.id.viewRecDot);
        tvRecTimer = findViewById(R.id.tvRecTimer);

        tvPeerUsername.setText("@" + peerUsername);
        tvPeerInitial.setText(peerUsername.substring(0, 1).toUpperCase(Locale.US));

        findViewById(R.id.btnBack).setOnClickListener(v -> finish());
        findViewById(R.id.btnVoiceCall).setOnClickListener(v -> initiateVoiceCall());
        findViewById(R.id.btnOpenTransfers).setOnClickListener(v ->
                startActivity(new Intent(this, FileTransferActivity.class)));
        findViewById(R.id.btnPeerTrust).setOnClickListener(v -> showPeerTrustDialog());
        findViewById(R.id.layoutPeerHeaderInfo).setOnClickListener(v -> showPeerTrustDialog());

        findViewById(R.id.btnAttachFile).setOnClickListener(v -> {
            if (!services.connectionManager.isConnected(peerUsernameKey)) {
                Toast.makeText(this,
                        "Connect directly to @" + peerUsername + " over LAN or Wi-Fi Direct before sending files.",
                        Toast.LENGTH_LONG).show();
                return;
            }
            safFilePicker.launch(new String[]{"*/*"});
        });

        etMessage.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                boolean hasText = s != null && !s.toString().trim().isEmpty();
                btnSend.setVisibility(hasText ? View.VISIBLE : View.GONE);
                btnMic.setVisibility(hasText ? View.GONE : View.VISIBLE);
            }

            @Override
            public void afterTextChanged(Editable s) {}
        });

        btnSend.setOnClickListener(v -> {
            String text = etMessage.getText() != null ? etMessage.getText().toString().trim() : "";
            if (!text.isEmpty()) {
                services.messagingRepository.sendTextMessage(peerUsername, text);
                etMessage.setText("");
            }
        });

        btnMic.setOnClickListener(v -> startVoiceRecording());
        findViewById(R.id.btnCancelVoice).setOnClickListener(v -> cancelVoiceRecording());
        findViewById(R.id.btnSendVoice).setOnClickListener(v -> finishAndSendVoiceRecording());

        LinearLayoutManager lm = new LinearLayoutManager(this);
        lm.setStackFromEnd(true);
        rvMessages.setLayoutManager(lm);
        adapter = new MessageAdapter(this);
        rvMessages.setAdapter(adapter);

        services.messagingRepository.observeMessages(peerUsernameKey).observe(this, list -> {
            adapter.setMessages(list);
            boolean empty = list == null || list.isEmpty();
            layoutEmptyChat.setVisibility(empty ? View.VISIBLE : View.GONE);
            if (!empty) {
                rvMessages.scrollToPosition(list.size() - 1);
            }
        });

        services.fileTransferRepository.observeTransfersForPeer(peerUsernameKey)
                .observe(this, adapter::setTransfers);

        services.database.peerDao().observeByKey(peerUsernameKey)
                .observe(this, peer -> currentPeerRecord = peer);

        services.connectionManager.observeActiveSessions().observe(this, this::updateConnectionHeader);
    }

    @Override
    protected void onResume() {
        super.onResume();
        services.messagingRepository.setActiveChatPeerKey(peerUsernameKey);
        services.messagingRepository.markConversationRead(peerUsernameKey);
    }

    @Override
    protected void onPause() {
        services.messagingRepository.setActiveChatPeerKey(null);
        super.onPause();
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (isRecordingVoice) {
            cancelVoiceRecording();
        }
        releaseMediaPlayer();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        cancelVoiceRecording();
        releaseMediaPlayer();
    }

    private void initiateVoiceCall() {
        if (!services.connectionManager.isConnected(peerUsernameKey)) {
            Toast.makeText(this,
                    "Connect directly to @" + peerUsername + " over LAN or Wi-Fi Direct before calling.",
                    Toast.LENGTH_LONG).show();
            return;
        }
        if (!PermissionHelper.hasAudioPermission(this)) {
            pendingAudioAction = PENDING_AUDIO_CALL;
            audioPermLauncher.launch(Manifest.permission.RECORD_AUDIO);
            return;
        }
        boolean started = services.voiceCallManager.startOutgoingCall(peerUsername);
        if (!started) {
            Toast.makeText(this,
                    "Could not start call (another call may already be active).",
                    Toast.LENGTH_SHORT).show();
        }
    }

    private void startVoiceRecording() {
        if (!services.connectionManager.isConnected(peerUsernameKey)) {
            Toast.makeText(this,
                    "Connect directly to @" + peerUsername + " over LAN or Wi-Fi Direct to send voice notes.",
                    Toast.LENGTH_LONG).show();
            return;
        }
        if (!PermissionHelper.hasAudioPermission(this)) {
            pendingAudioAction = PENDING_AUDIO_VOICE_NOTE;
            audioPermLauncher.launch(Manifest.permission.RECORD_AUDIO);
            return;
        }
        releaseMediaPlayer();
        try {
            recordingFile = new File(getCacheDir(), "voice_" + System.currentTimeMillis() + ".m4a");
            MediaRecorder recorder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                    ? new MediaRecorder(this)
                    : new MediaRecorder();
            recorder.setAudioSource(MediaRecorder.AudioSource.MIC);
            recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            recorder.setAudioSamplingRate(DnovaConstants.VOICE_SAMPLE_RATE_HZ);
            recorder.setAudioEncodingBitRate(24000);
            recorder.setOutputFile(recordingFile.getAbsolutePath());
            recorder.prepare();
            recorder.start();

            mediaRecorder = recorder;
            isRecordingVoice = true;
            recordingStartMs = System.currentTimeMillis();
            layoutNormalComposer.setVisibility(View.GONE);
            layoutRecordingBar.setVisibility(View.VISIBLE);
            tvRecTimer.setText("Recording  0:00");
            mainHandler.post(recTimerRunnable);
        } catch (Exception e) {
            SafeLogger.e("ChatActivity", "Failed to start voice recording", e);
            Toast.makeText(this, "Microphone unavailable: " + e.getMessage(), Toast.LENGTH_SHORT).show();
            cleanupRecorder(true);
        }
    }

    private void cancelVoiceRecording() {
        cleanupRecorder(true);
    }

    private void finishAndSendVoiceRecording() {
        if (!isRecordingVoice || mediaRecorder == null) {
            cleanupRecorder(true);
            return;
        }
        long durationMs = System.currentTimeMillis() - recordingStartMs;
        File recorded = recordingFile;
        cleanupRecorder(false);

        if (recorded == null || !recorded.exists() || durationMs < 400L) {
            if (recorded != null) {
                //noinspection ResultOfMethodCallIgnored
                recorded.delete();
            }
            Toast.makeText(this, "Voice note too short — record at least 0.5s.", Toast.LENGTH_SHORT).show();
            return;
        }

        services.fileTransferRepository.sendVoiceNote(peerUsername, recorded, durationMs,
                new IdentityRepository.Callback<FileTransferEntity>() {
                    @Override
                    public void onSuccess(FileTransferEntity result) {
                        // Rendered inline in RecyclerView via Room LiveData
                    }

                    @Override
                    public void onError(String code, String message) {
                        Toast.makeText(ChatActivity.this, message, Toast.LENGTH_LONG).show();
                    }
                });
    }

    private void cleanupRecorder(boolean deleteFile) {
        isRecordingVoice = false;
        mainHandler.removeCallbacks(recTimerRunnable);
        if (mediaRecorder != null) {
            try {
                mediaRecorder.stop();
            } catch (Throwable ignored) {
            }
            try {
                mediaRecorder.release();
            } catch (Throwable ignored) {
            }
            mediaRecorder = null;
        }
        if (deleteFile && recordingFile != null) {
            //noinspection ResultOfMethodCallIgnored
            recordingFile.delete();
        }
        if (deleteFile) {
            recordingFile = null;
        }
        if (layoutRecordingBar != null && layoutNormalComposer != null) {
            layoutRecordingBar.setVisibility(View.GONE);
            layoutNormalComposer.setVisibility(View.VISIBLE);
        }
    }

    private void updateConnectionHeader(List<PeerConnectionManager.ActiveSessionSummary> sessions) {
        PeerConnectionManager.ActiveSessionSummary match = null;
        if (sessions != null) {
            for (PeerConnectionManager.ActiveSessionSummary s : sessions) {
                if (peerUsernameKey.equals(s.peerUsernameKey)) {
                    match = s;
                    break;
                }
            }
        }
        if (match != null) {
            avatarRingContainer.setBackgroundResource(R.drawable.bg_avatar_ring_connected);
            tvPeerStatus.setText("Connected · " + match.transportType + " · AES-256-GCM");
            bannerOfflineQueue.setVisibility(View.GONE);
        } else {
            avatarRingContainer.setBackgroundResource(R.drawable.bg_avatar_circle);
            tvPeerStatus.setText("Waiting for nearby connection");
            bannerOfflineQueue.setVisibility(View.VISIBLE);
        }
    }

    private void confirmAndSendFile(Uri uri) {
        FileTransferRepository.SelectedFileMetadata meta = services.fileTransferRepository.inspectSafUri(uri);
        String msg = "Recipient: @" + peerUsername
                + "\nFile: " + meta.safeFileName
                + "\nSize: " + TimeFormatter.formatBytes(meta.sizeBytes)
                + "\nType: " + meta.mimeType
                + "\n\nThe recipient must accept before streaming begins directly over your encrypted connection.";

        new AlertDialog.Builder(this)
                .setTitle("Confirm Direct File Transfer")
                .setMessage(msg)
                .setPositiveButton("Send Offer", (d, w) ->
                        services.fileTransferRepository.initiateFileOffer(peerUsername, meta,
                                new IdentityRepository.Callback<FileTransferEntity>() {
                                    @Override
                                    public void onSuccess(FileTransferEntity result) {
                                        Toast.makeText(ChatActivity.this,
                                                "File offer sent to @" + peerUsername, Toast.LENGTH_SHORT).show();
                                    }

                                    @Override
                                    public void onError(String code, String message) {
                                        Toast.makeText(ChatActivity.this, message, Toast.LENGTH_LONG).show();
                                    }
                                }))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showPeerTrustDialog() {
        String trust = currentPeerRecord != null ? currentPeerRecord.trustState : "Not yet connected";
        String fp = (currentPeerRecord != null && currentPeerRecord.deviceFingerprint != null)
                ? currentPeerRecord.deviceFingerprint : "Unavailable";
        String safetyCode = (currentPeerRecord != null && currentPeerRecord.deviceFingerprint != null)
                ? DeviceIdentityCrypto.formatReadableSafetyCode(currentPeerRecord.deviceFingerprint)
                : "-";

        String body = "Peer: @" + peerUsername
                + "\nTrust Status: " + trust
                + "\nSafety Code: " + safetyCode
                + "\nFull Fingerprint:\n" + fp
                + "\n\nCompare this safety code in person or verify against the DNOVA directory to protect against impersonation.";

        AlertDialog.Builder builder = new AlertDialog.Builder(this)
                .setTitle("Peer Security & Trust")
                .setMessage(body)
                .setPositiveButton("Verify Manually", (d, w) ->
                        services.executors.diskIO().execute(() -> {
                            services.database.peerDao().updateTrustState(
                                    peerUsernameKey, DnovaConstants.TRUST_VERIFIED_MANUAL);
                            services.executors.mainThread().execute(() ->
                                    Toast.makeText(this, "Marked @" + peerUsername + " as manually verified.", Toast.LENGTH_SHORT).show());
                        }))
                .setNeutralButton("Check Directory Key", (d, w) ->
                        services.identityRepository.lookupAndVerifyPeer(peerUsername,
                                new IdentityRepository.Callback<PeerEntity>() {
                                    @Override
                                    public void onSuccess(PeerEntity result) {
                                        Toast.makeText(ChatActivity.this,
                                                "Verified @" + result.username + " against directory.", Toast.LENGTH_SHORT).show();
                                    }

                                    @Override
                                    public void onError(String code, String message) {
                                        Toast.makeText(ChatActivity.this, message, Toast.LENGTH_LONG).show();
                                    }
                                }))
                .setNegativeButton("More Actions", (d, w) -> showPeerMoreActions());
        builder.show();
    }

    private void showPeerMoreActions() {
        String[] actions = new String[]{
                "Disconnect Active Session",
                "Clear Local Chat History",
                "Block & Disconnect Peer"
        };
        new AlertDialog.Builder(this)
                .setTitle("@" + peerUsername)
                .setItems(actions, (d, which) -> {
                    if (which == 0) {
                        services.connectionManager.disconnectPeer(peerUsernameKey, "Disconnected by user");
                        Toast.makeText(this, "Disconnected", Toast.LENGTH_SHORT).show();
                    } else if (which == 1) {
                        services.messagingRepository.deleteConversation(peerUsernameKey);
                        Toast.makeText(this, "Local chat history cleared.", Toast.LENGTH_SHORT).show();
                    } else if (which == 2) {
                        services.executors.diskIO().execute(() -> {
                            services.database.peerDao().updateTrustState(peerUsernameKey, DnovaConstants.TRUST_BLOCKED);
                            services.connectionManager.disconnectPeer(peerUsernameKey, "Peer blocked");
                            services.executors.mainThread().execute(() -> {
                                Toast.makeText(this, "Blocked @" + peerUsername, Toast.LENGTH_SHORT).show();
                                finish();
                            });
                        });
                    }
                })
                .show();
    }

    @Override
    public void onRetryMessage(MessageEntity message) {
        services.messagingRepository.retryMessage(message.messageId);
    }

    @Override
    public void onAcceptFile(FileTransferEntity transfer) {
        services.fileTransferRepository.acceptIncomingTransfer(transfer.transferId);
    }

    @Override
    public void onDeclineFile(FileTransferEntity transfer) {
        services.fileTransferRepository.declineIncomingTransfer(transfer.transferId);
    }

    @Override
    public void onCancelFile(FileTransferEntity transfer) {
        services.fileTransferRepository.cancelTransfer(transfer.transferId);
    }

    @Override
    public void onOpenFile(FileTransferEntity transfer) {
        if (transfer.localUriOrPath == null) {
            return;
        }
        try {
            Uri openUri;
            if (transfer.localUriOrPath.startsWith("content://")) {
                openUri = Uri.parse(transfer.localUriOrPath);
            } else {
                File file = new File(transfer.localUriOrPath);
                if (!file.exists()) {
                    Toast.makeText(this, "File no longer exists on device.", Toast.LENGTH_SHORT).show();
                    return;
                }
                openUri = FileProvider.getUriForFile(
                        this, getPackageName() + ".fileprovider", file);
            }
            Intent openIntent = new Intent(Intent.ACTION_VIEW);
            openIntent.setDataAndType(openUri, transfer.mimeType);
            openIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(openIntent, "Open received file safely"));
        } catch (Exception e) {
            Toast.makeText(this, "No app installed to open " + transfer.mimeType, Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    public void onRetryFile(FileTransferEntity transfer) {
        services.fileTransferRepository.retryOutgoingTransfer(transfer.transferId,
                new IdentityRepository.Callback<FileTransferEntity>() {
                    @Override
                    public void onSuccess(FileTransferEntity result) {
                        Toast.makeText(ChatActivity.this, "File offer re-sent.", Toast.LENGTH_SHORT).show();
                    }

                    @Override
                    public void onError(String code, String message) {
                        Toast.makeText(ChatActivity.this, message, Toast.LENGTH_LONG).show();
                    }
                });
    }

    @Override
    public void onToggleVoicePlay(FileTransferEntity transfer) {
        if (transfer.localUriOrPath == null) return;

        if (transfer.transferId.equals(playingTransferId) && mediaPlayer != null) {
            try {
                if (mediaPlayer.isPlaying()) {
                    mediaPlayer.pause();
                    isPlayerPaused = true;
                    mainHandler.removeCallbacks(playbackProgressRunnable);
                    int dur = Math.max(1, mediaPlayer.getDuration());
                    int pct = Math.min(100, (mediaPlayer.getCurrentPosition() * 100) / dur);
                    adapter.setActiveVoicePlayback(playingTransferId, false, pct);
                } else if (isPlayerPaused) {
                    mediaPlayer.start();
                    isPlayerPaused = false;
                    mainHandler.post(playbackProgressRunnable);
                }
                return;
            } catch (IllegalStateException ignored) {
                releaseMediaPlayer();
            }
        }

        releaseMediaPlayer();
        try {
            File audioFile = new File(transfer.localUriOrPath);
            if (!audioFile.exists()) {
                Toast.makeText(this, "Voice note file not found.", Toast.LENGTH_SHORT).show();
                return;
            }
            MediaPlayer mp = new MediaPlayer();
            mp.setDataSource(audioFile.getAbsolutePath());
            mp.prepare();
            mp.setOnCompletionListener(completed -> {
                mainHandler.removeCallbacks(playbackProgressRunnable);
                playingTransferId = null;
                isPlayerPaused = false;
                adapter.setActiveVoicePlayback(null, false, 0);
                try {
                    completed.release();
                } catch (Throwable ignored) {
                }
                mediaPlayer = null;
            });
            mp.start();
            mediaPlayer = mp;
            playingTransferId = transfer.transferId;
            isPlayerPaused = false;
            adapter.setActiveVoicePlayback(playingTransferId, true, 0);
            mainHandler.post(playbackProgressRunnable);
        } catch (Exception e) {
            SafeLogger.e("ChatActivity", "Failed to play voice note", e);
            Toast.makeText(this, "Unable to play voice note.", Toast.LENGTH_SHORT).show();
            releaseMediaPlayer();
        }
    }

    private void releaseMediaPlayer() {
        mainHandler.removeCallbacks(playbackProgressRunnable);
        if (mediaPlayer != null) {
            try {
                if (mediaPlayer.isPlaying()) {
                    mediaPlayer.stop();
                }
            } catch (Throwable ignored) {
            }
            try {
                mediaPlayer.release();
            } catch (Throwable ignored) {
            }
            mediaPlayer = null;
        }
        playingTransferId = null;
        isPlayerPaused = false;
        if (adapter != null) {
            adapter.setActiveVoicePlayback(null, false, 0);
        }
    }
}
