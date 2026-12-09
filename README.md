# AirBridge

**Transfer through the air.**

AirBridge is an Android prototype for gesture-driven nearby sharing: grab content on one phone, move your hand toward another phone, and drop it without manual pairing, QR codes, device selection, or a per-transfer Accept button.

## Current prototype

- Native Android app: Kotlin + Jetpack Compose
- Package: `com.rizwan.airbridge`
- Minimum Android version: API 26 (Android 8.0)
- Initial dark UI scaffold and receiving-mode toggle
- GitHub Actions workflow for debug APK builds
- Architecture: [docs/AIRBRIDGE_ARCHITECTURE.md](docs/AIRBRIDGE_ARCHITECTURE.md)

## Important requirements

Both phones need AirBridge installed. Automatic receiving is available only while the user has explicitly enabled the receiving session. Android camera and screen-capture permissions remain controlled by Android. Support for phones without Google Play services requires a separate transport implementation and is planned as a compatibility milestone.

## Roadmap

1. CameraX + MediaPipe hand landmark tracking
2. Gesture state machine and screenshot capture
3. Nearby device discovery and encrypted peer-to-peer transfer
4. Receiver-side drop detection and automatic save
5. Non-GMS transport fallback and OEM compatibility testing

This is an experimental prototype, not yet a complete file-transfer product.
