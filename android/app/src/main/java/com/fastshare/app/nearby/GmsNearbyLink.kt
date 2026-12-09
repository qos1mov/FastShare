package com.fastshare.app.nearby

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Log
import com.google.android.gms.nearby.Nearby
import com.google.android.gms.nearby.connection.AdvertisingOptions
import com.google.android.gms.nearby.connection.ConnectionInfo
import com.google.android.gms.nearby.connection.ConnectionLifecycleCallback
import com.google.android.gms.nearby.connection.ConnectionResolution
import com.google.android.gms.nearby.connection.ConnectionsClient
import com.google.android.gms.nearby.connection.DiscoveredEndpointInfo
import com.google.android.gms.nearby.connection.DiscoveryOptions
import com.google.android.gms.nearby.connection.EndpointDiscoveryCallback
import com.google.android.gms.nearby.connection.Payload
import com.google.android.gms.nearby.connection.PayloadCallback
import com.google.android.gms.nearby.connection.PayloadTransferUpdate
import com.google.android.gms.nearby.connection.Strategy
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow

/**
 * [NearbyLink] over Google's Nearby Connections: Bluetooth finds the phone, Wi-Fi Direct moves the bytes
 * (the same engine as Quick Share). P2P_POINT_TO_POINT gives the highest throughput; one phone at a time.
 */
class GmsNearbyLink(context: Context) : NearbyLink {
    private val app = context.applicationContext
    private val client: ConnectionsClient = Nearby.getConnectionsClient(app)
    private val flow = MutableSharedFlow<LinkEvent>(extraBufferCapacity = 512)
    private val pendingFiles = ConcurrentHashMap<Long, Payload>()
    private val incomingFiles = ConcurrentHashMap<Long, Payload>()
    private val outgoingIds = ConcurrentHashMap.newKeySet<Long>()
    private val peers = ConcurrentHashMap<Long, String>()

    @Volatile
    private var started = false

    override val events: Flow<LinkEvent> = flow

    private val lifecycle = object : ConnectionLifecycleCallback() {
        override fun onConnectionInitiated(endpointId: String, info: ConnectionInfo) {
            flow.tryEmit(LinkEvent.Initiated(endpointId, info.endpointName, info.authenticationDigits, info.isIncomingConnection))
        }

        override fun onConnectionResult(endpointId: String, result: ConnectionResolution) {
            flow.tryEmit(LinkEvent.Result(endpointId, result.status.isSuccess))
        }

        override fun onDisconnected(endpointId: String) {
            flow.tryEmit(LinkEvent.Disconnected(endpointId))
        }
    }

    private val discovery = object : EndpointDiscoveryCallback() {
        override fun onEndpointFound(endpointId: String, info: DiscoveredEndpointInfo) {
            flow.tryEmit(LinkEvent.Found(endpointId, info.endpointName))
        }

        override fun onEndpointLost(endpointId: String) {
            flow.tryEmit(LinkEvent.Lost(endpointId))
        }
    }

    private val payloads = object : PayloadCallback() {
        override fun onPayloadReceived(endpointId: String, payload: Payload) {
            when (payload.type) {
                Payload.Type.BYTES -> payload.asBytes()?.let { flow.tryEmit(LinkEvent.Bytes(endpointId, it)) }
                Payload.Type.FILE -> {
                    incomingFiles[payload.id] = payload
                    peers[payload.id] = endpointId
                }
                else -> client.cancelPayload(payload.id)
            }
        }

        override fun onPayloadTransferUpdate(endpointId: String, update: PayloadTransferUpdate) {
            val done = when (update.status) {
                PayloadTransferUpdate.Status.SUCCESS -> true
                PayloadTransferUpdate.Status.FAILURE, PayloadTransferUpdate.Status.CANCELED -> false
                else -> return
            }
            if (outgoingIds.remove(update.payloadId)) {
                flow.tryEmit(LinkEvent.OutgoingDone(endpointId, update.payloadId, done))
                return
            }
            val payload = incomingFiles.remove(update.payloadId) ?: return
            peers.remove(update.payloadId)
            flow.tryEmit(LinkEvent.FileDone(endpointId, update.payloadId, done, { openReceived(payload) }, { deleteReceived(payload) }))
        }
    }

    override fun start(advertisedName: String) {
        if (started) return
        started = true
        client.startAdvertising(
            advertisedName,
            SERVICE_ID,
            lifecycle,
            AdvertisingOptions.Builder().setStrategy(STRATEGY).build()
        ).addOnFailureListener { fail("advertising", it) }
        client.startDiscovery(
            SERVICE_ID,
            discovery,
            DiscoveryOptions.Builder().setStrategy(STRATEGY).build()
        ).addOnFailureListener { fail("discovery", it) }
    }

    override fun stop() {
        started = false
        client.stopAdvertising()
        client.stopDiscovery()
        client.stopAllEndpoints()
        pendingFiles.values.forEach { runCatching { it.asFile()?.asParcelFileDescriptor()?.close() } }
        pendingFiles.clear()
        outgoingIds.clear()
    }

    override fun requestConnection(endpointId: String, advertisedName: String) {
        client.requestConnection(advertisedName, endpointId, lifecycle)
            .addOnFailureListener {
                fail("requestConnection", it)
                flow.tryEmit(LinkEvent.Result(endpointId, false))
            }
    }

    override fun accept(endpointId: String) {
        client.acceptConnection(endpointId, payloads).addOnFailureListener { fail("accept", it) }
    }

    override fun reject(endpointId: String) {
        client.rejectConnection(endpointId).addOnFailureListener { fail("reject", it) }
    }

    override fun disconnect(endpointId: String) {
        client.disconnectFromEndpoint(endpointId)
    }

    override fun sendBytes(endpointId: String, data: ByteArray) {
        client.sendPayload(endpointId, Payload.fromBytes(data)).addOnFailureListener { fail("sendBytes", it) }
    }

    override fun newFilePayload(contentUri: String): Long {
        val pfd = app.contentResolver.openFileDescriptor(Uri.parse(contentUri), "r")
            ?: throw java.io.FileNotFoundException(contentUri)
        val payload = Payload.fromFile(pfd)
        pendingFiles[payload.id] = payload
        return payload.id
    }

    override fun sendFile(endpointId: String, payloadId: Long) {
        val payload = pendingFiles.remove(payloadId) ?: return
        outgoingIds.add(payloadId)
        client.sendPayload(endpointId, payload).addOnFailureListener {
            fail("sendFile", it)
            if (outgoingIds.remove(payloadId)) flow.tryEmit(LinkEvent.OutgoingDone(endpointId, payloadId, false))
        }
    }

    private fun openReceived(payload: Payload): InputStream {
        val file = payload.asFile() ?: throw java.io.FileNotFoundException("no file in payload")
        val pfd = file.asParcelFileDescriptor()
        return ParcelFileDescriptor.AutoCloseInputStream(pfd)
    }

    private fun deleteReceived(payload: Payload) {
        val file = payload.asFile() ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                file.asUri()?.let { app.contentResolver.delete(it, null, null) }
            } else {
                file.asJavaFile()?.delete()
            }
        }
    }

    private fun fail(what: String, e: Throwable) {
        Log.w("FastShare", "nearby $what failed", e)
    }

    private companion object {
        const val SERVICE_ID = "com.fastshare.app.drop"
        val STRATEGY: Strategy = Strategy.P2P_POINT_TO_POINT
    }
}
