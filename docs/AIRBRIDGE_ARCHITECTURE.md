# AirBridge — M4 Controlled File Transfer

## Implemented
- M1: CameraX front-camera preview and MediaPipe 21-point hand landmarks.
- M2: Open-palm, pinch/grab, hold, release, and basic movement heuristics.
- M3: Nearby Connections discovery, automatic app connection, and HELLO/ACK app protocol.
- M4 prototype: user selects a local file through Android's document picker; sender copies it into app cache and sends it to a connected AirBridge peer.
- Receiver only accepts file payloads while its user-enabled Nearby session is running.
- Transfer metadata includes payload ID, sanitized display name, byte length, and SHA-256.
- Receiver rejects files over 50 MB, missing metadata, size mismatches, or SHA-256 mismatches.
- Android 10+ saves verified files to Downloads/AirBridge; Android 8/9 saves to the app-specific Downloads/AirBridge folder.
- Incoming file payloads are staged until the receiver performs a local pinch-and-release gesture; a release grants a 15-second drop authorization window.
- No per-transfer receiver Accept button is used; the receiver gesture is the final local drop action.

## Two-phone test
1. Build/install the same APK on two Android phones with Google Play services.
2. On both phones, grant Nearby permissions and start the Nearby session.
3. Wait until both sides report the AirBridge peer handshake is complete / ready.
4. On the receiver, start hand tracking and keep the app in the foreground.
5. On the sender, tap Choose file to send and select a small test file.
6. When the receiver reports that the file is ready, pinch and hold in front of its camera, then release. The receiver's release gesture opens a 15-second save window. If the file is not ready before that window expires, repeat the pinch-and-release gesture.
7. Check Downloads/AirBridge (Android 10+) or the app-specific Downloads folder (Android 8/9).
8. Stop the Nearby session when finished.

## Important boundaries
- This milestone sends a user-selected file, not an automatic screenshot or arbitrary screen content.
- The sender still chooses a file manually; sender-side grab/move/release does not yet select or transmit arbitrary on-screen content.
- Receiver drop authorization is a local gesture gate, not cryptographic identity authentication. Keep the app in the foreground and hand tracking active on the receiving phone.
- MediaProjection screen capture requires a separate Android system consent flow and is not implemented here.
- Nearby Connections provides encrypted transport, and SHA-256 detects corruption; neither the HELLO/ACK string nor an unkeyed hash proves the sender's identity. Do not treat this as trusted-device authentication.
- Both devices need AirBridge, Google Play services, and an explicitly enabled Nearby session. Non-GMS Huawei transport remains a later milestone.

## Next
- M5 follow-up: MediaProjection system-consent capture, stronger peer authentication, retry/cancel handling, and Huawei/non-GMS transport fallback.
