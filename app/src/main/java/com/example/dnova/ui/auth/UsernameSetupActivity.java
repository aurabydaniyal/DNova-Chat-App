package com.example.dnova.ui.auth;

import android.content.Intent;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

import com.example.dnova.DnovaApplication;
import com.example.dnova.MainActivity;
import com.example.dnova.R;
import com.example.dnova.ServiceLocator;
import com.example.dnova.core.UsernameValidator;
import com.example.dnova.data.db.entity.LocalIdentityEntity;
import com.example.dnova.data.remote.ApiModels;
import com.example.dnova.data.repository.IdentityRepository;
import com.example.dnova.ui.common.DnovaLoaderView;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

public class UsernameSetupActivity extends AppCompatActivity {

    private ServiceLocator services;
    private TextInputLayout tilUsername;
    private TextInputEditText etUsername;
    private TextView tvValidationHint;
    private LinearLayout layoutStatusBanner;
    private DnovaLoaderView setupLoader;
    private TextView tvSetupStatus;
    private TextView tvApiStatus;
    private MaterialButton btnRegister;
    private boolean registering = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        WindowCompat.enableEdgeToEdge(getWindow());
        setContentView(R.layout.activity_username_setup);

        View root = findViewById(R.id.setupRoot);
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.ime());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });

        services = DnovaApplication.getInstance().getServices();

        tilUsername = findViewById(R.id.tilUsername);
        etUsername = findViewById(R.id.etUsername);
        tvValidationHint = findViewById(R.id.tvValidationHint);
        layoutStatusBanner = findViewById(R.id.layoutStatusBanner);
        setupLoader = findViewById(R.id.setupLoader);
        tvSetupStatus = findViewById(R.id.tvSetupStatus);
        tvApiStatus = findViewById(R.id.tvApiStatus);
        btnRegister = findViewById(R.id.btnRegister);

        etUsername.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                validateLive(s != null ? s.toString() : "");
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });

        etUsername.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                attemptRegister();
                return true;
            }
            return false;
        });

        btnRegister.setOnClickListener(v -> attemptRegister());
        checkBackendHealth();
    }

    private void checkBackendHealth() {
        services.identityRepository.checkHealth(new IdentityRepository.Callback<ApiModels.HealthResponse>() {
            @Override
            public void onSuccess(ApiModels.HealthResponse result) {
                tvApiStatus.setText("Directory API online (" + result.service + " v" + result.version + ")");
            }

            @Override
            public void onError(String code, String message) {
                tvApiStatus.setText("Directory API unreachable (" + code + ") — internet is required to register a username.");
            }
        });
    }

    private void validateLive(String input) {
        if (input.isEmpty()) {
            tilUsername.setError(null);
            tvValidationHint.setText(R.string.username_policy_hint);
            return;
        }
        UsernameValidator.ValidationResult res = UsernameValidator.validateForRegistration(input);
        if (res.valid) {
            tilUsername.setError(null);
            tvValidationHint.setText("Valid format · ready to check uniqueness & activate.");
        } else {
            tilUsername.setError(res.errorMessage);
            tvValidationHint.setText(res.errorMessage);
        }
    }

    private void attemptRegister() {
        if (registering) {
            return;
        }
        String raw = etUsername.getText() != null ? etUsername.getText().toString() : "";
        UsernameValidator.ValidationResult validation = UsernameValidator.validateForRegistration(raw);
        if (!validation.valid) {
            tilUsername.setError(validation.errorMessage);
            showStatusBanner(false, validation.errorMessage);
            return;
        }

        registering = true;
        btnRegister.setEnabled(false);
        etUsername.setEnabled(false);
        tilUsername.setError(null);
        showStatusBanner(true, "Generating Android Keystore EC P-256 key, signing DNOVA-REGISTER-V1 challenge, and activating @" + validation.normalizedDisplay + "...");

        services.identityRepository.registerUsername(raw, new IdentityRepository.Callback<LocalIdentityEntity>() {
            @Override
            public void onSuccess(LocalIdentityEntity identity) {
                registering = false;
                showStatusBanner(false, "Activated @" + identity.username + " immediately! Launching DNOVA...");
                services.ensureP2pServicesStarted();
                etUsername.postDelayed(() -> {
                    Intent intent = new Intent(UsernameSetupActivity.this, MainActivity.class);
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
                    startActivity(intent);
                    finish();
                }, 450L);
            }

            @Override
            public void onError(String code, String message) {
                registering = false;
                btnRegister.setEnabled(true);
                etUsername.setEnabled(true);

                String friendly;
                if ("USERNAME_TAKEN".equals(code)) {
                    friendly = "That username is already registered to another device. Please choose a different username.";
                    tilUsername.setError("Username unavailable — try another");
                } else if ("DEVICE_ALREADY_REGISTERED".equals(code)) {
                    friendly = "This device key is already bound to an existing username. Clear key or choose a fresh identity.";
                } else if ("OFFLINE".equals(code) || "TIMEOUT".equals(code)) {
                    friendly = "Offline / timeout: Internet is required once for username registration. Please connect and retry.";
                } else if ("RATE_LIMITED".equals(code)) {
                    friendly = "Rate limit reached. Wait a moment and retry.";
                } else {
                    friendly = message != null ? message : "Registration failed (" + code + ").";
                }
                showStatusBanner(false, friendly);
            }
        });
    }

    private void showStatusBanner(boolean loading, String text) {
        layoutStatusBanner.setVisibility(View.VISIBLE);
        setupLoader.setVisibility(loading ? View.VISIBLE : View.GONE);
        tvSetupStatus.setText(text);
    }
}
