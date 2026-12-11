# AirBridge — Gesture-to-Gesture Nearby Sharing

## Runtime
- A user-started foreground service runs CameraX + MediaPipe hand tracking.
- A closed fist captures a screenshot through the enabled Accessibility service.
- The original screenshot remains in the sender's gallery.
- AirBridge copies each capture to an immutable, app-private snapshot so an in-flight transfer cannot be changed by a later capture.

## Nearby network
- Google Play services Nearby Connections is used with the P2P_CLUSTER strategy.
- Each AirBridge device advertises and discovers simultaneously, supporting many-to-many nearby connections.
- Nearby Connections uses Bluetooth, BLE, and Wi-Fi radios to establish a direct offline link. Devices do not need the same Wi-Fi network, a hotspot, or internet access. Bluetooth and Wi-Fi radios must be enabled, and required Android runtime permissions must be granted.
- Connection requests are automatically accepted to provide the requested silent, hands-free behavior.
- Devices without compatible Google Play services cannot use this transport; a separate fallback transport is required for those devices.

## Gesture-to-gesture protocol
- Fist capture announces a timestamped READY message to connected peers.
- On open palm, a receiver asks peers for their latest-capture announcements and requests the newest announced screenshot.
- A sender handles each receiver request independently, so multiple receivers can receive the same screenshot concurrently.
- A later capture updates the sender's latest snapshot but does not alter a file payload that has already started.
- Future requests are served from the latest capture. Older screenshots remain in the sender's gallery and are never selected for transfer.

## Receive behavior
- Completed incoming file payloads are copied into Pictures/AirBridge.
- The receiver notification and Received speech announcement are preserved.
- Android may restrict automatically opening an Activity from the background; the notification remains the reliable tap-to-open fallback.

## Platform limitations
- Android permissions and radio state are controlled by the operating system.
- Google Nearby Connections requires compatible Google Play services and the relevant Bluetooth / nearby-device permissions.
- Fully silent connection acceptance is convenient but means nearby AirBridge devices are trusted automatically. Do not use this mode in untrusted public environments without adding a user-controlled trust mechanism.
- Force-stop, reboot, OEM battery controls, and Android background execution policy can stop or restrict the foreground service.