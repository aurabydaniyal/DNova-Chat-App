package com.example.dnova.ui.common;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public final class TimeFormatter {

    private TimeFormatter() {
    }

    public static String formatRelative(long timestampMs) {
        if (timestampMs <= 0) {
            return "";
        }
        long diff = System.currentTimeMillis() - timestampMs;
        if (diff < 60_000L) {
            return "now";
        }
        if (diff < 3_600_000L) {
            return (diff / 60_000L) + "m";
        }
        if (diff < 86_400_000L) {
            return new SimpleDateFormat("h:mm a", Locale.getDefault()).format(new Date(timestampMs));
        }
        return new SimpleDateFormat("MMM d", Locale.getDefault()).format(new Date(timestampMs));
    }

    public static String formatChatTime(long timestampMs) {
        return new SimpleDateFormat("h:mm a", Locale.getDefault()).format(new Date(timestampMs));
    }

    public static String formatFullTimestamp(long timestampMs) {
        return new SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(new Date(timestampMs));
    }

    public static String formatBytes(long bytes) {
        if (bytes < 1024L) {
            return bytes + " B";
        }
        double kb = bytes / 1024.0;
        if (kb < 1024.0) {
            return String.format(Locale.US, "%.1f KB", kb);
        }
        double mb = kb / 1024.0;
        if (mb < 1024.0) {
            return String.format(Locale.US, "%.2f MB", mb);
        }
        return String.format(Locale.US, "%.2f GB", mb / 1024.0);
    }

    public static String formatSpeed(long bytesPerSec) {
        if (bytesPerSec <= 0) {
            return "";
        }
        return formatBytes(bytesPerSec) + "/s";
    }
}
