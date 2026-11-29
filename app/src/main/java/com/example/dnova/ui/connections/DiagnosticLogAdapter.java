package com.example.dnova.ui.connections;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.example.dnova.R;
import com.example.dnova.data.db.entity.DiagnosticLogEntity;
import com.example.dnova.ui.common.TimeFormatter;

import java.util.ArrayList;
import java.util.List;

/**
 * Displays privacy-redacted local transport, API, file transfer, and VPN diagnostics.
 */
public class DiagnosticLogAdapter extends RecyclerView.Adapter<DiagnosticLogAdapter.VH> {

    private final List<DiagnosticLogEntity> items = new ArrayList<>();

    public void submitList(List<DiagnosticLogEntity> list) {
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
                .inflate(R.layout.item_diagnostic_log, parent, false);
        return new VH(v);
    }

    @Override
    public void onBindViewHolder(@NonNull VH h, int position) {
        DiagnosticLogEntity log = items.get(position);
        h.tvHeader.setText(TimeFormatter.formatFullTimestamp(log.timestampMs)
                + "  [" + log.category + " / " + log.level + "]");
        h.tvMessage.setText(log.message);
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    public static final class VH extends RecyclerView.ViewHolder {
        final TextView tvHeader;
        final TextView tvMessage;

        VH(@NonNull View itemView) {
            super(itemView);
            tvHeader = itemView.findViewById(R.id.tvDiagHeader);
            tvMessage = itemView.findViewById(R.id.tvDiagMessage);
        }
    }
}
