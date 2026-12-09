package com.rizwan.airbridge

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.ContentValues
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.provider.MediaStore
import android.util.DisplayMetrics
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer

/**
 * One-shot, user-consented screen capture. Android displays the system MediaProjection
 * consent UI before this service is started. Captures one frame, saves it to Pictures/AirBridge,
 * then stops the projection and foreground service.
 */
class ScreenCaptureService : Service() {
    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var worker: HandlerThread? = null
    private var finished = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0
        val resultData = if (Build.VERSION.SDK_INT >= 33) {
            intent?.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(EXTRA_RESULT_DATA)
        }
        if (resultCode == 0 || resultData == null) {
            stopSelf()
            return START_NOT_STICKY
        }

        createNotificationChannel()
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("AirBridge screen capture")
            .setContentText("Capturing one screen frame…")
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        try {
            val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            projection = manager.getMediaProjection(resultCode, resultData)
            startOneShotCapture()
        } catch (error: Exception) {
            android.util.Log.e("AirBridgeCapture", "Unable to start projection", error)
            stopCapture()
        }
        return START_NOT_STICKY
    }

    private fun startOneShotCapture() {
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        val windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay.getRealMetrics(metrics)
        val width = metrics.widthPixels.coerceAtLeast(1)
        val height = metrics.heightPixels.coerceAtLeast(1)
        val density = metrics.densityDpi

        worker = HandlerThread("AirBridgeScreenCapture").also { it.start() }
        val handler = Handler(worker!!.looper)
        imageReader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        imageReader!!.setOnImageAvailableListener({ reader ->
            if (finished) return@setOnImageAvailableListener
            val image = reader.acquireLatestImage() ?: return@setOnImageAvailableListener
            try {
                saveImage(image)
            } catch (error: Exception) {
                android.util.Log.e("AirBridgeCapture", "Saving screenshot failed", error)
            } finally {
                image.close()
                stopCapture()
            }
        }, handler)

        projection?.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                stopCapture()
            }
        }, handler)

        virtualDisplay = projection?.createVirtualDisplay(
            "AirBridgeOneShot",
            width,
            height,
            density,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader!!.surface,
            null,
            handler
        )
        handler.postDelayed({
            if (!finished) {
                android.util.Log.w("AirBridgeCapture", "Timed out waiting for screen frame")
                stopCapture()
            }
        }, 5000L)
    }

    private fun saveImage(image: Image) {
        val plane = image.planes[0]
        val buffer: ByteBuffer = plane.buffer
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        val rowPadding = rowStride - pixelStride * image.width
        val paddedWidth = image.width + rowPadding / pixelStride
        val padded = Bitmap.createBitmap(paddedWidth, image.height, Bitmap.Config.ARGB_8888)
        padded.copyPixelsFromBuffer(buffer)
        val bitmap = Bitmap.createBitmap(padded, 0, 0, image.width, image.height)
        padded.recycle()

        val name = "AirBridge-Screen-${System.currentTimeMillis()}.jpg"
        val destination = File(cacheDir, name)
        val saved = FileOutputStream(destination).use {
            bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it)
        }
        bitmap.recycle()
        if (!saved || !destination.exists() || destination.length() == 0L) {
            destination.delete()
            throw IllegalStateException("Screenshot image could not be saved")
        }
        android.util.Log.i("AirBridgeCapture", "Screenshot saved to cache: ${destination.absolutePath}")
        sendBroadcast(Intent(ACTION_SCREENSHOT_SAVED).setPackage(packageName).apply {
            putExtra(EXTRA_FILE_PATH, destination.absolutePath)
            putExtra(EXTRA_FILE_NAME, name)
        })
    }

    private fun stopCapture() {
        if (finished) return
        finished = true
        try { virtualDisplay?.release() } catch (_: Exception) {}
        virtualDisplay = null
        try { imageReader?.close() } catch (_: Exception) {}
        imageReader = null
        try { projection?.stop() } catch (_: Exception) {}
        projection = null
        worker?.quitSafely()
        worker = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL_ID, "Screen capture", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    override fun onDestroy() {
        stopCapture()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_RESULT_CODE = "airbridge.resultCode"
        const val EXTRA_RESULT_DATA = "airbridge.resultData"
        const val ACTION_SCREENSHOT_SAVED = "com.rizwan.airbridge.SCREENSHOT_SAVED"
        const val EXTRA_FILE_PATH = "airbridge.screenshot.path"
        const val EXTRA_FILE_NAME = "airbridge.screenshot.name"
        private const val CHANNEL_ID = "airbridge_screen_capture"
        private const val NOTIFICATION_ID = 4102
    }
}
