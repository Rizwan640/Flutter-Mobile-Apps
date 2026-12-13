package com.rizwan.airbridge

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat

class MainActivity : ComponentActivity() {
    private val cameraPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) requestPhotoPermissionAndStartService()
        }

    private val photoPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {
            requestVideoPermissionAndStartService()
        }

    private val videoPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {
            startAirBridgeService()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            requestPhotoPermissionAndStartService()
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }

        setContent {
            MaterialTheme {
                ScreenshotGestureSetup(
                    onOpenAccessibilitySettings = {
                        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    }
                )
            }
        }
    }

    private fun requestPhotoPermissionAndStartService() {
        val permission = if (android.os.Build.VERSION.SDK_INT >= 33) {
            Manifest.permission.READ_MEDIA_IMAGES
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
        if (ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED) {
            startAirBridgeService()
        } else {
            photoPermissionLauncher.launch(permission)
        }
    }

    private fun requestVideoPermissionAndStartService() {
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            val permission = Manifest.permission.READ_MEDIA_VIDEO
            if (ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED) {
                startAirBridgeService()
            } else {
                videoPermissionLauncher.launch(permission)
            }
        } else {
            startAirBridgeService()
        }
    }

    private fun startAirBridgeService() {
        ContextCompat.startForegroundService(
            this,
            Intent(this, BackgroundKeepAliveService::class.java)
                .putExtra(BackgroundKeepAliveService.EXTRA_ANNOUNCE_START, true)
        )
    }
}

@Composable
private fun ScreenshotGestureSetup(onOpenAccessibilitySettings: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                text = "AirBridge",
                style = MaterialTheme.typography.headlineLarge,
                color = Color.White
            )
            Spacer(Modifier.height(16.dp))
            Text(
                text = "Open any video so its title or URL is visible, then close your fist to capture the screen. AirBridge reads the screenshot and searches this phone for a matching MP4. Show an open palm on the receiving AirBridge device to receive the matched video or screenshot.",
                color = Color.LightGray,
                style = MaterialTheme.typography.bodyLarge
            )
            Spacer(Modifier.height(20.dp))
            Button(onClick = onOpenAccessibilitySettings) {
                Text("Enable Screenshot Gesture")
            }
            Spacer(Modifier.height(12.dp))
            Text(
                text = "Enable AirBridge Screenshot Gesture. Camera, photo and video permissions are required.",
                color = Color.Gray,
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}
