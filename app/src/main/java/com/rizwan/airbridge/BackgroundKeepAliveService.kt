package com.rizwan.airbridge

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.Manifest
import android.content.pm.PackageManager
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
import android.util.Size
import android.speech.tts.TextToSpeech
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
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
    private var lastAnalyzedFrameAt = 0L
    private var lastHandCount = -1
    private var fistGestureLatched = false
    private var lastScreenshotRequestAt = 0L
    private var openPalmGestureLatched = false
    private var candidateGesture = 0
    private var candidateSinceMs = 0L
    private var candidateFrameCount = 0
    private var lastCandidateFrameAt = 0L
    private var neutralSinceMs = 0L
    private var neutralFrameCount = 0
    private var lastTransferRequestAt = 0L
    private var pendingScreenshotSinceSeconds = 0L
    private var screenshotObserver: ContentObserver? = null
    private var textRecognizer: TextRecognizer? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        startAsCameraForegroundService()
        AirBridgeTransferManager.onReceiveComplete = { receivedUri ->
            Handler(Looper.getMainLooper()).post {
                AirBridgeAnimationOverlay.show(this, AirBridgeAnimationOverlay.DROP, 0.5f, 0.52f)
                announceScreenshotReceived(receivedUri)
            }
        }
        AirBridgeTransferManager.onTransferStatus = { message ->
            Handler(Looper.getMainLooper()).post {
                updateNotification(message)
                if (message.contains("Sending media", ignoreCase = true)) {
                    AirBridgeAnimationOverlay.show(this, AirBridgeAnimationOverlay.MOVE, 0.5f, 0.5f)
                }
                showTransferStatusNotification(message)
            }
        }
        AirBridgeTransferManager.start(applicationContext)
        textRecognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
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
                    .setNumHands(1)
                    .setMinHandDetectionConfidence(0.7f)
                    .setMinTrackingConfidence(0.7f)
                    .setMinHandPresenceConfidence(0.7f)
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
                    .setTargetResolution(Size(640, 480))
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
        val now = SystemClock.elapsedRealtime()
        if (now - lastAnalyzedFrameAt < FRAME_INTERVAL_MS) {
            imageProxy.close()
            return
        }
        lastAnalyzedFrameAt = now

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
        val hands = result.landmarks()
        // AirBridge commands are accepted only when exactly one complete hand is tracked.
        // Multiple/partial detections are treated as neutral, never as a command.
        if (hands.size != 1) {
            observeNeutralFrame()
            return
        }

        val hand = hands[0]
        if (hand.size < 21) {
            observeNeutralFrame()
            return
        }

        // Apparent hand size is only a rough distance proxy, not centimetre measurement.
        val xs = hand.map { it.x() }
        val ys = hand.map { it.y() }
        val handWidth = (xs.maxOrNull() ?: 0f) - (xs.minOrNull() ?: 0f)
        val handHeight = (ys.maxOrNull() ?: 0f) - (ys.minOrNull() ?: 0f)
        val centerX = ((xs.minOrNull() ?: 0f) + (xs.maxOrNull() ?: 0f)) / 2f
        val centerY = ((ys.minOrNull() ?: 0f) + (ys.maxOrNull() ?: 0f)) / 2f
        val apparentHandSize = kotlin.math.sqrt(handWidth * handWidth + handHeight * handHeight)
        val handIsNotTooFar = apparentHandSize >= MIN_APPARENT_HAND_SIZE
        val withinCameraView = centerX in MIN_CENTER_X..MAX_CENTER_X &&
            centerY in MIN_CENTER_Y..MAX_CENTER_Y

        if (!handIsNotTooFar || !withinCameraView) {
            observeNeutralFrame()
            return
        }

        val detectedGesture = classifyStrictGesture(hand)
        val now = SystemClock.elapsedRealtime()

        if (detectedGesture == 0) {
            resetGestureCandidate()
            observeNeutralFrame(now)
            return
        }

        // A non-neutral gesture interrupts the neutral release period.
        neutralSinceMs = 0L
        neutralFrameCount = 0

        // Require an uninterrupted, same-gesture sequence. A dropped/unstable frame
        // restarts the hold timer instead of allowing broken gestures to accumulate.
        if (candidateGesture != detectedGesture ||
            (lastCandidateFrameAt != 0L && now - lastCandidateFrameAt > MAX_FRAME_GAP_MS)
        ) {
            candidateGesture = detectedGesture
            candidateSinceMs = now
            candidateFrameCount = 1
            lastCandidateFrameAt = now
            return
        }

        candidateFrameCount++
        lastCandidateFrameAt = now

        // Receiving should react quickly; keep the original stricter timing for fist capture.
        val requiredHoldMs = if (detectedGesture == GESTURE_OPEN_PALM) {
            OPEN_PALM_HOLD_MS
        } else {
            GESTURE_HOLD_MS
        }
        val requiredStableFrames = if (detectedGesture == GESTURE_OPEN_PALM) {
            OPEN_PALM_MIN_STABLE_FRAMES
        } else {
            MIN_GESTURE_STABLE_FRAMES
        }
        if (now - candidateSinceMs < requiredHoldMs ||
            candidateFrameCount < requiredStableFrames
        ) return

        if (detectedGesture == GESTURE_FIST && !fistGestureLatched &&
            now - lastScreenshotRequestAt >= SCREENSHOT_COOLDOWN_MS
        ) {
            fistGestureLatched = true
            lastScreenshotRequestAt = now
            // Keep every animation layer hidden until Android has finished taking the screenshot.
            pendingScreenshotSinceSeconds = System.currentTimeMillis() / 1000L
            if (AirBridgeAccessibilityService.requestSystemScreenshot()) {
                updateNotification("Fist confirmed · Capturing clean screenshot")
                Handler(Looper.getMainLooper()).postDelayed({ findNewScreenshot(0) }, 700L)
            } else {
                pendingScreenshotSinceSeconds = 0L
                updateNotification("Fist confirmed · Enable AirBridge Accessibility")
            }
        }


        if (detectedGesture == GESTURE_OPEN_PALM && !openPalmGestureLatched &&
            now - lastTransferRequestAt >= TRANSFER_COOLDOWN_MS
        ) {
            openPalmGestureLatched = true
            lastTransferRequestAt = now
            AirBridgeAnimationOverlay.show(this, AirBridgeAnimationOverlay.PALM, centerX, centerY)
            updateNotification("Open palm confirmed · Request sent; you can lower your hand")
            AirBridgeTransferManager.requestLatestFromPeer()
        }
    }

    /**
     * Strict classifier:
     * - all four non-thumb fingers must be clearly curled or clearly straight;
     * - thumb position must agree with the gesture;
     * - ambiguous/half gestures return NEUTRAL.
     * Angles are measured in the camera plane, so unusual hand rotations may be rejected
     * rather than accidentally triggering a screenshot or transfer.
     */
    private fun classifyStrictGesture(
        hand: List<com.google.mediapipe.tasks.components.containers.NormalizedLandmark>
    ): Int {
        val wrist = hand[0]
        val fingerJoints = listOf(
            intArrayOf(5, 6, 7, 8),
            intArrayOf(9, 10, 11, 12),
            intArrayOf(13, 14, 15, 16),
            intArrayOf(17, 18, 19, 20)
        )
        val fingerAngles = fingerJoints.map { joints ->
            angleAt(hand[joints[0]], hand[joints[1]], hand[joints[2]])
        }
        val fingersClearlyCurled = fingerJoints.indices.all { index ->
            fingerAngles[index] <= FIST_MAX_FINGER_ANGLE &&
                distance2d(hand[fingerJoints[index][3]], wrist) <
                distance2d(hand[fingerJoints[index][1]], wrist) * FIST_TIP_PIP_RATIO
        }
        val fingersClearlyStraight = fingerJoints.indices.all { index ->
            fingerAngles[index] >= OPEN_MIN_FINGER_ANGLE &&
                distance2d(hand[fingerJoints[index][3]], wrist) >
                distance2d(hand[fingerJoints[index][1]], wrist) * OPEN_TIP_PIP_RATIO
        }

        val palmWidth = distance2d(hand[5], hand[17]).coerceAtLeast(0.001f)
        val thumbTipToIndexBase = distance2d(hand[4], hand[5])
        val thumbAngle = angleAt(hand[2], hand[3], hand[4])
        val palmCenterX = (hand[0].x() + hand[5].x() + hand[9].x() +
            hand[13].x() + hand[17].x()) / 5f
        val palmCenterY = (hand[0].y() + hand[5].y() + hand[9].y() +
            hand[13].y() + hand[17].y()) / 5f
        val thumbToPalmCenter = kotlin.math.sqrt(
            (hand[4].x() - palmCenterX) * (hand[4].x() - palmCenterX) +
                (hand[4].y() - palmCenterY) * (hand[4].y() - palmCenterY)
        )

        val strictFist = fingersClearlyCurled &&
            thumbAngle <= FIST_MAX_THUMB_ANGLE &&
            thumbTipToIndexBase <= palmWidth * FIST_THUMB_SPREAD_RATIO &&
            thumbToPalmCenter <= palmWidth * FIST_THUMB_CENTER_RATIO

        val strictOpenPalm = fingersClearlyStraight &&
            thumbAngle >= OPEN_MIN_THUMB_ANGLE &&
            thumbTipToIndexBase >= palmWidth * OPEN_THUMB_SPREAD_RATIO

        return when {
            strictFist -> GESTURE_FIST
            strictOpenPalm -> GESTURE_OPEN_PALM
            else -> GESTURE_NEUTRAL
        }
    }

    private fun angleAt(
        first: com.google.mediapipe.tasks.components.containers.NormalizedLandmark,
        joint: com.google.mediapipe.tasks.components.containers.NormalizedLandmark,
        third: com.google.mediapipe.tasks.components.containers.NormalizedLandmark
    ): Float {
        val ax = first.x() - joint.x()
        val ay = first.y() - joint.y()
        val bx = third.x() - joint.x()
        val by = third.y() - joint.y()
        val aLength = kotlin.math.sqrt(ax * ax + ay * ay).coerceAtLeast(0.0001f)
        val bLength = kotlin.math.sqrt(bx * bx + by * by).coerceAtLeast(0.0001f)
        val cosine = ((ax * bx + ay * by) / (aLength * bLength)).coerceIn(-1f, 1f)
        return Math.toDegrees(kotlin.math.acos(cosine).toDouble()).toFloat()
    }

    private fun distance2d(
        first: com.google.mediapipe.tasks.components.containers.NormalizedLandmark,
        second: com.google.mediapipe.tasks.components.containers.NormalizedLandmark
    ): Float {
        val dx = first.x() - second.x()
        val dy = first.y() - second.y()
        return kotlin.math.sqrt(dx * dx + dy * dy)
    }

    private fun resetGestureCandidate() {
        candidateGesture = GESTURE_NEUTRAL
        candidateSinceMs = 0L
        candidateFrameCount = 0
        lastCandidateFrameAt = 0L
    }

    private fun observeNeutralFrame(now: Long = SystemClock.elapsedRealtime()) {
        resetGestureCandidate()
        if (neutralSinceMs == 0L) {
            neutralSinceMs = now
            neutralFrameCount = 1
        } else {
            neutralFrameCount++
        }

        // Latches are released only after a deliberate neutral/openly relaxed interval.
        if (now - neutralSinceMs >= NEUTRAL_RELEASE_MS &&
            neutralFrameCount >= MIN_NEUTRAL_FRAMES
        ) {
            fistGestureLatched = false
            openPalmGestureLatched = false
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
                        AirBridgeTransferManager.setLatestScreenshot(copy, mimeType)
                        pendingScreenshotSinceSeconds = 0L
                        // Start the grab animation only after the clean screenshot file exists.
                        AirBridgeAnimationOverlay.show(this, AirBridgeAnimationOverlay.GRAB, 0.5f, 0.5f)
                        updateNotification("Screenshot captured · Reading visible video title")
                        analyzeScreenshotForVideo(copy)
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


    private fun analyzeScreenshotForVideo(screenshot: File) {
        val recognizer = textRecognizer ?: run {
            updateNotification("Screenshot ready · Text recognition unavailable")
            return
        }
        try {
            val image = InputImage.fromFilePath(this, Uri.fromFile(screenshot))
            recognizer.process(image).addOnSuccessListener { result ->
                val titleLines = result.textBlocks.flatMap { it.lines }
                    .filter { line -> (line.boundingBox?.top ?: Int.MAX_VALUE) < image.height * 0.28f }
                    .sortedBy { it.boundingBox?.top ?: Int.MAX_VALUE }
                    .map { it.text.trim() }.filter { it.length >= 10 }
                val candidates = LinkedHashSet<String>()
                titleLines.forEach { line ->
                    candidates.add(line)
                    Regex("https?://[^\\s]+", RegexOption.IGNORE_CASE).findAll(line).forEach { match ->
                        val name = match.value.substringBefore('?').substringBefore('#')
                            .substringAfterLast('/').trimEnd('.', ',', ')', ']')
                        if (name.length >= 10) candidates.add(name)
                    }
                }
                val match = findBestLocalMp4Match(candidates)
                if (match == null) {
                    updateNotification("Screenshot ready · No unique matching MP4 title found")
                    return@addOnSuccessListener
                }
                try {
                    val videoFile = File(cacheDir, "airbridge_selected_${System.currentTimeMillis()}.mp4")
                    contentResolver.openInputStream(match.first)?.use { input ->
                        videoFile.outputStream().use { output -> input.copyTo(output) }
                    } ?: throw IllegalStateException("Cannot read matched MP4")
                    if (videoFile.length() <= 0L) throw IllegalStateException("Matched MP4 is empty")
                    AirBridgeTransferManager.setLatestVideo(videoFile, "video/mp4")
                    updateNotification("MP4 matched: ${match.second} · Ready, show open palm on receiver")
                } catch (_: Exception) {
                    updateNotification("MP4 title matched but file could not be prepared")
                }
            }.addOnFailureListener {
                updateNotification("Screenshot ready · Could not read visible title")
            }
        } catch (_: Exception) {
            updateNotification("Screenshot ready · Could not process screenshot text")
        }
    }

    private fun findBestLocalMp4Match(candidates: Set<String>): Pair<Uri, String>? {
        val normalizedCandidates = candidates.mapNotNull { raw ->
            val cleaned = raw.substringAfterLast('/').substringBefore('?').substringBefore('#')
                .trim().trimEnd('…', '.', ',', ')', ']')
            val normalized = cleaned.lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }
            if (normalized.length < 10) null else normalized
        }.distinct()
        if (normalizedCandidates.isEmpty()) return null
        val scores = LinkedHashMap<Uri, Pair<Double, String>>()
        val projection = arrayOf(MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME)
        contentResolver.query(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, projection,
            "${MediaStore.Video.Media.DISPLAY_NAME} LIKE ?", arrayOf("%.mp4"), null)?.use { cursor ->
            while (cursor.moveToNext()) {
                val name = cursor.getString(cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)) ?: continue
                if (!name.endsWith(".mp4", ignoreCase = true)) continue
                val stem = name.substringBeforeLast('.').lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }
                if (stem.isEmpty()) continue
                var best = 0.0
                for (candidate in normalizedCandidates) {
                    val prefix = stem.take(candidate.length)
                    val score = if (stem.startsWith(candidate)) 1.0 else {
                        1.0 - editDistance(candidate, prefix).toDouble() / maxOf(candidate.length, prefix.length, 1)
                    }
                    if (score > best) best = score
                }
                if (best >= 0.78) {
                    val id = cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID))
                    scores[Uri.withAppendedPath(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id.toString())] = best to name
                }
            }
        } ?: return null
        val ranked = scores.entries.sortedByDescending { it.value.first }
        if (ranked.isEmpty() || (ranked.size > 1 && ranked[0].value.first - ranked[1].value.first < 0.12)) return null
        return ranked[0].key to ranked[0].value.second
    }

    private fun editDistance(first: String, second: String): Int {
        var previous = IntArray(second.length + 1) { it }
        for (i in first.indices) {
            val current = IntArray(second.length + 1)
            current[0] = i + 1
            for (j in second.indices) {
                val cost = if (first[i] == second[j]) 0 else 1
                current[j + 1] = minOf(current[j] + 1, previous[j + 1] + 1, previous[j] + cost)
            }
            previous = current
        }
        return previous[second.length]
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

    private fun showTransferStatusNotification(message: String) {
        val notification = NotificationCompat.Builder(this, TRANSFER_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_send)
            .setContentTitle("AirBridge · Transfer")
            .setContentText(message)
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        getSystemService(NotificationManager::class.java).notify(TRANSFER_NOTIFICATION_ID, notification)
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
            .setContentText(if (mimeType.startsWith("video/")) "Video received. Tap to open." else "Screenshot received. Tap to open.")
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(pendingIntent)
            .build()
        getSystemService(NotificationManager::class.java).notify(RECEIVED_NOTIFICATION_ID, notification)
        try { startActivity(viewIntent) } catch (_: Exception) { updateNotification(if (mimeType.startsWith("video/")) "Video received · Tap the Received notification to open" else "Screenshot received · Tap the Received notification to open") }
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
            val transferChannel = NotificationChannel(
                TRANSFER_CHANNEL_ID,
                "AirBridge transfer status",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Shows when a nearby device is found and when media transfer starts or finishes."
                setSound(null, null)
                enableVibration(true)
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(transferChannel)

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
        AirBridgeTransferManager.onTransferStatus = null
        textRecognizer?.close()
        textRecognizer = null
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
        private const val TRANSFER_NOTIFICATION_ID = 4203
        private const val TRANSFER_CHANNEL_ID = "airbridge_transfer_status"
        private const val NOTIFICATION_ID = 4101
        private const val HAND_LANDMARKER_MODEL = "hand_landmarker.task"
        private const val FRAME_INTERVAL_MS = 100L // Maximum 10 hand-inference frames per second.
        private const val SCREENSHOT_COOLDOWN_MS = 1800L
        private const val TRANSFER_COOLDOWN_MS = 2500L
        private const val GESTURE_FIST = 1
        private const val GESTURE_OPEN_PALM = 2
        private const val GESTURE_NEUTRAL = 0
        private const val GESTURE_HOLD_MS = 950L
        private const val MIN_GESTURE_STABLE_FRAMES = 10
        private const val OPEN_PALM_HOLD_MS = 280L
        private const val OPEN_PALM_MIN_STABLE_FRAMES = 4
        private const val MAX_FRAME_GAP_MS = 350L
        private const val NEUTRAL_RELEASE_MS = 500L
        private const val MIN_NEUTRAL_FRAMES = 5
        private const val FIST_MAX_FINGER_ANGLE = 125f
        private const val OPEN_MIN_FINGER_ANGLE = 150f
        private const val FIST_MAX_THUMB_ANGLE = 150f
        private const val OPEN_MIN_THUMB_ANGLE = 145f
        private const val FIST_TIP_PIP_RATIO = 1.08f
        private const val OPEN_TIP_PIP_RATIO = 1.12f
        private const val FIST_THUMB_SPREAD_RATIO = 0.90f
        private const val FIST_THUMB_CENTER_RATIO = 0.95f
        private const val OPEN_THUMB_SPREAD_RATIO = 0.35f
        private const val MIN_APPARENT_HAND_SIZE = 0.13f
        private const val MIN_CENTER_X = 0.05f
        private const val MAX_CENTER_X = 0.95f
        private const val MIN_CENTER_Y = 0.05f
        private const val MAX_CENTER_Y = 0.95f
    }
}
