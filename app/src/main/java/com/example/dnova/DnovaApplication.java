package com.example.dnova;

import android.app.Application;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.LifecycleOwner;
import androidx.lifecycle.ProcessLifecycleOwner;

import com.example.dnova.core.DnovaConstants;

public class DnovaApplication extends Application implements DefaultLifecycleObserver {

    private static DnovaApplication instance;
    private ServiceLocator serviceLocator;

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        serviceLocator = new ServiceLocator(this);
        applySavedTheme(serviceLocator.vault.getThemeMode());
        ProcessLifecycleOwner.get().getLifecycle().addObserver(this);
    }

    public static DnovaApplication getInstance() {
        return instance;
    }

    public ServiceLocator getServices() {
        return serviceLocator;
    }

    public static void applySavedTheme(String mode) {
        if (DnovaConstants.THEME_LIGHT.equals(mode)) {
            AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO);
        } else if (DnovaConstants.THEME_SYSTEM.equals(mode)) {
            AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);
        } else {
            AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES);
        }
    }

    @Override
    public void onStart(@NonNull LifecycleOwner owner) {
        // App moved to foreground: resume online presence heartbeat & local P2P if registered
        serviceLocator.ensureP2pServicesStarted();
    }

    @Override
    public void onStop(@NonNull LifecycleOwner owner) {
        // App moved to background: best-effort offline presence signal (server 90s TTL is fallback)
        serviceLocator.identityRepository.stopPresenceHeartbeat(true);
    }
}
