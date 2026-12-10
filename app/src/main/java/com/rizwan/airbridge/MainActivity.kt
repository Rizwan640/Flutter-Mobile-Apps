package com.rizwan.airbridge

import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.core.content.ContextCompat

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Start the persistent service while the app is in the foreground.
        // It continues after this Activity is closed or the app is swiped away.
        ContextCompat.startForegroundService(
            this,
            Intent(this, BackgroundKeepAliveService::class.java)
                .putExtra(BackgroundKeepAliveService.EXTRA_ANNOUNCE_START, true)
        )

        setContent {
            MaterialTheme {
                BlankAirBridgeScreen()
            }
        }
    }
}

@Composable
private fun BlankAirBridgeScreen() {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    )
}
