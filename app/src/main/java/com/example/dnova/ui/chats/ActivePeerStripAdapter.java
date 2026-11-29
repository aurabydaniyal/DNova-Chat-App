package com.example.dnova.ui.chats;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.example.dnova.R;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Instagram-DM style horizontal strip of currently connected direct peers and nearby LAN/Wi-Fi Direct peers.
 */
public class ActivePeerStripAdapter extends RecyclerView.Adapter<ActivePeerStripAdapter.VH> {

    public static final class StripPeerItem {
        public final String id;
        public final String displayName;
        public final String usernameKey; // non-null for connected sessions
        public final boolean isConnected;
        public final String transportTag; // LAN / WFD
        public final String hostAddress;  // non-null for LAN nearby hints
        public final int port;
        public final String wifiDirectAddress;

        public StripPeerItem(String id, String displayName, String usernameKey,
                             boolean isConnected, String transportTag,
                             String hostAddress, int port, String wifiDirectAddress) {
            this.id = id;
            this.displayName = displayName;
            this.usernameKey = usernameKey;
            this.isConnected = isConnected;
            this.transportTag = transportTag;
            this.hostAddress = hostAddress;
            this.port = port;
            this.wifiDirectAddress = wifiDirectAddress;
        }
    }

    public interface OnPeerClickListener {
        void onStripPeerClick(StripPeerItem item);
    }

    private final OnPeerClickListener listener;
    private final List<StripPeerItem> items = new ArrayList<>();

    public ActivePeerStripAdapter(OnPeerClickListener listener) {
        this.listener = listener;
    }

    public void submitList(List<StripPeerItem> newItems) {
        items.clear();
        if (newItems != null) {
            items.addAll(newItems);
        }
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_active_peer_strip, parent, false);
        return new VH(v);
    }

    @Override
    public void onBindViewHolder(@NonNull VH h, int position) {
        StripPeerItem item = items.get(position);
        String name = item.displayName != null && !item.displayName.isEmpty() ? item.displayName : "?";
        h.tvInitial.setText(name.substring(0, 1).toUpperCase(Locale.US));
        h.tvName.setText(item.isConnected ? "@" + name : name);
        h.tvTag.setText(item.isConnected ? item.transportTag : "NEARBY");
        h.ring.setBackgroundResource(item.isConnected
                ? R.drawable.bg_avatar_ring_connected
                : R.drawable.bg_avatar_ring_nearby);
        h.itemView.setOnClickListener(v -> listener.onStripPeerClick(item));
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static final class VH extends RecyclerView.ViewHolder {
        final FrameLayout ring;
        final TextView tvInitial;
        final TextView tvName;
        final TextView tvTag;

        VH(@NonNull View itemView) {
            super(itemView);
            ring = itemView.findViewById(R.id.stripRing);
            tvInitial = itemView.findViewById(R.id.tvStripInitial);
            tvName = itemView.findViewById(R.id.tvStripName);
            tvTag = itemView.findViewById(R.id.tvStripTag);
        }
    }
}
