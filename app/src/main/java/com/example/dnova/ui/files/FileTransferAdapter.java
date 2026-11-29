package com.example.dnova.ui.files;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.example.dnova.R;
import com.example.dnova.core.DnovaConstants;
import com.example.dnova.data.db.entity.FileTransferEntity;
import com.example.dnova.ui.common.TimeFormatter;
import com.google.android.material.button.MaterialButton;

import java.util.ArrayList;
import java.util.List;

public class FileTransferAdapter extends RecyclerView.Adapter<FileTransferAdapter.VH> {

    public interface Listener {
        void onAccept(FileTransferEntity entity);
        void onDecline(FileTransferEntity entity);
        void onCancel(FileTransferEntity entity);
        void onOpen(FileTransferEntity entity);
        void onShare(FileTransferEntity entity);
        void onRetry(FileTransferEntity entity);
    }

    private final List<FileTransferEntity> items = new ArrayList<>();
    private final Listener listener;

    public FileTransferAdapter(Listener listener) {
        this.listener = listener;
    }

    public void setItems(List<FileTransferEntity> list) {
        items.clear();
        if (list != null) {
            items.addAll(list);
        }
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_file_transfer, parent, false);
        return new VH(v);
    }

    @Override
    public void onBindViewHolder(@NonNull VH h, int position) {
        FileTransferEntity t = items.get(position);
        h.tvName.setText(t.fileName);
        String dir = t.isOutgoing ? "To @" : "From @";
        String transport = t.transportUsed != null ? " · " + t.transportUsed : "";
        h.tvPeerMeta.setText(dir + t.peerUsername + " · " + TimeFormatter.formatBytes(t.totalBytes) + transport);
        h.tvStatusBadge.setText(t.status);

        int pct = t.totalBytes > 0 ? (int) Math.min(100, (t.bytesTransferred * 100L) / t.totalBytes) : 0;
        h.progress.setProgress(DnovaConstants.FILE_STATUS_COMPLETED.equals(t.status) ? 100 : pct);

        StringBuilder detail = new StringBuilder();
        detail.append(TimeFormatter.formatBytes(t.bytesTransferred))
                .append(" / ")
                .append(TimeFormatter.formatBytes(t.totalBytes));
        if (t.speedBytesPerSec > 0 && DnovaConstants.FILE_STATUS_TRANSFERRING.equals(t.status)) {
            detail.append(" (").append(TimeFormatter.formatSpeed(t.speedBytesPerSec)).append(")");
        }
        if (t.checksumVerified) {
            detail.append(" · SHA-256 OK");
        }
        if (t.errorMessage != null && !t.errorMessage.isEmpty()) {
            detail.append("\n").append(t.errorMessage);
        }
        h.tvDetail.setText(detail.toString());

        h.btnPrimary.setVisibility(View.GONE);
        h.btnSecondary.setVisibility(View.GONE);

        switch (t.status) {
            case DnovaConstants.FILE_STATUS_AWAITING_ACCEPT:
                h.btnPrimary.setVisibility(View.VISIBLE);
                h.btnPrimary.setText("Accept");
                h.btnPrimary.setOnClickListener(v -> listener.onAccept(t));
                h.btnSecondary.setVisibility(View.VISIBLE);
                h.btnSecondary.setText("Decline");
                h.btnSecondary.setOnClickListener(v -> listener.onDecline(t));
                break;
            case DnovaConstants.FILE_STATUS_OFFERED:
            case DnovaConstants.FILE_STATUS_TRANSFERRING:
                h.btnSecondary.setVisibility(View.VISIBLE);
                h.btnSecondary.setText("Cancel");
                h.btnSecondary.setOnClickListener(v -> listener.onCancel(t));
                break;
            case DnovaConstants.FILE_STATUS_COMPLETED:
                if (!t.isOutgoing) {
                    h.btnPrimary.setVisibility(View.VISIBLE);
                    h.btnPrimary.setText("Open");
                    h.btnPrimary.setOnClickListener(v -> listener.onOpen(t));
                    h.btnSecondary.setVisibility(View.VISIBLE);
                    h.btnSecondary.setText("Share");
                    h.btnSecondary.setOnClickListener(v -> listener.onShare(t));
                }
                break;
            case DnovaConstants.FILE_STATUS_FAILED:
            case DnovaConstants.FILE_STATUS_CANCELLED:
                if (t.isOutgoing) {
                    h.btnPrimary.setVisibility(View.VISIBLE);
                    h.btnPrimary.setText("Retry");
                    h.btnPrimary.setOnClickListener(v -> listener.onRetry(t));
                }
                break;
            default:
                break;
        }
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static class VH extends RecyclerView.ViewHolder {
        final TextView tvName;
        final TextView tvPeerMeta;
        final TextView tvStatusBadge;
        final ProgressBar progress;
        final TextView tvDetail;
        final MaterialButton btnPrimary;
        final MaterialButton btnSecondary;

        VH(@NonNull View v) {
            super(v);
            tvName = v.findViewById(R.id.tvTransferName);
            tvPeerMeta = v.findViewById(R.id.tvTransferPeerMeta);
            tvStatusBadge = v.findViewById(R.id.tvTransferStatusBadge);
            progress = v.findViewById(R.id.progressTransfer);
            tvDetail = v.findViewById(R.id.tvTransferDetail);
            btnPrimary = v.findViewById(R.id.btnTransferPrimary);
            btnSecondary = v.findViewById(R.id.btnTransferSecondary);
        }
    }
}
