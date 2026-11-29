package com.example.dnova.ui.chat;

import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.example.dnova.R;
import com.example.dnova.core.DnovaConstants;
import com.example.dnova.data.db.entity.FileTransferEntity;
import com.example.dnova.data.db.entity.MessageEntity;
import com.example.dnova.ui.common.TimeFormatter;
import com.google.android.material.button.MaterialButton;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class MessageAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

    public interface Listener {
        void onRetryMessage(MessageEntity message);
        void onAcceptFile(FileTransferEntity transfer);
        void onDeclineFile(FileTransferEntity transfer);
        void onCancelFile(FileTransferEntity transfer);
        void onOpenFile(FileTransferEntity transfer);
        void onRetryFile(FileTransferEntity transfer);
    }

    private static final int TYPE_TEXT_OUT = 1;
    private static final int TYPE_TEXT_IN = 2;
    private static final int TYPE_FILE = 3;

    private final List<MessageEntity> messages = new ArrayList<>();
    private final Map<String, FileTransferEntity> transferMap = new HashMap<>();
    private final Listener listener;

    public MessageAdapter(Listener listener) {
        this.listener = listener;
    }

    public void setMessages(List<MessageEntity> list) {
        messages.clear();
        if (list != null) {
            messages.addAll(list);
        }
        notifyDataSetChanged();
    }

    public void setTransfers(List<FileTransferEntity> transfers) {
        transferMap.clear();
        if (transfers != null) {
            for (FileTransferEntity t : transfers) {
                transferMap.put(t.transferId, t);
            }
        }
        notifyDataSetChanged();
    }

    @Override
    public int getItemViewType(int position) {
        MessageEntity msg = messages.get(position);
        if (DnovaConstants.MSG_TYPE_FILE.equals(msg.contentType)) {
            return TYPE_FILE;
        }
        return msg.isOutgoing ? TYPE_TEXT_OUT : TYPE_TEXT_IN;
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        LayoutInflater inf = LayoutInflater.from(parent.getContext());
        if (viewType == TYPE_TEXT_OUT) {
            return new OutTextVH(inf.inflate(R.layout.item_message_outgoing, parent, false));
        } else if (viewType == TYPE_TEXT_IN) {
            return new InTextVH(inf.inflate(R.layout.item_message_incoming, parent, false));
        } else {
            return new FileVH(inf.inflate(R.layout.item_message_file, parent, false));
        }
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        MessageEntity msg = messages.get(position);
        if (holder instanceof OutTextVH) {
            OutTextVH vh = (OutTextVH) holder;
            vh.tvText.setText(msg.textBody);
            vh.tvMeta.setText(TimeFormatter.formatChatTime(msg.timestampMs)
                    + " · " + deliveryLabel(msg.deliveryState));
            boolean showRetry = DnovaConstants.DELIVERY_FAILED.equals(msg.deliveryState);
            vh.tvRetry.setVisibility(showRetry ? View.VISIBLE : View.GONE);
            vh.tvRetry.setOnClickListener(v -> listener.onRetryMessage(msg));
        } else if (holder instanceof InTextVH) {
            InTextVH vh = (InTextVH) holder;
            vh.tvText.setText(msg.textBody);
            String transport = msg.transportUsed != null ? " · " + msg.transportUsed : "";
            vh.tvMeta.setText(TimeFormatter.formatChatTime(msg.timestampMs) + transport);
        } else if (holder instanceof FileVH) {
            bindFileVH((FileVH) holder, msg);
        }
    }

    private void bindFileVH(FileVH vh, MessageEntity msg) {
        vh.container.setGravity(msg.isOutgoing ? Gravity.END : Gravity.START);
        vh.tvTime.setText(TimeFormatter.formatChatTime(msg.timestampMs));

        FileTransferEntity t = msg.fileTransferId != null ? transferMap.get(msg.fileTransferId) : null;
        if (t == null) {
            vh.tvName.setText(msg.textBody);
            vh.tvMeta.setText("Direct file transfer");
            vh.tvStatus.setText(deliveryLabel(msg.deliveryState));
            vh.progress.setVisibility(View.GONE);
            vh.btnPrimary.setVisibility(View.GONE);
            vh.btnSecondary.setVisibility(View.GONE);
            return;
        }

        vh.tvName.setText(t.fileName);
        String speedStr = t.speedBytesPerSec > 0 ? " · " + TimeFormatter.formatSpeed(t.speedBytesPerSec) : "";
        vh.tvMeta.setText(TimeFormatter.formatBytes(t.totalBytes) + " · " + t.mimeType + speedStr);

        int pct = t.totalBytes > 0 ? (int) Math.min(100, (t.bytesTransferred * 100L) / t.totalBytes) : 0;
        boolean inFlight = DnovaConstants.FILE_STATUS_TRANSFERRING.equals(t.status);
        vh.progress.setVisibility(inFlight ? View.VISIBLE : View.GONE);
        vh.progress.setProgress(pct);

        vh.btnPrimary.setVisibility(View.GONE);
        vh.btnSecondary.setVisibility(View.GONE);

        switch (t.status) {
            case DnovaConstants.FILE_STATUS_AWAITING_ACCEPT:
                vh.tvStatus.setText("Incoming file offer — tap Accept to receive directly");
                vh.btnPrimary.setVisibility(View.VISIBLE);
                vh.btnPrimary.setText("Accept");
                vh.btnPrimary.setOnClickListener(v -> listener.onAcceptFile(t));
                vh.btnSecondary.setVisibility(View.VISIBLE);
                vh.btnSecondary.setText("Decline");
                vh.btnSecondary.setOnClickListener(v -> listener.onDeclineFile(t));
                break;
            case DnovaConstants.FILE_STATUS_OFFERED:
                vh.tvStatus.setText("Waiting for @" + t.peerUsername + " to accept...");
                vh.btnSecondary.setVisibility(View.VISIBLE);
                vh.btnSecondary.setText("Cancel");
                vh.btnSecondary.setOnClickListener(v -> listener.onCancelFile(t));
                break;
            case DnovaConstants.FILE_STATUS_TRANSFERRING:
                vh.tvStatus.setText("Streaming encrypted chunks (" + pct + "%)");
                vh.btnSecondary.setVisibility(View.VISIBLE);
                vh.btnSecondary.setText("Cancel");
                vh.btnSecondary.setOnClickListener(v -> listener.onCancelFile(t));
                break;
            case DnovaConstants.FILE_STATUS_COMPLETED:
                vh.tvStatus.setText(t.checksumVerified ? "Completed · SHA-256 verified" : "Completed");
                if (!t.isOutgoing) {
                    vh.btnPrimary.setVisibility(View.VISIBLE);
                    vh.btnPrimary.setText("Open");
                    vh.btnPrimary.setOnClickListener(v -> listener.onOpenFile(t));
                }
                break;
            case DnovaConstants.FILE_STATUS_DECLINED:
                vh.tvStatus.setText("Declined" + (t.errorMessage != null ? " · " + t.errorMessage : ""));
                break;
            case DnovaConstants.FILE_STATUS_CANCELLED:
                vh.tvStatus.setText("Cancelled");
                if (t.isOutgoing) {
                    vh.btnSecondary.setVisibility(View.VISIBLE);
                    vh.btnSecondary.setText("Retry");
                    vh.btnSecondary.setOnClickListener(v -> listener.onRetryFile(t));
                }
                break;
            default:
                vh.tvStatus.setText("Failed" + (t.errorMessage != null ? ": " + t.errorMessage : ""));
                if (t.isOutgoing) {
                    vh.btnSecondary.setVisibility(View.VISIBLE);
                    vh.btnSecondary.setText("Retry");
                    vh.btnSecondary.setOnClickListener(v -> listener.onRetryFile(t));
                }
                break;
        }
    }

    private static String deliveryLabel(String state) {
        if (state == null) return "";
        switch (state) {
            case DnovaConstants.DELIVERY_QUEUED:
                return "Queued (waiting for nearby)";
            case DnovaConstants.DELIVERY_SENDING:
                return "Sending";
            case DnovaConstants.DELIVERY_SENT_TO_PEER:
                return "Sent to peer ✓";
            case DnovaConstants.DELIVERY_READ:
                return "Read ✓✓";
            case DnovaConstants.DELIVERY_FAILED:
                return "Failed";
            default:
                return state;
        }
    }

    @Override
    public int getItemCount() {
        return messages.size();
    }

    static class OutTextVH extends RecyclerView.ViewHolder {
        final TextView tvText;
        final TextView tvMeta;
        final TextView tvRetry;

        OutTextVH(@NonNull View v) {
            super(v);
            tvText = v.findViewById(R.id.tvMsgText);
            tvMeta = v.findViewById(R.id.tvMsgMeta);
            tvRetry = v.findViewById(R.id.tvRetryMsg);
        }
    }

    static class InTextVH extends RecyclerView.ViewHolder {
        final TextView tvText;
        final TextView tvMeta;

        InTextVH(@NonNull View v) {
            super(v);
            tvText = v.findViewById(R.id.tvMsgText);
            tvMeta = v.findViewById(R.id.tvMsgMeta);
        }
    }

    static class FileVH extends RecyclerView.ViewHolder {
        final LinearLayout container;
        final TextView tvName;
        final TextView tvMeta;
        final ProgressBar progress;
        final TextView tvStatus;
        final MaterialButton btnPrimary;
        final MaterialButton btnSecondary;
        final TextView tvTime;

        FileVH(@NonNull View v) {
            super(v);
            container = v.findViewById(R.id.fileBubbleContainer);
            tvName = v.findViewById(R.id.tvFileName);
            tvMeta = v.findViewById(R.id.tvFileMeta);
            progress = v.findViewById(R.id.progressFile);
            tvStatus = v.findViewById(R.id.tvFileStatus);
            btnPrimary = v.findViewById(R.id.btnFilePrimary);
            btnSecondary = v.findViewById(R.id.btnFileSecondary);
            tvTime = v.findViewById(R.id.tvMsgTime);
        }
    }
}
