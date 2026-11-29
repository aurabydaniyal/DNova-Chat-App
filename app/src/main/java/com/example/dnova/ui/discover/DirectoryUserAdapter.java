package com.example.dnova.ui.discover;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.example.dnova.R;
import com.example.dnova.data.remote.ApiModels;
import com.google.android.material.button.MaterialButton;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Adapter for online-only directory search results (GET /api/v1/users/search).
 * Clearly shows that online presence does NOT imply direct LAN/Wi-Fi Direct reachability.
 */
public class DirectoryUserAdapter extends RecyclerView.Adapter<DirectoryUserAdapter.VH> {

    public interface Listener {
        void onVerifyDirectoryUser(ApiModels.OnlineSearchUserItem user);
    }

    private final Listener listener;
    private final List<ApiModels.OnlineSearchUserItem> items = new ArrayList<>();

    public DirectoryUserAdapter(Listener listener) {
        this.listener = listener;
    }

    public void setItems(List<ApiModels.OnlineSearchUserItem> list) {
        items.clear();
        if (list != null) {
            items.addAll(list);
        }
        notifyDataSetChanged();
    }

    public void appendItems(List<ApiModels.OnlineSearchUserItem> more) {
        if (more == null || more.isEmpty()) return;
        int start = items.size();
        items.addAll(more);
        notifyItemRangeInserted(start, more.size());
    }

    @NonNull
    @Override
    public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_directory_user, parent, false);
        return new VH(v);
    }

    @Override
    public void onBindViewHolder(@NonNull VH h, int position) {
        ApiModels.OnlineSearchUserItem item = items.get(position);
        String name = item.username != null && !item.username.isEmpty() ? item.username : "user";
        h.tvInitial.setText(name.substring(0, 1).toUpperCase(Locale.US));
        h.tvUsername.setText("@" + name);
        h.tvFingerprint.setText("Key hint: " + (item.fingerprintHint != null ? item.fingerprintHint : "-"));
        h.btnVerify.setOnClickListener(v -> listener.onVerifyDirectoryUser(item));
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static final class VH extends RecyclerView.ViewHolder {
        final TextView tvInitial;
        final TextView tvUsername;
        final TextView tvFingerprint;
        final MaterialButton btnVerify;

        VH(@NonNull View itemView) {
            super(itemView);
            tvInitial = itemView.findViewById(R.id.tvDirInitial);
            tvUsername = itemView.findViewById(R.id.tvDirUsername);
            tvFingerprint = itemView.findViewById(R.id.tvDirFingerprint);
            btnVerify = itemView.findViewById(R.id.btnDirVerify);
        }
    }
}
