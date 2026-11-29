package com.example.dnova.vpn;

import androidx.annotation.NonNull;

import com.wireguard.android.backend.Tunnel;

public class DnovaWireGuardTunnel implements Tunnel {

    public interface StateCallback {
        void onTunnelStateChanged(State newState);
    }

    private final String name;
    private final StateCallback callback;

    public DnovaWireGuardTunnel(String name, StateCallback callback) {
        this.name = name;
        this.callback = callback;
    }

    @NonNull
    @Override
    public String getName() {
        return name;
    }

    @Override
    public void onStateChange(@NonNull State newState) {
        if (callback != null) {
            callback.onTunnelStateChanged(newState);
        }
    }
}
