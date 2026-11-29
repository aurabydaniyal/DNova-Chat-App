package com.example.dnova.ui.connections;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.example.dnova.R;
import com.example.dnova.core.DnovaConstants;
import com.example.dnova.network.transport.PeerConnectionManager;
import com.example.dnova.security.DeviceIdentityCrypto;
import com.example.dnova.ui.common.TimeFormatter;
import com.google.android.material.button.MaterialButton;

import java.util.ArrayList;
import java.util.List;

/**
 * Displays active authenticated encrypted P2P sessions with Open Chat and Disconnect actions.
 */
public class ActiveSessionAdapter extends RecyclerView.Adapter<ActiveSessionAdapter.VH> {

    public interface Listener {
        void onOpenSessionChat(PeerConnectionManager.ActiveSessionSummary session);
        void onDisconnectSession(PeerConnectionManager.ActiveSessionSummary session);
    }

    private final Listener listener;
    private final List<PeerConnectionManager.ActiveSessionSummary> items = new ArrayList<>();

    public ActiveSessionAdapter(Listener listener) {
        this.listener = listener;
    }

    public void submitList(List<PeerConnectionManager.ActiveSessionSummary> list) {
        items.clear();
        if (list != null) {
            items.addAll(list);
        }
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_active_session, parent, false);
        return new VH(v);
    }

    @Override
    public void onBindViewHolder(@NonNull VH h, int position) {
        PeerConnectionManager.ActiveSessionSummary s = items.get(position);
        h.tvUsername.setText("@" + s.peerUsername);
        String transportLabel = DnovaConstants.TRANSPORT_WIFI_DIRECT.equals(s.transportType)
                ? "CONNECTED · WI-FI DIRECT" : "CONNECTED · LAN";
        h.tvTransport.setText(transportLabel);

        String safety = DeviceIdentityCrypto.formatReadableSafetyCode(s.peerFingerprint);
        h.tvDetails.setText("Host: " + s.remoteHost
                + "  |  Since: " + TimeFormatter.formatFullTimestamp(s.connectedAtMs)
                + "\nAES-256-GCM · Key: " + safety);

        h.btnChat.setOnClickListener(v -> listener.onOpenSessionChat(s));
        h.btnDisconnect.setOnClickListener(v -> listener.onDisconnectSession(s));
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    public static final class VH extends RecyclerView.ViewHolder {
        final TextView tvUsername;
        final TextView tvTransport;
        final TextView tvDetails;
        final MaterialButton btnChat;
        final MaterialButton btnDisconnect;

        VH(@NonNull View itemView) {
            super(itemView);
            tvUsername = itemView.findViewById(R.id.tvSessionUsername);
            tvTransport = itemView.findViewById(R.id.tvSessionTransport);
            tvDetails = itemView.findViewById(R.id.tvSessionDetails);
            btnChat = itemView.findViewById(R.id.btnSessionChat);
            btnDisconnect = itemView.findViewById(R.id.btnSessionDisconnect);
        }
    }
}
