package com.rizwan.airbridge

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.google.android.gms.nearby.Nearby
import com.google.android.gms.nearby.connection.*
import java.io.File
import java.security.MessageDigest
import java.util.UUID

/** Nearby discovery plus bounded, integrity-checked file transfer. */
class NearbySessionManager(context: Context, private val onStatus: (String) -> Unit) {
    private val appContext = context.applicationContext
    private val client = Nearby.getConnectionsClient(appContext)
    private val serviceId = context.packageName
    private val localName = "AirBridge-" + UUID.randomUUID().toString().take(6)
    private val pendingHello = mutableSetOf<String>()
    private val receivedHello = mutableSetOf<String>()
    private val readyPeers = mutableSetOf<String>()
    private val incomingMeta = mutableMapOf<Long, TransferMeta>()
    private val completedIncoming = mutableSetOf<Long>()
    private val outgoingTempFiles = mutableMapOf<Long, File>()
    private val dropPrompted = mutableSetOf<Long>()
    private var lastReceiverGesture = "WAITING FOR HAND"
    private var lastSenderGesture = "WAITING FOR HAND"
    @Volatile private var stagedSendUri: Uri? = null
    @Volatile private var receiverDropAuthorizedUntil = 0L
    private val running = java.util.concurrent.atomic.AtomicBoolean(false)
    private val maxFileBytes = 50L * 1024L * 1024L

    private data class TransferMeta(val name: String, val size: Long, val sha256: String)

    private fun status(message: String) {
        android.os.Handler(android.os.Looper.getMainLooper()).post { onStatus(message) }
    }

    private val receivedFilePayloads = mutableMapOf<Long, Payload>()

    /**
     * A receiver-side pinch-and-release gesture grants a short authorization window.
     * This is a local interaction gate, not cryptographic sender authentication.
     */
    @Synchronized
    fun onReceiverGesture(gesture: String) {
        val isOpenPalmEdge = gesture == "OPEN PALM" && lastReceiverGesture != "OPEN PALM"
        lastReceiverGesture = gesture
        if (!isOpenPalmEdge || !running.get()) return
        receiverDropAuthorizedUntil = System.currentTimeMillis() + 15_000L
        status("Receiver open-palm gesture detected • checking incoming screenshot")
        val pendingIds = (completedIncoming + incomingMeta.keys + receivedFilePayloads.keys).toSet()
        pendingIds.forEach { finalizeIncomingIfReady(it) }
    }

    /** Keep a user-selected URI ready; the sender's next pinch-release starts transfer. */
    @Synchronized
    fun stageFile(uri: Uri) {
        if (!running.get()) {
            status("Start the nearby session before staging content")
            return
        }
        if (readyPeers.isEmpty()) {
            status("No AirBridge peer is ready yet")
            return
        }
        stagedSendUri = uri
        lastSenderGesture = "WAITING FOR HAND"
        status("Content staged • pinch and release to send")
    }

    /** Sender-side release edge consumes the staged item exactly once. */
    @Synchronized
    fun onSenderGesture(gesture: String) {
        val releaseEdge = gesture == "RELEASE" && lastSenderGesture != "RELEASE"
        lastSenderGesture = gesture
        if (!releaseEdge || !running.get()) return
        val uri = stagedSendUri ?: return
        stagedSendUri = null
        status("Sender drop gesture detected • preparing transfer")
        sendFile(uri)
    }

    private val payloadCallback = object : PayloadCallback() {
        override fun onPayloadReceived(endpointId: String, payload: Payload) {
            when (payload.type) {
                Payload.Type.BYTES -> {
                    val message = payload.asBytes()?.toString(Charsets.UTF_8) ?: return
                    when {
                        message.startsWith("AB_HELLO:") -> {
                            receivedHello.add(endpointId)
                            client.sendPayload(endpointId, Payload.fromBytes(
                                ("AB_ACK:" + message.removePrefix("AB_HELLO:")).toByteArray()
                            ))
                            status("AirBridge peer handshake received")
                        }
                        message.startsWith("AB_ACK:") -> {
                            pendingHello.remove(endpointId)
                            if (receivedHello.contains(endpointId)) {
                                readyPeers.add(endpointId)
                                status("AirBridge peer ready • file transfer enabled")
                            }
                        }
                        message.startsWith("AB_FILE|") -> {
                            val parts = message.split("|", limit = 5)
                            if (parts.size == 5) {
                                val id = parts[1].toLongOrNull() ?: return
                                val size = parts[3].toLongOrNull() ?: return
                                if (size in 1..maxFileBytes) {
                                    incomingMeta[id] = TransferMeta(
                                        parts[2].take(100).replace(Regex("[^A-Za-z0-9._-]"), "_"),
                                        size, parts[4]
                                    )
                                    status("Incoming file prepared • waiting for payload")
                                    finalizeIncomingIfReady(id)
                                } else status("Incoming file rejected: size limit exceeded")
                            }
                        }
                    }
                }
                Payload.Type.FILE -> status("Receiving file payload…")
                else -> Unit
            }
            if (payload.type == Payload.Type.FILE) {
                receivedFilePayloads[payload.id] = payload
                finalizeIncomingIfReady(payload.id)
            }
        }

        override fun onPayloadTransferUpdate(endpointId: String, update: PayloadTransferUpdate) {
            if (update.status == PayloadTransferUpdate.Status.SUCCESS) {
                outgoingTempFiles.remove(update.payloadId)?.delete()
                completedIncoming.add(update.payloadId)
                finalizeIncomingIfReady(update.payloadId)
            } else if (update.status == PayloadTransferUpdate.Status.FAILURE) {
                receivedFilePayloads.remove(update.payloadId)
                incomingMeta.remove(update.payloadId)
                completedIncoming.remove(update.payloadId)
                outgoingTempFiles.remove(update.payloadId)?.delete()
                status("File transfer failed")
            } else if (update.status == PayloadTransferUpdate.Status.IN_PROGRESS) {
                status("File transfer: " + update.bytesTransferred + " / " + update.totalBytes)
            }
        }
    }

    private val connectionLifecycle = object : ConnectionLifecycleCallback() {
        override fun onConnectionInitiated(endpointId: String, info: ConnectionInfo) {
            if (!running.get()) client.rejectConnection(endpointId)
            else {
                status("Connecting to nearby AirBridge app…")
                client.acceptConnection(endpointId, payloadCallback)
            }
        }

        override fun onConnectionResult(endpointId: String, result: ConnectionResolution) {
            if (result.status.isSuccess) {
                val nonce = UUID.randomUUID().toString()
                pendingHello.add(endpointId)
                client.sendPayload(endpointId, Payload.fromBytes(("AB_HELLO:" + nonce).toByteArray()))
                status("Nearby connection established • verifying app protocol")
            } else status("Connection failed: " + result.status.statusCode)
        }

        override fun onDisconnected(endpointId: String) {
            pendingHello.remove(endpointId)
            receivedHello.remove(endpointId)
            readyPeers.remove(endpointId)
            status("Peer disconnected")
        }
    }

    private val discoveryCallback = object : EndpointDiscoveryCallback() {
        override fun onEndpointFound(endpointId: String, info: DiscoveredEndpointInfo) {
            if (running.get() && info.serviceId == serviceId) {
                status("AirBridge device found • connecting automatically")
                client.requestConnection(localName, endpointId, connectionLifecycle)
            }
        }
        override fun onEndpointLost(endpointId: String) { status("Nearby device moved out of range") }
    }

    fun start() {
        if (!running.compareAndSet(false, true)) return
        status("Starting nearby discovery and receiving…")
        val strategy = Strategy.P2P_CLUSTER
        client.startAdvertising(localName, serviceId, connectionLifecycle,
            AdvertisingOptions.Builder().setStrategy(strategy).build())
            .addOnFailureListener { status("Advertising error: " + (it.localizedMessage ?: "unknown")) }
        client.startDiscovery(serviceId, discoveryCallback,
            DiscoveryOptions.Builder().setStrategy(strategy).build())
            .addOnFailureListener { status("Discovery error: " + (it.localizedMessage ?: "unknown")) }
    }

    fun sendFile(uri: Uri) {
        if (!running.get()) {
            status("Start the nearby session before sending")
            return
        }
        val endpoint = readyPeers.firstOrNull()
        if (endpoint == null) {
            status("No AirBridge peer is ready yet")
            return
        }
        try {
            val name = queryDisplayName(uri)
            val temp = File.createTempFile("airbridge_send_", ".bin", appContext.cacheDir)
            appContext.contentResolver.openInputStream(uri).use { input ->
                requireNotNull(input) { "Cannot read selected file" }.use { source ->
                    temp.outputStream().use { output -> source.copyTo(output) }
                }
            }
            if (temp.length() !in 1..maxFileBytes) {
                temp.delete()
                status("File must be between 1 byte and 50 MB")
                return
            }
            val digest = sha256(temp)
            val filePayload = Payload.fromFile(temp)
            val metadata = "AB_FILE|" + filePayload.id + "|" + name + "|" + temp.length() + "|" + digest
            outgoingTempFiles[filePayload.id] = temp

            // Nearby Connections accepts one Payload per sendPayload call.
            // Send metadata first, then send the file only after metadata is queued successfully.
            client.sendPayload(endpoint, Payload.fromBytes(metadata.toByteArray()))
                .addOnSuccessListener {
                    client.sendPayload(endpoint, filePayload)
                        .addOnSuccessListener { status("Sending " + name + "…") }
                        .addOnFailureListener { error ->
                            outgoingTempFiles.remove(filePayload.id)?.delete()
                            status("Could not send file: " + (error.localizedMessage ?: "unknown"))
                        }
                }
                .addOnFailureListener { error ->
                    outgoingTempFiles.remove(filePayload.id)?.delete()
                    status("Could not send file metadata: " + (error.localizedMessage ?: "unknown"))
                }
        } catch (error: Exception) {
            status("File preparation failed: " + (error.localizedMessage ?: "unknown"))
        }
    }


    /** Send a screenshot produced by the consent-based MediaProjection capture service. */
    fun sendScreenshot(source: File) {
        if (!running.get()) {
            status("Start the nearby session before sending the screenshot")
            return
        }
        val endpoint = readyPeers.firstOrNull()
        if (endpoint == null) {
            status("Screenshot captured, but no AirBridge peer is ready")
            return
        }
        try {
            if (!source.exists() || source.length() !in 1..maxFileBytes) {
                status("Screenshot file is missing or exceeds the 50 MB limit")
                return
            }
            val temp = File.createTempFile("airbridge_screenshot_", ".jpg", appContext.cacheDir)
            source.inputStream().use { input -> temp.outputStream().use { input.copyTo(it) } }
            val name = "AirBridge-Screenshot-${System.currentTimeMillis()}.jpg"
            val digest = sha256(temp)
            val filePayload = Payload.fromFile(temp)
            val metadata = "AB_FILE|" + filePayload.id + "|" + name + "|" + temp.length() + "|" + digest
            outgoingTempFiles[filePayload.id] = temp
            client.sendPayload(endpoint, Payload.fromBytes(metadata.toByteArray()))
                .addOnSuccessListener {
                    client.sendPayload(endpoint, filePayload)
                        .addOnSuccessListener { status("Screenshot captured • sending to receiver…") }
                        .addOnFailureListener { error ->
                            outgoingTempFiles.remove(filePayload.id)?.delete()
                            status("Screenshot send failed: " + (error.localizedMessage ?: "unknown"))
                        }
                }
                .addOnFailureListener { error ->
                    outgoingTempFiles.remove(filePayload.id)?.delete()
                    status("Screenshot metadata send failed: " + (error.localizedMessage ?: "unknown"))
                }
        } catch (error: Exception) {
            status("Screenshot preparation failed: " + (error.localizedMessage ?: "unknown"))
        }
    }

    private fun queryDisplayName(uri: Uri): String {
        val cursor = appContext.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
        cursor?.use { if (it.moveToFirst()) return it.getString(0) ?: "AirBridge-file" }
        return "AirBridge-file"
    }

    @Synchronized
    private fun finalizeIncomingIfReady(payloadId: Long) {
        if (!completedIncoming.contains(payloadId)) return
        val payload = receivedFilePayloads[payloadId] ?: return
        val meta = incomingMeta[payloadId] ?: return
        if (System.currentTimeMillis() > receiverDropAuthorizedUntil) {
            if (dropPrompted.add(payloadId)) {
                status("Screenshot arrived • show an open palm to save it")
            }
            return
        }
        receivedFilePayloads.remove(payloadId)
        incomingMeta.remove(payloadId)
        completedIncoming.remove(payloadId)
        dropPrompted.remove(payloadId)
        receiverDropAuthorizedUntil = 0L
        saveReceivedFile(payload, meta)
    }

    private fun saveReceivedFile(payload: Payload, meta: TransferMeta) {
        try {
            val uri = payload.asFile()?.asUri() ?: throw IllegalStateException("Missing received file")
            val temp = File.createTempFile("airbridge_receive_", ".tmp", appContext.cacheDir)
            appContext.contentResolver.openInputStream(uri).use { input ->
                requireNotNull(input) { "Cannot open received payload" }.use { source ->
                    temp.outputStream().use { output -> source.copyTo(output) }
                }
            }
            if (temp.length() != meta.size || sha256(temp) != meta.sha256) {
                temp.delete()
                status("File rejected: integrity check failed")
                return
            }
            val saved = if (Build.VERSION.SDK_INT >= 29) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, meta.name)
                    put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream")
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/AirBridge")
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val resolver = appContext.contentResolver
                val destination = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: throw IllegalStateException("Cannot create Downloads item")
                resolver.openOutputStream(destination).use { output ->
                    requireNotNull(output) { "Cannot write Downloads item" }.use { temp.inputStream().copyTo(it) }
                }
                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(destination, values, null, null)
                destination.toString()
            } else {
                val directory = File(appContext.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "AirBridge")
                directory.mkdirs()
                val destination = File(directory, meta.name)
                temp.copyTo(destination, overwrite = true)
                destination.absolutePath
            }
            temp.delete()
            status("Received and verified: " + meta.name + " • " + saved)
        } catch (error: Exception) {
            status("Could not save received file: " + (error.localizedMessage ?: "unknown"))
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun stop() {
        if (!running.getAndSet(false)) return
        client.stopAdvertising()
        client.stopDiscovery()
        client.stopAllEndpoints()
        pendingHello.clear()
        receivedHello.clear()
        readyPeers.clear()
        incomingMeta.clear()
        dropPrompted.clear()
        lastReceiverGesture = "WAITING FOR HAND"
        lastSenderGesture = "WAITING FOR HAND"
        stagedSendUri = null
        receiverDropAuthorizedUntil = 0L
        receivedFilePayloads.clear()
        completedIncoming.clear()
        outgoingTempFiles.values.forEach { it.delete() }
        outgoingTempFiles.clear()
        status("Nearby session stopped")
    }
}
