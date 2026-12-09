# AirBridge

**Transfer through the air.**

AirBridge is an Android prototype for gesture-driven nearby sharing: grab content on one phone, move your hand toward another phone, and drop it without manual pairing, QR codes, device selection, or a per-transfer Accept button.

## Current prototype
- Kotlin + Jetpack Compose Android app
- CameraX + MediaPipe hand landmarks
- Gesture recognition: open palm, grab/pinch, hold, release, and movement feedback
- Nearby Connections P2P discovery and automatic app-to-app connection
- HELLO/ACK app protocol handshake
- User-controlled nearby session; both phones must enable it
- Package: `com.rizwan.airbridge`
- Minimum Android version: API 26
- GitHub Actions downloads the MediaPipe model and builds a debug APK
- Architecture: [docs/AIRBRIDGE_ARCHITECTURE.md](docs/AIRBRIDGE_ARCHITECTURE.md)

## Important limitations
M3 establishes a Nearby Connections session; it does not send files yet. HELLO/ACK confirms the AirBridge app protocol, not trusted user identity. Do not use this prototype for private-file transfer. Both devices need AirBridge and Google Play services. A non-GMS fallback for Huawei devices is planned separately. Android controls camera and screen-capture permissions.

## Roadmap
1. M1 — CameraX + MediaPipe hand landmarks
2. M2 — Gesture state machine
3. M3 — Nearby discovery and app session handshake (implemented)
4. M4 — Receiver-side Drop authorization and controlled payload transfer
5. M5 — Non-GMS transport fallback and OEM compatibility testing

Experimental prototype; not yet a complete file-transfer product.
