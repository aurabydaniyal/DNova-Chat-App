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
    public static final String KIND_PING = "PING";
    public static final String KIND_PONG = "PONG";

    public String kind;

    // Chat text / ACK / Read fields
    public String messageId;
    public String text;
    public long timestampMs;
    public List<String> messageIds;

    // File transfer fields
    public String transferId;
    public String fileName;
    public String mimeType;
    public long totalBytes;
    public String sha256;
    public int chunkIndex;
    public String chunkDataBase64;
    public String reason;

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
        P2pPayload p = new P2pPayload();
        p.kind = KIND_FILE_OFFER;
        p.transferId = transferId;
        p.fileName = fileName;
        p.mimeType = mimeType;
        p.totalBytes = totalBytes;
        p.sha256 = sha256;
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
