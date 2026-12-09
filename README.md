# AirBridge

**Transfer through the air.**

Gesture-driven Android nearby sharing prototype.

## Current prototype
- Kotlin + Jetpack Compose
- CameraX + MediaPipe hand landmarks
- Open palm, pinch/grab, hold, release, movement feedback, and live 4-way hand direction (left/right/up/down)
- Nearby Connections P2P discovery and automatic app-to-app connection
- HELLO/ACK app protocol handshake
- User-selected content staging followed by sender pinch-and-release transfer to connected peer
- Receiver pinch-and-release drop authorization before saving received files
- 50 MB size limit and receiver-side SHA-256 integrity verification
- Receiver-side pinch-and-release drop authorization before saving received files
- One-shot screen capture using Android's MediaProjection system consent prompt
- Captured screenshots saved to Pictures/AirBridge (Android 10+) or app-specific Pictures/AirBridge (Android 8/9)
- To transfer a screenshot, capture it with consent, stage it, then pinch and release to send
- Package: `com.rizwan.airbridge`, minSdk 26
- Architecture: [docs/AIRBRIDGE_ARCHITECTURE.md](docs/AIRBRIDGE_ARCHITECTURE.md)

## Test
Install the same build on two Android phones with Google Play services. Start Nearby session on both and wait for peer readiness. On the receiver, start hand tracking. On the sender, stage a file once, then pinch and release to send it. On the receiver, perform a separate pinch-and-release gesture to authorize saving. To share a screenshot, tap Capture screen, approve Android's system prompt, then choose the saved screenshot from the sender's document picker.

## Limitations
Screen capture is a separate user-consented, one-shot action; it does not silently record the screen and is not triggered by the sender's gesture. The capture service stops after one frame. Gesture sending currently operates on a file explicitly staged by the user; it does not grab arbitrary content from other apps. Direction feedback is relative to the front-camera image and does not yet identify the physical location of another phone. Stronger peer identity authentication, retry/cancel handling, and non-GMS/Huawei transport are not implemented. SHA-256 checks integrity but does not authenticate the sender. Do not use this prototype for sensitive files.

Experimental prototype, not a finished file-sharing product.


## M8 gesture screenshot transfer prototype
- A closed-fist gesture requests Android MediaProjection consent; after the user approves the system prompt, AirBridge captures one screenshot, announces success with TextToSpeech, and sends it to the ready Nearby peer.
- The receiving phone's open-palm gesture authorizes saving the incoming screenshot. After integrity verification and save, AirBridge announces receipt with TextToSpeech.
- Android requires explicit system screen-capture consent. This is not silent capture; a consent prompt appears for each capture request. Both devices need AirBridge, active camera hand tracking, and a ready Nearby session. The receiving device must show an open palm within the authorization window.
- This prototype sends the screenshot immediately after capture; the receiver holds it until the open-palm gesture authorizes saving.
