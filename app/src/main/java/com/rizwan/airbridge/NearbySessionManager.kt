package com.rizwan.airbridge

import android.content.Context
import com.google.android.gms.nearby.Nearby
import com.google.android.gms.nearby.connection.*
import java.util.UUID

/** Nearby discovery and app-level session handshake. */
class NearbySessionManager(context: Context, private val onStatus: (String) -> Unit) {
    private val client = Nearby.getConnectionsClient(context.applicationContext)
    private val serviceId = context.packageName
    private val localName = "AirBridge-" + UUID.randomUUID().toString().take(6)
    private val pendingHello = mutableSetOf<String>()
    private val receivedHello = mutableSetOf<String>()
    private var running = false

    private val payloadCallback = object : PayloadCallback() {
        override fun onPayloadReceived(endpointId: String, payload: Payload) {
            if (payload.type != Payload.Type.BYTES) return
            val message = payload.asBytes()?.toString(Charsets.UTF_8) ?: return
            if (message.startsWith("AB_HELLO:")) {
                receivedHello.add(endpointId)
                client.sendPayload(endpointId, Payload.fromBytes(("AB_ACK:" + message.removePrefix("AB_HELLO:")).toByteArray()))
                onStatus("AirBridge app handshake received")
            } else if (message.startsWith("AB_ACK:")) {
                pendingHello.remove(endpointId)
                if (receivedHello.contains(endpointId)) onStatus("AirBridge peer connected • handshake complete")
            }
        }
        override fun onPayloadTransferUpdate(endpointId: String, update: PayloadTransferUpdate) = Unit
    }

    private val connectionLifecycle = object : ConnectionLifecycleCallback() {
        override fun onConnectionInitiated(endpointId: String, info: ConnectionInfo) {
            if (!running) client.rejectConnection(endpointId)
            else {
                onStatus("Connecting to nearby AirBridge app…")
                client.acceptConnection(endpointId, payloadCallback)
            }
        }
        override fun onConnectionResult(endpointId: String, result: ConnectionResolution) {
            if (result.status.isSuccess) {
                val nonce = UUID.randomUUID().toString()
                pendingHello.add(endpointId)
                client.sendPayload(endpointId, Payload.fromBytes(("AB_HELLO:" + nonce).toByteArray()))
                onStatus("Nearby encrypted connection established • app handshake pending")
            } else onStatus("Connection failed: " + result.status.statusCode)
        }
        override fun onDisconnected(endpointId: String) {
            pendingHello.remove(endpointId)
            receivedHello.remove(endpointId)
            onStatus("Peer disconnected")
        }
    }

    private val discoveryCallback = object : EndpointDiscoveryCallback() {
        override fun onEndpointFound(endpointId: String, info: DiscoveredEndpointInfo) {
            if (running && info.serviceId == serviceId) {
                onStatus("AirBridge device found • connecting automatically")
                client.requestConnection(localName, endpointId, connectionLifecycle)
            }
        }
        override fun onEndpointLost(endpointId: String) { onStatus("Nearby device moved out of range") }
    }

    fun start() {
        if (running) return
        running = true
        onStatus("Starting nearby discovery and receiving…")
        val strategy = Strategy.P2P_CLUSTER
        client.startAdvertising(localName, serviceId, connectionLifecycle,
            AdvertisingOptions.Builder().setStrategy(strategy).build())
            .addOnSuccessListener { onStatus("Advertising active • searching for AirBridge devices") }
            .addOnFailureListener { onStatus("Advertising error: " + (it.localizedMessage ?: "unknown")) }
        client.startDiscovery(serviceId, discoveryCallback,
            DiscoveryOptions.Builder().setStrategy(strategy).build())
            .addOnFailureListener { onStatus("Discovery error: " + (it.localizedMessage ?: "unknown")) }
    }

    fun stop() {
        running = false
        client.stopAdvertising()
        client.stopDiscovery()
        client.stopAllEndpoints()
        pendingHello.clear()
        receivedHello.clear()
        onStatus("Nearby session stopped")
    }
}
