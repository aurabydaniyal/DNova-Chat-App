package com.example.dnova.network.transport;

import java.util.List;

/**
 * Encrypted JSON inner protocol messages exchanged inside FrameCodec.TYPE_ENCRYPTED frames.
 */
public class P2pPayload {

    public static final String KIND_CHAT_TEXT = "CHAT_TEXT";
    public static final String KIND_MSG_ACK = "MSG_ACK";
    public static final String KIND_MSG_READ = "MSG_READ";
    public static final String KIND_FILE_OFFER = "FILE_OFFER";
    public static final String KIND_FILE_ACCEPT = "FILE_ACCEPT";
    public static final String KIND_FILE_DECLINE = "FILE_DECLINE";
    public static final String KIND_FILE_CHUNK = "FILE_CHUNK";
    public static final String KIND_FILE_COMPLETE = "FILE_COMPLETE";
    public static final String KIND_FILE_CANCEL = "FILE_CANCEL";
    public static final String KIND_CALL_INVITE = "CALL_INVITE";
    public static final String KIND_CALL_RINGING = "CALL_RINGING";
    public static final String KIND_CALL_ACCEPT = "CALL_ACCEPT";
    public static final String KIND_CALL_REJECT = "CALL_REJECT";
    public static final String KIND_CALL_END = "CALL_END";
    public static final String KIND_CALL_MUTE = "CALL_MUTE";
    public static final String KIND_CALL_AUDIO = "CALL_AUDIO";
    public static final String KIND_PING = "PING";
    public static final String KIND_PONG = "PONG";

    public String kind;

    // Chat text / ACK / Read fields
    public String messageId;
    public String text;
    public long timestampMs;
    public List<String> messageIds;

    // File & Voice Note transfer fields
    public String transferId;
    public String fileName;
    public String mimeType;
    public long totalBytes;
    public String sha256;
    public int chunkIndex;
    public String chunkDataBase64;
    public String reason;
    public boolean isVoiceNote;
    public long durationMs;

    // Voice Call signaling & TCP fallback audio fields
    public String callId;
    public int udpPort;
    public long durationSec;
    public boolean muted;
    public String audioDataBase64;

    public static P2pPayload chatText(String messageId, String text, long timestampMs) {
        P2pPayload p = new P2pPayload();
        p.kind = KIND_CHAT_TEXT;
        p.messageId = messageId;
        p.text = text;
        p.timestampMs = timestampMs;
        return p;
    }

    public static P2pPayload msgAck(String messageId) {
        P2pPayload p = new P2pPayload();
        p.kind = KIND_MSG_ACK;
        p.messageId = messageId;
        p.timestampMs = System.currentTimeMillis();
        return p;
    }

    public static P2pPayload msgRead(List<String> messageIds) {
        P2pPayload p = new P2pPayload();
        p.kind = KIND_MSG_READ;
        p.messageIds = messageIds;
        p.timestampMs = System.currentTimeMillis();
        return p;
    }

    public static P2pPayload fileOffer(String transferId, String fileName, String mimeType,
                                       long totalBytes, String sha256) {
        return fileOffer(transferId, fileName, mimeType, totalBytes, sha256, false, 0L);
    }

    public static P2pPayload fileOffer(String transferId, String fileName, String mimeType,
                                       long totalBytes, String sha256,
                                       boolean isVoiceNote, long durationMs) {
        P2pPayload p = new P2pPayload();
        p.kind = KIND_FILE_OFFER;
        p.transferId = transferId;
        p.fileName = fileName;
        p.mimeType = mimeType;
        p.totalBytes = totalBytes;
        p.sha256 = sha256;
        p.isVoiceNote = isVoiceNote;
        p.durationMs = durationMs;
        p.timestampMs = System.currentTimeMillis();
        return p;
    }

    public static P2pPayload fileAccept(String transferId) {
        P2pPayload p = new P2pPayload();
        p.kind = KIND_FILE_ACCEPT;
        p.transferId = transferId;
        return p;
    }

    public static P2pPayload fileDecline(String transferId, String reason) {
        P2pPayload p = new P2pPayload();
        p.kind = KIND_FILE_DECLINE;
        p.transferId = transferId;
        p.reason = reason;
        return p;
    }

    public static P2pPayload fileChunk(String transferId, int chunkIndex, String chunkDataBase64) {
        P2pPayload p = new P2pPayload();
        p.kind = KIND_FILE_CHUNK;
        p.transferId = transferId;
        p.chunkIndex = chunkIndex;
        p.chunkDataBase64 = chunkDataBase64;
        return p;
    }

    public static P2pPayload fileComplete(String transferId, String sha256) {
        P2pPayload p = new P2pPayload();
        p.kind = KIND_FILE_COMPLETE;
        p.transferId = transferId;
        p.sha256 = sha256;
        return p;
    }

    public static P2pPayload fileCancel(String transferId, String reason) {
        P2pPayload p = new P2pPayload();
        p.kind = KIND_FILE_CANCEL;
        p.transferId = transferId;
        p.reason = reason;
        return p;
    }

    public static P2pPayload callInvite(String callId, int udpPort) {
        P2pPayload p = new P2pPayload();
        p.kind = KIND_CALL_INVITE;
        p.callId = callId;
        p.udpPort = udpPort;
        p.timestampMs = System.currentTimeMillis();
        return p;
    }

    public static P2pPayload callRinging(String callId) {
        P2pPayload p = new P2pPayload();
        p.kind = KIND_CALL_RINGING;
        p.callId = callId;
        return p;
    }

    public static P2pPayload callAccept(String callId, int udpPort) {
        P2pPayload p = new P2pPayload();
        p.kind = KIND_CALL_ACCEPT;
        p.callId = callId;
        p.udpPort = udpPort;
        return p;
    }

    public static P2pPayload callReject(String callId, String reason) {
        P2pPayload p = new P2pPayload();
        p.kind = KIND_CALL_REJECT;
        p.callId = callId;
        p.reason = reason;
        return p;
    }

    public static P2pPayload callEnd(String callId, String reason, long durationSec) {
        P2pPayload p = new P2pPayload();
        p.kind = KIND_CALL_END;
        p.callId = callId;
        p.reason = reason;
        p.durationSec = durationSec;
        return p;
    }

    public static P2pPayload callMute(String callId, boolean muted) {
        P2pPayload p = new P2pPayload();
        p.kind = KIND_CALL_MUTE;
        p.callId = callId;
        p.muted = muted;
        return p;
    }

    public static P2pPayload callAudio(String callId, String audioDataBase64) {
        P2pPayload p = new P2pPayload();
        p.kind = KIND_CALL_AUDIO;
        p.callId = callId;
        p.audioDataBase64 = audioDataBase64;
        return p;
    }

    public static P2pPayload ping() {
        P2pPayload p = new P2pPayload();
        p.kind = KIND_PING;
        p.timestampMs = System.currentTimeMillis();
        return p;
    }

    public static P2pPayload pong(long echoTs) {
        P2pPayload p = new P2pPayload();
        p.kind = KIND_PONG;
        p.timestampMs = echoTs;
        return p;
    }
}
