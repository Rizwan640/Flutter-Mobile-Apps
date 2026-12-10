# AirBridge

AirBridge currently launches to an empty black screen and starts a persistent Android foreground service.

## Background mode
- Starts automatically when the user opens AirBridge.
- Continues after the Activity is closed or the app is swiped from Recents, subject to Android system and manufacturer restrictions.
- Displays an ongoing notification while active.
- Speaks: "The application is running on background" when the service is started by the user opening the app.
- No camera, hand tracking, screenshot capture, Nearby discovery, or file transfer features are included.

The service uses Android's special-use foreground-service type. Android may stop it under force-stop, battery-management, or system restrictions. It does not silently relaunch after a force-stop or guarantee startup after reboot.

Package: `com.rizwan.airbridge`
Minimum Android version: API 26.
