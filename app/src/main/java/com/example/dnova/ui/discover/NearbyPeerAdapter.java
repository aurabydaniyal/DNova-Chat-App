package com.example.dnova.ui.discover;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.example.dnova.R;
import com.example.dnova.core.DnovaConstants;
import com.example.dnova.network.discovery.DiscoveredPeer;
import com.example.dnova.network.discovery.WifiDirectManager;
import com.google.android.material.button.MaterialButton;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Adapter for local untrusted discovery hints from LAN DNS-SD and Wi-Fi Direct.
 */
public class NearbyPeerAdapter extends RecyclerView.Adapter<NearbyPeerAdapter.VH> {

    public interface Listener {
        void onNearbyPeerAction(DiscoveredPeer peer, boolean isAlreadyConnected);
    }

    private final Listener listener;
    private final List<DiscoveredPeer> items = new ArrayList<>();
    private final Set<String> connectedKeys = new HashSet<>();

    public NearbyPeerAdapter(Listener listener) {
        this.listener = listener;
    }

    public void submitData(List<DiscoveredPeer> peers, Set<String> connectedUsernameKeys) {
        items.clear();
        if (peers != null) {
            items.addAll(peers);
        }
        connectedKeys.clear();
        if (connectedUsernameKeys != null) {
            connectedKeys.addAll(connectedUsernameKeys);
        }
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_nearby_peer, parent, false);
        return new VH(v);
    }

    @Override
    public void onBindViewHolder(@NonNull VH h, int position) {
        DiscoveredPeer peer = items.get(position);
        String name = peer.displayName != null && !peer.displayName.isEmpty() ? peer.displayName : "Peer";
        h.tvInitial.setText(name.substring(0, 1).toUpperCase(Locale.US));

        boolean isLan = DnovaConstants.TRANSPORT_LAN.equals(peer.transportType);
        h.tvName.setText(isLan ? "@" + name : name);
        h.tvBadge.setText(isLan ? "LAN" : "WI-FI DIRECT");

        if (isLan) {
            String fp = peer.fingerprintHint != null && !peer.fingerprintHint.isEmpty()
                    ? " · fp:" + peer.fingerprintHint : "";
            h.tvSubtitle.setText(peer.hostAddress + ":" + peer.port + fp);
        } else {
            h.tvSubtitle.setText(WifiDirectManager.deviceStatusLabel(peer.wifiDirectStatus)
                    + " · " + (peer.wifiDirectAddress != null ? peer.wifiDirectAddress : ""));
        }

        String hintKey = peer.usernameHint != null ? peer.usernameHint.toLowerCase(Locale.US) : "";
        boolean connected = isLan && !hintKey.isEmpty() && connectedKeys.contains(hintKey);
        h.btnAction.setText(connected ? "Chat" : "Connect");
        h.btnAction.setOnClickListener(v -> listener.onNearbyPeerAction(peer, connected));
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static final class VH extends RecyclerView.ViewHolder {
        final TextView tvInitial;
        final TextView tvName;
        final TextView tvBadge;
        final TextView tvSubtitle;
        final MaterialButton btnAction;

        VH(@NonNull View itemView) {
            super(itemView);
            tvInitial = itemView.findViewById(R.id.tvPeerInitial);
            tvName = itemView.findViewById(R.id.tvPeerName);
            tvBadge = itemView.findViewById(R.id.tvPeerTransportBadge);
            tvSubtitle = itemView.findViewById(R.id.tvPeerSubtitle);
            btnAction = itemView.findViewById(R.id.btnPeerAction);
        }
    }
}
