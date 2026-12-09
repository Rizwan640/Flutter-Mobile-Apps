# AirBridge

**Transfer through the air.**

Gesture-driven Android nearby sharing prototype.

## Current prototype
- Kotlin + Jetpack Compose
- CameraX + MediaPipe hand landmarks
- Open palm, pinch/grab, hold, release, and movement feedback
- Nearby Connections P2P discovery and automatic app-to-app connection
- HELLO/ACK app protocol handshake
- User-selected file transfer to connected peer
- 50 MB size limit and receiver-side SHA-256 integrity verification
- Automatic save during an explicitly enabled receiving session
- Android 10+: Downloads/AirBridge; Android 8/9: app-specific Downloads folder
- Package: `com.rizwan.airbridge`, minSdk 26
- Architecture: [docs/AIRBRIDGE_ARCHITECTURE.md](docs/AIRBRIDGE_ARCHITECTURE.md)

## Test
Install the same build on two Android phones with Google Play services, enable Nearby session on both, wait for peer readiness, then choose a file on the sender. The receiver saves it automatically after metadata, size, and checksum validation.

## Limitations
M4 currently transfers user-selected files; it does not yet capture the screen or trigger transfers from hand gestures. MediaProjection consent, receiver-side gesture drop, stronger peer authentication, retries/cancel, and non-GMS/Huawei transport are not implemented. SHA-256 checks integrity but does not authenticate the sender. Do not use this prototype for sensitive files.

Experimental prototype, not a finished file-sharing product.
