# AirBridge — M5 Consent-Based Screen Capture

## Implemented
- M1: CameraX front-camera preview and MediaPipe 21-point hand landmarks.
- M2: Open-palm, pinch/grab, hold, release, and basic movement heuristics.
- M3: Nearby Connections discovery, automatic app connection, and HELLO/ACK app protocol.
- M4 prototype: user selects a local file through Android's document picker; sender copies it into app cache and sends it to a connected AirBridge peer.
- Receiver stages incoming files until a local pinch-and-release gesture grants a 15-second save authorization window.
- Transfer metadata includes payload ID, sanitized display name, byte length, and SHA-256. Receiver rejects files over 50 MB and size/checksum mismatches.
- M5 slice: a dedicated foreground service performs a one-shot MediaProjection capture only after the user approves Android's system screen-capture consent prompt.
- Captured screenshots are saved to Pictures/AirBridge on Android 10+ and app-specific Pictures/AirBridge on Android 8/9.
- A screenshot can then be selected in the existing document picker and sent through Nearby Connections.
- MediaProjection service stops after one frame and releases its virtual display and projection.

## Two-phone test
1. Build/install the same APK on two Android phones with Google Play services.
2. On both phones, grant Nearby permissions and start the Nearby session.
3. Wait until both sides report the AirBridge peer handshake is complete / ready.
4. On the receiver, start hand tracking and keep the app in the foreground.
5. On the sender, tap Choose file to send and select a small test file.
6. When the receiver reports the file is ready, pinch and release to authorize saving.
7. To capture a screenshot on the sender, tap Capture screen (with permission), review and approve Android's system prompt, then wait for the one-shot capture notification to disappear.
8. Tap Choose file to send and select the AirBridge-Screen image from Pictures/AirBridge, then send it to the connected peer.
9. Stop the Nearby session when finished.

## Important boundaries
- Screen capture is never silent: Android's MediaProjection system consent prompt is required for every capture session.
- This is a one-frame capture, not continuous screen recording. It is currently a separate button action and is not yet linked to sender-side grab/move/release.
- Receiver drop authorization is a local gesture gate, not cryptographic identity authentication. Keep the app in the foreground and hand tracking active on the receiving phone.
- Nearby Connections provides encrypted transport, and SHA-256 detects corruption; neither the HELLO/ACK string nor an unkeyed hash proves the sender's identity. Do not treat this as trusted-device authentication.
- Both devices need AirBridge, Google Play services, and an explicitly enabled Nearby session. Non-GMS Huawei transport remains a later milestone.
- Do not use this prototype for sensitive files.

## Next
- Stronger peer authentication, retry/cancel handling, and Huawei/non-GMS transport fallback.
- Integrate sender-side grab/move/release with content selection and transfer initiation.


## M6 — Sender gesture-triggered staged transfer

The sender can now select a document once to stage its content. The app retains the selected content URI for the current Nearby session. The next pinch-release edge on the sender consumes that staged URI and starts the existing bounded file transfer. The staged item is cleared after triggering and is discarded when the Nearby session stops. The receiver still has its own pinch-release drop authorization gate.

This milestone removes the need to tap a separate send button for each transfer, but it does not provide arbitrary cross-app drag capture. Content must be explicitly selected/staged first. Screenshots still require the Android MediaProjection consent flow and one-shot capture before staging. The current HELLO/ACK peer handshake remains non-cryptographic.


## M7 — Directional hand movement

GestureTracker now returns a third signal alongside the gesture and movement state: LEFT, RIGHT, UP, DOWN, or CENTER. It estimates direction from frame-to-frame movement of the wrist/middle-MCP hand center, with a small dead zone to reduce jitter. The main screen displays the current direction live while hand tracking is active.

Direction is relative to the front-camera image coordinates. The preview and tracker may not have identical mirroring on every device, so physical left/right interpretation must be validated on real phones. This milestone is directional feedback only: it does not claim to know where a second phone is located, and it does not yet route a drop toward a spatially discovered peer.

## M7 test

1. Install the latest CI APK and grant camera permission.
2. Start hand tracking and hold your hand in view.
3. Move your hand slowly left, right, up, and down relative to the camera image.
4. Confirm HAND DIRECTION updates and returns to CENTER when the hand is steady.
5. Repeat with a pinch held to observe direction during a grab/hold gesture.


## M8 gesture screenshot transfer prototype
- A closed-fist gesture requests Android MediaProjection consent; after the user approves the system prompt, AirBridge captures one screenshot, announces success with TextToSpeech, and sends it to the ready Nearby peer.
- The receiving phone's open-palm gesture authorizes saving the incoming screenshot. After integrity verification and save, AirBridge announces receipt with TextToSpeech.
- Android requires explicit system screen-capture consent. This is not silent capture; a consent prompt appears for each capture request. Both devices need AirBridge, active camera hand tracking, and a ready Nearby session. The receiving device must show an open palm within the authorization window.
- This prototype sends the screenshot immediately after capture; the receiver holds it until the open-palm gesture authorizes saving.
