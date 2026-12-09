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
- Receiver-side pinch-and-release drop authorization before saving received files
- One-shot screen capture using Android's MediaProjection system consent prompt
- Captured screenshots saved to Pictures/AirBridge (Android 10+) or app-specific Pictures/AirBridge (Android 8/9)
- To transfer a screenshot, capture it with consent, then choose it using Choose file to send
- Package: `com.rizwan.airbridge`, minSdk 26
- Architecture: [docs/AIRBRIDGE_ARCHITECTURE.md](docs/AIRBRIDGE_ARCHITECTURE.md)

## Test
Install the same build on two Android phones with Google Play services. Start Nearby session on both and wait for peer readiness. On the receiver, start hand tracking. On the sender, choose a file. When the receiver reports the file is ready, perform a pinch-and-release gesture to authorize saving. To share a screenshot, tap Capture screen, approve Android's system prompt, then choose the saved screenshot from the sender's document picker.

## Limitations
Screen capture is a separate user-consented, one-shot action; it does not silently record the screen and is not yet triggered by the sender's grab/move/release gesture. The capture service stops after one frame. Stronger peer identity authentication, retry/cancel handling, and non-GMS/Huawei transport are not implemented. SHA-256 checks integrity but does not authenticate the sender. Do not use this prototype for sensitive files.

Experimental prototype, not a finished file-sharing product.
