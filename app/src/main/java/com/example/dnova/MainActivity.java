package com.example.dnova;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.Fragment;

import com.example.dnova.data.db.entity.FileTransferEntity;
import com.example.dnova.ui.chats.ChatsFragment;
import com.example.dnova.ui.connections.ConnectionsFragment;
import com.example.dnova.ui.discover.DiscoverFragment;
import com.example.dnova.ui.files.FileTransferActivity;
import com.example.dnova.ui.profile.ProfileFragment;
import com.example.dnova.ui.vpn.VpnFragment;
import com.google.android.material.bottomnavigation.BottomNavigationView;

import java.util.List;

public class MainActivity extends AppCompatActivity {

    private ServiceLocator services;
    private BottomNavigationView bottomNavigation;
    private LinearLayout bannerIncomingFile;
    private TextView tvIncomingFileBanner;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        WindowCompat.enableEdgeToEdge(getWindow());
        setContentView(R.layout.activity_main);

        View root = findViewById(R.id.main);
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });

        services = DnovaApplication.getInstance().getServices();
        services.ensureP2pServicesStarted();

        bannerIncomingFile = findViewById(R.id.bannerIncomingFile);
        tvIncomingFileBanner = findViewById(R.id.tvIncomingFileBanner);
        findViewById(R.id.btnReviewIncomingFile).setOnClickListener(v ->
                startActivity(new Intent(this, FileTransferActivity.class)));

        bottomNavigation = findViewById(R.id.bottomNavigation);
        bottomNavigation.setOnItemSelectedListener(item -> {
            int id = item.getItemId();
            if (id == R.id.nav_chats) {
                switchFragment(new ChatsFragment());
                return true;
            } else if (id == R.id.nav_discover) {
                switchFragment(new DiscoverFragment());
                return true;
            } else if (id == R.id.nav_connections) {
                switchFragment(new ConnectionsFragment());
                return true;
            } else if (id == R.id.nav_vpn) {
                switchFragment(new VpnFragment());
                return true;
            } else if (id == R.id.nav_profile) {
                switchFragment(new ProfileFragment());
                return true;
            }
            return false;
        });

        if (savedInstanceState == null) {
            bottomNavigation.setSelectedItemId(R.id.nav_chats);
        }

        services.connectionManager.observeLastAlert().observe(this, alert -> {
            if (alert != null && !alert.isEmpty()) {
                Toast.makeText(this, alert, Toast.LENGTH_LONG).show();
                services.connectionManager.clearLastAlert();
            }
        });

        services.fileTransferRepository.observePendingIncoming().observe(this, this::updateIncomingBanner);
    }

    private void updateIncomingBanner(List<FileTransferEntity> pending) {
        if (pending == null || pending.isEmpty()) {
            bannerIncomingFile.setVisibility(View.GONE);
            return;
        }
        FileTransferEntity first = pending.get(0);
        bannerIncomingFile.setVisibility(View.VISIBLE);
        tvIncomingFileBanner.setText("Incoming file from @" + first.peerUsername + ": " + first.fileName);
    }

    public void navigateToDiscoverTab() {
        if (bottomNavigation != null) {
            bottomNavigation.setSelectedItemId(R.id.nav_discover);
        }
    }

    public void navigateToVpnTab() {
        if (bottomNavigation != null) {
            bottomNavigation.setSelectedItemId(R.id.nav_vpn);
        }
    }

    private void switchFragment(Fragment fragment) {
        getSupportFragmentManager()
                .beginTransaction()
                .replace(R.id.fragmentContainer, fragment)
                .commit();
    }
}
