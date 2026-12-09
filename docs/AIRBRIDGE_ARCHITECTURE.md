# AirBridge — M2 Gesture State Machine

## Implemented in M1
- Camera permission request and CameraX front-camera preview.
- MediaPipe Hand Landmarker in LIVE_STREAM mode.
- One-hand detection with 21 normalized landmark coordinates.
- Landmark overlay and start/stop controls.

## Implemented in M2
- Open-palm recognition using finger-tip/PIP landmark positions.
- Pinch recognition using thumb-tip/index-tip distance.
- Gesture states: OPEN PALM, GRAB, HOLD (after 450 ms), RELEASE.
- Basic hand movement feedback from consecutive hand-center positions.
- Gesture state and movement status displayed in the app.
- MediaPipe timestamps are converted from nanoseconds to milliseconds.

## Gesture model
The current prototype uses normalized landmark heuristics:
- Pinch: distance between landmarks 4 and 8 is below 0.055.
- Open palm: at least three non-thumb fingertips are above their PIP joints, with the thumb extended.
- Hold: pinch remains active for at least 450 ms.
- Release: a previously active pinch ends.

Thresholds are initial heuristics, not calibrated across all hand sizes, camera orientations, or OEM camera pipelines. Front-camera mirroring and preview crop alignment may require device-specific tuning.

## Safety and capture boundary
M2 recognizes gestures only. It does not silently capture the screen or take a screenshot. Android screen capture must use the system MediaProjection consent flow; that user-visible permission step will be integrated with the capture milestone. A hand gesture alone cannot bypass Android's screen-capture permission.

## Remaining roadmap
1. M3 — Nearby device discovery and authenticated transfer.
2. M4 — Receiver-side drop detection and automatic save during an explicitly enabled receiving session.
3. M5 — Non-GMS transport fallback and OEM compatibility testing.

Both devices must have AirBridge installed and an active receiving session for the planned gesture transfer. This prototype does not transfer to arbitrary phones.
