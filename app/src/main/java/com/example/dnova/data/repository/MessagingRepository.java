package com.example.dnova.data.repository;

import androidx.lifecycle.LiveData;

import com.example.dnova.core.AppExecutors;
import com.example.dnova.core.DnovaConstants;
import com.example.dnova.core.UsernameValidator;
import com.example.dnova.data.db.DnovaDatabase;
import com.example.dnova.data.db.entity.ConversationEntity;
import com.example.dnova.data.db.entity.LocalIdentityEntity;
import com.example.dnova.data.db.entity.MessageEntity;
import com.example.dnova.network.transport.P2pPayload;
import com.example.dnova.network.transport.PeerConnectionManager;
import com.example.dnova.network.transport.PeerSession;
import com.example.dnova.ui.common.NotificationHelper;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Direct one-to-one messaging repository backed by Room SQLite and the shared encrypted P2P session.
 * Never relays or persists messages on any server. Strictly enforces honest protocol delivery states:
 * QUEUED -> SENDING -> SENT_TO_PEER (only on peer MSG_ACK) -> READ (only on peer MSG_READ) / FAILED.
 */
public class MessagingRepository implements PeerConnectionManager.PayloadHandler {

    private final DnovaDatabase db;
    private final PeerConnectionManager connectionManager;
    private final AppExecutors executors;
    private final NotificationHelper notificationHelper;
    private final AtomicLong seqGenerator = new AtomicLong(0L);

    private volatile String activeChatPeerKey = null;

    public MessagingRepository(DnovaDatabase db,
                               PeerConnectionManager connectionManager,
                               AppExecutors executors,
                               NotificationHelper notificationHelper) {
        this.db = db;
        this.connectionManager = connectionManager;
        this.executors = executors;
        this.notificationHelper = notificationHelper;
        this.connectionManager.addPayloadHandler(this);
        executors.diskIO().execute(() -> seqGenerator.set(db.messageDao().getMaxLocalSeqSync()));
    }

    public void setActiveChatPeerKey(String peerKey) {
        this.activeChatPeerKey = peerKey;
    }

    public LiveData<List<ConversationEntity>> observeConversations() {
        return db.conversationDao().observeAll();
    }

    public LiveData<List<MessageEntity>> observeMessages(String peerKey) {
        return db.messageDao().observeForPeer(peerKey);
    }

    public void sendTextMessage(String peerUsername, String text) {
        if (text == null || text.trim().isEmpty()) {
            return;
        }
        final String cleanText = text.trim();
        final String peerKey = UsernameValidator.toKey(peerUsername);

        executors.diskIO().execute(() -> {
            LocalIdentityEntity me = db.localIdentityDao().getSync();
            if (me == null) {
                return;
            }
            long now = System.currentTimeMillis();
            String msgId = "msg_" + UUID.randomUUID().toString().replace("-", "");

            MessageEntity entity = new MessageEntity();
            entity.messageId = msgId;
            entity.localSeq = seqGenerator.incrementAndGet();
            entity.peerUsernameKey = peerKey;
            entity.senderUsername = me.username;
            entity.isOutgoing = true;
            entity.contentType = DnovaConstants.MSG_TYPE_TEXT;
            entity.textBody = cleanText;
            entity.timestampMs = now;
            entity.deliveryState = DnovaConstants.DELIVERY_QUEUED;

            PeerSession active = connectionManager.getActiveSession(peerKey);
            if (active != null) {
                entity.transportUsed = active.getTransportType();
            }

            db.messageDao().insertIgnore(entity);
            upsertConversation(peerKey, peerUsername, cleanText, now, false, entity.transportUsed);

            if (active != null) {
                transmitMessage(entity, active);
            }
        });
    }

    public void retryMessage(String messageId) {
        executors.diskIO().execute(() -> {
            MessageEntity msg = db.messageDao().getByIdSync(messageId);
            if (msg == null || !msg.isOutgoing || !DnovaConstants.MSG_TYPE_TEXT.equals(msg.contentType)) {
                return;
            }
            PeerSession session = connectionManager.getActiveSession(msg.peerUsernameKey);
            if (session != null) {
                transmitMessage(msg, session);
            } else {
                db.messageDao().updateDeliveryState(messageId, DnovaConstants.DELIVERY_QUEUED, null);
            }
        });
    }

    public void markConversationRead(String peerKey) {
        executors.diskIO().execute(() -> {
            List<String> unreadIds = db.messageDao().getUnreadIncomingIdsSync(peerKey);
            db.conversationDao().clearUnread(peerKey);
            db.messageDao().markIncomingRead(peerKey);
            if (unreadIds != null && !unreadIds.isEmpty()) {
                connectionManager.sendToPeer(peerKey, P2pPayload.msgRead(unreadIds));
            }
        });
    }

    public void deleteConversation(String peerKey) {
        executors.diskIO().execute(() -> {
            db.messageDao().deleteForPeer(peerKey);
            db.conversationDao().deleteByPeer(peerKey);
        });
    }

    public void clearAllMessages() {
        executors.diskIO().execute(() -> {
            db.messageDao().deleteAll();
            db.conversationDao().deleteAll();
        });
    }

    public void insertFileMessagePlaceholder(String peerUsernameKey, String peerUsername,
                                             String senderUsername, boolean isOutgoing,
                                             String transferId, String fileName,
                                             String transportUsed) {
        executors.diskIO().execute(() -> {
            long now = System.currentTimeMillis();
            MessageEntity msg = new MessageEntity();
            msg.messageId = "fmsg_" + transferId;
            msg.localSeq = seqGenerator.incrementAndGet();
            msg.peerUsernameKey = peerUsernameKey;
            msg.senderUsername = senderUsername;
            msg.isOutgoing = isOutgoing;
            msg.contentType = DnovaConstants.MSG_TYPE_FILE;
            msg.textBody = fileName;
            msg.fileTransferId = transferId;
            msg.timestampMs = now;
            msg.deliveryState = DnovaConstants.DELIVERY_SENDING;
            msg.transportUsed = transportUsed;

            db.messageDao().insertIgnore(msg);
            boolean incrementUnread = !isOutgoing && !peerUsernameKey.equals(activeChatPeerKey);
            upsertConversation(peerUsernameKey, peerUsername, "File: " + fileName, now,
                    incrementUnread, transportUsed);
        });
    }

    public void insertVoiceMessagePlaceholder(String peerUsernameKey, String peerUsername,
                                              String senderUsername, boolean isOutgoing,
                                              String transferId, String durationLabel,
                                              String transportUsed) {
        executors.diskIO().execute(() -> {
            long now = System.currentTimeMillis();
            MessageEntity msg = new MessageEntity();
            msg.messageId = "fmsg_" + transferId;
            msg.localSeq = seqGenerator.incrementAndGet();
            msg.peerUsernameKey = peerUsernameKey;
            msg.senderUsername = senderUsername;
            msg.isOutgoing = isOutgoing;
            msg.contentType = DnovaConstants.MSG_TYPE_VOICE;
            msg.textBody = durationLabel != null ? durationLabel : "0:00";
            msg.fileTransferId = transferId;
            msg.timestampMs = now;
            msg.deliveryState = isOutgoing ? DnovaConstants.DELIVERY_SENDING : DnovaConstants.DELIVERY_SENT_TO_PEER;
            msg.transportUsed = transportUsed;

            db.messageDao().insertIgnore(msg);
            boolean incrementUnread = !isOutgoing && !peerUsernameKey.equals(activeChatPeerKey);
            upsertConversation(peerUsernameKey, peerUsername, "Voice message (" + msg.textBody + ")", now,
                    incrementUnread, transportUsed);
        });
    }

    public void insertCallLogMessage(String peerUsernameKey, String peerUsername,
                                     boolean isOutgoing, String callSummary, String transportUsed) {
        executors.diskIO().execute(() -> {
            LocalIdentityEntity me = db.localIdentityDao().getSync();
            long now = System.currentTimeMillis();
            MessageEntity msg = new MessageEntity();
            msg.messageId = "call_" + UUID.randomUUID().toString().replace("-", "");
            msg.localSeq = seqGenerator.incrementAndGet();
            msg.peerUsernameKey = peerUsernameKey;
            msg.senderUsername = isOutgoing ? (me != null ? me.username : "Me") : peerUsername;
            msg.isOutgoing = isOutgoing;
            msg.contentType = DnovaConstants.MSG_TYPE_CALL;
            msg.textBody = callSummary;
            msg.timestampMs = now;
            msg.deliveryState = DnovaConstants.DELIVERY_READ;
            msg.transportUsed = transportUsed;

            db.messageDao().insertIgnore(msg);
            upsertConversation(peerUsernameKey, peerUsername, callSummary, now, false, transportUsed);
        });
    }

    public boolean isChatOpenForPeer(String peerUsernameKey) {
        return peerUsernameKey != null && peerUsernameKey.equals(activeChatPeerKey);
    }

    public void updateFileMessageState(String transferId, String deliveryState) {
        executors.diskIO().execute(() ->
                db.messageDao().updateDeliveryState("fmsg_" + transferId, deliveryState, null));
    }

    private void transmitMessage(MessageEntity msg, PeerSession session) {
        db.messageDao().updateDeliveryState(
                msg.messageId, DnovaConstants.DELIVERY_SENDING, session.getTransportType());
        boolean enqueued = session.enqueue(
                P2pPayload.chatText(msg.messageId, msg.textBody, msg.timestampMs));
        if (!enqueued) {
            db.messageDao().updateDeliveryState(
                    msg.messageId, DnovaConstants.DELIVERY_FAILED, session.getTransportType());
        }
    }

    private void upsertConversation(String peerKey, String peerUsername, String preview,
                                    long timestampMs, boolean incrementUnread, String transport) {
        ConversationEntity existing = db.conversationDao().getSync(peerKey);
        ConversationEntity conv = existing != null ? existing : new ConversationEntity();
        conv.peerUsernameKey = peerKey;
        conv.peerUsername = peerUsername;
        conv.lastMessagePreview = preview;
        conv.lastMessageTimestampMs = timestampMs;
        conv.unreadCount = incrementUnread ? (conv.unreadCount + 1) : conv.unreadCount;
        if (transport != null) {
            conv.lastTransport = transport;
        }
        db.conversationDao().upsert(conv);
    }

    @Override
    public void onPeerConnected(PeerSession session) {
        executors.diskIO().execute(() -> {
            String peerKey = session.getPeerUsernameKey();
            // Flush queued/failed outgoing text messages cleanly without duplicates
            List<MessageEntity> pending = db.messageDao().getPendingOutgoingTextSync(peerKey);
            for (MessageEntity msg : pending) {
                transmitMessage(msg, session);
            }
            // If user already has this chat open, send read receipts for unread incoming
            if (peerKey.equals(activeChatPeerKey)) {
                markConversationRead(peerKey);
            }
        });
    }

    @Override
    public void onPayload(PeerSession session, P2pPayload payload) {
        if (payload == null || payload.kind == null) {
            return;
        }
        switch (payload.kind) {
            case P2pPayload.KIND_CHAT_TEXT:
                handleIncomingChatText(session, payload);
                break;
            case P2pPayload.KIND_MSG_ACK:
                if (payload.messageId != null) {
                    executors.diskIO().execute(() -> db.messageDao().updateDeliveryState(
                            payload.messageId, DnovaConstants.DELIVERY_SENT_TO_PEER,
                            session.getTransportType()));
                }
                break;
            case P2pPayload.KIND_MSG_READ:
                if (payload.messageIds != null) {
                    executors.diskIO().execute(() -> {
                        for (String id : payload.messageIds) {
                            db.messageDao().updateDeliveryState(id, DnovaConstants.DELIVERY_READ, null);
                        }
                    });
                }
                break;
            default:
                break;
        }
    }

    private void handleIncomingChatText(PeerSession session, P2pPayload payload) {
        if (payload.messageId == null || payload.text == null) {
            return;
        }
        executors.diskIO().execute(() -> {
            String peerKey = session.getPeerUsernameKey();
            String peerUser = session.getPeerUsername();
            boolean isChatOpen = peerKey.equals(activeChatPeerKey);

            MessageEntity entity = new MessageEntity();
            entity.messageId = payload.messageId;
            entity.localSeq = seqGenerator.incrementAndGet();
            entity.peerUsernameKey = peerKey;
            entity.senderUsername = peerUser;
            entity.isOutgoing = false;
            entity.contentType = DnovaConstants.MSG_TYPE_TEXT;
            entity.textBody = payload.text;
            entity.timestampMs = payload.timestampMs > 0 ? payload.timestampMs : System.currentTimeMillis();
            entity.deliveryState = isChatOpen ? DnovaConstants.DELIVERY_READ : DnovaConstants.DELIVERY_SENT_TO_PEER;
            entity.transportUsed = session.getTransportType();

            long inserted = db.messageDao().insertIgnore(entity);
            // Always send protocol-level MSG_ACK so sender knows peer received it (deduplicated)
            session.enqueue(P2pPayload.msgAck(payload.messageId));

            if (inserted != -1L) {
                upsertConversation(peerKey, peerUser, payload.text, entity.timestampMs,
                        !isChatOpen, session.getTransportType());
                if (isChatOpen) {
                    session.enqueue(P2pPayload.msgRead(java.util.Collections.singletonList(payload.messageId)));
                } else {
                    notificationHelper.showIncomingMessage(peerUser, peerKey, payload.text);
                }
            }
        });
    }

    @Override
    public void onPeerDisconnected(String peerUsernameKey, String reason) {
        // Pending messages remain safely stored in SQLite for the next nearby connection
    }
}
