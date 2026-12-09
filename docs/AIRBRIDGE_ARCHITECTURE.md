# AirBridge — Technical Architecture

## Product goal

AirBridge is an Android application for gesture-driven, nearby device-to-device transfer. The intended interaction is: grab content on a sender phone, move the hand toward a receiver phone, and release it over the receiver. The receiver stores the content automatically without a manual pairing screen, QR scan, device picker, or per-transfer Accept button.

Both devices must have AirBridge installed and the receiving mode enabled. This is not an OS-wide feature and cannot deliver to a phone that has no compatible receiver software.

## Core modules

1. **Gesture Engine** — CameraX supplies camera frames; MediaPipe Hand Landmarker detects 21 hand landmarks. A gesture state machine identifies OPEN, PINCH/GRAB, HOLD, TRANSIT, DROP, and CANCEL.
2. **Screen Capture** — Android MediaProjection obtains user-approved screen captures. A screenshot cannot be silently captured by an ordinary third-party app.
3. **Discovery & Transport** — transport abstraction supports Google Nearby Connections where Google Play services are available, with a separate fallback adapter planned for devices without Google Play services (including some Huawei devices).
4. **Transfer Protocol** — metadata/control messages and image/file payloads; bounded payload size, checksums, transfer IDs, timeout and replay protection.
5. **Receive Policy** — automatic receiving only while the user has explicitly enabled AirBridge receiving. Incoming payloads are accepted only when a valid receiver-side DROP gesture and an active transfer session are detected.
6. **Storage** — received media is saved to an AirBridge album through MediaStore; transfer history and preferences are stored locally.

## Gesture and transfer state machine

IDLE -> DISCOVERING -> GRABBED -> IN_TRANSIT -> DROP_CONFIRMED -> TRANSFERRING -> SAVED

Failure or user cancellation returns to IDLE. A timeout or ambiguous hand tracking result must cancel rather than guess.

## Device discovery and compatibility

- Google Play services devices: Nearby Connections is the first transport adapter. It supports offline peer discovery and encrypted peer-to-peer transfer.
- Devices without Google Play services: implement a separate Android-native discovery/transport adapter, initially BLE discovery plus Wi-Fi Direct or a local Wi-Fi socket. This is a later compatibility milestone, not part of the initial scaffold.
- Manual pairing and QR codes are not part of the intended user flow.
- Android versions, OEM battery policies, permissions, and Wi-Fi/Bluetooth capabilities vary. "All Android phones" is a compatibility goal, not a guarantee.

## Security

- Do not silently accept arbitrary nearby files.
- Auto-receive is enabled only by an explicit user-controlled receiving switch/session.
- Use authenticated ephemeral key agreement, per-session keys, authenticated metadata, replay protection, strict file size/type limits, and safe filenames.
- Nearby Connections' transport encryption does not remove the need for application-level authorization and a clear receiver policy.
- Unknown devices are not permanently trusted. No user-visible pairing is required, but each transfer must be bound to the active gesture session.

## Android platform constraints

- Camera access requires runtime permission and is subject to Android foreground/while-in-use restrictions.
- Reliable hand-to-hand transfer requires both AirBridge instances to be active with their cameras available during the gesture. A normal app cannot continuously inspect camera frames while fully closed or silently run camera capture in the background.
- Screen capture requires Android's MediaProjection user-consent flow.
- On Android 12+ and 14+, foreground-service start and type requirements apply.

## Milestones

- M0: project scaffold and CI APK build.
- M1: CameraX preview and MediaPipe hand-landmark overlay.
- M2: gesture state machine and local screenshot capture flow.
- M3: nearby discovery and authenticated transfer between two test phones.
- M4: receiver-side hand/drop detection and automatic save.
- M5: non-GMS fallback and broad OEM compatibility testing.
