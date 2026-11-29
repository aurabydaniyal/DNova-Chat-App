package com.example.dnova.ui.chats;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.example.dnova.R;
import com.example.dnova.core.DnovaConstants;
import com.example.dnova.data.db.entity.ConversationEntity;
import com.example.dnova.ui.common.TimeFormatter;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Monochrome Instagram-DM style direct conversation list adapter.
 */
public class ConversationAdapter extends RecyclerView.Adapter<ConversationAdapter.VH> {

    public interface Listener {
        void onConversationClick(ConversationEntity conversation);
        void onConversationLongClick(ConversationEntity conversation);
    }

    private final Listener listener;
    private final List<ConversationEntity> items = new ArrayList<>();
    private final Map<String, String> connectedTransports = new HashMap<>();

    public ConversationAdapter(Listener listener) {
        this.listener = listener;
    }

    public void submitData(List<ConversationEntity> conversations, Map<String, String> connectedMap) {
        items.clear();
        if (conversations != null) {
            items.addAll(conversations);
        }
        connectedTransports.clear();
        if (connectedMap != null) {
            connectedTransports.putAll(connectedMap);
        }
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_conversation, parent, false);
        return new VH(v);
    }

    @Override
    public void onBindViewHolder(@NonNull VH h, int position) {
        ConversationEntity conv = items.get(position);
        String name = conv.peerUsername != null && !conv.peerUsername.isEmpty()
                ? conv.peerUsername
                : conv.peerUsernameKey;

        h.tvInitial.setText(name.substring(0, 1).toUpperCase(Locale.US));
        h.tvUsername.setText("@" + name);
        h.tvPreview.setText(conv.lastMessagePreview != null && !conv.lastMessagePreview.isEmpty()
                ? conv.lastMessagePreview
                : "Encrypted direct chat");
        h.tvTime.setText(TimeFormatter.formatRelative(conv.lastMessageTimestampMs));

        String transport = connectedTransports.get(conv.peerUsernameKey);
        if (transport != null) {
            h.avatarRing.setBackgroundResource(R.drawable.bg_avatar_ring_connected);
            h.tvStatusPill.setVisibility(View.VISIBLE);
            h.tvStatusPill.setText(DnovaConstants.TRANSPORT_WIFI_DIRECT.equals(transport)
                    ? "WI-FI DIRECT" : "LAN DIRECT");
        } else {
            h.avatarRing.setBackgroundResource(R.drawable.bg_avatar_circle);
            h.tvStatusPill.setVisibility(View.VISIBLE);
            h.tvStatusPill.setText("OFFLINE");
        }

        if (conv.unreadCount > 0) {
            h.tvUnread.setVisibility(View.VISIBLE);
            h.tvUnread.setText(conv.unreadCount > 99 ? "99+" : String.valueOf(conv.unreadCount));
        } else {
            h.tvUnread.setVisibility(View.GONE);
        }

        h.itemView.setOnClickListener(v -> listener.onConversationClick(conv));
        h.itemView.setOnLongClickListener(v -> {
            listener.onConversationLongClick(conv);
            return true;
        });
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static final class VH extends RecyclerView.ViewHolder {
        final FrameLayout avatarRing;
        final TextView tvInitial;
        final TextView tvUsername;
        final TextView tvStatusPill;
        final TextView tvPreview;
        final TextView tvTime;
        final TextView tvUnread;

        VH(@NonNull View itemView) {
            super(itemView);
            avatarRing = itemView.findViewById(R.id.convAvatarRing);
            tvInitial = itemView.findViewById(R.id.tvConvInitial);
            tvUsername = itemView.findViewById(R.id.tvConvUsername);
            tvStatusPill = itemView.findViewById(R.id.tvConvStatusPill);
            tvPreview = itemView.findViewById(R.id.tvConvPreview);
            tvTime = itemView.findViewById(R.id.tvConvTime);
            tvUnread = itemView.findViewById(R.id.tvConvUnread);
        }
    }
}
