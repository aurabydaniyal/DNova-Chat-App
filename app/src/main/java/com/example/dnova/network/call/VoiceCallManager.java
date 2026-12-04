package com.example.dnova.network.call;

import android.content.Context;
import android.content.Intent;
import android.media.Ringtone;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.os.VibrationEffect;
import android.os.Vibrator;

import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import com.example.dnova.core.AppExecutors;
import com.example.dnova.core.DnovaConstants;
import com.example.dnova.core.PermissionHelper;
import com.example.dnova.core.SafeLogger;
import com.example.dnova.core.UsernameValidator;
import com.example.dnova.data.repository.MessagingRepository;
import com.example.dnova.network.transport.P2pPayload;
import com.example.dnova.network.transport.PeerConnectionManager;
import com.example.dnova.network.transport.PeerSession;
import com.example.dnova.security.PeerCryptoHandshake;
import com.example.dnova.ui.call.VoiceCallActivity;
import com.example.dnova.ui.common.NotificationHelper;

import java.net.InetAddress;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Orchestrates encrypted P2P voice call signaling (over PeerSession TCP) and real-time audio
 * streaming (over VoiceCallEngine UDP + automatic encrypted TCP fallback).
 * Always identifies peers by their authoritative verified @username.
 */
public class VoiceCallManager implements PeerConnectionManager.PayloadHandler {

    public enum Status {
        IDLE,
        OUTGOING_RINGING,
        INCOMING_RINGING,
        CONNECTING,
        ACTIVE,
        ENDED
    }

    public static final class CallUiState {
        public final Status status;
        public final String callId;
        public final String peerUsername;
        public final String peerUsernameKey;
        public final String peerFingerprint;
        public final boolean isOutgoing;
        public final boolean muted;
        public final boolean peerMuted;
        public final boolean speakerOn;
        public final long connectedAtMs;
        public final String transportLabel;
        public final String detailMessage;

        public CallUiState(Status status, String callId, String peerUsername,
                           String peerUsernameKey, String peerFingerprint,
                           boolean isOutgoing, boolean muted, boolean peerMuted,
                           boolean speakerOn, long connectedAtMs,
                           String transportLabel, String detailMessage) {
            this.status = status;
            this.callId = callId;
            this.peerUsername = peerUsername;
            this.peerUsernameKey = peerUsernameKey;
            this.peerFingerprint = peerFingerprint;
            this.isOutgoing = isOutgoing;
            this.muted = muted;
            this.peerMuted = peerMuted;
            this.speakerOn = speakerOn;
            this.connectedAtMs = connectedAtMs;
            this.transportLabel = transportLabel;
            this.detailMessage = detailMessage;
        }

        public static CallUiState idle() {
            return new CallUiState(Status.IDLE, null, "", "", "", false, false, false,
                    false, 0L, "", "");
        }
    }

    private final Context context;
    private final PeerConnectionManager connectionManager;
    private final MessagingRepository messagingRepository;
    private final AppExecutors executors;
    private final NotificationHelper notificationHelper;
    private final VoiceCallEngine engine;

    private final MutableLiveData<CallUiState> callStateLive = new MutableLiveData<>(CallUiState.idle());
    private final Object lock = new Object();

    private Status status = Status.IDLE;
    private String currentCallId;
    private String peerUsername;
    private String peerUsernameKey;
    private String peerFingerprint;
    private boolean isOutgoing;
    private boolean muted;
    private boolean peerMuted;
    private boolean speakerOn;
    private long connectedAtMs;
    private int remoteUdpPort;
    private InetAddress remoteAddress;
    private String transportLabel = "UDP · AES-256-GCM";
    private ScheduledFuture<?> ringTimeoutFuture;
    private Ringtone incomingRingtone;

    public VoiceCallManager(Context context,
                            PeerConnectionManager connectionManager,
                            MessagingRepository messagingRepository,
                            AppExecutors executors,
                            NotificationHelper notificationHelper) {
        this.context = context.getApplicationContext();
        this.connectionManager = connectionManager;
        this.messagingRepository = messagingRepository;
        this.executors = executors;
        this.notificationHelper = notificationHelper;
        this.engine = new VoiceCallEngine(this.context);
        this.connectionManager.addPayloadHandler(this);
    }

    public LiveData<CallUiState> observeCallState() {
        return callStateLive;
    }

    public boolean startOutgoingCall(String targetUsername) {
        String key = UsernameValidator.toKey(targetUsername);
        PeerSession session = connectionManager.getActiveSession(key);
        if (session == null || !session.isActive()) {
            return false;
        }
        synchronized (lock) {
            if (status != Status.IDLE && status != Status.ENDED) {
                return false;
            }
            try {
                int localUdpPort = engine.prepareUdpSocket();
                this.status = Status.OUTGOING_RINGING;
                this.currentCallId = "call_" + UUID.randomUUID().toString().replace("-", "");
                this.peerUsername = session.getPeerUsername();
                this.peerUsernameKey = key;
                this.peerFingerprint = session.getPeerFingerprint();
                this.isOutgoing = true;
                this.muted = false;
                this.peerMuted = false;
                this.speakerOn = false;
                this.connectedAtMs = 0L;
                this.remoteUdpPort = 0;
                this.remoteAddress = session.getRemoteInetAddress();
                this.transportLabel = "UDP · AES-256-GCM";

                session.enqueue(P2pPayload.callInvite(currentCallId, localUdpPort));
                scheduleRingTimeout(currentCallId);
                publishState("Calling @" + peerUsername + "...");
                connectionManager.logDiagnostic("CALL", "INFO",
                        "Started outgoing encrypted voice call to @" + peerUsername);
                launchCallScreen();
                return true;
            } catch (Exception e) {
                SafeLogger.e("VoiceCallMgr", "Failed to start outgoing call", e);
                engine.stop();
                status = Status.IDLE;
                publishState("");
                return false;
            }
        }
    }

    public void acceptIncomingCall() {
        synchronized (lock) {
            if (status != Status.INCOMING_RINGING || currentCallId == null) {
                return;
            }
            if (!PermissionHelper.hasAudioPermission(context)) {
                return;
            }
            stopIncomingAlert();
            cancelRingTimeout();
            PeerSession session = connectionManager.getActiveSession(peerUsernameKey);
            if (session == null || !session.isActive()) {
                finishCallInternal("Peer disconnected", true);
                return;
            }
            try {
                int localUdpPort = engine.prepareUdpSocket();
                this.status = Status.CONNECTING;
                publishState("Establishing AES-256-GCM audio stream...");
                session.enqueue(P2pPayload.callAccept(currentCallId, localUdpPort));
                startMediaStreamLocked(session);
            } catch (Exception e) {
                SafeLogger.e("VoiceCallMgr", "Failed to accept call", e);
                session.enqueue(P2pPayload.callEnd(currentCallId, "Audio init failed", 0));
                finishCallInternal("Audio error: " + e.getMessage(), true);
            }
        }
    }

    public void rejectIncomingCall() {
        synchronized (lock) {
            if (status != Status.INCOMING_RINGING || currentCallId == null) {
                return;
            }
            stopIncomingAlert();
            cancelRingTimeout();
            connectionManager.sendToPeer(peerUsernameKey,
                    P2pPayload.callReject(currentCallId, "Declined"));
            messagingRepository.insertCallLogMessage(
                    peerUsernameKey, peerUsername, false, "Declined voice call", "P2P");
            finishCallInternal("Call declined", false);
        }
    }

    public void endActiveCall() {
        synchronized (lock) {
            if (status == Status.IDLE || status == Status.ENDED) {
                return;
            }
            stopIncomingAlert();
            cancelRingTimeout();
            long durationSec = connectedAtMs > 0
                    ? Math.max(1L, (System.currentTimeMillis() - connectedAtMs) / 1000L)
                    : 0L;
            if (peerUsernameKey != null && currentCallId != null) {
                connectionManager.sendToPeer(peerUsernameKey,
                        P2pPayload.callEnd(currentCallId, "Ended", durationSec));
            }
            String summary = durationSec > 0
                    ? "Voice call · " + formatDurationSec(durationSec)
                    : (isOutgoing ? "Cancelled voice call" : "Missed voice call");
            if (peerUsernameKey != null && peerUsername != null) {
                messagingRepository.insertCallLogMessage(
                        peerUsernameKey, peerUsername, isOutgoing, summary, transportLabel);
            }
            finishCallInternal(durationSec > 0
                    ? "Call ended (" + formatDurationSec(durationSec) + ")"
                    : "Call ended", false);
        }
    }

    public void toggleMute() {
        synchronized (lock) {
            if (status != Status.ACTIVE && status != Status.CONNECTING && status != Status.OUTGOING_RINGING) {
                return;
            }
            muted = !muted;
            engine.setMuted(muted);
            if (peerUsernameKey != null && currentCallId != null) {
                connectionManager.sendToPeer(peerUsernameKey, P2pPayload.callMute(currentCallId, muted));
            }
            publishState(currentDetail());
        }
    }

    public void toggleSpeaker() {
        synchronized (lock) {
            speakerOn = !speakerOn;
            engine.setSpeakerOn(speakerOn);
            publishState(currentDetail());
        }
    }

    public void resetToIdleIfEnded() {
        synchronized (lock) {
            if (status == Status.ENDED) {
                status = Status.IDLE;
                callStateLive.postValue(CallUiState.idle());
            }
        }
    }

    @Override
    public void onPeerConnected(PeerSession session) {
        // Calls are initiated explicitly by the user inside an active session
    }

    @Override
    public void onPayload(PeerSession session, P2pPayload payload) {
        if (payload == null || payload.kind == null) {
            return;
        }
        switch (payload.kind) {
            case P2pPayload.KIND_CALL_INVITE:
                handleIncomingInvite(session, payload);
                break;
            case P2pPayload.KIND_CALL_RINGING:
                synchronized (lock) {
                    if (status == Status.OUTGOING_RINGING && matchesCall(payload.callId)) {
                        publishState("Ringing @" + peerUsername + "...");
                    }
                }
                break;
            case P2pPayload.KIND_CALL_ACCEPT:
                handleRemoteAccept(session, payload);
                break;
            case P2pPayload.KIND_CALL_REJECT:
                synchronized (lock) {
                    if (matchesCall(payload.callId)) {
                        stopIncomingAlert();
                        cancelRingTimeout();
                        messagingRepository.insertCallLogMessage(
                                peerUsernameKey, peerUsername, isOutgoing, "Declined voice call", "P2P");
                        finishCallInternal("@" + peerUsername + " declined the call", true);
                    }
                }
                break;
            case P2pPayload.KIND_CALL_END:
                synchronized (lock) {
                    if (matchesCall(payload.callId)) {
                        stopIncomingAlert();
                        cancelRingTimeout();
                        long dur = connectedAtMs > 0
                                ? Math.max(1L, (System.currentTimeMillis() - connectedAtMs) / 1000L)
                                : payload.durationSec;
                        String summary = dur > 0
                                ? "Voice call · " + formatDurationSec(dur)
                                : (isOutgoing ? "No answer" : "Missed voice call");
                        messagingRepository.insertCallLogMessage(
                                peerUsernameKey, peerUsername, isOutgoing, summary, transportLabel);
                        finishCallInternal(dur > 0
                                ? "Call ended (" + formatDurationSec(dur) + ")"
                                : "Call ended", true);
                    }
                }
                break;
            case P2pPayload.KIND_CALL_MUTE:
                synchronized (lock) {
                    if (matchesCall(payload.callId)) {
                        peerMuted = payload.muted;
                        publishState(currentDetail());
                    }
                }
                break;
            case P2pPayload.KIND_CALL_AUDIO:
                if (matchesCall(payload.callId)) {
                    engine.onTcpAudioFrame(payload.audioDataBase64);
                }
                break;
            default:
                break;
        }
    }

    @Override
    public void onPeerDisconnected(String disconnectedPeerKey, String reason) {
        synchronized (lock) {
            if (status != Status.IDLE && status != Status.ENDED
                    && disconnectedPeerKey != null
                    && disconnectedPeerKey.equals(peerUsernameKey)) {
                stopIncomingAlert();
                cancelRingTimeout();
                long dur = connectedAtMs > 0
                        ? Math.max(1L, (System.currentTimeMillis() - connectedAtMs) / 1000L)
                        : 0L;
                String summary = dur > 0
                        ? "Voice call · " + formatDurationSec(dur)
                        : "Call disconnected";
                messagingRepository.insertCallLogMessage(
                        peerUsernameKey, peerUsername, isOutgoing, summary, transportLabel);
                finishCallInternal("Peer disconnected", true);
            }
        }
    }

    private void handleIncomingInvite(PeerSession session, P2pPayload payload) {
        if (payload.callId == null) return;
        synchronized (lock) {
            if (status != Status.IDLE && status != Status.ENDED) {
                session.enqueue(P2pPayload.callReject(payload.callId, "Busy on another call"));
                return;
            }
            this.status = Status.INCOMING_RINGING;
            this.currentCallId = payload.callId;
            this.peerUsername = session.getPeerUsername();
            this.peerUsernameKey = session.getPeerUsernameKey();
            this.peerFingerprint = session.getPeerFingerprint();
            this.isOutgoing = false;
            this.muted = false;
            this.peerMuted = false;
            this.speakerOn = false;
            this.connectedAtMs = 0L;
            this.remoteUdpPort = payload.udpPort;
            this.remoteAddress = session.getRemoteInetAddress();
            this.transportLabel = "UDP · AES-256-GCM";

            session.enqueue(P2pPayload.callRinging(payload.callId));
            scheduleRingTimeout(payload.callId);
            publishState("Incoming voice call from @" + peerUsername);
            connectionManager.logDiagnostic("CALL", "INFO",
                    "Incoming encrypted voice call from @" + peerUsername);

            startIncomingAlert();
            notificationHelper.showIncomingCall(peerUsername, payload.callId);
            launchCallScreen();
        }
    }

    private void handleRemoteAccept(PeerSession session, P2pPayload payload) {
        synchronized (lock) {
            if (status != Status.OUTGOING_RINGING || !matchesCall(payload.callId)) {
                return;
            }
            cancelRingTimeout();
            this.remoteUdpPort = payload.udpPort;
            this.remoteAddress = session.getRemoteInetAddress();
            this.status = Status.CONNECTING;
            publishState("Connecting encrypted audio...");
            try {
                startMediaStreamLocked(session);
            } catch (Exception e) {
                SafeLogger.e("VoiceCallMgr", "Media start failed after remote accept", e);
                session.enqueue(P2pPayload.callEnd(currentCallId, "Audio failed", 0));
                finishCallInternal("Audio failed: " + e.getMessage(), true);
            }
        }
    }

    private void startMediaStreamLocked(PeerSession session) throws Exception {
        PeerCryptoHandshake.VoiceFrameCipher cipher = session.deriveVoiceCipher(currentCallId);
        engine.start(remoteAddress, remoteUdpPort, cipher, session, currentCallId, newLabel -> {
            synchronized (lock) {
                this.transportLabel = newLabel;
                publishState(currentDetail());
            }
        });
        this.status = Status.ACTIVE;
        this.connectedAtMs = System.currentTimeMillis();
        this.transportLabel = engine.getCurrentTransportLabel();
        VoiceCallService.startForPeer(context, peerUsername);
        connectionManager.logDiagnostic("CALL", "INFO",
                "Voice call active with @" + peerUsername + " (" + transportLabel + ")");
        publishState("Encrypted call active");
    }

    private void finishCallInternal(String reason, boolean keepEndedBriefly) {
        engine.stop();
        VoiceCallService.stop(context);
        notificationHelper.cancelIncomingCallNotification();
        stopIncomingAlert();
        cancelRingTimeout();

        this.status = keepEndedBriefly ? Status.ENDED : Status.IDLE;
        publishState(reason);
        this.currentCallId = null;
        this.connectedAtMs = 0L;
        if (keepEndedBriefly) {
            executors.scheduler().schedule(this::resetToIdleIfEnded, 2200L, TimeUnit.MILLISECONDS);
        }
    }

    private void scheduleRingTimeout(String callId) {
        cancelRingTimeout();
        ringTimeoutFuture = executors.scheduler().schedule(() -> {
            synchronized (lock) {
                if ((status == Status.OUTGOING_RINGING || status == Status.INCOMING_RINGING)
                        && matchesCall(callId)) {
                    stopIncomingAlert();
                    if (peerUsernameKey != null) {
                        connectionManager.sendToPeer(peerUsernameKey,
                                P2pPayload.callEnd(callId, "No answer", 0));
                    }
                    if (peerUsernameKey != null && peerUsername != null) {
                        messagingRepository.insertCallLogMessage(
                                peerUsernameKey, peerUsername, isOutgoing, "Missed voice call", "P2P");
                    }
                    finishCallInternal("No answer", true);
                }
            }
        }, DnovaConstants.CALL_RING_TIMEOUT_MS, TimeUnit.MILLISECONDS);
    }

    private void cancelRingTimeout() {
        if (ringTimeoutFuture != null) {
            ringTimeoutFuture.cancel(false);
            ringTimeoutFuture = null;
        }
    }

    private void startIncomingAlert() {
        try {
            Uri uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE);
            if (uri != null) {
                incomingRingtone = RingtoneManager.getRingtone(context, uri);
                if (incomingRingtone != null) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        incomingRingtone.setLooping(true);
                    }
                    incomingRingtone.play();
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            Vibrator vib = (Vibrator) context.getSystemService(Context.VIBRATOR_SERVICE);
            if (vib != null && vib.hasVibrator()) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vib.vibrate(VibrationEffect.createOneShot(450, VibrationEffect.DEFAULT_AMPLITUDE));
                } else {
                    vib.vibrate(450);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private void stopIncomingAlert() {
        notificationHelper.cancelIncomingCallNotification();
        if (incomingRingtone != null) {
            try {
                if (incomingRingtone.isPlaying()) {
                    incomingRingtone.stop();
                }
            } catch (Throwable ignored) {
            }
            incomingRingtone = null;
        }
    }

    private void launchCallScreen() {
        try {
            Intent i = new Intent(context, VoiceCallActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            context.startActivity(i);
        } catch (Throwable t) {
            SafeLogger.w("VoiceCallMgr", "Could not auto-launch call activity: " + t.getMessage());
        }
    }

    private boolean matchesCall(String callId) {
        return currentCallId != null && currentCallId.equals(callId);
    }

    private String currentDetail() {
        if (peerMuted) return "@" + peerUsername + " muted mic";
        if (muted) return "Microphone muted";
        return transportLabel;
    }

    private void publishState(String detail) {
        callStateLive.postValue(new CallUiState(
                status,
                currentCallId,
                peerUsername != null ? peerUsername : "",
                peerUsernameKey != null ? peerUsernameKey : "",
                peerFingerprint != null ? peerFingerprint : "",
                isOutgoing,
                muted,
                peerMuted,
                speakerOn,
                connectedAtMs,
                transportLabel,
                detail
        ));
    }

    public static String formatDurationSec(long totalSec) {
        long mins = totalSec / 60L;
        long secs = totalSec % 60L;
        return String.format(Locale.US, "%02d:%02d", mins, secs);
    }
}
