# AirBridge — Background Service

The app UI remains an empty black screen. On launch, MainActivity starts a foreground service.

- The service displays an ongoing notification.
- Text-to-speech announces: "The application is running on background" once when explicitly started from the Activity.
- START_STICKY requests that Android recreate the service if the process is reclaimed, but Android does not guarantee continuous execution.
- Swiping the Activity from Recents does not intentionally stop the service.
- Force-stop, reboot, OEM battery controls, and Android system policy can stop or restrict it.
- No camera, microphone, gesture, screenshot, Nearby, or file-transfer functionality is present.

The foreground service is declared as specialUse with a descriptive subtype and is user-started from the visible Activity.
