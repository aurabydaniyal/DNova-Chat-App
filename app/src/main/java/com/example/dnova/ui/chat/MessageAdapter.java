package com.example.dnova.ui.chat;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.ImageView;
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

import java.io.File;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MessageAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

    public interface Listener {
        void onRetryMessage(MessageEntity message);
        void onAcceptFile(FileTransferEntity transfer);
        void onDeclineFile(FileTransferEntity transfer);
        void onCancelFile(FileTransferEntity transfer);
        void onOpenFile(FileTransferEntity transfer);
        void onRetryFile(FileTransferEntity transfer);
        void onToggleVoicePlay(FileTransferEntity transfer);
    }

    private static final int TYPE_TEXT_OUT = 1;
    private static final int TYPE_TEXT_IN = 2;
    private static final int TYPE_FILE = 3;
    private static final int TYPE_VOICE = 4;
    private static final int TYPE_CALL = 5;

    private final List<MessageEntity> messages = new ArrayList<>();
    private final Map<String, FileTransferEntity> transferMap = new HashMap<>();
    private final Listener listener;

    private final LruCache<String, Bitmap> thumbnailCache = new LruCache<>(24);
    private final ExecutorService thumbExecutor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private String activeVoiceTransferId;
    private boolean voicePlaying;
    private int activeVoiceProgressPct;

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

    public void setActiveVoicePlayback(String transferId, boolean playing, int progressPct) {
        this.activeVoiceTransferId = transferId;
        this.voicePlaying = playing;
        this.activeVoiceProgressPct = Math.max(0, Math.min(100, progressPct));
        notifyDataSetChanged();
    }

    @Override
    public int getItemViewType(int position) {
        MessageEntity msg = messages.get(position);
        if (DnovaConstants.MSG_TYPE_FILE.equals(msg.contentType)) {
            return TYPE_FILE;
        }
        if (DnovaConstants.MSG_TYPE_VOICE.equals(msg.contentType)) {
            return TYPE_VOICE;
        }
        if (DnovaConstants.MSG_TYPE_CALL.equals(msg.contentType)) {
            return TYPE_CALL;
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
        } else if (viewType == TYPE_VOICE) {
            return new VoiceVH(inf.inflate(R.layout.item_message_voice, parent, false));
        } else if (viewType == TYPE_CALL) {
            return new CallVH(inf.inflate(R.layout.item_message_call, parent, false));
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
        } else if (holder instanceof VoiceVH) {
            bindVoiceVH((VoiceVH) holder, msg);
        } else if (holder instanceof CallVH) {
            bindCallVH((CallVH) holder, msg);
        } else if (holder instanceof FileVH) {
            bindFileVH((FileVH) holder, msg);
        }
    }

    private void bindVoiceVH(VoiceVH vh, MessageEntity msg) {
        vh.container.setGravity(msg.isOutgoing ? Gravity.END : Gravity.START);
        vh.tvTime.setText(TimeFormatter.formatChatTime(msg.timestampMs));
        vh.tvDuration.setText(msg.textBody != null && !msg.textBody.isEmpty() ? msg.textBody : "0:00");

        FileTransferEntity t = msg.fileTransferId != null ? transferMap.get(msg.fileTransferId) : null;
        if (t == null) {
            vh.btnPlayPause.setImageResource(R.drawable.ic_play);
            vh.btnPlayPause.setEnabled(false);
            vh.progress.setProgress(0);
            vh.tvStatus.setText(deliveryLabel(msg.deliveryState));
            return;
        }

        boolean isActive = t.transferId.equals(activeVoiceTransferId);
        vh.btnPlayPause.setImageResource((isActive && voicePlaying) ? R.drawable.ic_pause : R.drawable.ic_play);
        vh.progress.setProgress(isActive ? activeVoiceProgressPct : 0);

        boolean playable = (t.isOutgoing || DnovaConstants.FILE_STATUS_COMPLETED.equals(t.status))
                && t.localUriOrPath != null;
        vh.btnPlayPause.setEnabled(playable);
        vh.btnPlayPause.setAlpha(playable ? 1.0f : 0.45f);
        vh.btnPlayPause.setOnClickListener(v -> {
            if (playable) {
                listener.onToggleVoicePlay(t);
            }
        });

        int pct = t.totalBytes > 0 ? (int) Math.min(100, (t.bytesTransferred * 100L) / t.totalBytes) : 0;
        switch (t.status) {
            case DnovaConstants.FILE_STATUS_COMPLETED:
                vh.tvStatus.setText(t.checksumVerified ? "SHA-256 verified" : "Voice note");
                break;
            case DnovaConstants.FILE_STATUS_TRANSFERRING:
                vh.tvStatus.setText((t.isOutgoing ? "Sending " : "Receiving ") + pct + "%");
                break;
            case DnovaConstants.FILE_STATUS_OFFERED:
            case DnovaConstants.FILE_STATUS_AWAITING_ACCEPT:
                vh.tvStatus.setText("Preparing...");
                break;
            default:
                vh.tvStatus.setText("Transfer failed");
                break;
        }
    }

    private void bindCallVH(CallVH vh, MessageEntity msg) {
        vh.tvSummary.setText(msg.textBody);
        String transport = msg.transportUsed != null && !msg.transportUsed.isEmpty()
                ? " · " + msg.transportUsed : "";
        vh.tvMeta.setText(TimeFormatter.formatChatTime(msg.timestampMs) + transport);
    }

    private void bindFileVH(FileVH vh, MessageEntity msg) {
        vh.container.setGravity(msg.isOutgoing ? Gravity.END : Gravity.START);
        vh.tvTime.setText(TimeFormatter.formatChatTime(msg.timestampMs));

        FileTransferEntity t = msg.fileTransferId != null ? transferMap.get(msg.fileTransferId) : null;
        if (t == null) {
            vh.ivImagePreview.setVisibility(View.GONE);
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

        boolean canShowImage = t.mimeType.startsWith("image/")
                && t.localUriOrPath != null
                && (t.isOutgoing || DnovaConstants.FILE_STATUS_COMPLETED.equals(t.status));
        if (canShowImage) {
            bindImageThumbnail(vh.ivImagePreview, t);
        } else {
            vh.ivImagePreview.setTag(null);
            vh.ivImagePreview.setVisibility(View.GONE);
        }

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
                vh.btnPrimary.setVisibility(View.VISIBLE);
                vh.btnPrimary.setText("Open");
                vh.btnPrimary.setOnClickListener(v -> listener.onOpenFile(t));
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

    private void bindImageThumbnail(ImageView imageView, FileTransferEntity t) {
        imageView.setTag(t.transferId);
        imageView.setOnClickListener(v -> listener.onOpenFile(t));

        Bitmap cached = thumbnailCache.get(t.transferId);
        if (cached != null && !cached.isRecycled()) {
            imageView.setImageBitmap(cached);
            imageView.setVisibility(View.VISIBLE);
            return;
        }

        imageView.setVisibility(View.GONE);
        Context appContext = imageView.getContext().getApplicationContext();
        String pathOrUri = t.localUriOrPath;
        String id = t.transferId;
        thumbExecutor.execute(() -> {
            Bitmap bmp = decodeScaledBitmap(appContext, pathOrUri, 540);
            if (bmp != null) {
                thumbnailCache.put(id, bmp);
                mainHandler.post(() -> {
                    if (id.equals(imageView.getTag())) {
                        imageView.setImageBitmap(bmp);
                        imageView.setVisibility(View.VISIBLE);
                    }
                });
            }
        });
    }

    private static Bitmap decodeScaledBitmap(Context context, String pathOrUri, int maxDimPx) {
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            if (pathOrUri.startsWith("content://") || pathOrUri.startsWith("file://")) {
                try (InputStream is = context.getContentResolver().openInputStream(Uri.parse(pathOrUri))) {
                    if (is == null) return null;
                    BitmapFactory.decodeStream(is, null, bounds);
                }
            } else {
                File f = new File(pathOrUri);
                if (!f.exists()) return null;
                BitmapFactory.decodeFile(f.getAbsolutePath(), bounds);
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                return null;
            }
            int sample = 1;
            int maxSrc = Math.max(bounds.outWidth, bounds.outHeight);
            while (maxSrc / sample > maxDimPx) {
                sample *= 2;
            }
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            if (pathOrUri.startsWith("content://") || pathOrUri.startsWith("file://")) {
                try (InputStream is = context.getContentResolver().openInputStream(Uri.parse(pathOrUri))) {
                    if (is == null) return null;
                    return BitmapFactory.decodeStream(is, null, opts);
                }
            } else {
                return BitmapFactory.decodeFile(pathOrUri, opts);
            }
        } catch (Throwable ignored) {
            return null;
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

    static class VoiceVH extends RecyclerView.ViewHolder {
        final LinearLayout container;
        final ImageButton btnPlayPause;
        final ProgressBar progress;
        final TextView tvDuration;
        final TextView tvStatus;
        final TextView tvTime;

        VoiceVH(@NonNull View v) {
            super(v);
            container = v.findViewById(R.id.voiceBubbleContainer);
            btnPlayPause = v.findViewById(R.id.btnVoicePlayPause);
            progress = v.findViewById(R.id.progressVoicePlay);
            tvDuration = v.findViewById(R.id.tvVoiceDuration);
            tvStatus = v.findViewById(R.id.tvVoiceStatus);
            tvTime = v.findViewById(R.id.tvMsgTime);
        }
    }

    static class CallVH extends RecyclerView.ViewHolder {
        final TextView tvSummary;
        final TextView tvMeta;

        CallVH(@NonNull View v) {
            super(v);
            tvSummary = v.findViewById(R.id.tvCallSummary);
            tvMeta = v.findViewById(R.id.tvCallMeta);
        }
    }

    static class FileVH extends RecyclerView.ViewHolder {
        final LinearLayout container;
        final ImageView ivImagePreview;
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
            ivImagePreview = v.findViewById(R.id.ivFileImagePreview);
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
