package com.example.dnova.data.repository;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.StatFs;
import android.provider.OpenableColumns;

import androidx.lifecycle.LiveData;

import com.example.dnova.BuildConfig;
import com.example.dnova.core.AppExecutors;
import com.example.dnova.core.DnovaConstants;
import com.example.dnova.core.SafeLogger;
import com.example.dnova.core.UsernameValidator;
import com.example.dnova.data.db.DnovaDatabase;
import com.example.dnova.data.db.entity.FileTransferEntity;
import com.example.dnova.data.db.entity.LocalIdentityEntity;
import com.example.dnova.network.transport.P2pPayload;
import com.example.dnova.network.transport.PeerConnectionManager;
import com.example.dnova.network.transport.PeerSession;
import com.example.dnova.security.DeviceIdentityCrypto;
import com.example.dnova.ui.common.NotificationHelper;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Direct peer-to-peer streaming file transfer engine over the shared encrypted TCP session.
 * - Uses SAF content URIs for outbound files (never requests broad external storage permission)
 * - Streams bounded 32 KiB chunks (never loads large files into RAM)
 * - Requires explicit recipient acceptance
 * - Writes to a temporary .part file and renames atomically ONLY after SHA-256 verification succeeds
 * - Cleans up partial temp files on cancel, error, or disconnect
 * - Sanitizes filenames strictly to prevent path traversal
 */
public class FileTransferRepository implements PeerConnectionManager.PayloadHandler {

    public static final class SelectedFileMetadata {
        public final Uri uri;
        public final String safeFileName;
        public final String mimeType;
        public final long sizeBytes;

        public SelectedFileMetadata(Uri uri, String safeFileName, String mimeType, long sizeBytes) {
            this.uri = uri;
            this.safeFileName = safeFileName;
            this.mimeType = mimeType;
            this.sizeBytes = sizeBytes;
        }
    }

    private static final class ActiveReceiveState {
        final FileTransferEntity entity;
        final File partialFile;
        final File finalFile;
        final BufferedOutputStream outputStream;
        final MessageDigest sha256;
        int expectedChunkIndex = 0;
        long bytesWritten = 0L;
        long startedAtMs = System.currentTimeMillis();
        long lastUiUpdateMs = 0L;

        ActiveReceiveState(FileTransferEntity entity, File partialFile, File finalFile,
                           BufferedOutputStream outputStream, MessageDigest sha256) {
            this.entity = entity;
            this.partialFile = partialFile;
            this.finalFile = finalFile;
            this.outputStream = outputStream;
            this.sha256 = sha256;
        }
    }

    private final Context context;
    private final DnovaDatabase db;
    private final PeerConnectionManager connectionManager;
    private final MessagingRepository messagingRepository;
    private final AppExecutors executors;
    private final NotificationHelper notificationHelper;

    private final ConcurrentHashMap<String, ActiveReceiveState> activeReceives = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, AtomicBoolean> activeSendCancelFlags = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Long> voiceNoteDurationsMs = new ConcurrentHashMap<>();

    public FileTransferRepository(Context context,
                                  DnovaDatabase db,
                                  PeerConnectionManager connectionManager,
                                  MessagingRepository messagingRepository,
                                  AppExecutors executors,
                                  NotificationHelper notificationHelper) {
        this.context = context.getApplicationContext();
        this.db = db;
        this.connectionManager = connectionManager;
        this.messagingRepository = messagingRepository;
        this.executors = executors;
        this.notificationHelper = notificationHelper;
        this.connectionManager.addPayloadHandler(this);
    }

    public LiveData<List<FileTransferEntity>> observeAllTransfers() {
        return db.fileTransferDao().observeAll();
    }

    public LiveData<List<FileTransferEntity>> observeTransfersForPeer(String peerKey) {
        return db.fileTransferDao().observeForPeer(peerKey);
    }

    public LiveData<List<FileTransferEntity>> observePendingIncoming() {
        return db.fileTransferDao().observePendingIncoming();
    }

    public SelectedFileMetadata inspectSafUri(Uri uri) {
        String rawName = "file.bin";
        long size = -1L;
        try (Cursor c = context.getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int nameIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                int sizeIdx = c.getColumnIndex(OpenableColumns.SIZE);
                if (nameIdx >= 0 && !c.isNull(nameIdx)) {
                    rawName = c.getString(nameIdx);
                }
                if (sizeIdx >= 0 && !c.isNull(sizeIdx)) {
                    size = c.getLong(sizeIdx);
                }
            }
        } catch (Exception ignored) {
        }
        String mime = context.getContentResolver().getType(uri);
        if (mime == null || mime.isEmpty()) {
            mime = "application/octet-stream";
        }
        return new SelectedFileMetadata(uri, sanitizeFileName(rawName), mime, Math.max(0L, size));
    }

    public static String sanitizeFileName(String rawName) {
        if (rawName == null || rawName.trim().isEmpty()) {
            return "file.bin";
        }
        // Strip path separators & traversal segments
        String name = rawName.replace('\\', '/');
        int slash = name.lastIndexOf('/');
        if (slash >= 0) {
            name = name.substring(slash + 1);
        }
        name = name.replaceAll("\\.\\.+", "_");
        name = name.replaceAll("[^A-Za-z0-9._\\- ()]", "_").trim();
        while (name.startsWith(".")) {
            name = name.substring(1);
        }
        if (name.isEmpty()) {
            name = "file.bin";
        }
        if (name.length() > 120) {
            name = name.substring(0, 120);
        }
        return name;
    }

    public long getAvailableStorageBytes() {
        File dir = getTransfersDir();
        StatFs stat = new StatFs(dir.getAbsolutePath());
        return stat.getAvailableBytes();
    }

    public File getTransfersDir() {
        File dir = new File(context.getFilesDir(), "transfers");
        if (!dir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        return dir;
    }

    public long getTransfersFolderSizeBytes() {
        return computeDirSize(getTransfersDir());
    }

    public void clearCacheFiles(Runnable onDone) {
        executors.diskIO().execute(() -> {
            File cacheDir = context.getCacheDir();
            deleteChildren(cacheDir);
            if (onDone != null) {
                executors.mainThread().execute(onDone);
            }
        });
    }

    public void initiateFileOffer(String peerUsername, SelectedFileMetadata meta,
                                  IdentityRepository.Callback<FileTransferEntity> callback) {
        String peerKey = UsernameValidator.toKey(peerUsername);
        PeerSession session = connectionManager.getActiveSession(peerKey);
        if (session == null) {
            executors.mainThread().execute(() -> callback.onError("NOT_CONNECTED",
                    "Connect directly to @" + peerUsername + " over LAN or Wi-Fi Direct first."));
            return;
        }
        if (meta.sizeBytes <= 0) {
            executors.mainThread().execute(() -> callback.onError("EMPTY_FILE",
                    "Selected file is empty or unreadable."));
            return;
        }
        if (meta.sizeBytes > BuildConfig.MAX_FILE_TRANSFER_BYTES) {
            executors.mainThread().execute(() -> callback.onError("FILE_TOO_LARGE",
                    "File exceeds maximum configured transfer size (100 MB)."));
            return;
        }

        executors.p2pIO().execute(() -> {
            try {
                // Compute SHA-256 streaming without loading file into RAM
                String sha256 = computeUriSha256(meta.uri);
                LocalIdentityEntity me = db.localIdentityDao().getSync();
                String transferId = "xfer_" + UUID.randomUUID().toString().replace("-", "");
                long now = System.currentTimeMillis();

                FileTransferEntity entity = new FileTransferEntity();
                entity.transferId = transferId;
                entity.peerUsernameKey = peerKey;
                entity.peerUsername = peerUsername;
                entity.isOutgoing = true;
                entity.fileName = meta.safeFileName;
                entity.mimeType = meta.mimeType;
                entity.totalBytes = meta.sizeBytes;
                entity.bytesTransferred = 0L;
                entity.sha256Expected = sha256;
                entity.sha256Actual = sha256;
                entity.localUriOrPath = meta.uri.toString();
                entity.status = DnovaConstants.FILE_STATUS_OFFERED;
                entity.transportUsed = session.getTransportType();
                entity.createdAtMs = now;
                entity.updatedAtMs = now;

                db.fileTransferDao().upsert(entity);
                messagingRepository.insertFileMessagePlaceholder(
                        peerKey, peerUsername, me != null ? me.username : "Me",
                        true, transferId, meta.safeFileName, session.getTransportType());

                boolean sent = session.enqueue(P2pPayload.fileOffer(
                        transferId, meta.safeFileName, meta.mimeType, meta.sizeBytes, sha256));
                if (!sent) {
                    failTransfer(transferId, "Peer disconnected while sending offer.");
                    executors.mainThread().execute(() -> callback.onError("SEND_FAILED",
                            "Peer disconnected while sending file offer."));
                    return;
                }

                connectionManager.logDiagnostic("FILE", "INFO",
                        "Offered file '" + meta.safeFileName + "' (" + meta.sizeBytes + " B) to @" + peerUsername);
                executors.mainThread().execute(() -> callback.onSuccess(entity));
            } catch (Exception e) {
                SafeLogger.e("FileTransfer", "Failed to prepare file offer", e);
                executors.mainThread().execute(() -> callback.onError("IO_ERROR",
                        "Failed to read selected file: " + e.getMessage()));
            }
        });
    }

    /**
     * Streams a recorded voice message (.m4a) over the shared encrypted P2P session.
     * Uses the same SHA-256 verified chunked streaming with automatic acceptance on the peer.
     */
    public void sendVoiceNote(String peerUsername, File voiceFile, long durationMs,
                              IdentityRepository.Callback<FileTransferEntity> callback) {
        String peerKey = UsernameValidator.toKey(peerUsername);
        PeerSession session = connectionManager.getActiveSession(peerKey);
        if (session == null) {
            executors.mainThread().execute(() -> callback.onError("NOT_CONNECTED",
                    "Connect directly to @" + peerUsername + " over LAN or Wi-Fi Direct to send voice messages."));
            return;
        }
        if (voiceFile == null || !voiceFile.exists() || voiceFile.length() <= 0) {
            executors.mainThread().execute(() -> callback.onError("EMPTY_VOICE",
                    "Recorded voice note is empty."));
            return;
        }
        if (voiceFile.length() > DnovaConstants.MAX_VOICE_NOTE_BYTES) {
            executors.mainThread().execute(() -> callback.onError("VOICE_TOO_LARGE",
                    "Voice message exceeds 10 MB limit."));
            return;
        }

        executors.p2pIO().execute(() -> {
            try {
                File dir = getTransfersDir();
                File persistedFile = voiceFile.getParentFile() != null
                        && voiceFile.getParentFile().equals(dir)
                        ? voiceFile
                        : allocateUniqueFile(dir, sanitizeFileName(voiceFile.getName()));
                if (!persistedFile.equals(voiceFile)) {
                    copyFile(voiceFile, persistedFile);
                    //noinspection ResultOfMethodCallIgnored
                    voiceFile.delete();
                }

                String sha256 = computeFileSha256(persistedFile);
                LocalIdentityEntity me = db.localIdentityDao().getSync();
                String transferId = "voice_" + UUID.randomUUID().toString().replace("-", "");
                long now = System.currentTimeMillis();
                long size = persistedFile.length();
                String durLabel = formatDurationMs(durationMs);

                FileTransferEntity entity = new FileTransferEntity();
                entity.transferId = transferId;
                entity.peerUsernameKey = peerKey;
                entity.peerUsername = peerUsername;
                entity.isOutgoing = true;
                entity.fileName = persistedFile.getName();
                entity.mimeType = "audio/mp4";
                entity.totalBytes = size;
                entity.bytesTransferred = 0L;
                entity.sha256Expected = sha256;
                entity.sha256Actual = sha256;
                entity.localUriOrPath = persistedFile.getAbsolutePath();
                entity.status = DnovaConstants.FILE_STATUS_OFFERED;
                entity.transportUsed = session.getTransportType();
                entity.createdAtMs = now;
                entity.updatedAtMs = now;

                db.fileTransferDao().upsert(entity);
                messagingRepository.insertVoiceMessagePlaceholder(
                        peerKey, peerUsername, me != null ? me.username : "Me",
                        true, transferId, durLabel, session.getTransportType());

                boolean sent = session.enqueue(P2pPayload.fileOffer(
                        transferId, persistedFile.getName(), "audio/mp4", size, sha256, true, durationMs));
                if (!sent) {
                    failTransfer(transferId, "Peer disconnected while sending voice note.");
                    executors.mainThread().execute(() -> callback.onError("SEND_FAILED",
                            "Peer disconnected while sending voice note."));
                    return;
                }
                connectionManager.logDiagnostic("VOICE", "INFO",
                        "Sent voice note (" + durLabel + ", " + size + " B) to @" + peerUsername);
                executors.mainThread().execute(() -> callback.onSuccess(entity));
            } catch (Exception e) {
                SafeLogger.e("FileTransfer", "Failed to send voice note", e);
                executors.mainThread().execute(() -> callback.onError("IO_ERROR",
                        "Voice note error: " + e.getMessage()));
            }
        });
    }

    public void acceptIncomingTransfer(String transferId) {
        executors.p2pIO().execute(() -> {
            FileTransferEntity entity = db.fileTransferDao().getByIdSync(transferId);
            if (entity == null || entity.isOutgoing) {
                return;
            }
            PeerSession session = connectionManager.getActiveSession(entity.peerUsernameKey);
            if (session == null) {
                failTransfer(transferId, "Peer disconnected before transfer started.");
                return;
            }

            long freeBytes = getAvailableStorageBytes();
            if (entity.totalBytes + (4 * 1024 * 1024L) > freeBytes) {
                session.enqueue(P2pPayload.fileDecline(transferId, "Insufficient storage space on recipient."));
                failTransfer(transferId, "Insufficient storage space on this device.");
                return;
            }

            try {
                File dir = getTransfersDir();
                File partial = new File(dir, transferId + ".part");
                File finalFile = allocateUniqueFile(dir, sanitizeFileName(entity.fileName));
                BufferedOutputStream bos = new BufferedOutputStream(new FileOutputStream(partial));
                MessageDigest sha = MessageDigest.getInstance("SHA-256");

                entity.tempPartialPath = partial.getAbsolutePath();
                entity.status = DnovaConstants.FILE_STATUS_TRANSFERRING;
                entity.updatedAtMs = System.currentTimeMillis();
                db.fileTransferDao().upsert(entity);

                activeReceives.put(transferId, new ActiveReceiveState(entity, partial, finalFile, bos, sha));
                session.enqueue(P2pPayload.fileAccept(transferId));
                connectionManager.logDiagnostic("FILE", "INFO", "Accepted incoming file '" + entity.fileName + "'");
            } catch (Exception e) {
                SafeLogger.e("FileTransfer", "Failed to start incoming file stream", e);
                session.enqueue(P2pPayload.fileDecline(transferId, "Storage error on recipient."));
                failTransfer(transferId, "Storage error: " + e.getMessage());
            }
        });
    }

    public void declineIncomingTransfer(String transferId) {
        executors.diskIO().execute(() -> {
            FileTransferEntity entity = db.fileTransferDao().getByIdSync(transferId);
            if (entity == null) {
                return;
            }
            connectionManager.sendToPeer(entity.peerUsernameKey,
                    P2pPayload.fileDecline(transferId, "Declined by recipient"));
            db.fileTransferDao().updateStatus(
                    transferId, DnovaConstants.FILE_STATUS_DECLINED, "Declined", System.currentTimeMillis());
            messagingRepository.updateFileMessageState(transferId, DnovaConstants.DELIVERY_FAILED);
        });
    }

    public void cancelTransfer(String transferId) {
        executors.p2pIO().execute(() -> {
            AtomicBoolean flag = activeSendCancelFlags.remove(transferId);
            if (flag != null) {
                flag.set(true);
            }
            cleanupActiveReceive(transferId, true);

            FileTransferEntity entity = db.fileTransferDao().getByIdSync(transferId);
            if (entity != null) {
                connectionManager.sendToPeer(entity.peerUsernameKey,
                        P2pPayload.fileCancel(transferId, "Cancelled by user"));
                db.fileTransferDao().updateStatus(
                        transferId, DnovaConstants.FILE_STATUS_CANCELLED,
                        "Cancelled", System.currentTimeMillis());
                messagingRepository.updateFileMessageState(transferId, DnovaConstants.DELIVERY_FAILED);
            }
        });
    }

    public void retryOutgoingTransfer(String transferId, IdentityRepository.Callback<FileTransferEntity> callback) {
        executors.diskIO().execute(() -> {
            FileTransferEntity prev = db.fileTransferDao().getByIdSync(transferId);
            if (prev == null || !prev.isOutgoing || prev.localUriOrPath == null) {
                executors.mainThread().execute(() -> callback.onError("UNAVAILABLE",
                        "Original file URI is no longer available to retry."));
                return;
            }
            Uri uri = Uri.parse(prev.localUriOrPath);
            SelectedFileMetadata meta = new SelectedFileMetadata(uri, prev.fileName, prev.mimeType, prev.totalBytes);
            initiateFileOffer(prev.peerUsername, meta, callback);
        });
    }

    private void streamOutgoingFile(String transferId, PeerSession session) {
        executors.p2pIO().execute(() -> {
            FileTransferEntity entity = db.fileTransferDao().getByIdSync(transferId);
            if (entity == null || !entity.isOutgoing || entity.localUriOrPath == null) {
                return;
            }
            AtomicBoolean cancelled = new AtomicBoolean(false);
            activeSendCancelFlags.put(transferId, cancelled);

            long startedMs = System.currentTimeMillis();
            long sentBytes = 0L;
            long lastUpdateMs = 0L;
            int chunkIdx = 0;

            db.fileTransferDao().updateProgress(
                    transferId, 0L, 0L, DnovaConstants.FILE_STATUS_TRANSFERRING, startedMs);

            try (InputStream raw = openInputStreamForPathOrUri(entity.localUriOrPath);
                 BufferedInputStream bis = new BufferedInputStream(raw)) {

                if (raw == null) {
                    throw new IllegalStateException("Cannot open selected SAF file URI.");
                }

                byte[] buf = new byte[DnovaConstants.FILE_CHUNK_SIZE_BYTES];
                int read;
                while ((read = bis.read(buf)) != -1) {
                    if (cancelled.get()) {
                        return;
                    }
                    if (!session.isActive()) {
                        throw new IllegalStateException("Peer disconnected during transfer.");
                    }
                    byte[] slice = (read == buf.length) ? buf : java.util.Arrays.copyOf(buf, read);
                    String b64 = Base64.getEncoder().encodeToString(slice);
                    boolean ok = session.enqueueBlocking(P2pPayload.fileChunk(transferId, chunkIdx++, b64), 15_000L);
                    if (!ok) {
                        throw new IllegalStateException("Transfer backpressure timeout or disconnect.");
                    }
                    sentBytes += read;
                    long now = System.currentTimeMillis();
                    if (now - lastUpdateMs >= 250 || sentBytes >= entity.totalBytes) {
                        long elapsed = Math.max(1L, now - startedMs);
                        long speed = (sentBytes * 1000L) / elapsed;
                        db.fileTransferDao().updateProgress(
                                transferId, sentBytes, speed, DnovaConstants.FILE_STATUS_TRANSFERRING, now);
                        lastUpdateMs = now;
                    }
                }

                if (!cancelled.get()) {
                    session.enqueueBlocking(P2pPayload.fileComplete(transferId, entity.sha256Expected), 10_000L);
                    db.fileTransferDao().markCompleted(
                            transferId, entity.sha256Expected, true, entity.localUriOrPath, System.currentTimeMillis());
                    messagingRepository.updateFileMessageState(transferId, DnovaConstants.DELIVERY_SENT_TO_PEER);
                    connectionManager.logDiagnostic("FILE", "INFO",
                            "Completed sending '" + entity.fileName + "' (" + sentBytes + " B)");
                }
            } catch (Exception e) {
                if (!cancelled.get()) {
                    SafeLogger.e("FileTransfer", "Outgoing stream failed", e);
                    session.enqueue(P2pPayload.fileCancel(transferId, "Sender error"));
                    failTransfer(transferId, e.getMessage() != null ? e.getMessage() : "Transfer failed");
                }
            } finally {
                activeSendCancelFlags.remove(transferId);
            }
        });
    }

    @Override
    public void onPeerConnected(PeerSession session) {
        // Transfers are explicitly initiated by user; interrupted transfers restart cleanly.
    }

    @Override
    public void onPayload(PeerSession session, P2pPayload payload) {
        if (payload == null || payload.kind == null) {
            return;
        }
        switch (payload.kind) {
            case P2pPayload.KIND_FILE_OFFER:
                handleIncomingOffer(session, payload);
                break;
            case P2pPayload.KIND_FILE_ACCEPT:
                if (payload.transferId != null) {
                    streamOutgoingFile(payload.transferId, session);
                }
                break;
            case P2pPayload.KIND_FILE_DECLINE:
                if (payload.transferId != null) {
                    executors.diskIO().execute(() -> {
                        db.fileTransferDao().updateStatus(
                                payload.transferId, DnovaConstants.FILE_STATUS_DECLINED,
                                payload.reason != null ? payload.reason : "Declined by peer",
                                System.currentTimeMillis());
                        messagingRepository.updateFileMessageState(payload.transferId, DnovaConstants.DELIVERY_FAILED);
                    });
                }
                break;
            case P2pPayload.KIND_FILE_CHUNK:
                handleIncomingChunk(session, payload);
                break;
            case P2pPayload.KIND_FILE_COMPLETE:
                handleIncomingComplete(session, payload);
                break;
            case P2pPayload.KIND_FILE_CANCEL:
                if (payload.transferId != null) {
                    AtomicBoolean flag = activeSendCancelFlags.remove(payload.transferId);
                    if (flag != null) {
                        flag.set(true);
                    }
                    cleanupActiveReceive(payload.transferId, true);
                    executors.diskIO().execute(() -> {
                        db.fileTransferDao().updateStatus(
                                payload.transferId, DnovaConstants.FILE_STATUS_CANCELLED,
                                payload.reason != null ? payload.reason : "Cancelled by peer",
                                System.currentTimeMillis());
                        messagingRepository.updateFileMessageState(payload.transferId, DnovaConstants.DELIVERY_FAILED);
                    });
                }
                break;
            default:
                break;
        }
    }

    private void handleIncomingOffer(PeerSession session, P2pPayload payload) {
        if (payload.transferId == null || payload.fileName == null || payload.totalBytes <= 0) {
            return;
        }
        if (payload.totalBytes > BuildConfig.MAX_FILE_TRANSFER_BYTES) {
            session.enqueue(P2pPayload.fileDecline(payload.transferId, "File exceeds max allowed size (100 MB)."));
            return;
        }
        executors.diskIO().execute(() -> {
            if (db.fileTransferDao().getByIdSync(payload.transferId) != null) {
                return; // Deduplicate duplicate transfer IDs
            }
            String safeName = sanitizeFileName(payload.fileName);
            long now = System.currentTimeMillis();
            boolean isVoice = payload.isVoiceNote && payload.totalBytes <= DnovaConstants.MAX_VOICE_NOTE_BYTES;

            FileTransferEntity entity = new FileTransferEntity();
            entity.transferId = payload.transferId;
            entity.peerUsernameKey = session.getPeerUsernameKey();
            entity.peerUsername = session.getPeerUsername();
            entity.isOutgoing = false;
            entity.fileName = safeName;
            entity.mimeType = payload.mimeType != null ? payload.mimeType : "application/octet-stream";
            entity.totalBytes = payload.totalBytes;
            entity.bytesTransferred = 0L;
            entity.sha256Expected = payload.sha256;
            entity.status = DnovaConstants.FILE_STATUS_AWAITING_ACCEPT;
            entity.transportUsed = session.getTransportType();
            entity.createdAtMs = now;
            entity.updatedAtMs = now;

            db.fileTransferDao().upsert(entity);
            if (isVoice) {
                voiceNoteDurationsMs.put(payload.transferId, payload.durationMs);
                messagingRepository.insertVoiceMessagePlaceholder(
                        session.getPeerUsernameKey(), session.getPeerUsername(),
                        session.getPeerUsername(), false, payload.transferId,
                        formatDurationMs(payload.durationMs), session.getTransportType());
                acceptIncomingTransfer(payload.transferId);
            } else {
                messagingRepository.insertFileMessagePlaceholder(
                        session.getPeerUsernameKey(), session.getPeerUsername(),
                        session.getPeerUsername(), false, payload.transferId, safeName,
                        session.getTransportType());
                notificationHelper.showIncomingFileOffer(session.getPeerUsername(), safeName, payload.totalBytes);
            }
        });
    }

    private void handleIncomingChunk(PeerSession session, P2pPayload payload) {
        if (payload.transferId == null || payload.chunkDataBase64 == null) {
            return;
        }
        ActiveReceiveState state = activeReceives.get(payload.transferId);
        if (state == null) {
            return;
        }
        try {
            if (payload.chunkIndex != state.expectedChunkIndex) {
                throw new IllegalStateException("Corrupt or out-of-order chunk index.");
            }
            byte[] chunk = Base64.getDecoder().decode(payload.chunkDataBase64);
            if (state.bytesWritten + chunk.length > state.entity.totalBytes) {
                throw new IllegalStateException("Received bytes exceed declared file size.");
            }
            state.outputStream.write(chunk);
            state.sha256.update(chunk);
            state.bytesWritten += chunk.length;
            state.expectedChunkIndex++;

            long now = System.currentTimeMillis();
            if (now - state.lastUiUpdateMs >= 250 || state.bytesWritten >= state.entity.totalBytes) {
                long elapsed = Math.max(1L, now - state.startedAtMs);
                long speed = (state.bytesWritten * 1000L) / elapsed;
                db.fileTransferDao().updateProgress(
                        payload.transferId, state.bytesWritten, speed,
                        DnovaConstants.FILE_STATUS_TRANSFERRING, now);
                state.lastUiUpdateMs = now;
            }
        } catch (Exception e) {
            SafeLogger.e("FileTransfer", "Chunk processing error", e);
            cleanupActiveReceive(payload.transferId, true);
            session.enqueue(P2pPayload.fileCancel(payload.transferId, "Corrupt chunk received"));
            failTransfer(payload.transferId, "Corrupt chunk: " + e.getMessage());
        }
    }

    private void handleIncomingComplete(PeerSession session, P2pPayload payload) {
        if (payload.transferId == null) {
            return;
        }
        ActiveReceiveState state = activeReceives.remove(payload.transferId);
        if (state == null) {
            return;
        }
        try {
            state.outputStream.flush();
            state.outputStream.close();

            String actualSha = DeviceIdentityCrypto.bytesToHex(state.sha256.digest());
            String expectedSha = payload.sha256 != null ? payload.sha256 : state.entity.sha256Expected;
            boolean verified = expectedSha != null && expectedSha.equalsIgnoreCase(actualSha)
                    && state.bytesWritten == state.entity.totalBytes;

            if (!verified) {
                //noinspection ResultOfMethodCallIgnored
                state.partialFile.delete();
                failTransfer(payload.transferId, "SHA-256 checksum verification failed; partial file removed.");
                connectionManager.logDiagnostic("FILE", "ERROR",
                        "SHA-256 mismatch for '" + state.entity.fileName + "'");
                return;
            }

            if (!state.partialFile.renameTo(state.finalFile)) {
                //noinspection ResultOfMethodCallIgnored
                state.partialFile.delete();
                failTransfer(payload.transferId, "Failed to finalize verified file.");
                return;
            }

            db.fileTransferDao().markCompleted(
                    payload.transferId, actualSha, true,
                    state.finalFile.getAbsolutePath(), System.currentTimeMillis());
            messagingRepository.updateFileMessageState(payload.transferId, DnovaConstants.DELIVERY_SENT_TO_PEER);
            Long voiceDur = voiceNoteDurationsMs.remove(payload.transferId);
            if (voiceDur != null && !messagingRepository.isChatOpenForPeer(state.entity.peerUsernameKey)) {
                notificationHelper.showIncomingMessage(
                        state.entity.peerUsername,
                        state.entity.peerUsernameKey,
                        "Voice message (" + formatDurationMs(voiceDur) + ")");
            }
            connectionManager.logDiagnostic("FILE", "INFO",
                    "Received & SHA-256 verified '" + state.finalFile.getName() + "'");
        } catch (Exception e) {
            //noinspection ResultOfMethodCallIgnored
            state.partialFile.delete();
            failTransfer(payload.transferId, "Finalize error: " + e.getMessage());
        }
    }

    @Override
    public void onPeerDisconnected(String peerUsernameKey, String reason) {
        // Clean up any in-flight partial receives from this peer
        for (String id : activeReceives.keySet()) {
            ActiveReceiveState state = activeReceives.get(id);
            if (state != null && peerUsernameKey.equals(state.entity.peerUsernameKey)) {
                cleanupActiveReceive(id, true);
                failTransfer(id, "Disconnected during transfer (restart to retry).");
            }
        }
    }

    private void cleanupActiveReceive(String transferId, boolean deletePartial) {
        ActiveReceiveState state = activeReceives.remove(transferId);
        if (state != null) {
            try {
                state.outputStream.close();
            } catch (Exception ignored) {
            }
            if (deletePartial && state.partialFile.exists()) {
                //noinspection ResultOfMethodCallIgnored
                state.partialFile.delete();
            }
        }
    }

    private void failTransfer(String transferId, String reason) {
        executors.diskIO().execute(() -> {
            db.fileTransferDao().updateStatus(
                    transferId, DnovaConstants.FILE_STATUS_FAILED, reason, System.currentTimeMillis());
            messagingRepository.updateFileMessageState(transferId, DnovaConstants.DELIVERY_FAILED);
        });
    }

    private InputStream openInputStreamForPathOrUri(String uriOrPath) throws Exception {
        if (uriOrPath.startsWith("/")) {
            return new FileInputStream(new File(uriOrPath));
        }
        if (uriOrPath.startsWith("file://")) {
            String path = Uri.parse(uriOrPath).getPath();
            if (path != null) {
                return new FileInputStream(new File(path));
            }
        }
        InputStream is = context.getContentResolver().openInputStream(Uri.parse(uriOrPath));
        if (is == null) {
            throw new IllegalStateException("Unable to open stream for " + uriOrPath);
        }
        return is;
    }

    private String computeFileSha256(File file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream is = new FileInputStream(file)) {
            byte[] buf = new byte[DnovaConstants.FILE_CHUNK_SIZE_BYTES];
            int n;
            while ((n = is.read(buf)) != -1) {
                digest.update(buf, 0, n);
            }
        }
        return DeviceIdentityCrypto.bytesToHex(digest.digest());
    }

    private static void copyFile(File src, File dst) throws Exception {
        try (InputStream in = new FileInputStream(src);
             FileOutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[16_384];
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
        }
    }

    public static String formatDurationMs(long durationMs) {
        long totalSec = Math.max(0L, durationMs / 1000L);
        long mins = totalSec / 60L;
        long secs = totalSec % 60L;
        return String.format(Locale.US, "%d:%02d", mins, secs);
    }

    private String computeUriSha256(Uri uri) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream is = context.getContentResolver().openInputStream(uri)) {
            if (is == null) {
                throw new IllegalStateException("Unable to read URI for SHA-256 checksum.");
            }
            byte[] buf = new byte[DnovaConstants.FILE_CHUNK_SIZE_BYTES];
            int n;
            while ((n = is.read(buf)) != -1) {
                digest.update(buf, 0, n);
            }
        }
        return DeviceIdentityCrypto.bytesToHex(digest.digest());
    }

    private static File allocateUniqueFile(File dir, String safeName) {
        File candidate = new File(dir, safeName);
        if (!candidate.exists()) {
            return candidate;
        }
        int dot = safeName.lastIndexOf('.');
        String base = dot > 0 ? safeName.substring(0, dot) : safeName;
        String ext = dot > 0 ? safeName.substring(dot) : "";
        for (int i = 1; i < 1000; i++) {
            File next = new File(dir, base + " (" + i + ")" + ext);
            if (!next.exists()) {
                return next;
            }
        }
        return new File(dir, System.currentTimeMillis() + "_" + safeName);
    }

    private static long computeDirSize(File dir) {
        if (dir == null || !dir.exists()) return 0L;
        long total = 0L;
        File[] files = dir.listFiles();
        if (files != null) {
            for (File f : files) {
                total += f.isDirectory() ? computeDirSize(f) : f.length();
            }
        }
        return total;
    }

    private static void deleteChildren(File dir) {
        if (dir == null || !dir.exists()) return;
        File[] files = dir.listFiles();
        if (files != null) {
            for (File f : files) {
                if (f.isDirectory()) {
                    deleteChildren(f);
                }
                //noinspection ResultOfMethodCallIgnored
                f.delete();
            }
        }
    }
}
