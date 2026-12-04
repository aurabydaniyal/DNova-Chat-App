package com.example.dnova.ui.common;

import android.annotation.SuppressLint;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;

import com.example.dnova.R;
import com.example.dnova.core.PermissionHelper;
import com.example.dnova.security.SecureVault;
import com.example.dnova.ui.call.VoiceCallActivity;
import com.example.dnova.ui.chat.ChatActivity;
import com.example.dnova.ui.files.FileTransferActivity;

public class NotificationHelper {

    public static final String CHANNEL_MESSAGES = "dnova_messages";
    public static final String CHANNEL_FILES = "dnova_files";
    public static final String CHANNEL_CALLS = "dnova_calls";

    private final Context context;
    private final SecureVault vault;

    public NotificationHelper(Context context, SecureVault vault) {
        this.context = context.getApplicationContext();
        this.vault = vault;
        createChannels();
    }

    private void createChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm = context.getSystemService(NotificationManager.class);
            if (nm == null) return;

            NotificationChannel msgChannel = new NotificationChannel(
                    CHANNEL_MESSAGES, "Direct Messages", NotificationManager.IMPORTANCE_HIGH);
            msgChannel.setDescription("Encrypted direct peer-to-peer chat and voice messages");

            NotificationChannel fileChannel = new NotificationChannel(
                    CHANNEL_FILES, "File Transfers", NotificationManager.IMPORTANCE_DEFAULT);
            fileChannel.setDescription("Incoming peer-to-peer file offers and transfer updates");

            NotificationChannel callChannel = new NotificationChannel(
                    CHANNEL_CALLS, "Voice Calls", NotificationManager.IMPORTANCE_HIGH);
            callChannel.setDescription("Incoming encrypted peer-to-peer voice calls");

            nm.createNotificationChannel(msgChannel);
            nm.createNotificationChannel(fileChannel);
            nm.createNotificationChannel(callChannel);
        }
    }

    @SuppressLint("MissingPermission")
    public void showIncomingMessage(String peerUsername, String peerKey, String preview) {
        if (!vault.isNotificationsEnabled() || !PermissionHelper.hasNotificationPermission(context)) {
            return;
        }
        Intent intent = ChatActivity.createIntent(context, peerUsername, peerKey);
        PendingIntent pi = PendingIntent.getActivity(
                context, peerKey.hashCode(), intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        NotificationCompat.Builder builder = new NotificationCompat.Builder(context, CHANNEL_MESSAGES)
                .setSmallIcon(R.drawable.ic_dnova_notif)
                .setContentTitle("@" + peerUsername)
                .setContentText(preview)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(pi);

        NotificationManagerCompat.from(context).notify(peerKey.hashCode(), builder.build());
    }

    @SuppressLint("MissingPermission")
    public void showIncomingFileOffer(String peerUsername, String fileName, long sizeBytes) {
        if (!vault.isNotificationsEnabled() || !PermissionHelper.hasNotificationPermission(context)) {
            return;
        }
        Intent intent = new Intent(context, FileTransferActivity.class);
        PendingIntent pi = PendingIntent.getActivity(
                context, 9001, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        NotificationCompat.Builder builder = new NotificationCompat.Builder(context, CHANNEL_FILES)
                .setSmallIcon(R.drawable.ic_dnova_notif)
                .setContentTitle("Incoming file from @" + peerUsername)
                .setContentText(fileName + " (" + TimeFormatter.formatBytes(sizeBytes) + ") — tap to accept or decline")
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setAutoCancel(true)
                .setContentIntent(pi);

        NotificationManagerCompat.from(context).notify(
                ("file_" + peerUsername + fileName).hashCode(), builder.build());
    }

    @SuppressLint("MissingPermission")
    public void showIncomingCall(String callerUsername, String callId) {
        if (!PermissionHelper.hasNotificationPermission(context)) {
            return;
        }
        Intent intent = new Intent(context, VoiceCallActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pi = PendingIntent.getActivity(
                context, 9050, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        NotificationCompat.Builder builder = new NotificationCompat.Builder(context, CHANNEL_CALLS)
                .setSmallIcon(R.drawable.ic_dnova_notif)
                .setContentTitle("Incoming DNOVA Voice Call")
                .setContentText("@" + callerUsername + " is calling (Encrypted P2P)")
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setCategory(NotificationCompat.CATEGORY_CALL)
                .setOngoing(true)
                .setAutoCancel(true)
                .setFullScreenIntent(pi, true)
                .setContentIntent(pi);

        NotificationManagerCompat.from(context).notify(9050, builder.build());
    }

    public void cancelIncomingCallNotification() {
        NotificationManagerCompat.from(context).cancel(9050);
    }
}
