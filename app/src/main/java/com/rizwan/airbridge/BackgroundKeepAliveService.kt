package com.rizwan.airbridge

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import java.io.File
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.media.RingtoneManager
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarkerResult
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class BackgroundKeepAliveService : LifecycleService() {
    private var textToSpeech: TextToSpeech? = null
    private var receivedTts: TextToSpeech? = null
    private var announcedThisStart = false
    private var cameraProvider: ProcessCameraProvider? = null
    private var handLandmarker: HandLandmarker? = null
    private var cameraExecutor: ExecutorService? = null
    private var lastHandCount = -1
    private var fistGestureLatched = false
    private var lastScreenshotRequestAt = 0L
    private var openPalmGestureLatched = false
    private var candidateGesture = 0
    private var candidateSinceMs = 0L
    private var lastTransferRequestAt = 0L
    private var pendingScreenshotSinceSeconds = 0L
    private var screenshotObserver: ContentObserver? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        startAsCameraForegroundService()
        AirBridgeTransferManager.onReceiveComplete = { receivedUri ->
            Handler(Looper.getMainLooper()).post { announceScreenshotReceived(receivedUri) }
        }
        AirBridgeTransferManager.start(applicationContext)
        registerScreenshotObserver()
        startHandTracking()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent?.getBooleanExtra(EXTRA_ANNOUNCE_START, false) == true && !announcedThisStart) {
            announcedThisStart = true
            announceRunning()
        }
        return START_STICKY
    }

    private fun startAsCameraForegroundService() {
        val notification = buildNotification("Loading hand tracking model…")
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA or
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun startHandTracking() {
        if (cameraExecutor != null) return
        cameraExecutor = Executors.newSingleThreadExecutor()

        cameraExecutor?.execute {
            try {
                val baseOptions = BaseOptions.builder()
                    .setModelAssetPath(HAND_LANDMARKER_MODEL)
                    .build()
                val options = HandLandmarker.HandLandmarkerOptions.builder()
                    .setBaseOptions(baseOptions)
                    .setRunningMode(RunningMode.VIDEO)
                    .setNumHands(2)
                    .setMinHandDetectionConfidence(0.5f)
                    .setMinTrackingConfidence(0.5f)
                    .setMinHandPresenceConfidence(0.5f)
                    .build()
                handLandmarker = HandLandmarker.createFromOptions(this, options)
                ContextCompat.getMainExecutor(this).execute { bindCameraAnalysis() }
            } catch (error: Exception) {
                updateNotification("Hand tracking model could not start")
            }
        }
    }

    private fun bindCameraAnalysis() {
        val providerFuture = ProcessCameraProvider.getInstance(this)
        providerFuture.addListener({
            try {
                val provider = providerFuture.get()
                cameraProvider = provider

                val analysis = ImageAnalysis.Builder()
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()

                val executor = cameraExecutor ?: return@addListener
                analysis.setAnalyzer(executor) { imageProxy ->
                    analyzeFrame(imageProxy)
                }

                provider.unbindAll()
                provider.bindToLifecycle(
                    this,
                    CameraSelector.DEFAULT_FRONT_CAMERA,
                    analysis
                )
                updateNotification("Hand tracking active · Show your hand")
            } catch (error: Exception) {
                updateNotification("Hand tracking unavailable · Check camera access")
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun analyzeFrame(imageProxy: ImageProxy) {
        val landmarker = handLandmarker
        if (landmarker == null) {
            imageProxy.close()
            return
        }

        var bitmap: Bitmap? = null
        var rotatedBitmap: Bitmap? = null
        var proxyClosed = false
        try {
            bitmap = Bitmap.createBitmap(
                imageProxy.width,
                imageProxy.height,
                Bitmap.Config.ARGB_8888
            )
            bitmap.copyPixelsFromBuffer(imageProxy.planes[0].buffer)
            val rotation = imageProxy.imageInfo.rotationDegrees
            val timestampMs = imageProxy.imageInfo.timestamp / 1_000_000L
            imageProxy.close()
            proxyClosed = true

            val matrix = Matrix().apply { postRotate(rotation.toFloat()) }
            rotatedBitmap = Bitmap.createBitmap(
                bitmap,
                0,
                0,
                bitmap.width,
                bitmap.height,
                matrix,
                true
            )
            val mpImage = BitmapImageBuilder(rotatedBitmap).build()
            val result = landmarker.detectForVideo(mpImage, timestampMs)
            val handCount = result.landmarks().size

            if (handCount != lastHandCount) {
                lastHandCount = handCount
                val status = if (handCount == 1) "1 hand detected" else "$handCount hands detected"
                updateNotification("Hand tracking active · $status")
            }

            processFistGesture(result)
        } catch (error: Exception) {
            updateNotification("Hand tracking active · Camera analyzing")
        } finally {
            if (rotatedBitmap !== bitmap) rotatedBitmap?.recycle()
            bitmap?.recycle()
            if (!proxyClosed) imageProxy.close()
        }
    }

    private fun processFistGesture(result: HandLandmarkerResult) {
        val hand = result.landmarks().firstOrNull()
        if (hand == null || hand.size < 21) {
            fistGestureLatched = false
            openPalmGestureLatched = false
            candidateGesture = 0
            candidateSinceMs = 0L
            return
        }

        // Approximate 30-50 cm using apparent hand size in the camera frame.
        // This is a visual proxy, not a precise physical distance measurement.
        val xs = hand.map { it.x() }
        val ys = hand.map { it.y() }
        val handWidth = (xs.maxOrNull() ?: 0f) - (xs.minOrNull() ?: 0f)
        val handHeight = (ys.maxOrNull() ?: 0f) - (ys.minOrNull() ?: 0f)
        val centerX = ((xs.minOrNull() ?: 0f) + (xs.maxOrNull() ?: 0f)) / 2f
        val centerY = ((ys.minOrNull() ?: 0f) + (ys.maxOrNull() ?: 0f)) / 2f
        // Reject only very small/distant hands. Nearby and moderately distant hands are accepted.
        // A single RGB camera cannot measure centimetres reliably, so this is an apparent-size threshold.
        val apparentHandSize = kotlin.math.sqrt(handWidth * handWidth + handHeight * handHeight)
        val handIsNotTooFar = apparentHandSize >= MIN_APPARENT_HAND_SIZE
        val withinCameraView = centerX in MIN_CENTER_X..MAX_CENTER_X &&
            centerY in MIN_CENTER_Y..MAX_CENTER_Y

        if (!handIsNotTooFar || !withinCameraView) {
            fistGestureLatched = false
            openPalmGestureLatched = false
            candidateGesture = 0
            candidateSinceMs = 0L
            return
        }

        val wrist = hand[0]
        val fingerPairs = listOf(8 to 6, 12 to 10, 16 to 14, 20 to 18)
        val curledCount = fingerPairs.count { (tip, pip) ->
            distance(hand[tip], wrist) < distance(hand[pip], wrist) * 0.95f
        }
        val openCount = fingerPairs.count { (tip, pip) ->
            distance(hand[tip], wrist) > distance(hand[pip], wrist) * 1.12f
        }
        val isFist = curledCount >= 3
        val isOpenPalm = openCount >= 3
        val detectedGesture = when {
            isFist -> 1
            isOpenPalm -> 2
            else -> 0
        }

        if (!isFist) fistGestureLatched = false
        if (!isOpenPalm) openPalmGestureLatched = false

        val now = SystemClock.elapsedRealtime()
        if (detectedGesture == 0) {
            candidateGesture = 0
            candidateSinceMs = 0L
            return
        }
        if (candidateGesture != detectedGesture) {
            candidateGesture = detectedGesture
            candidateSinceMs = now
            return
        }
        if (now - candidateSinceMs < GESTURE_HOLD_MS) return

        if (detectedGesture == 1 && !fistGestureLatched &&
            now - lastScreenshotRequestAt >= SCREENSHOT_COOLDOWN_MS
        ) {
            fistGestureLatched = true
            lastScreenshotRequestAt = now
            if (AirBridgeAccessibilityService.requestSystemScreenshot()) {
                pendingScreenshotSinceSeconds = System.currentTimeMillis() / 1000L
                updateNotification("Fist detected · Capturing screenshot")
                Handler(Looper.getMainLooper()).postDelayed({ findNewScreenshot(0) }, 700L)
            } else {
                updateNotification("Fist detected · Enable AirBridge Accessibility")
            }
        }

        if (detectedGesture == 2 && !openPalmGestureLatched &&
            now - lastTransferRequestAt >= TRANSFER_COOLDOWN_MS
        ) {
            openPalmGestureLatched = true
            lastTransferRequestAt = now
            updateNotification("Open palm detected · Looking for AirBridge device")
            AirBridgeTransferManager.requestLatestFromPeer()
        }
    }

    private fun registerScreenshotObserver() {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean, uri: Uri?) {
                if (pendingScreenshotSinceSeconds > 0L) findNewScreenshot(0)
            }
        }
        screenshotObserver = observer
        try {
            contentResolver.registerContentObserver(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                true,
                observer
            )
        } catch (_: Exception) { }
    }

    private fun findNewScreenshot(attempt: Int) {
        if (pendingScreenshotSinceSeconds <= 0L || attempt >= 8) return
        try {
            val projection = arrayOf(
                MediaStore.Images.Media._ID,
                MediaStore.Images.Media.DISPLAY_NAME,
                MediaStore.Images.Media.DATE_ADDED,
                MediaStore.Images.Media.RELATIVE_PATH,
                MediaStore.Images.Media.MIME_TYPE
            )
            contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                projection,
                "${MediaStore.Images.Media.DATE_ADDED} >= ?",
                arrayOf((pendingScreenshotSinceSeconds - 1L).toString()),
                "${MediaStore.Images.Media.DATE_ADDED} DESC"
            )?.use { cursor ->
                while (cursor.moveToNext()) {
                    val name = cursor.getString(cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)) ?: ""
                    val pathIndex = cursor.getColumnIndex(MediaStore.Images.Media.RELATIVE_PATH)
                    val relativePath = if (pathIndex >= 0) cursor.getString(pathIndex) ?: "" else ""
                    if (!name.contains("screenshot", ignoreCase = true) &&
                        !relativePath.contains("screenshot", ignoreCase = true)
                    ) continue
                    val mimeIndex = cursor.getColumnIndex(MediaStore.Images.Media.MIME_TYPE)
                    val mimeType = if (mimeIndex >= 0) cursor.getString(mimeIndex) ?: "image/png" else "image/png"
                    val extension = if (mimeType == "image/jpeg") "jpg" else "png"
                    val id = cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID))
                    val uri = Uri.withAppendedPath(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id.toString())
                    contentResolver.openInputStream(uri)?.use { input ->
                        val copy = File(cacheDir, "airbridge_latest_screenshot.$extension")
                        copy.outputStream().use { output -> input.copyTo(output) }
                        AirBridgeTransferManager.setLatestScreenshot(copy)
                        pendingScreenshotSinceSeconds = 0L
                        updateNotification("Screenshot ready · Show open palm on receiving device")
                        return
                    }
                }
            }
        } catch (_: SecurityException) {
            updateNotification("Allow photo access to share screenshots")
            pendingScreenshotSinceSeconds = 0L
            return
        } catch (_: Exception) { }
        Handler(Looper.getMainLooper()).postDelayed({ findNewScreenshot(attempt + 1) }, 500L)
    }

    private fun distance(
        first: com.google.mediapipe.tasks.components.containers.NormalizedLandmark,
        second: com.google.mediapipe.tasks.components.containers.NormalizedLandmark
    ): Float {
        val dx = first.x() - second.x()
        val dy = first.y() - second.y()
        val dz = first.z() - second.z()
        return kotlin.math.sqrt(dx * dx + dy * dy + dz * dz)
    }

    private fun updateNotification(message: String) {
        getSystemService(NotificationManager::class.java)
            .notify(NOTIFICATION_ID, buildNotification(message))
    }

    private fun announceScreenshotReceived(uri: Uri) {
        val mimeType = contentResolver.getType(uri) ?: "image/*"
        val viewIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mimeType)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val pendingIntent = PendingIntent.getActivity(this, 4202, viewIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(this, RECEIVED_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_gallery)
            .setContentTitle("AirBridge · Received")
            .setContentText("Screenshot received. Tap to open.")
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(pendingIntent)
            .build()
        getSystemService(NotificationManager::class.java).notify(RECEIVED_NOTIFICATION_ID, notification)
        try { startActivity(viewIntent) } catch (_: Exception) { updateNotification("Screenshot received · Tap the Received notification to open") }
        if (receivedTts == null) {
            receivedTts = TextToSpeech(applicationContext) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    receivedTts?.language = Locale.US
                    receivedTts?.speak("Received", TextToSpeech.QUEUE_FLUSH, null, "airbridge_received")
                }
            }
        } else {
            receivedTts?.speak("Received", TextToSpeech.QUEUE_FLUSH, null, "airbridge_received")
        }
    }

    private fun announceRunning() {
        textToSpeech?.shutdown()
        textToSpeech = TextToSpeech(applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                textToSpeech?.language = Locale.US
                textToSpeech?.speak(
                    "The application is running on background",
                    TextToSpeech.QUEUE_FLUSH,
                    null,
                    "airbridge_background_started"
                )
            }
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val receivedChannel = NotificationChannel(
                RECEIVED_CHANNEL_ID,
                "Screenshot received",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Alerts when an AirBridge screenshot arrives."
                setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION), null)
                enableVibration(true)
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(receivedChannel)

            val channel = NotificationChannel(
                CHANNEL_ID,
                "AirBridge background service",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Shows when AirBridge background hand tracking is active."
                setShowBadge(false)
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(message: String): Notification =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("AirBridge is running")
            .setContentText(message)
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        screenshotObserver?.let { contentResolver.unregisterContentObserver(it) }
        screenshotObserver = null
        cameraProvider?.unbindAll()
        cameraProvider = null
        cameraExecutor?.shutdown()
        cameraExecutor = null
        handLandmarker?.close()
        handLandmarker = null
        AirBridgeTransferManager.onReceiveComplete = null
        receivedTts?.stop()
        receivedTts?.shutdown()
        receivedTts = null
        textToSpeech?.stop()
        textToSpeech?.shutdown()
        textToSpeech = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent): IBinder? = super.onBind(intent)

    companion object {
        const val EXTRA_ANNOUNCE_START = "announce_background_start"
        private const val CHANNEL_ID = "airbridge_background"
        private const val RECEIVED_CHANNEL_ID = "airbridge_received"
        private const val RECEIVED_NOTIFICATION_ID = 4202
        private const val NOTIFICATION_ID = 4101
        private const val HAND_LANDMARKER_MODEL = "hand_landmarker.task"
        private const val SCREENSHOT_COOLDOWN_MS = 1800L
        private const val TRANSFER_COOLDOWN_MS = 2500L
        private const val GESTURE_HOLD_MS = 650L
        private const val MIN_APPARENT_HAND_SIZE = 0.13f
        private const val MIN_CENTER_X = 0.05f
        private const val MAX_CENTER_X = 0.95f
        private const val MIN_CENTER_Y = 0.05f
        private const val MAX_CENTER_Y = 0.95f
    }
}
