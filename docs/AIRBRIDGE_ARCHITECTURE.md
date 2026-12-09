# AirBridge — M1 Camera and Hand Tracking

## Implemented in M1
- Camera permission request.
- CameraX front-camera preview.
- MediaPipe Hand Landmarker in LIVE_STREAM mode.
- One-hand detection with 21 landmark coordinates.
- Landmark dots rendered over the preview.
- Start/stop hand tracking controls.
- GitHub Actions downloads the official MediaPipe task model before building the APK.

## Model asset
The binary `hand_landmarker.task` is downloaded by CI from Google's MediaPipe model storage. For a local build, download the same model and place it at `app/src/main/assets/hand_landmarker.task`.

## Known M1 limitations
- The current preview overlay uses normalized landmark coordinates and is a prototype; front-camera mirroring/crop alignment may need device-specific calibration.
- Camera analysis uses the latest frame strategy to avoid queuing stale frames.
- This milestone detects landmarks only. Pinch/Grab/Release state recognition is M2.
- Both devices must have AirBridge active for the later hand-to-hand transfer experience.
- Screen capture and transfer are not implemented in this milestone.
