package com.example.dnova.ui.files;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.FileProvider;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.example.dnova.DnovaApplication;
import com.example.dnova.R;
import com.example.dnova.ServiceLocator;
import com.example.dnova.data.db.entity.FileTransferEntity;
import com.example.dnova.data.repository.IdentityRepository;

import java.io.File;

public class FileTransferActivity extends AppCompatActivity implements FileTransferAdapter.Listener {

    private ServiceLocator services;
    private FileTransferAdapter adapter;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        WindowCompat.enableEdgeToEdge(getWindow());
        setContentView(R.layout.activity_file_transfers);

        View root = findViewById(R.id.fileTransfersRoot);
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });

        services = DnovaApplication.getInstance().getServices();
        findViewById(R.id.btnBack).setOnClickListener(v -> finish());

        RecyclerView rv = findViewById(R.id.rvTransfers);
        LinearLayout emptyLayout = findViewById(R.id.layoutEmptyTransfers);
        rv.setLayoutManager(new LinearLayoutManager(this));
        adapter = new FileTransferAdapter(this);
        rv.setAdapter(adapter);

        services.fileTransferRepository.observeAllTransfers().observe(this, list -> {
            adapter.setItems(list);
            emptyLayout.setVisibility((list == null || list.isEmpty()) ? View.VISIBLE : View.GONE);
        });
    }

    @Override
    public void onAccept(FileTransferEntity entity) {
        services.fileTransferRepository.acceptIncomingTransfer(entity.transferId);
    }

    @Override
    public void onDecline(FileTransferEntity entity) {
        services.fileTransferRepository.declineIncomingTransfer(entity.transferId);
    }

    @Override
    public void onCancel(FileTransferEntity entity) {
        services.fileTransferRepository.cancelTransfer(entity.transferId);
    }

    @Override
    public void onOpen(FileTransferEntity entity) {
        launchFileAction(entity, Intent.ACTION_VIEW, "Open file safely");
    }

    @Override
    public void onShare(FileTransferEntity entity) {
        launchFileAction(entity, Intent.ACTION_SEND, "Share received file");
    }

    @Override
    public void onRetry(FileTransferEntity entity) {
        services.fileTransferRepository.retryOutgoingTransfer(entity.transferId,
                new IdentityRepository.Callback<FileTransferEntity>() {
                    @Override
                    public void onSuccess(FileTransferEntity result) {
                        Toast.makeText(FileTransferActivity.this, "Offer re-sent.", Toast.LENGTH_SHORT).show();
                    }

                    @Override
                    public void onError(String code, String message) {
                        Toast.makeText(FileTransferActivity.this, message, Toast.LENGTH_LONG).show();
                    }
                });
    }

    private void launchFileAction(FileTransferEntity entity, String action, String chooserTitle) {
        if (entity.localUriOrPath == null) return;
        try {
            File file = new File(entity.localUriOrPath);
            if (!file.exists()) {
                Toast.makeText(this, "File not found on disk.", Toast.LENGTH_SHORT).show();
                return;
            }
            Uri contentUri = FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", file);
            Intent intent = new Intent(action);
            if (Intent.ACTION_SEND.equals(action)) {
                intent.setType(entity.mimeType);
                intent.putExtra(Intent.EXTRA_STREAM, contentUri);
            } else {
                intent.setDataAndType(contentUri, entity.mimeType);
            }
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(intent, chooserTitle));
        } catch (Exception e) {
            Toast.makeText(this, "No compatible app available.", Toast.LENGTH_SHORT).show();
        }
    }
}
