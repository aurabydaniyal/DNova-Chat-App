package com.example.dnova.ui.onboarding;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

import com.example.dnova.DnovaApplication;
import com.example.dnova.R;
import com.example.dnova.ui.auth.UsernameSetupActivity;
import com.google.android.material.button.MaterialButton;

public class OnboardingActivity extends AppCompatActivity {

    private int currentStep = 0;

    private TextView tvStepCounter;
    private TextView tvSlideTag;
    private TextView tvSlideTitle;
    private TextView tvSlideDesc;
    private TextView tvSlideBullet;
    private View dot1;
    private View dot2;
    private View dot3;
    private MaterialButton btnNext;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        WindowCompat.enableEdgeToEdge(getWindow());
        setContentView(R.layout.activity_onboarding);

        View root = findViewById(R.id.onboardingRoot);
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            int pad = (int) (24 * getResources().getDisplayMetrics().density);
            v.setPadding(pad + bars.left, pad + bars.top, pad + bars.right, pad + bars.bottom);
            return insets;
        });

        tvStepCounter = findViewById(R.id.tvStepCounter);
        tvSlideTag = findViewById(R.id.tvSlideTag);
        tvSlideTitle = findViewById(R.id.tvSlideTitle);
        tvSlideDesc = findViewById(R.id.tvSlideDesc);
        tvSlideBullet = findViewById(R.id.tvSlideBullet);
        dot1 = findViewById(R.id.dot1);
        dot2 = findViewById(R.id.dot2);
        dot3 = findViewById(R.id.dot3);
        btnNext = findViewById(R.id.btnNext);
        MaterialButton btnSkip = findViewById(R.id.btnSkip);

        btnSkip.setOnClickListener(v -> finishOnboarding());
        btnNext.setOnClickListener(v -> {
            if (currentStep < 2) {
                currentStep++;
                renderStep();
            } else {
                finishOnboarding();
            }
        });

        renderStep();
    }

    private void renderStep() {
        tvStepCounter.setText((currentStep + 1) + " / 3");
        dot1.setBackgroundResource(currentStep == 0 ? R.drawable.bg_badge_solid : R.drawable.bg_badge_outline);
        dot2.setBackgroundResource(currentStep == 1 ? R.drawable.bg_badge_solid : R.drawable.bg_badge_outline);
        dot3.setBackgroundResource(currentStep == 2 ? R.drawable.bg_badge_solid : R.drawable.bg_badge_outline);

        if (currentStep == 0) {
            tvSlideTag.setText("NEARBY P2P SCOPE");
            tvSlideTitle.setText(R.string.onboarding_slide1_title);
            tvSlideDesc.setText(R.string.onboarding_slide1_desc);
            tvSlideBullet.setText("• LAN DNS-SD & Wi-Fi Direct discovery\n• Ephemeral ECDH + AES-256-GCM sessions\n• Works without internet after setup when nearby");
            btnNext.setText("Continue");
        } else if (currentStep == 1) {
            tvSlideTag.setText("DEVICE IDENTITY");
            tvSlideTitle.setText(R.string.onboarding_slide2_title);
            tvSlideDesc.setText(R.string.onboarding_slide2_desc);
            tvSlideBullet.setText("• Private key stays inside Android Keystore\n• Automatic immediate activation—zero admin queue\n• Another device cannot take over your username");
            btnNext.setText("Continue");
        } else {
            tvSlideTag.setText("PERMISSIONS & WIREGUARD VPN");
            tvSlideTitle.setText(R.string.onboarding_slide3_title);
            tvSlideDesc.setText(R.string.onboarding_slide3_desc);
            tvSlideBullet.setText("• Permissions requested just-in-time with clear reasons\n• SAF file picker—no broad storage permission\n• Real WireGuard VPN when you import a gateway .conf");
            btnNext.setText("Get Started");
        }
    }

    private void finishOnboarding() {
        DnovaApplication.getInstance().getServices().vault.setOnboardingDone(true);
        startActivity(new Intent(this, UsernameSetupActivity.class));
        finish();
    }
}
