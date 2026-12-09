package com.rizwan.airbridge

import android.Manifest
import android.content.pm.PackageManager
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.os.Build
import android.speech.tts.TextToSpeech
import android.content.BroadcastReceiver
import android.content.IntentFilter
import java.io.File
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarkerResult
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(
                primary = Color(0xFFE8E8E8),
                background = Color(0xFF090909),
                surface = Color(0xFF171717)
            )) { AirBridgeHome() }
        }
    }
}

@Composable
private fun AirBridgeHome() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var cameraGranted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    var cameraActive by remember { mutableStateOf(false) }
    var handCount by remember { mutableIntStateOf(0) }
    var landmarks by remember { mutableStateOf(emptyList<Pair<Float, Float>>()) }
    var cameraError by remember { mutableStateOf<String?>(null) }
    var modelReady by remember { mutableStateOf(false) }
    var gestureLabel by remember { mutableStateOf("WAITING FOR HAND") }
    var movementLabel by remember { mutableStateOf("No movement yet") }
    var directionLabel by remember { mutableStateOf("CENTER") }
    var capturePromptInFlight by remember { mutableStateOf(false) }
    var previousGesture by remember { mutableStateOf("") }
    val speech = remember(context) { TextToSpeech(context) { } }
    val gestureTracker = remember { GestureTracker() }
    var nearbyStatus by remember { mutableStateOf("Nearby session is off") }
    var nearbyRunning by remember { mutableStateOf(false) }
    val nearbyManager = remember(context) { NearbySessionManager(context) { message ->
        nearbyStatus = message
        if (message.startsWith("Received and verified:")) {
            speech.speak("Screenshot is Received successfully", TextToSpeech.QUEUE_FLUSH, null, "airbridge_receive_success")
        }
    } }
    val nearbyPermissions = remember {
        buildList {
            if (Build.VERSION.SDK_INT >= 31) {
                add(Manifest.permission.BLUETOOTH_SCAN)
                add(Manifest.permission.BLUETOOTH_CONNECT)
                add(Manifest.permission.BLUETOOTH_ADVERTISE)
            } else add(Manifest.permission.ACCESS_FINE_LOCATION)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.NEARBY_WIFI_DEVICES)
        }.toTypedArray()
    }
    val filePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) nearbyManager.stageFile(uri)
    }
    val screenCaptureLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK && result.data != null) {
            val serviceIntent = Intent(context, ScreenCaptureService::class.java).apply {
                putExtra(ScreenCaptureService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(ScreenCaptureService.EXTRA_RESULT_DATA, result.data)
            }
            ContextCompat.startForegroundService(context, serviceIntent)
            nearbyStatus = "Screen capture started • Android consent granted"
        } else {
            capturePromptInFlight = false
            nearbyStatus = "Screen capture cancelled • no screen data was captured"
        }
    }
    val nearbyPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        if (result.values.all { it }) {
            nearbyManager.start()
            nearbyRunning = true
        } else nearbyStatus = "Nearby permissions were not granted."
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        cameraGranted = granted
        if (!granted) cameraError = "Camera permission is required for hand tracking."
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) cameraActive = false
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    DisposableEffect(nearbyManager) {
        val screenshotReceiver = object : BroadcastReceiver() {
            override fun onReceive(receiverContext: android.content.Context?, intent: Intent?) {
                val path = intent?.getStringExtra(ScreenCaptureService.EXTRA_FILE_PATH) ?: return
                capturePromptInFlight = false
                val screenshot = File(path)
                if (screenshot.exists()) {
                    speech.speak("Screenshot is capture successfully", TextToSpeech.QUEUE_FLUSH, null, "airbridge_capture_success")
                    nearbyManager.sendScreenshot(screenshot)
                } else {
                    nearbyStatus = "Screenshot capture failed: image file missing"
                }
            }
        }
        ContextCompat.registerReceiver(
            context, screenshotReceiver,
            IntentFilter(ScreenCaptureService.ACTION_SCREENSHOT_SAVED),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        onDispose {
            context.unregisterReceiver(screenshotReceiver)
            nearbyManager.stop()
        }
    }
    DisposableEffect(speech) {
        onDispose { speech.stop(); speech.shutdown() }
    }

    Surface(modifier = Modifier.fillMaxSize(), color = Color(0xFF090909)) {
        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text("AIRBRIDGE", color = Color.White, fontSize = 13.sp,
                fontWeight = FontWeight.Bold, letterSpacing = 3.sp)
            Text("Air Gesture Lab", color = Color.White, fontSize = 27.sp,
                fontWeight = FontWeight.SemiBold)
            Text("Show your hand to the front camera. Keep your palm visible.",
                color = Color(0xFF9A9A9A), fontSize = 13.sp)

            Box(
                modifier = Modifier.fillMaxWidth().height(280.dp)
                    .background(Color(0xFF171717), RoundedCornerShape(22.dp))
            ) {
                if (cameraActive && cameraGranted) {
                    HandCameraPreview(
                        onHandResult = { count, points, ready, error ->
                            handCount = count
                            landmarks = points
                            modelReady = ready
                            cameraError = error
                            val gesture = gestureTracker.update(count, points)
                            nearbyManager.onReceiverGesture(gesture.first)
                            if (gesture.first == "FIST" && previousGesture != "FIST" && !capturePromptInFlight) {
                                capturePromptInFlight = true
                                val manager = context.getSystemService(android.content.Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                                screenCaptureLauncher.launch(manager.createScreenCaptureIntent())
                            }
                            previousGesture = gesture.first
                            gestureLabel = gesture.first
                            movementLabel = gesture.second
                            directionLabel = gesture.third
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                    Canvas(Modifier.fillMaxSize()) {
                        landmarks.forEach { (x, y) ->
                            drawCircle(
                                color = Color(0xFFB8F2D0),
                                radius = 5.dp.toPx(),
                                center = Offset(x * size.width, y * size.height)
                            )
                        }
                    }
                } else {
                    Column(
                        modifier = Modifier.align(Alignment.Center).padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text("✋", fontSize = 48.sp)
                        Spacer(Modifier.height(12.dp))
                        Text(if (cameraGranted) "Camera paused" else "Camera permission needed",
                            color = Color.White, fontWeight = FontWeight.Medium)
                        Text("Camera preview and 21-point hand tracking appear here.",
                            color = Color(0xFF999999), fontSize = 12.sp)
                    }
                }
            }

            Surface(color = Color(0xFF171717), shape = RoundedCornerShape(18.dp)) {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Hand tracking", color = Color.White)
                        Text(if (cameraActive && modelReady) "ACTIVE" else "NOT ACTIVE",
                            color = if (cameraActive && modelReady) Color(0xFF9BE7B0) else Color(0xFFAAAAAA),
                            fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.height(8.dp))
                    Text("Hands detected: $handCount", color = Color(0xFFCCCCCC), fontSize = 14.sp)
                    Text("Landmarks: ${landmarks.size} / 21", color = Color(0xFF888888), fontSize = 12.sp)
                    Spacer(Modifier.height(10.dp))
                    Text("GESTURE: $gestureLabel", color = Color(0xFFB8F2D0), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    Text("MOVEMENT: $movementLabel", color = Color(0xFFAAAAAA), fontSize = 12.sp)
                    Text("HAND DIRECTION: $directionLabel", color = Color(0xFFB8F2D0), fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    Text("Close your palm to capture a screenshot (Android asks for screen-capture permission). Receiver opens palm to save the incoming screenshot.", color = Color(0xFFB8F2D0), fontSize = 11.sp)
                    cameraError?.let {
                        Spacer(Modifier.height(6.dp))
                        Text(it, color = Color(0xFFFFB4AB), fontSize = 12.sp)
                    }
                }
            }

            Button(
                onClick = {
                    if (!cameraGranted) permissionLauncher.launch(Manifest.permission.CAMERA)
                    else {
                        cameraError = null
                        cameraActive = !cameraActive
                        if (cameraActive) { gestureTracker.reset(); gestureLabel = "WAITING FOR HAND"; movementLabel = "No movement yet"; directionLabel = "CENTER" }
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(if (cameraActive) "Stop hand tracking" else if (cameraGranted) "Start hand tracking" else "Grant camera permission")
            }
            Surface(color = Color(0xFF171717), shape = RoundedCornerShape(18.dp)) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Nearby connection", color = Color.White, fontWeight = FontWeight.Medium)
                        Text(if (nearbyRunning) "ON" else "OFF",
                            color = if (nearbyRunning) Color(0xFF9BE7B0) else Color(0xFFAAAAAA),
                            fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                    Text(nearbyStatus, color = Color(0xFFAAAAAA), fontSize = 12.sp)
                    Button(onClick = {
                        if (nearbyRunning) {
                            nearbyManager.stop()
                            nearbyRunning = false
                        } else {
                            val missing = nearbyPermissions.filter {
                                ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
                            }
                            if (missing.isEmpty()) {
                                nearbyManager.start()
                                nearbyRunning = true
                            } else nearbyPermissionLauncher.launch(missing.toTypedArray())
                        }
                    }, modifier = Modifier.fillMaxWidth()) {
                        Text(if (nearbyRunning) "Stop nearby session" else "Start nearby session")
                    }
                    Button(
                        onClick = {
                            val manager = context.getSystemService(android.content.Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                            screenCaptureLauncher.launch(manager.createScreenCaptureIntent())
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Capture screen (with permission)")
                    }
                    Button(
                        onClick = { filePicker.launch(arrayOf("*/*")) },
                        enabled = nearbyRunning,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Stage content for gesture send")
                    }
                    Text("Close your palm to capture and automatically send a screenshot to the ready AirBridge peer.",
                        color = Color(0xFF777777), fontSize = 11.sp)
                    Text(
                        if (nearbyRunning) "Choose a file once. Your next pinch-and-release sends it to the ready peer."
                        else "Start the nearby session to enable file sending.",
                        color = Color(0xFF777777), fontSize = 11.sp
                    )
                    Text("Both phones must start a session. Compatible AirBridge apps connect automatically; no device picker is used.",
                        color = Color(0xFF777777), fontSize = 11.sp)
                }
            }
            Text("M8 prototype • fist screenshot capture and open-palm receive", color = Color(0xFF666666),
                modifier = Modifier.align(Alignment.CenterHorizontally), fontSize = 11.sp)
        }
    }
}

@Composable
private fun HandCameraPreview(
    onHandResult: (Int, List<Pair<Float, Float>>, Boolean, String?) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val executor = remember { Executors.newSingleThreadExecutor() }
    val analyzing = remember { AtomicBoolean(false) }

    AndroidView(
        modifier = modifier,
        factory = { viewContext ->
            val previewView = PreviewView(viewContext).apply {
                scaleType = PreviewView.ScaleType.FILL_CENTER
                implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            }
            val cameraProviderFuture = ProcessCameraProvider.getInstance(viewContext)
            cameraProviderFuture.addListener({
                try {
                    val provider = cameraProviderFuture.get()
                    val baseOptions = BaseOptions.builder()
                        .setModelAssetPath("hand_landmarker.task")
                        .build()
                    val options = HandLandmarker.HandLandmarkerOptions.builder()
                        .setBaseOptions(baseOptions)
                        .setRunningMode(RunningMode.LIVE_STREAM)
                        .setNumHands(1)
                        .setMinHandDetectionConfidence(0.55f)
                        .setMinHandPresenceConfidence(0.55f)
                        .setMinTrackingConfidence(0.5f)
                        .setResultListener { result: HandLandmarkerResult, _ ->
                            val points = result.landmarks().firstOrNull()?.map {
                                it.x() to it.y()
                            } ?: emptyList()
                            previewView.post {
                                onHandResult(result.landmarks().size, points, true, null)
                            }
                        }
                        .setErrorListener { error ->
                            previewView.post {
                                onHandResult(0, emptyList(), false, error.message ?: "Hand tracking error.")
                            }
                        }
                        .build()
                    val landmarker = HandLandmarker.createFromOptions(viewContext, options)

                    val preview = Preview.Builder().build().also {
                        it.setSurfaceProvider(previewView.surfaceProvider)
                    }
                    val analysis = ImageAnalysis.Builder()
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build()
                    analysis.setAnalyzer(executor) { imageProxy ->
                        try {
                            if (analyzing.compareAndSet(false, true)) {
                                val bitmap = imageProxy.toBitmap()
                                val mpImage = BitmapImageBuilder(bitmap).build()
                                landmarker.detectAsync(mpImage, imageProxy.imageInfo.timestamp / 1_000_000L)
                            }
                        } catch (error: Exception) {
                            previewView.post {
                                onHandResult(0, emptyList(), false, error.message ?: "Frame processing failed.")
                            }
                        } finally {
                            analyzing.set(false)
                            imageProxy.close()
                        }
                    }
                    provider.unbindAll()
                    provider.bindToLifecycle(
                        lifecycleOwner,
                        CameraSelector.DEFAULT_FRONT_CAMERA,
                        preview,
                        analysis
                    )
                } catch (error: Exception) {
                    previewView.post {
                        onHandResult(0, emptyList(), false, error.message ?: "Unable to start camera.")
                    }
                }
            }, ContextCompat.getMainExecutor(viewContext))
            previewView
        }
    )

    DisposableEffect(Unit) {
        onDispose { executor.shutdown() }
    }
}
