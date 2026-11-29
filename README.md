# DNOVA

**DNOVA** is a native Android direct peer-to-peer messaging, file sharing, and WireGuard VPN application designed with a clean black-and-white monochrome interface.

## Project Summary

- **Cryptographic Device Identity:** Passwordless, globally unique username registration bound to a hardware-backed Android Keystore keypair with automatic activation and zero admin approval.
- **Direct Encrypted P2P Messaging:** Instagram-DM-inspired 1:1 chat over **LAN** (`NsdManager`) and **Wi-Fi Direct** (`WifiP2pManager`) using a shared forward-secret encrypted TCP transport with local offline persistence — no cloud message relay.
- **Direct File Transfers:** Storage Access Framework (SAF) streaming file sharing with explicit recipient consent, live progress tracking, and SHA-256 integrity verification.
- **Online Directory & Key Verification:** Ephemeral online presence heartbeats and online username search strictly separated from local P2P reachability, enabling peer public-key verification.
- **Genuine WireGuard VPN:** Built-in Android `VpnService` + WireGuard `GoBackend` integration supporting user-imported `.conf` profiles and optional split-tunnel LAN exclusion.

## Technologies Used

- **Language & Platform:** Native Android (Java 11, XML Views, AndroidX, Material 3, minSdk 24 / targetSdk 37)
- **Local Storage:** Room SQLite (`androidx.room:room-runtime`) & Android Keystore AES-256-GCM encrypted vault
- **Cryptography:** Android Keystore ECDSA (`secp256r1` / `SHA256withECDSA`), Ephemeral ECDH P-256, HKDF-SHA256, AES-256-GCM, SHA-256
- **Peer Discovery & Networking:** Android `NsdManager` (DNS-SD / mDNS), `WifiP2pManager` (Wi-Fi Direct), TCP sockets, OkHttp 5, Gson
- **VPN Tunnel:** Official WireGuard Android Tunnel (`com.wireguard.android:tunnel`, `GoBackend`, `VpnService`)
- **Backend Integration:** Live DNOVA REST v1 Identity & Presence Directory API (`https://dnova-endpoints.vercel.app`)
- **Testing:** JUnit 4, OkHttp MockWebServer, Robolectric, Room Testing
