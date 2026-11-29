package com.example.dnova.ui.chat;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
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
    private MessageAdapter adapter;

    private PeerEntity currentPeerRecord;

    private final ActivityResultLauncher<String[]> safFilePicker = registerForActivityResult(
            new ActivityResultContracts.OpenDocument(),
            uri -> {
                if (uri != null) {
                    confirmAndSendFile(uri);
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

        tvPeerUsername.setText("@" + peerUsername);
        tvPeerInitial.setText(peerUsername.substring(0, 1).toUpperCase(Locale.US));

        findViewById(R.id.btnBack).setOnClickListener(v -> finish());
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

        findViewById(R.id.btnSend).setOnClickListener(v -> {
            String text = etMessage.getText() != null ? etMessage.getText().toString().trim() : "";
            if (!text.isEmpty()) {
                services.messagingRepository.sendTextMessage(peerUsername, text);
                etMessage.setText("");
            }
        });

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
            File file = new File(transfer.localUriOrPath);
            if (!file.exists()) {
                Toast.makeText(this, "File no longer exists on device.", Toast.LENGTH_SHORT).show();
                return;
            }
            Uri contentUri = FileProvider.getUriForFile(
                    this, getPackageName() + ".fileprovider", file);
            Intent openIntent = new Intent(Intent.ACTION_VIEW);
            openIntent.setDataAndType(contentUri, transfer.mimeType);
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
}
