package com.rizwan.airbridge

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.speech.tts.TextToSpeech
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.handdetection.HandDetection
import com.google.mlkit.vision.handdetection.HandDetector
import com.google.mlkit.vision.handdetection.HandDetectorOptions
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class BackgroundKeepAliveService : LifecycleService() {
    private var textToSpeech: TextToSpeech? = null
    private var announcedThisStart = false
    private var cameraProvider: ProcessCameraProvider? = null
    private var handDetector: HandDetector? = null
    private var cameraExecutor: ExecutorService? = null
    private var lastHandCount = -1

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        startAsCameraForegroundService()
        startHandTracking()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent?.getBooleanExtra(EXTRA_ANNOUNCE_START, false) == true && !announcedThisStart) {
            announcedThisStart = true
            announceRunning()
        }
        return Service.START_STICKY
    }

    private fun startAsCameraForegroundService() {
        val notification = buildNotification("Starting hand tracking…")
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

        val options = HandDetectorOptions.Builder()
            .setPerformanceMode(HandDetectorOptions.PERFORMANCE_MODE_FAST)
            .setLandmarkMode(HandDetectorOptions.LANDMARK_MODE_ALL)
            .setClassificationMode(HandDetectorOptions.CLASSIFICATION_MODE_ALL)
            .setMaxNumHands(2)
            .build()
        handDetector = HandDetection.getClient(options)
        cameraExecutor = Executors.newSingleThreadExecutor()

        val providerFuture = ProcessCameraProvider.getInstance(this)
        providerFuture.addListener({
            try {
                val provider = providerFuture.get()
                cameraProvider = provider

                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()

                analysis.setAnalyzer(cameraExecutor!!) { imageProxy ->
                    analyzeFrame(imageProxy)
                }

                provider.unbindAll()
                provider.bindToLifecycle(
                    this,
                    CameraSelector.DEFAULT_FRONT_CAMERA,
                    analysis
                )
                updateNotification("Hand tracking active · Waiting for a hand")
            } catch (error: Exception) {
                updateNotification("Hand tracking unavailable · Check camera permission")
            }
        }, ContextCompat.getMainExecutor(this))
    }

    @OptIn(ExperimentalGetImage::class)
    private fun analyzeFrame(imageProxy: ImageProxy) {
        val mediaImage = imageProxy.image
        val detector = handDetector
        if (mediaImage == null || detector == null) {
            imageProxy.close()
            return
        }

        val inputImage = InputImage.fromMediaImage(
            mediaImage,
            imageProxy.imageInfo.rotationDegrees
        )
        detector.process(inputImage)
            .addOnSuccessListener { hands ->
                val count = hands.size
                if (count != lastHandCount) {
                    lastHandCount = count
                    val status = if (count == 1) "1 hand detected" else "$count hands detected"
                    updateNotification("Hand tracking active · $status")
                }
            }
            .addOnFailureListener {
                updateNotification("Hand tracking active · Analyzing camera")
            }
            .addOnCompleteListener {
                imageProxy.close()
            }
    }

    private fun updateNotification(message: String) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID, buildNotification(message))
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
        cameraProvider?.unbindAll()
        cameraProvider = null
        cameraExecutor?.shutdown()
        cameraExecutor = null
        handDetector?.close()
        handDetector = null
        textToSpeech?.stop()
        textToSpeech?.shutdown()
        textToSpeech = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent): IBinder? = super.onBind(intent)

    companion object {
        const val EXTRA_ANNOUNCE_START = "announce_background_start"
        private const val CHANNEL_ID = "airbridge_background"
        private const val NOTIFICATION_ID = 4101
    }
}
