# AirBridge — M3 Nearby Discovery and Session Handshake

## Implemented
- Google Nearby Connections dependency.
- P2P_CLUSTER advertising and discovery using the AirBridge package service ID.
- User-controlled Start/Stop nearby session.
- Runtime Bluetooth / nearby-device permissions by Android version.
- Automatic connection request to discovered AirBridge endpoints; no device picker.
- Connections are accepted only while the local session is running.
- App-level HELLO/ACK handshake after the Nearby connection succeeds.
- Stop action halts advertising, discovery, and active endpoints.

## How to test
1. Install the same debug build on two Android phones with Google Play services.
2. Grant Nearby/Bluetooth permissions on both phones.
3. Open AirBridge on both phones and tap Start nearby session.
4. Keep both apps in the foreground and devices within nearby range.
5. Watch the status text for discovery, connection, and handshake completion.
6. Tap Stop nearby session on either phone to end the session.

## Security boundary
Nearby Connections provides an encrypted connection layer. HELLO/ACK confirms that the remote endpoint speaks the AirBridge app protocol; it is not cryptographic user identity or trusted-device proof. Do not send private files in this milestone. The next milestone must add authenticated transfer metadata, replay protection, payload validation, and receiver-side Drop authorization.

## Compatibility
This milestone uses Google Play services Nearby Connections. Huawei and other devices without Google Play services are not supported by this transport yet; a BLE + Wi-Fi Direct/local socket fallback is a later milestone. Both phones need AirBridge installed and an explicitly started session. This does not connect to arbitrary phones.

## Remaining roadmap
1. M4 — Receiver-side Drop authorization, MediaProjection consent flow, and controlled payload transfer.
2. M5 — Non-GMS fallback and OEM compatibility testing.
