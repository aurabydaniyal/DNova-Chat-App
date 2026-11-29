package com.example.dnova.network.transport;

import com.example.dnova.core.DnovaConstants;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;

/**
 * Length-prefixed binary wire framing for DNOVA direct TCP transport.
 * Wire layout: [4-byte big-endian payloadLength][1-byte protocolVersion][1-byte frameType][payload bytes]
 * Strictly bounds frame sizes to MAX_FRAME_SIZE_BYTES (128 KiB) to prevent memory exhaustion.
 */
public final class FrameCodec {

    public static final byte TYPE_HELLO = 0x01;
    public static final byte TYPE_AUTH = 0x02;
    public static final byte TYPE_ENCRYPTED = 0x03;
    public static final byte TYPE_ERROR = 0x7F;

    private FrameCodec() {
    }

    public static final class Frame {
        public final byte version;
        public final byte type;
        public final byte[] payload;

        public Frame(byte version, byte type, byte[] payload) {
            this.version = version;
            this.type = type;
            this.payload = payload;
        }
    }

    public static void writeFrame(DataOutputStream out, byte frameType, byte[] payload) throws IOException {
        byte[] safePayload = payload == null ? new byte[0] : payload;
        if (safePayload.length > DnovaConstants.MAX_FRAME_SIZE_BYTES) {
            throw new IOException("Outbound frame exceeds maximum allowed size: " + safePayload.length);
        }
        synchronized (out) {
            out.writeInt(safePayload.length);
            out.writeByte(DnovaConstants.P2P_PROTOCOL_VERSION);
            out.writeByte(frameType);
            if (safePayload.length > 0) {
                out.write(safePayload);
            }
            out.flush();
        }
    }

    public static Frame readFrame(DataInputStream in) throws IOException {
        int payloadLength;
        try {
            payloadLength = in.readInt();
        } catch (EOFException e) {
            return null;
        }

        if (payloadLength < 0 || payloadLength > DnovaConstants.MAX_FRAME_SIZE_BYTES) {
            throw new IOException("Invalid or oversized frame length: " + payloadLength);
        }

        byte version = in.readByte();
        if (version != DnovaConstants.P2P_PROTOCOL_VERSION) {
            throw new IOException("Unsupported P2P protocol version: " + version);
        }

        byte type = in.readByte();
        byte[] payload = new byte[payloadLength];
        if (payloadLength > 0) {
            in.readFully(payload);
        }
        return new Frame(version, type, payload);
    }
}
