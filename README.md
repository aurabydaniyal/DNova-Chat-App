# DNOVA

**DNOVA** (`v1.1.0`) is a native Android peer-to-peer encrypted messaging, voice calling, file sharing, and WireGuard VPN application crafted with a clean black-and-white monochrome interface.

## Key Features

- **Cryptographic Device Identity:** Passwordless, globally unique `@username` registration bound to a hardware-backed Android Keystore (`secp256r1`) keypair with instant activation.
- **Direct Encrypted Chat (`@username`):** 1:1 conversations over local **Wi-Fi (LAN / mDNS)** and **Wi-Fi Direct** using ephemeral ECDH + HKDF-SHA256 + **AES-256-GCM** with offline local queueing and honest delivery receipts (`Sent`, `Read`).
- **Voice Messages & Inline Image Previews:** Record and play encrypted AAC voice messages directly inside chat, send photos with inline thumbnails, and stream arbitrary files (up to 100 MB) via Android's Storage Access Framework with **SHA-256** verification.
- **Live Encrypted P2P Voice Calls:** Call connected nearby peers directly with verified **`@username`** caller ID, low-latency **UDP AES-256-GCM** audio streaming (with automatic encrypted **TCP fallback**), mute/speaker controls, foreground call notification, and in-chat call history.
- **Genuine WireGuard VPN & Live Profile Status:** Built-in Android `VpnService` + official WireGuard `GoBackend` supporting `.conf` profile import, RFC1918 split-tunnel LAN exclusion, live Rx/Tx/handshake telemetry, and a live VPN status card inside **Profile**.
- **Pure Monochrome Design:** Black (`#000000`), White (`#FFFFFF`), and System themes with zero cloud message/media relay.

## Technologies Used

- **Language & Platform:** Native Android (Java 11, XML Views, AndroidX, Material 3, `minSdk 24` / `targetSdk 36`)
- **Storage & Security:** Room SQLite (`androidx.room:room-runtime`), Android Keystore ECDSA `secp256r1` + AES-256-GCM encrypted vault, Ephemeral ECDH P-256, HKDF-SHA256, SHA-256
- **Networking & VoIP:** Android `NsdManager` (DNS-SD/mDNS), `WifiP2pManager` (Wi-Fi Direct), TCP sockets, UDP `DatagramSocket` VoIP with 64-packet sliding anti-replay window, `AudioRecord` / `AudioTrack` (`AcousticEchoCanceler`, `NoiseSuppressor`), OkHttp 5, Gson
- **VPN Tunnel:** Official WireGuard Android Tunnel (`com.wireguard.android:tunnel`, `GoBackend`, `VpnService`)
- **Backend Directory API:** Live DNOVA REST v1 Identity & Presence Directory (`https://dnova-endpoints.vercel.app`)
- **Testing:** JUnit 4, OkHttp MockWebServer, Robolectric, Room Testing

## Install

Download the latest signed APK (`DNOVA-v1.1.0.apk`) from the **[Releases](../../releases)** page and install it on Android 7.0+ devices.
