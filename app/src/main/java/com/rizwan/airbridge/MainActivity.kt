package com.rizwan.airbridge

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(
                primary = Color(0xFFE8E8E8),
                background = Color(0xFF090909),
                surface = Color(0xFF171717)
            )) {
                AirBridgeHome()
            }
        }
    }
}

@Composable
private fun AirBridgeHome() {
    var receivingEnabled by remember { mutableStateOf(false) }

    Surface(modifier = Modifier.fillMaxSize(), color = Color(0xFF090909)) {
        Column(
            modifier = Modifier.fillMaxSize().padding(24.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Text("AIRBRIDGE", color = Color.White, fontSize = 13.sp,
                    fontWeight = FontWeight.Bold, letterSpacing = 3.sp)
                Spacer(Modifier.height(34.dp))
                Text("Transfer through the air.", color = Color.White,
                    fontSize = 30.sp, lineHeight = 36.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(10.dp))
                Text("Grab on one phone. Drop on another.",
                    color = Color(0xFF9A9A9A), fontSize = 15.sp)
                Spacer(Modifier.height(36.dp))
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = Color(0xFF171717),
                    shape = RoundedCornerShape(22.dp)
                ) {
                    Column(Modifier.padding(20.dp)) {
                        Text("Nearby receiving", color = Color.White, fontSize = 18.sp)
                        Spacer(Modifier.height(8.dp))
                        Text(
                            if (receivingEnabled) "Ready to receive while AirBridge is active."
                            else "Turn on to allow automatic gesture drops.",
                            color = Color(0xFF9A9A9A), fontSize = 13.sp
                        )
                        Spacer(Modifier.height(18.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(if (receivingEnabled) "Receiving enabled" else "Receiving disabled",
                                color = Color.White)
                            Switch(checked = receivingEnabled,
                                onCheckedChange = { receivingEnabled = it })
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = Color(0xFF111111),
                    shape = RoundedCornerShape(18.dp)
                ) {
                    Column(Modifier.padding(18.dp)) {
                        Text("Gesture engine", color = Color.White,
                            fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(6.dp))
                        Text("Camera and hand tracking will be initialized in the next build stage.",
                            color = Color(0xFF8C8C8C), fontSize = 13.sp)
                    }
                }
            }
            Column {
                Button(onClick = { receivingEnabled = !receivingEnabled },
                    modifier = Modifier.fillMaxWidth()) {
                    Text(if (receivingEnabled) "Pause receiving" else "Enable receiving")
                }
                Spacer(Modifier.height(12.dp))
                Text("Prototype 0.1.0 • Android",
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                    color = Color(0xFF666666), fontSize = 11.sp)
            }
        }
    }
}
