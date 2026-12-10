package com.rizwan.airbridge

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.speech.tts.TextToSpeech
import androidx.core.app.NotificationCompat
import java.util.Locale

class BackgroundKeepAliveService : Service() {
    private var textToSpeech: TextToSpeech? = null
    private var announcedThisStart = false

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        startForeground(NOTIFICATION_ID, buildNotification())
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.getBooleanExtra(EXTRA_ANNOUNCE_START, false) == true && !announcedThisStart) {
            announcedThisStart = true
            announceRunning()
        }
        return START_STICKY
    }

    private fun announceRunning() {
        textToSpeech?.shutdown()
        textToSpeech = TextToSpeech(applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                textToSpeech?.language = Locale.US
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                    textToSpeech?.speak(
                        "The application is running on background",
                        TextToSpeech.QUEUE_FLUSH,
                        null,
                        "airbridge_background_started"
                    )
                } else {
                    @Suppress("DEPRECATION")
                    textToSpeech?.speak(
                        "The application is running on background",
                        TextToSpeech.QUEUE_FLUSH,
                        null
                    )
                }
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
                description = "Shows when AirBridge is running in the background."
                setShowBadge(false)
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_info_details)
            .setContentTitle("AirBridge is running")
            .setContentText("Background service is active")
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Keep the foreground service alive when the app is removed from Recents.
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        textToSpeech?.stop()
        textToSpeech?.shutdown()
        textToSpeech = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val EXTRA_ANNOUNCE_START = "announce_background_start"
        private const val CHANNEL_ID = "airbridge_background"
        private const val NOTIFICATION_ID = 4101
    }
}
