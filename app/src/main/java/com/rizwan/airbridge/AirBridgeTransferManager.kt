package com.rizwan.airbridge

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import com.google.android.gms.nearby.Nearby
import com.google.android.gms.nearby.connection.ConnectionInfo
import com.google.android.gms.nearby.connection.ConnectionLifecycleCallback
import com.google.android.gms.nearby.connection.ConnectionResolution
import com.google.android.gms.nearby.connection.ConnectionsClient
import com.google.android.gms.nearby.connection.DiscoveredEndpointInfo
import com.google.android.gms.nearby.connection.EndpointDiscoveryCallback
import com.google.android.gms.nearby.connection.Payload
import com.google.android.gms.nearby.connection.PayloadCallback
import com.google.android.gms.nearby.connection.PayloadTransferUpdate
import com.google.android.gms.nearby.connection.AdvertisingOptions
import com.google.android.gms.nearby.connection.DiscoveryOptions
import com.google.android.gms.nearby.connection.Strategy
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Offline multi-device transport using Google Nearby Connections.
 * Every AirBridge device advertises and discovers with P2P_CLUSTER, allowing
 * many-to-many connections without a shared router, internet, or hotspot.
 */
object AirBridgeTransferManager {
    private const val SERVICE_ID = "com.rizwan.airbridge"
    private const val REQUEST_LATEST = "AIRBRIDGE_REQUEST_LATEST_V1"
    private const val REQUEST_WINDOW_MS = 10_000L
    private const val HELLO_DELAY_MS = 450L

    @Volatile private var appContext: Context? = null
    @Volatile private var client: ConnectionsClient? = null
    @Volatile private var latestScreenshot: File? = null
    @Volatile private var localEndpointName = "AirBridge"
    @Volatile private var pendingRequestUntil = 0L
    @Volatile private var selectionWindowUntil = 0L
    @Volatile private var ownCaptureTimestamp = 0L
    @Volatile private var remoteCaptureTimestamp = 0L
    @Volatile private var remoteLatestEndpointId: String? = null
    @Volatile private var started = false
    private val mainHandler = Handler(Looper.getMainLooper())

    private val connectedEndpoints = ConcurrentHashMap<String, String>()
    private val connectingEndpoints = ConcurrentHashMap.newKeySet<String>()
    private val incomingFiles = ConcurrentHashMap<Long, Payload>()

    @Volatile var onReceiveComplete: ((Uri) -> Unit)? = null
    @Volatile var onStatusChanged: ((String) -> Unit)? = null

    @Synchronized
    fun start(context: Context) {
        if (started) return
        val app = context.applicationContext
        appContext = app
        val suffix = android.provider.Settings.Secure.getString(
            app.contentResolver,
            android.provider.Settings.Secure.ANDROID_ID
        )?.takeLast(6) ?: "device"
        localEndpointName = "AirBridge-${Build.MODEL.replace(Regex("[^A-Za-z0-9_-]"), "")}-$suffix"
        val connections = Nearby.getConnectionsClient(app)
        client = connections

        try {
            connections.startAdvertising(
                localEndpointName,
                SERVICE_ID,
                connectionLifecycleCallback,
                AdvertisingOptions.Builder().setStrategy(Strategy.P2P_CLUSTER).build()
            ).addOnSuccessListener {
                notifyStatus("AirBridge is advertising for nearby devices")
            }.addOnFailureListener { error ->
                notifyStatus("Nearby advertising failed: ${error.localizedMessage ?: error.javaClass.simpleName}")
            }

            connections.startDiscovery(
                SERVICE_ID,
                endpointDiscoveryCallback,
                DiscoveryOptions.Builder().setStrategy(Strategy.P2P_CLUSTER).build()
            ).addOnSuccessListener {
                notifyStatus("Searching for nearby AirBridge devices")
            }.addOnFailureListener { error ->
                notifyStatus("Nearby discovery failed: ${error.localizedMessage ?: error.javaClass.simpleName}")
            }
            started = true
            notifyStatus("Searching for nearby AirBridge devices")
        } catch (error: SecurityException) {
            started = false
            notifyStatus("Nearby permission denied: ${error.localizedMessage ?: "allow Bluetooth and nearby-device permissions"}")
        } catch (error: Exception) {
            started = false
            notifyStatus("Nearby startup failed: ${error.localizedMessage ?: error.javaClass.simpleName}")
        }
    }

    /**
     * Keep an immutable snapshot for this capture. The original screenshot stays
     * in the user's gallery; old snapshots are not used for later requests.
     */
    @Synchronized
    fun setLatestScreenshot(file: File) {
        val app = appContext ?: return
        if (!file.exists() || file.length() <= 0L) return
        try {
            val extension = file.extension.ifBlank { "png" }
            val snapshot = File(app.cacheDir, "airbridge_snapshot_${System.currentTimeMillis()}.$extension")
            file.copyTo(snapshot, overwrite = false)
            latestScreenshot = snapshot
            ownCaptureTimestamp = System.currentTimeMillis()
            announceLatestToPeers()
            notifyStatus("Latest screenshot ready for gesture requests")
        } catch (_: Exception) {
            notifyStatus("Could not prepare the latest screenshot")
        }
    }

    /**
     * One open-palm gesture asks connected peers to announce their latest capture.
     * The newest announcing sender is selected; each receiver requests it independently.
     */
    fun requestLatestFromPeers() {
        val endpoints = connectedEndpoints.keys.toList()
        if (endpoints.isEmpty()) {
            pendingRequestUntil = SystemClock.elapsedRealtime() + REQUEST_WINDOW_MS
            notifyStatus("Searching for nearby AirBridge devices")
            return
        }

        // Ask connected peers which one currently owns the newest captured image.
        // The short collection window avoids requesting stale screenshots from devices
        // that have not yet announced a more recent capture.
        val now = SystemClock.elapsedRealtime()
        pendingRequestUntil = now + REQUEST_WINDOW_MS
        selectionWindowUntil = now + HELLO_DELAY_MS
        endpoints.forEach { sendBytesTo(it, "HELLO") }
        mainHandler.postDelayed({
            val target = remoteLatestEndpointId
            if (target != null && SystemClock.elapsedRealtime() <= pendingRequestUntil) {
                pendingRequestUntil = 0L
                sendBytesTo(target, REQUEST_LATEST)
            } else if (SystemClock.elapsedRealtime() <= pendingRequestUntil) {
                notifyStatus("Waiting for a nearby device with a new screenshot")
            }
        }, HELLO_DELAY_MS)
    }

    private fun sendBytesTo(endpointId: String, message: String) {
        client?.sendPayload(
            listOf(endpointId),
            Payload.fromBytes(message.toByteArray(Charsets.UTF_8))
        )?.addOnFailureListener {
            notifyStatus("Could not send a nearby sharing request")
        }
    }

    private fun announceLatestToPeers() {
        connectedEndpoints.keys.forEach { announceLatestToEndpoint(it) }
    }

    private fun announceLatestToEndpoint(endpointId: String) {
        val timestamp = ownCaptureTimestamp
        if (timestamp > 0L) sendBytesTo(endpointId, "READY|$timestamp")
    }

    private fun rememberRemoteLatest(endpointId: String, timestamp: Long) {
        if (timestamp <= remoteCaptureTimestamp) return
        remoteCaptureTimestamp = timestamp
        remoteLatestEndpointId = endpointId
        val now = SystemClock.elapsedRealtime()
        if (now > selectionWindowUntil && now <= pendingRequestUntil) {
            pendingRequestUntil = 0L
            sendBytesTo(endpointId, REQUEST_LATEST)
        }
    }

    private fun sendLatestTo(endpointId: String) {
        val connections = client ?: return
        // Capture the immutable file reference now. A later fist gesture changes
        // latestScreenshot but cannot alter a transfer that has already started.
        val snapshot = latestScreenshot
        if (snapshot == null || !snapshot.exists() || snapshot.length() <= 0L) {
            notifyStatus("This device has no screenshot ready to share")
            return
        }
        try {
            val payload = Payload.fromFile(snapshot)
            payload.setFileName(snapshot.name)
            payload.setSensitive(true)
            connections.sendPayload(listOf(endpointId), payload)
                .addOnFailureListener { notifyStatus("Screenshot transfer could not start") }
        } catch (_: Exception) {
            notifyStatus("Screenshot transfer could not start")
        }
    }

    private val endpointDiscoveryCallback = object : EndpointDiscoveryCallback() {
        override fun onEndpointFound(endpointId: String, info: DiscoveredEndpointInfo) {
            // Deterministic initiator prevents both peers from requesting the same
            // connection at once. Both still advertise and discover (mesh topology).
            if (localEndpointName.compareTo(info.endpointName) < 0 &&
                !connectedEndpoints.containsKey(endpointId) &&
                connectingEndpoints.add(endpointId)
            ) {
                notifyStatus("Found ${info.endpointName}; requesting connection")
                client?.requestConnection(localEndpointName, endpointId, connectionLifecycleCallback)
                    ?.addOnSuccessListener {
                        notifyStatus("Connection request sent to ${info.endpointName}; waiting for acceptance")
                    }
                    ?.addOnFailureListener { error ->
                        connectingEndpoints.remove(endpointId)
                        notifyStatus("Connection request to ${info.endpointName} failed: ${error.localizedMessage ?: error.javaClass.simpleName}")
                    }
            }
        }

        override fun onEndpointLost(endpointId: String) = Unit
    }

    private val connectionLifecycleCallback = object : ConnectionLifecycleCallback() {
        override fun onConnectionInitiated(endpointId: String, info: ConnectionInfo) {
            // Silent acceptance is intentional for the requested hands-free flow.
            // Nearby encrypts the transport; no manual pairing screen is shown.
            notifyStatus("Connection handshake with ${info.endpointName}")
            client?.acceptConnection(endpointId, payloadCallback)
                ?.addOnSuccessListener {
                    notifyStatus("Accepted connection from ${info.endpointName}; completing handshake")
                }
                ?.addOnFailureListener { error ->
                    connectingEndpoints.remove(endpointId)
                    notifyStatus("Could not accept ${info.endpointName}: ${error.localizedMessage ?: error.javaClass.simpleName}")
                }
        }

        override fun onConnectionResult(endpointId: String, result: ConnectionResolution) {
            connectingEndpoints.remove(endpointId)
            if (result.status.isSuccess) {
                connectedEndpoints[endpointId] = endpointId
                notifyStatus("Connected to ${connectedEndpoints.size} nearby AirBridge device(s)")
                sendBytesTo(endpointId, "HELLO")
                announceLatestToEndpoint(endpointId)
            } else {
                connectedEndpoints.remove(endpointId)
                notifyStatus("Connection failed (Nearby status ${result.status.statusCode}); check permissions and Bluetooth/Wi-Fi radios")
            }
        }

        override fun onDisconnected(endpointId: String) {
            connectedEndpoints.remove(endpointId)
            connectingEndpoints.remove(endpointId)
            if (remoteLatestEndpointId == endpointId) {
                remoteLatestEndpointId = null
                remoteCaptureTimestamp = 0L
            }
            notifyStatus("AirBridge device disconnected · ${connectedEndpoints.size} connected")
        }
    }

    private val payloadCallback = object : PayloadCallback() {
        override fun onPayloadReceived(endpointId: String, payload: Payload) {
            when (payload.type) {
                Payload.Type.BYTES -> {
                    val message = payload.asBytes()?.toString(Charsets.UTF_8) ?: return
                    when {
                        message == REQUEST_LATEST -> sendLatestTo(endpointId)
                        message == "HELLO" -> announceLatestToEndpoint(endpointId)
                        message.startsWith("READY|") -> {
                            val timestamp = message.substringAfter("READY|").toLongOrNull() ?: return
                            rememberRemoteLatest(endpointId, timestamp)
                        }
                    }
                }
                Payload.Type.FILE -> incomingFiles[payload.id] = payload
                else -> Unit
            }
        }

        override fun onPayloadTransferUpdate(endpointId: String, update: PayloadTransferUpdate) {
            when (update.status) {
                PayloadTransferUpdate.Status.SUCCESS -> {
                    val payload = incomingFiles.remove(update.payloadId) ?: return
                    saveReceivedScreenshot(payload)
                }
                PayloadTransferUpdate.Status.FAILURE,
                PayloadTransferUpdate.Status.CANCELED -> incomingFiles.remove(update.payloadId)
                else -> Unit
            }
        }
    }

    private fun saveReceivedScreenshot(payload: Payload) {
        val app = appContext ?: return
        val sourceUri = try { payload.asFile()?.asUri() } catch (_: Exception) { null } ?: return
        val extension = try {
            payload.asFile()?.asJavaFile()?.extension?.lowercase().orEmpty()
        } catch (_: Exception) { "" }.ifBlank { "jpg" }
        val mimeType = if (extension == "png") "image/png" else "image/jpeg"
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "AirBridge_${System.currentTimeMillis()}.$extension")
            put(MediaStore.Images.Media.MIME_TYPE, mimeType)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/AirBridge")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }

        val uri = app.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return
        try {
            app.contentResolver.openInputStream(sourceUri)?.use { input ->
                app.contentResolver.openOutputStream(uri)?.use { output -> input.copyTo(output) }
                    ?: throw IllegalStateException("Cannot open destination image")
            } ?: throw IllegalStateException("Cannot open incoming screenshot")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val complete = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
                app.contentResolver.update(uri, complete, null, null)
            }
            notifyStatus("Screenshot received")
            onReceiveComplete?.invoke(uri)
        } catch (_: Exception) {
            app.contentResolver.delete(uri, null, null)
            notifyStatus("Screenshot transfer failed")
        } finally {
            try { app.contentResolver.delete(sourceUri, null, null) } catch (_: Exception) { }
            try { payload.close() } catch (_: Exception) { }
        }
    }

    private fun notifyStatus(message: String) {
        onStatusChanged?.invoke(message)
    }
}
