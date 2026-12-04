package com.example.dnova.network.call;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;

import com.example.dnova.R;
import com.example.dnova.ui.call.VoiceCallActivity;

/**
 * Foreground microphone service keeping direct encrypted P2P voice calls alive
 * when the user switches apps or turns off the screen.
 */
public class VoiceCallService extends Service {

    private static final String CHANNEL_ID = "dnova_active_call";
    private static final int NOTIFICATION_ID = 4401;
    private static final String EXTRA_PEER_USERNAME = "peer_username";

    public static void startForPeer(Context context, String peerUsername) {
        try {
            Intent i = new Intent(context, VoiceCallService.class);
            i.putExtra(EXTRA_PEER_USERNAME, peerUsername);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(i);
            } else {
                context.startService(i);
            }
        } catch (Throwable t) {
            com.example.dnova.core.SafeLogger.w("VoiceCallService",
                    "Foreground call service skipped: " + t.getMessage());
        }
    }

    public static void stop(Context context) {
        context.stopService(new Intent(context, VoiceCallService.class));
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String peer = intent != null ? intent.getStringExtra(EXTRA_PEER_USERNAME) : "peer";
        if (peer == null || peer.isEmpty()) peer = "peer";

        createChannel();
        Intent tapIntent = new Intent(this, VoiceCallActivity.class);
        tapIntent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent pi = PendingIntent.getActivity(
                this, 4402, tapIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification notification = new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_dnova_notif)
                .setContentTitle("DNOVA Voice Call · @" + peer)
                .setContentText("Encrypted P2P audio active — tap to return to call")
                .setOngoing(true)
                .setCategory(NotificationCompat.CATEGORY_CALL)
                .setContentIntent(pi)
                .build();

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            startForeground(NOTIFICATION_ID, notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
        return START_NOT_STICKY;
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm == null) return;
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID, "Active Voice Calls", NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("Ongoing encrypted P2P voice call notification");
            nm.createNotificationChannel(ch);
        }
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
