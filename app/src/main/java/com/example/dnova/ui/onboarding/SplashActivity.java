package com.example.dnova.ui.onboarding;

import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.WindowCompat;

import com.example.dnova.DnovaApplication;
import com.example.dnova.MainActivity;
import com.example.dnova.R;
import com.example.dnova.ServiceLocator;
import com.example.dnova.data.db.entity.LocalIdentityEntity;
import com.example.dnova.ui.auth.UsernameSetupActivity;

public class SplashActivity extends AppCompatActivity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        WindowCompat.enableEdgeToEdge(getWindow());
        setContentView(R.layout.activity_splash);

        ServiceLocator services = DnovaApplication.getInstance().getServices();
        new Handler(Looper.getMainLooper()).postDelayed(() ->
                services.executors.diskIO().execute(() -> {
                    LocalIdentityEntity identity = services.identityRepository.getIdentitySync();
                    boolean onboardingDone = services.vault.isOnboardingDone();
                    services.executors.mainThread().execute(() -> {
                        if (isFinishing() || isDestroyed()) {
                            return;
                        }
                        Intent next;
                        if (identity != null && !identity.username.isEmpty()) {
                            services.ensureP2pServicesStarted();
                            next = new Intent(this, MainActivity.class);
                        } else if (!onboardingDone) {
                            next = new Intent(this, OnboardingActivity.class);
                        } else {
                            next = new Intent(this, UsernameSetupActivity.class);
                        }
                        startActivity(next);
                        finish();
                    });
                }), 900L);
    }
}
