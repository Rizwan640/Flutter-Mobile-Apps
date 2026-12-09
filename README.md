# AirBridge

**Transfer through the air.**

AirBridge is an Android prototype for gesture-driven nearby sharing: grab content on one phone, move your hand toward another phone, and drop it without manual pairing, QR codes, device selection, or a per-transfer Accept button.

## Current prototype

- Native Android app: Kotlin + Jetpack Compose
- CameraX front-camera preview
- MediaPipe Hand Landmarker with 21 landmark points
- Gesture state machine: open palm, pinch/grab, hold, release
- Basic hand movement feedback
- Package: `com.rizwan.airbridge`
- Minimum Android version: API 26 (Android 8.0)
- GitHub Actions downloads the MediaPipe model and builds a debug APK
- Architecture: [docs/AIRBRIDGE_ARCHITECTURE.md](docs/AIRBRIDGE_ARCHITECTURE.md)

## Build

GitHub Actions downloads Google's `hand_landmarker.task` model into the app assets before running `gradle assembleDebug`. For local builds, put that model at `app/src/main/assets/hand_landmarker.task`.

## Important requirements

Both phones need AirBridge installed. Automatic receiving is available only while the user has explicitly enabled the receiving session. Android camera and screen-capture permissions remain controlled by Android. Support for phones without Google Play services requires a separate transport implementation and is planned for a later compatibility milestone.

## Roadmap

1. CameraX + MediaPipe hand landmark tracking (M1)
2. Gesture state machine and movement feedback (M2 — implemented)
3. Nearby device discovery and authenticated transfer (M3)
4. Receiver-side drop detection and automatic save (M4)
5. Non-GMS transport fallback and OEM compatibility testing (M5)

This is an experimental prototype, not yet a complete file-transfer product.
