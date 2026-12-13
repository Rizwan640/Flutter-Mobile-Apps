package com.rizwan.airbridge

import android.content.ContentValues
import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.SystemClock
import android.provider.MediaStore
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Local-network transfer. Devices discover each other with Android NSD (mDNS);
 * no account, cloud, or manual pairing is used.
 */
object AirBridgeTransferManager {
    private const val SERVICE_TYPE = "_airbridge._tcp."
    private const val PORT = 43871
    private val io = Executors.newCachedThreadPool()
    private val peers = ConcurrentHashMap<String, Peer>()
    @Volatile private var context: Context? = null
    @Volatile private var latestMediaFile: File? = null
    @Volatile private var latestMediaMimeType: String = "image/jpeg"
    @Volatile private var mediaReadyAtElapsedMs: Long = 0L
    @Volatile private var mediaReadyGeneration: Long = 0L
    private const val ACCEPTANCE_WINDOW_MS = 50_000L
    @Volatile private var nsd: NsdManager? = null
    @Volatile private var registration: NsdManager.RegistrationListener? = null
    @Volatile private var discovery: NsdManager.DiscoveryListener? = null
    @Volatile private var serverStarted = false
    @Volatile private var ownServiceName = ""
    @Volatile var onReceiveComplete: ((android.net.Uri) -> Unit)? = null
    @Volatile var onTransferStatus: ((String) -> Unit)? = null

    private fun reportStatus(message: String) { onTransferStatus?.invoke(message) }

    private data class Peer(val host: String, val port: Int, val name: String)

    @Synchronized
    fun start(ctx: Context) {
        if (context != null) return
        context = ctx.applicationContext
        startServer()
        startDiscoveryAndAdvertise()
    }

    fun setLatestScreenshot(file: File, mimeType: String = "image/jpeg") {
        if (file.exists() && file.length() > 0L) {
            latestMediaFile = file
            latestMediaMimeType = mimeType
            startAcceptanceWindow()
        }
    }

    fun setLatestVideo(file: File, mimeType: String) {
        if (file.exists() && file.length() > 0L && mimeType.startsWith("video/")) {
            latestMediaFile = file
            latestMediaMimeType = mimeType
            startAcceptanceWindow()
        }
    }

    /** Starts a fresh 50-second window whenever a complete media item is ready. */
    private fun startAcceptanceWindow() {
        val generation = synchronized(this) {
            mediaReadyAtElapsedMs = SystemClock.elapsedRealtime()
            ++mediaReadyGeneration
        }
        reportStatus("Transfer request ready · Receiver has 50 seconds to accept")
        io.execute {
            Thread.sleep(ACCEPTANCE_WINDOW_MS)
            if (mediaReadyGeneration == generation &&
                SystemClock.elapsedRealtime() - mediaReadyAtElapsedMs >= ACCEPTANCE_WINDOW_MS
            ) {
                reportStatus("The 50 second time is out · Receiver did not accept the request")
            }
        }
    }

    fun requestLatestFromPeer() {
        val app = context ?: run { reportStatus("AirBridge service is not ready"); return }
        io.execute {
            reportStatus("Request accepted · You can lower your hand")
            var sawPeer = false
            var sawConnection = false
            var sawFile = false
            for (discoveryAttempt in 0 until 10) {
                val discoveredPeers = peers.entries.sortedBy { it.key }
                if (discoveredPeers.isEmpty()) {
                    reportStatus("Searching for sender · " + (discoveryAttempt + 1) + "/10")
                    Thread.sleep(700L)
                    continue
                }
                sawPeer = true
                for ((_, peer) in discoveredPeers) {
                try {
                    reportStatus("AirBridge found · Connecting to " + peer.name)
                    val socket = Socket()
                    socket.connect(java.net.InetSocketAddress(peer.host, peer.port), 1800)
                    socket.soTimeout = 30000
                    socket.getOutputStream().write(
                        "GET /latest HTTP/1.1\r\nHost: ${peer.host}\r\nConnection: close\r\n\r\n".toByteArray(Charsets.US_ASCII)
                    )
                    val input = BufferedInputStream(socket.getInputStream())
                    val headerBytes = ByteArrayOutputStream()
                    var matched = 0
                    while (headerBytes.size() < 8192) {
                        val b = input.read()
                        if (b < 0) break
                        headerBytes.write(b)
                        matched = when {
                            matched == 0 && b == 13 -> 1
                            matched == 1 && b == 10 -> 2
                            matched == 2 && b == 13 -> 3
                            matched == 3 && b == 10 -> 4
                            b == 13 -> 1
                            else -> 0
                        }
                        if (matched == 4) break
                    }
                    val header = headerBytes.toString("US-ASCII")
                    if (!header.startsWith("HTTP/1.1 200")) {
                        if (header.startsWith("HTTP/1.1 404")) sawFile = true
                        if (header.startsWith("HTTP/1.1 408")) {
                            reportStatus("The 50 second time is out · This transfer request has expired")
                            socket.close()
                            return@execute
                        }
                        reportStatus(if (header.startsWith("HTTP/1.1 404")) "Sender connected · No media is ready to send" else "Sender connection failed · Trying another device")
                        socket.close()
                        continue
                    }
                    sawConnection = true
                    val lengthText = Regex("(?i)Content-Length: (\\d+)").find(header)?.groupValues?.get(1)
                    val length = lengthText?.toLongOrNull()
                    if (length == null || length <= 0 || length > 2L * 1024L * 1024L * 1024L) {
                        socket.close()
                        continue
                    }
                    val contentType = Regex("(?i)Content-Type: ([^\\r\\n]+)").find(header)?.groupValues?.get(1)?.trim() ?: "image/png"
                    val isVideo = contentType.startsWith("video/", ignoreCase = true)
                    reportStatus(if (isVideo) "Video found · Receiving video…" else "Screenshot found · Receiving…")
                    if (!isVideo && length > 50L * 1024L * 1024L) {
                        socket.close()
                        continue
                    }
                    val extension = when {
                        contentType.equals("image/jpeg", true) -> "jpg"
                        contentType.equals("image/png", true) -> "png"
                        contentType.equals("video/quicktime", true) -> "mov"
                        contentType.equals("video/3gpp", true) -> "3gp"
                        else -> "mp4"
                    }
                    val values = ContentValues().apply {
                        put(MediaStore.MediaColumns.DISPLAY_NAME, "AirBridge_${System.currentTimeMillis()}.$extension")
                        put(MediaStore.MediaColumns.MIME_TYPE, contentType)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            put(MediaStore.MediaColumns.RELATIVE_PATH, if (isVideo) "Movies/AirBridge" else "Pictures/AirBridge")
                            put(MediaStore.MediaColumns.IS_PENDING, 1)
                        }
                    }
                    val collection = if (isVideo) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                    val uri = app.contentResolver.insert(collection, values)
                    if (uri == null) {
                        socket.close()
                        continue
                    }
                    try {
                        app.contentResolver.openOutputStream(uri)?.use { output ->
                            val buffer = ByteArray(8192)
                            var remaining = length
                            while (remaining > 0) {
                                val count = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                                if (count < 0) throw java.io.EOFException("Screenshot transfer ended early")
                                output.write(buffer, 0, count)
                                remaining -= count
                            }
                        } ?: throw IllegalStateException("Cannot create destination image")
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                            app.contentResolver.update(uri, done, null, null)
                        }
                        socket.close()
                        reportStatus(if (isVideo) "Video received successfully" else "Screenshot received successfully")
                        onReceiveComplete?.invoke(uri)
                        return@execute
                    } catch (error: Exception) {
                        app.contentResolver.delete(uri, null, null)
                        socket.close()
                    }
                } catch (_: Exception) {
                    // Try the next discovered AirBridge device.
                }
                }
                Thread.sleep(500L)
            }
            reportStatus(when {
                !sawPeer -> "No AirBridge device found · Check same Wi-Fi/hotspot and keep both apps open"
                !sawConnection && sawFile -> "Device found, but sender has no media ready"
                !sawConnection -> "Could not connect · Check both devices are on the same network"
                else -> "Transfer failed · Please try again"
            })
        }
    }

    private fun startServer() {
        if (serverStarted) return
        serverStarted = true
        io.execute {
            try {
                ServerSocket(PORT).use { server ->
                    while (!server.isClosed) {
                        val client = server.accept()
                        io.execute { serveLatest(client) }
                    }
                }
            } catch (_: Exception) {
                serverStarted = false
            }
        }
    }

    private fun serveLatest(client: Socket) {
        client.use { socket ->
            try {
                socket.soTimeout = 3000
                val input = BufferedInputStream(socket.getInputStream())
                var line = readAsciiLine(input)
                while (line.isNotEmpty()) line = readAsciiLine(input)
                val file = latestMediaFile
                val mimeType = latestMediaMimeType
                val readyAt = mediaReadyAtElapsedMs
                val output: OutputStream = socket.getOutputStream()
                if (file == null || !file.exists()) {
                    output.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                    output.flush()
                    return
                }
                if (readyAt == 0L || SystemClock.elapsedRealtime() - readyAt >= ACCEPTANCE_WINDOW_MS) {
                    output.write("HTTP/1.1 408 Request Timeout\r\nContent-Length: 0\r\nX-AirBridge-Status: The 50 second time is out\r\nConnection: close\r\n\r\n".toByteArray())
                    output.flush()
                    reportStatus("The 50 second time is out · No receiver accepted the request")
                    return
                }
                reportStatus("Receiver accepted transfer request · Sending media")
                output.write("HTTP/1.1 200 OK\r\nContent-Type: ${mimeType}\r\nContent-Length: ${file.length()}\r\nConnection: close\r\n\r\n".toByteArray())
                FileInputStream(file).use { source -> source.copyTo(output) }
                output.flush()
            } catch (_: Exception) { }
        }
    }

    private fun readAsciiLine(input: BufferedInputStream): String {
        val out = ByteArrayOutputStream()
        while (out.size() < 4096) {
            val value = input.read()
            if (value < 0 || value == 10) break
            if (value != 13) out.write(value)
        }
        return out.toString("US-ASCII")
    }

    private fun startDiscoveryAndAdvertise() {
        val app = context ?: return
        val manager = app.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return
        nsd = manager
        val deviceSuffix = android.provider.Settings.Secure.getString(
            app.contentResolver, android.provider.Settings.Secure.ANDROID_ID
        )?.takeLast(4) ?: "device"
        ownServiceName = "AirBridge-${Build.MODEL.replace(Regex("[^A-Za-z0-9_-]"), "")}-$deviceSuffix"
        val info = NsdServiceInfo().apply {
            serviceName = ownServiceName
            serviceType = SERVICE_TYPE
            port = PORT
        }
        val registerListener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) = Unit
            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) = Unit
            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
        }
        registration = registerListener
        try { manager.registerService(info, NsdManager.PROTOCOL_DNS_SD, registerListener) } catch (_: Exception) { }

        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) = Unit
            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (serviceInfo.serviceName.startsWith("AirBridge-") && serviceInfo.serviceName != ownServiceName) {
                    try {
                        manager.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                            override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) = Unit
                            override fun onServiceResolved(info: NsdServiceInfo) {
                                val host = info.host?.hostAddress ?: return
                                if (!host.contains(":")) {
                                    val key = "${info.serviceName}@$host"
                                    peers[key] = Peer(host, info.port, info.serviceName)
                                }
                            }
                        })
                    } catch (_: Exception) { }
                }
            }
            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                peers.entries.removeAll { it.value.name == serviceInfo.serviceName }
            }
            override fun onDiscoveryStopped(serviceType: String) = Unit
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                try { manager.stopServiceDiscovery(this) } catch (_: Exception) { }
            }
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
        }
        discovery = listener
        try { manager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener) } catch (_: Exception) { }
    }
}
