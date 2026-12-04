package com.example.dnova.network.call;

import android.annotation.SuppressLint;
import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.AudioTrack;
import android.media.MediaRecorder;
import android.media.audiofx.AcousticEchoCanceler;
import android.media.audiofx.NoiseSuppressor;

import com.example.dnova.core.DnovaConstants;
import com.example.dnova.core.SafeLogger;
import com.example.dnova.network.transport.P2pPayload;
import com.example.dnova.network.transport.PeerSession;
import com.example.dnova.security.PeerCryptoHandshake;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.SocketTimeoutException;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Full-duplex encrypted P2P VoIP media engine:
 * - Primary media transport: UDP (DatagramSocket) carrying 20 ms 16 kHz mono PCM frames encrypted
 *   with AES-256-GCM (VoiceFrameCipher, 64-packet sliding anti-replay window) for low latency
 *   without TCP head-of-line blocking.
 * - Automatic TCP fallback: If a Wi-Fi AP/router blocks peer-to-peer UDP packets (0 UDP frames
 *   received after 2.5s), transparently mirrors/switches outbound voice frames over the
 *   authenticated encrypted TCP PeerSession so calls still work everywhere.
 */
public class VoiceCallEngine {

    public static final byte[] PACKET_MAGIC = new byte[]{'D', 'N', 'V', 'C'};

    public interface TransportObserver {
        void onTransportModeUpdated(String label);
    }

    private final Context context;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicBoolean muted = new AtomicBoolean(false);
    private final AtomicBoolean speakerOn = new AtomicBoolean(false);
    private final AtomicLong udpPacketsRx = new AtomicLong(0L);
    private final AtomicLong packetsTx = new AtomicLong(0L);

    private DatagramSocket udpSocket;
    private volatile PeerCryptoHandshake.VoiceFrameCipher voiceCipher;
    private volatile PeerSession fallbackSession;
    private volatile String activeCallId;
    private volatile InetAddress remoteAddress;
    private volatile int remoteUdpPort;
    private volatile TransportObserver transportObserver;

    private AudioRecord audioRecord;
    private AudioTrack audioTrack;
    private AcousticEchoCanceler echoCanceler;
    private NoiseSuppressor noiseSuppressor;
    private AudioManager audioManager;
    private int previousAudioMode = AudioManager.MODE_NORMAL;
    private boolean previousSpeaker = false;

    private Thread txThread;
    private Thread rxThread;
    private volatile String currentTransportLabel = "UDP · AES-256-GCM";

    public VoiceCallEngine(Context context) {
        this.context = context.getApplicationContext();
        this.audioManager = (AudioManager) this.context.getSystemService(Context.AUDIO_SERVICE);
    }

    /**
     * Binds an ephemeral local UDP port immediately before sending CALL_INVITE or CALL_ACCEPT
     * so the peer knows which port to target.
     */
    public synchronized int prepareUdpSocket() throws Exception {
        closeUdpSocket();
        udpSocket = new DatagramSocket(0);
        udpSocket.setSoTimeout(500);
        return udpSocket.getLocalPort();
    }

    @SuppressLint("MissingPermission")
    public synchronized void start(InetAddress peerAddr,
                                   int peerUdpPort,
                                   PeerCryptoHandshake.VoiceFrameCipher cipher,
                                   PeerSession tcpFallback,
                                   String callId,
                                   TransportObserver observer) throws Exception {
        if (running.get()) {
            return;
        }
        if (udpSocket == null || udpSocket.isClosed()) {
            prepareUdpSocket();
        }
        this.remoteAddress = peerAddr;
        this.remoteUdpPort = peerUdpPort;
        this.voiceCipher = cipher;
        this.fallbackSession = tcpFallback;
        this.activeCallId = callId;
        this.transportObserver = observer;
        this.udpPacketsRx.set(0L);
        this.packetsTx.set(0L);
        this.currentTransportLabel = (peerAddr != null && peerUdpPort > 0)
                ? "UDP · AES-256-GCM"
                : "TCP Fallback · AES-256-GCM";

        configureAudioRouting();
        initAudioHardware();

        running.set(true);
        if (audioRecord != null) {
            audioRecord.startRecording();
        }
        if (audioTrack != null) {
            audioTrack.play();
        }

        rxThread = new Thread(this::runUdpReceiveLoop, "dnova-voice-rx");
        txThread = new Thread(this::runCaptureAndSendLoop, "dnova-voice-tx");
        rxThread.start();
        txThread.start();

        if (observer != null) {
            observer.onTransportModeUpdated(currentTransportLabel);
        }
    }

    private void configureAudioRouting() {
        if (audioManager == null) return;
        try {
            previousAudioMode = audioManager.getMode();
            previousSpeaker = audioManager.isSpeakerphoneOn();
            audioManager.setMode(AudioManager.MODE_IN_COMMUNICATION);
            audioManager.setSpeakerphoneOn(speakerOn.get());
        } catch (Exception e) {
            SafeLogger.w("VoiceCallEngine", "Audio routing setup skipped: " + e.getMessage());
        }
    }

    @SuppressLint("MissingPermission")
    private void initAudioHardware() {
        int sampleRate = DnovaConstants.VOICE_SAMPLE_RATE_HZ;
        int minRecBuf = AudioRecord.getMinBufferSize(
                sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        int recBuf = Math.max(minRecBuf, DnovaConstants.VOICE_FRAME_BYTES * 8);
        audioRecord = new AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                recBuf
        );
        if (audioRecord.getState() != AudioRecord.STATE_INITIALIZED) {
            throw new IllegalStateException("Microphone AudioRecord failed to initialize.");
        }

        int sessionId = audioRecord.getAudioSessionId();
        try {
            if (AcousticEchoCanceler.isAvailable()) {
                echoCanceler = AcousticEchoCanceler.create(sessionId);
                if (echoCanceler != null) echoCanceler.setEnabled(true);
            }
            if (NoiseSuppressor.isAvailable()) {
                noiseSuppressor = NoiseSuppressor.create(sessionId);
                if (noiseSuppressor != null) noiseSuppressor.setEnabled(true);
            }
        } catch (Exception ignored) {
        }

        int minPlayBuf = AudioTrack.getMinBufferSize(
                sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
        int playBuf = Math.max(minPlayBuf, DnovaConstants.VOICE_FRAME_BYTES * 8);
        audioTrack = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build())
                .setAudioFormat(new AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build())
                .setBufferSizeInBytes(playBuf)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build();
    }

    private void runCaptureAndSendLoop() {
        byte[] pcmBuf = new byte[DnovaConstants.VOICE_FRAME_BYTES];
        byte[] silenceBuf = new byte[DnovaConstants.VOICE_FRAME_BYTES];
        boolean switchedToFallback = false;

        while (running.get()) {
            try {
                if (audioRecord == null) {
                    Thread.sleep(20);
                    continue;
                }
                int read = audioRecord.read(pcmBuf, 0, pcmBuf.length);
                if (read <= 0) {
                    continue;
                }
                byte[] frame = muted.get()
                        ? silenceBuf
                        : (read == pcmBuf.length ? pcmBuf : Arrays.copyOf(pcmBuf, read));

                PeerCryptoHandshake.VoiceFrameCipher cipher = this.voiceCipher;
                if (cipher == null) continue;
                byte[] encrypted = cipher.encryptAudio(frame);
                long txCount = packetsTx.incrementAndGet();

                boolean useTcpFallback = (remoteAddress == null || remoteUdpPort <= 0)
                        || (txCount > 125 && udpPacketsRx.get() == 0);

                if (useTcpFallback && !switchedToFallback) {
                    switchedToFallback = true;
                    currentTransportLabel = "TCP Fallback · AES-256-GCM";
                    if (transportObserver != null) {
                        transportObserver.onTransportModeUpdated(currentTransportLabel);
                    }
                }

                if (!useTcpFallback && udpSocket != null && !udpSocket.isClosed()) {
                    byte[] udpPayload = buildUdpPacket(encrypted);
                    DatagramPacket pkt = new DatagramPacket(
                            udpPayload, udpPayload.length, remoteAddress, remoteUdpPort);
                    try {
                        udpSocket.send(pkt);
                    } catch (Exception udpErr) {
                        sendTcpAudioFallback(encrypted);
                    }
                } else {
                    sendTcpAudioFallback(encrypted);
                }
            } catch (Exception e) {
                if (running.get()) {
                    SafeLogger.w("VoiceCallEngine", "TX loop note: " + e.getMessage());
                }
            }
        }
    }

    private void sendTcpAudioFallback(byte[] encryptedFrame) {
        PeerSession session = this.fallbackSession;
        String cid = this.activeCallId;
        if (session != null && session.isActive() && cid != null) {
            String b64 = Base64.getEncoder().encodeToString(encryptedFrame);
            session.enqueue(P2pPayload.callAudio(cid, b64));
        }
    }

    private void runUdpReceiveLoop() {
        byte[] rxBuf = new byte[2048];
        boolean notifiedUdpActive = false;

        while (running.get()) {
            DatagramSocket sock = this.udpSocket;
            if (sock == null || sock.isClosed()) {
                break;
            }
            try {
                DatagramPacket pkt = new DatagramPacket(rxBuf, rxBuf.length);
                sock.receive(pkt);
                byte[] enc = unwrapUdpPacket(pkt.getData(), pkt.getLength());
                if (enc == null) {
                    continue;
                }
                PeerCryptoHandshake.VoiceFrameCipher cipher = this.voiceCipher;
                if (cipher == null) continue;
                byte[] pcm = cipher.decryptAudio(enc);
                udpPacketsRx.incrementAndGet();

                if (!notifiedUdpActive) {
                    notifiedUdpActive = true;
                    currentTransportLabel = "UDP · AES-256-GCM";
                    if (transportObserver != null) {
                        transportObserver.onTransportModeUpdated(currentTransportLabel);
                    }
                }
                playPcmFrame(pcm);
            } catch (SocketTimeoutException ignored) {
            } catch (Exception e) {
                if (running.get()) {
                    SafeLogger.w("VoiceCallEngine", "UDP RX drop/error: " + e.getMessage());
                }
            }
        }
    }

    /**
     * Receives encrypted audio frame delivered via TCP fallback when peer's router blocks UDP.
     */
    public void onTcpAudioFrame(String encryptedBase64) {
        if (!running.get() || encryptedBase64 == null) {
            return;
        }
        try {
            PeerCryptoHandshake.VoiceFrameCipher cipher = this.voiceCipher;
            if (cipher == null) return;
            byte[] enc = Base64.getDecoder().decode(encryptedBase64);
            byte[] pcm = cipher.decryptAudio(enc);
            playPcmFrame(pcm);
        } catch (Exception e) {
            SafeLogger.w("VoiceCallEngine", "TCP audio decrypt drop: " + e.getMessage());
        }
    }

    private void playPcmFrame(byte[] pcm) {
        AudioTrack track = this.audioTrack;
        if (track != null && running.get() && pcm != null && pcm.length > 0) {
            track.write(pcm, 0, pcm.length);
        }
    }

    public static byte[] buildUdpPacket(byte[] encryptedPayload) {
        ByteBuffer bb = ByteBuffer.allocate(PACKET_MAGIC.length + encryptedPayload.length);
        bb.put(PACKET_MAGIC);
        bb.put(encryptedPayload);
        return bb.array();
    }

    public static byte[] unwrapUdpPacket(byte[] data, int length) {
        if (data == null || length <= PACKET_MAGIC.length + 24) {
            return null;
        }
        for (int i = 0; i < PACKET_MAGIC.length; i++) {
            if (data[i] != PACKET_MAGIC[i]) {
                return null;
            }
        }
        return Arrays.copyOfRange(data, PACKET_MAGIC.length, length);
    }

    public void setMuted(boolean isMuted) {
        muted.set(isMuted);
    }

    public boolean isMuted() {
        return muted.get();
    }

    public void setSpeakerOn(boolean enabled) {
        speakerOn.set(enabled);
        if (audioManager != null) {
            try {
                audioManager.setSpeakerphoneOn(enabled);
            } catch (Exception ignored) {
            }
        }
    }

    public boolean isSpeakerOn() {
        return speakerOn.get();
    }

    public String getCurrentTransportLabel() {
        return currentTransportLabel;
    }

    public synchronized void stop() {
        running.set(false);
        closeUdpSocket();

        if (txThread != null) {
            txThread.interrupt();
            txThread = null;
        }
        if (rxThread != null) {
            rxThread.interrupt();
            rxThread = null;
        }

        if (echoCanceler != null) {
            try {
                echoCanceler.release();
            } catch (Exception ignored) {
            }
            echoCanceler = null;
        }
        if (noiseSuppressor != null) {
            try {
                noiseSuppressor.release();
            } catch (Exception ignored) {
            }
            noiseSuppressor = null;
        }
        if (audioRecord != null) {
            try {
                audioRecord.stop();
            } catch (Exception ignored) {
            }
            try {
                audioRecord.release();
            } catch (Exception ignored) {
            }
            audioRecord = null;
        }
        if (audioTrack != null) {
            try {
                audioTrack.stop();
            } catch (Exception ignored) {
            }
            try {
                audioTrack.release();
            } catch (Exception ignored) {
            }
            audioTrack = null;
        }
        if (audioManager != null) {
            try {
                audioManager.setSpeakerphoneOn(previousSpeaker);
                audioManager.setMode(previousAudioMode);
            } catch (Exception ignored) {
            }
        }
        voiceCipher = null;
        fallbackSession = null;
        activeCallId = null;
        muted.set(false);
        speakerOn.set(false);
    }

    private void closeUdpSocket() {
        if (udpSocket != null) {
            try {
                udpSocket.close();
            } catch (Exception ignored) {
            }
            udpSocket = null;
        }
    }
}
