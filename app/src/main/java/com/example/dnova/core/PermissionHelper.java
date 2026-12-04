package com.example.dnova.core;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;

import androidx.core.content.ContextCompat;

import java.util.ArrayList;
import java.util.List;

/**
 * Android API-level aware runtime permission helper for nearby Wi-Fi Direct,
 * location fallback (API <= 32), and notifications (API 33+).
 */
public final class PermissionHelper {

    private PermissionHelper() {
    }

    public static String[] getNearbyDiscoveryPermissions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return new String[]{Manifest.permission.NEARBY_WIFI_DEVICES};
        } else {
            return new String[]{Manifest.permission.ACCESS_FINE_LOCATION};
        }
    }

    public static boolean hasNearbyDiscoveryPermissions(Context context) {
        for (String perm : getNearbyDiscoveryPermissions()) {
            if (ContextCompat.checkSelfPermission(context, perm) != PackageManager.PERMISSION_GRANTED) {
                return false;
            }
        }
        return true;
    }

    public static boolean hasNotificationPermission(Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
                    == PackageManager.PERMISSION_GRANTED;
        }
        return true;
    }

    public static boolean hasAudioPermission(Context context) {
        return ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED;
    }

    public static String[] getMissingPermissions(Context context, boolean includeNotifications) {
        List<String> missing = new ArrayList<>();
        for (String perm : getNearbyDiscoveryPermissions()) {
            if (ContextCompat.checkSelfPermission(context, perm) != PackageManager.PERMISSION_GRANTED) {
                missing.add(perm);
            }
        }
        if (includeNotifications && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                missing.add(Manifest.permission.POST_NOTIFICATIONS);
            }
        }
        return missing.toArray(new String[0]);
    }

    public static String getNearbyPermissionRationale() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return "DNOVA needs the Nearby Wi-Fi Devices permission to discover and connect to local Wi-Fi Direct peers without using GPS or location tracking.";
        } else {
            return "On Android 12 and below, Android requires Fine Location permission to scan for nearby Wi-Fi Direct peers. DNOVA never collects or sends your GPS coordinates.";
        }
    }
}
