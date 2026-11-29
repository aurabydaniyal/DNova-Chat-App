package com.example.dnova.ui.chats;

import android.content.Intent;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.example.dnova.DnovaApplication;
import com.example.dnova.MainActivity;
import com.example.dnova.R;
import com.example.dnova.ServiceLocator;
import com.example.dnova.core.DnovaConstants;
import com.example.dnova.data.db.entity.ConversationEntity;
import com.example.dnova.network.discovery.DiscoveredPeer;
import com.example.dnova.network.transport.PeerConnectionManager;
import com.example.dnova.ui.chat.ChatActivity;
import com.example.dnova.ui.files.FileTransferActivity;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Home Inbox tab designed like a clean monochrome Instagram DM feed:
 * - Header with DNOVA orb, @username, live direct connection pill, and transfers shortcut
 * - Instant search filter across direct conversations
 * - Horizontal Active & Nearby peers strip
 * - Conversation list with unread counters and long-press deletion
 */
public class ChatsFragment extends Fragment implements
        ConversationAdapter.Listener,
        ActivePeerStripAdapter.OnPeerClickListener {

    private ServiceLocator services;
    private TextView tvHeaderUsername;
    private TextView tvConnectionPill;
    private LinearLayout layoutActiveStripSection;
    private LinearLayout layoutEmptyChats;

    private ActivePeerStripAdapter stripAdapter;
    private ConversationAdapter conversationAdapter;

    private List<ConversationEntity> allConversations = new ArrayList<>();
    private List<PeerConnectionManager.ActiveSessionSummary> activeSessions = new ArrayList<>();
    private List<DiscoveredPeer> lanPeers = new ArrayList<>();
    private List<DiscoveredPeer> wfdPeers = new ArrayList<>();
    private String searchFilter = "";

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_chats, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        services = DnovaApplication.getInstance().getServices();

        tvHeaderUsername = view.findViewById(R.id.tvHeaderUsername);
        tvConnectionPill = view.findViewById(R.id.tvConnectionPill);
        layoutActiveStripSection = view.findViewById(R.id.layoutActiveStripSection);
        layoutEmptyChats = view.findViewById(R.id.layoutEmptyChats);

        view.findViewById(R.id.btnHeaderTransfers).setOnClickListener(v ->
                startActivity(new Intent(requireContext(), FileTransferActivity.class)));

        View.OnClickListener goDiscover = v -> {
            if (getActivity() instanceof MainActivity) {
                ((MainActivity) getActivity()).navigateToDiscoverTab();
            }
        };
        view.findViewById(R.id.tvDiscoverShortcut).setOnClickListener(goDiscover);
        view.findViewById(R.id.btnEmptyDiscover).setOnClickListener(goDiscover);

        EditText etFilter = view.findViewById(R.id.etFilterChats);
        etFilter.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                searchFilter = s == null ? "" : s.toString().trim().toLowerCase(Locale.US);
                renderConversations();
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });

        RecyclerView rvStrip = view.findViewById(R.id.rvActiveStrip);
        rvStrip.setLayoutManager(new LinearLayoutManager(requireContext(), LinearLayoutManager.HORIZONTAL, false));
        stripAdapter = new ActivePeerStripAdapter(this);
        rvStrip.setAdapter(stripAdapter);

        RecyclerView rvConvs = view.findViewById(R.id.rvConversations);
        rvConvs.setLayoutManager(new LinearLayoutManager(requireContext()));
        conversationAdapter = new ConversationAdapter(this);
        rvConvs.setAdapter(conversationAdapter);

        services.identityRepository.observeIdentity().observe(getViewLifecycleOwner(), id -> {
            if (id != null && !id.username.isEmpty()) {
                tvHeaderUsername.setText("@" + id.username);
            }
        });

        services.messagingRepository.observeConversations().observe(getViewLifecycleOwner(), convs -> {
            allConversations = convs != null ? convs : new ArrayList<>();
            renderConversations();
        });

        services.connectionManager.observeActiveSessions().observe(getViewLifecycleOwner(), sessions -> {
            activeSessions = sessions != null ? sessions : new ArrayList<>();
            int count = activeSessions.size();
            tvConnectionPill.setText(count + " connected");
            renderActiveStrip();
            renderConversations();
        });

        services.lanDiscoveryManager.observePeers().observe(getViewLifecycleOwner(), peers -> {
            lanPeers = peers != null ? peers : new ArrayList<>();
            renderActiveStrip();
        });

        services.wifiDirectManager.observePeers().observe(getViewLifecycleOwner(), peers -> {
            wfdPeers = peers != null ? peers : new ArrayList<>();
            renderActiveStrip();
        });
    }

    private void renderActiveStrip() {
        List<ActivePeerStripAdapter.StripPeerItem> strip = new ArrayList<>();
        Set<String> connectedNamesLower = new HashSet<>();

        for (PeerConnectionManager.ActiveSessionSummary s : activeSessions) {
            connectedNamesLower.add(s.peerUsernameKey);
            String tag = DnovaConstants.TRANSPORT_WIFI_DIRECT.equals(s.transportType) ? "WFD" : "LAN";
            strip.add(new ActivePeerStripAdapter.StripPeerItem(
                    "sess:" + s.peerUsernameKey,
                    s.peerUsername,
                    s.peerUsernameKey,
                    true,
                    tag,
                    s.remoteHost,
                    0,
                    null
            ));
        }

        for (DiscoveredPeer p : lanPeers) {
            String key = p.usernameHint != null ? p.usernameHint.toLowerCase(Locale.US) : "";
            if (!connectedNamesLower.contains(key)) {
                strip.add(new ActivePeerStripAdapter.StripPeerItem(
                        p.id,
                        p.displayName,
                        null,
                        false,
                        "LAN",
                        p.hostAddress,
                        p.port,
                        null
                ));
            }
        }

        for (DiscoveredPeer p : wfdPeers) {
            strip.add(new ActivePeerStripAdapter.StripPeerItem(
                    p.id,
                    p.displayName,
                    null,
                    false,
                    "WFD",
                    null,
                    0,
                    p.wifiDirectAddress
            ));
        }

        layoutActiveStripSection.setVisibility(strip.isEmpty() ? View.GONE : View.VISIBLE);
        stripAdapter.submitList(strip);
    }

    private void renderConversations() {
        Map<String, String> connectedMap = new HashMap<>();
        for (PeerConnectionManager.ActiveSessionSummary s : activeSessions) {
            connectedMap.put(s.peerUsernameKey, s.transportType);
        }

        List<ConversationEntity> filtered = new ArrayList<>();
        for (ConversationEntity c : allConversations) {
            if (searchFilter.isEmpty()
                    || (c.peerUsername != null && c.peerUsername.toLowerCase(Locale.US).contains(searchFilter))
                    || (c.lastMessagePreview != null && c.lastMessagePreview.toLowerCase(Locale.US).contains(searchFilter))) {
                filtered.add(c);
            }
        }

        conversationAdapter.submitData(filtered, connectedMap);
        layoutEmptyChats.setVisibility(filtered.isEmpty() ? View.VISIBLE : View.GONE);
    }

    @Override
    public void onConversationClick(ConversationEntity conversation) {
        startActivity(ChatActivity.createIntent(
                requireContext(), conversation.peerUsername, conversation.peerUsernameKey));
    }

    @Override
    public void onConversationLongClick(ConversationEntity conversation) {
        new AlertDialog.Builder(requireContext())
                .setTitle("Delete conversation with @" + conversation.peerUsername + "?")
                .setMessage("Removes local chat history on this device only.")
                .setPositiveButton("Delete", (d, w) -> {
                    services.messagingRepository.deleteConversation(conversation.peerUsernameKey);
                    Toast.makeText(requireContext(), "Conversation deleted", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    @Override
    public void onStripPeerClick(ActivePeerStripAdapter.StripPeerItem item) {
        if (item.isConnected && item.usernameKey != null) {
            startActivity(ChatActivity.createIntent(requireContext(), item.displayName, item.usernameKey));
            return;
        }
        if ("LAN".equals(item.transportTag) && item.hostAddress != null && item.port > 0) {
            Toast.makeText(requireContext(),
                    "Connecting encrypted LAN session to " + item.displayName + "...",
                    Toast.LENGTH_SHORT).show();
            services.connectionManager.connectToHost(
                    item.hostAddress, item.port, DnovaConstants.TRANSPORT_LAN);
        } else if ("WFD".equals(item.transportTag) && item.wifiDirectAddress != null) {
            Toast.makeText(requireContext(),
                    "Inviting " + item.displayName + " over Wi-Fi Direct...",
                    Toast.LENGTH_SHORT).show();
            services.wifiDirectManager.connectToPeer(item.wifiDirectAddress, item.displayName);
        }
    }
}
