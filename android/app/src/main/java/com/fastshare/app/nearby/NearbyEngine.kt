package com.fastshare.app.nearby

import com.fastshare.app.transfer.TransferIo
import java.io.InputStream
import java.security.SecureRandom
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

class PeerOfflineException(val deviceId: String) : Exception("phone $deviceId is not connected")

class TransferIncompleteException : Exception("the photo did not finish transferring")

/** A photo that arrived from a phone. [delete] must be called once it is saved or abandoned. */
class Received(
    val transferId: String,
    val fromDeviceId: String,
    val name: String,
    val mime: String,
    val size: Long,
    val sha256: String,
    val open: () -> InputStream,
    val delete: () -> Unit
)

/** Two phones showing the same [digits]; the user confirms they match (once, when pairing). */
data class PairRequest(val endpointId: String, val deviceId: String, val name: String, val digits: String, val incoming: Boolean)

/** A phone in range that this phone is not paired with yet. */
data class NearbyDevice(val deviceId: String, val name: String)

/**
 * Serverless drop between phones in range: Bluetooth discovery, Wi-Fi Direct transfer.
 * It replaces everything the backend did.
 * - Pairing: first time, both screens show the same 4 digits and the user confirms. The two phones then
 *   share a secret that every later connection must present, so a stranger cannot take a paired phone's place.
 * - Held drop: the source keeps the photo on its own phone. Opening the hand on the receiver sends a
 *   release request; only inside [windowMs] after the source's hand left does the source send the file.
 * - Direct send: the file is pushed immediately.
 * Nothing leaves the source phone before a paired, authenticated phone asks for it.
 */
class NearbyEngine(
    private val scope: CoroutineScope,
    private val link: NearbyLink,
    private val trusted: TrustedPeers,
    private val myId: String,
    private val myName: String,
    private val measure: (String) -> TransferIo.Measured,
    private val clock: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString() },
    private val newSecret: () -> String = ::randomSecret,
    private val windowMs: Long = WINDOW_MS,
    private val releaseTimeoutMs: Long = RELEASE_TIMEOUT_MS,
    private val sendTimeoutMs: Long = SEND_TIMEOUT_MS,
    private val reconnectMs: Long = RECONNECT_MS,
    /** The source phone carries a photo for this phone for this many ms. */
    var onIncomingWindow: (Long) -> Unit = {},
    private val log: (String, Throwable?) -> Unit = { _, _ -> }
) {
    private class Ep(val endpointId: String, var deviceId: String, var name: String) {
        var found = false
        var foundAt = 0L
        var requesting = false
        var connected = false
        var helloOk = false
        var sentHello = false
        var userConfirmed = false
        var outgoing = false
    }

    private class Held(
        val transferId: String,
        val uri: String,
        val name: String,
        val mime: String,
        val size: Long,
        val sha: String,
        val receiverId: String,
        val createdAt: Long,
        var handLeftAt: Long? = null
    )

    private class Waiter(val expected: MutableSet<String>, val result: CompletableDeferred<Received?>)

    private class Meta(val endpointId: String, val wire: Wire)

    private val lock = Any()
    private val endpoints = HashMap<String, Ep>()
    private val held = HashMap<String, Held>()
    private val waiters = HashMap<String, Waiter>()
    private val metas = HashMap<Long, Meta>()
    private val doneFiles = HashMap<Long, LinkEvent.FileDone>()
    private val outgoing = HashMap<Long, Pair<String, CompletableDeferred<Boolean>>>()
    private var collector: Job? = null
    private var ticker: Job? = null

    private val peersState = MutableStateFlow<List<PeerDevice>>(emptyList())
    private val nearbyState = MutableStateFlow<List<NearbyDevice>>(emptyList())
    private val pairState = MutableStateFlow<PairRequest?>(null)
    private val incomingFiles = MutableSharedFlow<Received>(extraBufferCapacity = 8)

    /** Paired phones; [PeerDevice.online] is true only while connected and authenticated. */
    val peers: StateFlow<List<PeerDevice>> = peersState

    /** Phones in range that are not paired yet (the pairing list). */
    val nearby: StateFlow<List<NearbyDevice>> = nearbyState

    /** Set while the user must compare 4 digits and accept or reject. */
    val pairRequest: StateFlow<PairRequest?> = pairState

    /** Photos pushed to this phone by a direct send (not the gesture drop). */
    val incoming: SharedFlow<Received> = incomingFiles

    private val myAdvertised get() = AdvertisedId(myId, myName).encode()

    fun start() {
        link.start(myAdvertised)
        if (collector?.isActive != true) {
            collector = scope.launch { link.events.collect { e -> runCatching { handle(e) }.onFailure { log("nearby event failed", it) } } }
        }
        if (ticker?.isActive != true) {
            ticker = scope.launch {
                while (isActive) {
                    delay(reconnectMs)
                    reconnectTick()
                }
            }
        }
    }

    fun stop() {
        collector?.cancel()
        ticker?.cancel()
        collector = null
        ticker = null
        link.stop()
        synchronized(lock) {
            endpoints.clear()
            held.clear()
            waiters.values.forEach { it.result.complete(null) }
            waiters.clear()
            outgoing.values.forEach { it.second.complete(false) }
            outgoing.clear()
            metas.clear()
            doneFiles.values.forEach { runCatching { it.delete() } }
            doneFiles.clear()
            pairState.value = null
        }
        publish()
    }

    // ---- pairing -------------------------------------------------------------------------------------------------

    /** The user tapped a phone in the nearby list. */
    fun pair(deviceId: String): Boolean {
        val ep = synchronized(lock) {
            endpoints.values.firstOrNull { it.deviceId == deviceId && it.found && !it.connected && !it.requesting }
                ?.also { it.requesting = true }
        } ?: return false
        link.requestConnection(ep.endpointId, myAdvertised)
        return true
    }

    /** The user compared the digits. */
    fun confirmPair(accept: Boolean) {
        val req = pairState.value ?: return
        pairState.value = null
        if (accept) {
            synchronized(lock) { endpoints[req.endpointId]?.userConfirmed = true }
            link.accept(req.endpointId)
        } else {
            link.reject(req.endpointId)
        }
    }

    fun forget(deviceId: String) {
        trusted.remove(deviceId)
        val ids = synchronized(lock) { endpoints.values.filter { it.deviceId == deviceId }.map { it.endpointId } }
        ids.forEach { link.disconnect(it) }
        publish()
    }

    // ---- source side of the held drop ----------------------------------------------------------------------------

    /**
     * The hand grabbed a photo. It stays on this phone; the receiver is told to switch to receiving so
     * both phones are never in "pick" mode at once. Returns the transfer id.
     */
    suspend fun createHeld(photoUri: String, name: String, mime: String, receiverId: String): String {
        val ep = connected(receiverId) ?: throw PeerOfflineException(receiverId)
        val m = withContext(Dispatchers.IO) { measure(photoUri) }
        val id = newId()
        val now = clock()
        synchronized(lock) {
            dropExpiredLocked(now)
            held[id] = Held(id, photoUri, name, mime, m.sizeBytes, m.sha256, receiverId, now)
        }
        link.sendBytes(ep.endpointId, Wire(Wire.INCOMING, win = windowMs + HOLD_GRACE_MS).toBytes())
        return id
    }

    /** The hand carrying the photo left the frame: the receiver's release is honoured for [windowMs]. */
    fun handLeft(transferId: String) {
        val receiver = synchronized(lock) {
            val h = held[transferId] ?: return
            h.handLeftAt = clock()
            h.receiverId
        }
        connected(receiver)?.let { link.sendBytes(it.endpointId, Wire(Wire.INCOMING, win = windowMs).toBytes()) }
    }

    fun cancel(transferId: String) {
        synchronized(lock) { held.remove(transferId) }
    }

    // ---- receiver side of the held drop --------------------------------------------------------------------------

    /** The open hand: asks every connected paired phone for its held photo. Null when none is waiting. */
    suspend fun release(): Received? {
        val targets = synchronized(lock) { endpoints.values.filter { it.connected && it.helloOk } }
        if (targets.isEmpty()) return null
        val req = newId()
        val waiter = Waiter(targets.map { it.endpointId }.toMutableSet(), CompletableDeferred())
        synchronized(lock) { waiters[req] = waiter }
        try {
            targets.forEach { link.sendBytes(it.endpointId, Wire(Wire.RELEASE, req = req).toBytes()) }
            return withTimeoutOrNull(releaseTimeoutMs) { waiter.result.await() }
        } finally {
            synchronized(lock) { waiters.remove(req) }
        }
    }

    // ---- direct send (gallery "send to") ---------------------------------------------------------------------------

    /** Pushes the photo to a paired phone now and returns once the whole file arrived there. */
    suspend fun send(photoUri: String, name: String, mime: String, targetId: String) {
        val ep = connected(targetId) ?: throw PeerOfflineException(targetId)
        val m = withContext(Dispatchers.IO) { measure(photoUri) }
        val payload = link.newFilePayload(photoUri)
        val done = CompletableDeferred<Boolean>()
        synchronized(lock) { outgoing[payload] = ep.endpointId to done }
        try {
            link.sendBytes(ep.endpointId, fileMeta(newId(), null, name, mime, m, payload).toBytes())
            link.sendFile(ep.endpointId, payload)
            if (withTimeoutOrNull(sendTimeoutMs) { done.await() } != true) throw TransferIncompleteException()
        } finally {
            synchronized(lock) { outgoing.remove(payload) }
        }
    }

    // ---- events ----------------------------------------------------------------------------------------------------

    private fun handle(e: LinkEvent) {
        when (e) {
            is LinkEvent.Found -> onFound(e)
            is LinkEvent.Lost -> synchronized(lock) {
                endpoints[e.endpointId]?.let {
                    it.found = false
                    if (!it.connected) endpoints.remove(e.endpointId)
                }
            }
            is LinkEvent.Initiated -> onInitiated(e)
            is LinkEvent.Result -> onResult(e)
            is LinkEvent.Disconnected -> onDisconnected(e.endpointId)
            is LinkEvent.Bytes -> onBytes(e)
            is LinkEvent.FileDone -> onFileDone(e)
            is LinkEvent.OutgoingDone -> synchronized(lock) { outgoing[e.payloadId]?.second?.complete(e.ok) }
        }
        publish()
    }

    private fun onFound(e: LinkEvent.Found) {
        val adv = AdvertisedId.parse(e.advertisedName) ?: return
        if (adv.deviceId == myId) return
        val connect = synchronized(lock) {
            val ep = endpoints.getOrPut(e.endpointId) { Ep(e.endpointId, adv.deviceId, adv.name) }
            ep.deviceId = adv.deviceId
            ep.name = adv.name
            if (!ep.found) ep.foundAt = clock()
            ep.found = true
            val go = trusted.get(adv.deviceId) != null && !ep.connected && !ep.requesting && myId < adv.deviceId
            if (go) ep.requesting = true
            go
        }
        // The phone with the smaller id dials first so the two never dial each other at once.
        if (connect) link.requestConnection(e.endpointId, myAdvertised)
    }

    private fun onInitiated(e: LinkEvent.Initiated) {
        val adv = AdvertisedId.parse(e.advertisedName)
        if (adv == null || adv.deviceId == myId) {
            link.reject(e.endpointId)
            return
        }
        val known = trusted.get(adv.deviceId) != null
        val busy = synchronized(lock) {
            val ep = endpoints.getOrPut(e.endpointId) { Ep(e.endpointId, adv.deviceId, adv.name) }
            ep.deviceId = adv.deviceId
            ep.name = adv.name
            ep.outgoing = !e.incoming
            !known && pairState.value != null
        }
        when {
            known -> link.accept(e.endpointId)
            busy -> link.reject(e.endpointId)
            else -> pairState.value = PairRequest(e.endpointId, adv.deviceId, adv.name, e.digits, e.incoming)
        }
    }

    private fun onResult(e: LinkEvent.Result) {
        var hello: String? = null
        var peerName = ""
        synchronized(lock) {
            val ep = endpoints[e.endpointId] ?: return
            ep.requesting = false
            if (pairState.value?.endpointId == e.endpointId) pairState.value = null
            if (!e.connected) {
                ep.connected = false
                ep.userConfirmed = false
                return
            }
            ep.connected = true
            peerName = ep.name
            val t = trusted.get(ep.deviceId)
            hello = when {
                t != null -> t.secret
                // First pairing: the phone that dialled invents the secret; the other stores it on its hello.
                ep.userConfirmed && ep.outgoing -> newSecret().also { trusted.put(Trusted(ep.deviceId, ep.name, it)) }
                else -> null
            }
            if (hello != null) ep.sentHello = true
        }
        hello?.let { link.sendBytes(e.endpointId, Wire(Wire.HELLO, id = myId, name = myName, secret = it).toBytes()) }
        log("connected to $peerName", null)
    }

    private fun onDisconnected(endpointId: String) {
        synchronized(lock) {
            val ep = endpoints[endpointId] ?: return
            ep.connected = false
            ep.helloOk = false
            ep.sentHello = false
            ep.requesting = false
            if (!ep.found) endpoints.remove(endpointId)
            waiters.values.forEach {
                it.expected.remove(endpointId)
                if (it.expected.isEmpty()) it.result.complete(null)
            }
            outgoing.values.filter { it.first == endpointId }.forEach { it.second.complete(false) }
        }
    }

    private fun onBytes(e: LinkEvent.Bytes) {
        val w = Wire.parse(e.data) ?: return
        if (w.t == Wire.HELLO) {
            onHello(e.endpointId, w)
            return
        }
        val ep = synchronized(lock) { endpoints[e.endpointId]?.takeIf { it.helloOk } } ?: return
        when (w.t) {
            Wire.INCOMING -> onIncomingWindow(w.win ?: 0L)
            Wire.RELEASE -> w.req?.let { onRelease(ep, it) }
            Wire.NONE -> synchronized(lock) {
                waiters[w.req]?.let {
                    it.expected.remove(e.endpointId)
                    if (it.expected.isEmpty()) it.result.complete(null)
                }
            }
            Wire.FILE -> {
                val pid = w.pid ?: return
                val ready = synchronized(lock) {
                    metas[pid] = Meta(e.endpointId, w)
                    doneFiles.remove(pid)
                }
                if (ready != null) finish(Meta(e.endpointId, w), ready)
            }
        }
    }

    private fun onHello(endpointId: String, w: Wire) {
        var reply: String? = null
        var drop = false
        synchronized(lock) {
            val ep = endpoints[endpointId] ?: return
            if (w.id != ep.deviceId) {
                drop = true
                return@synchronized
            }
            val t = trusted.get(ep.deviceId)
            val secret = w.secret
            if (t != null) {
                if (secret == null) return
                if (secret != t.secret) {
                    drop = true
                    return@synchronized
                }
                ep.helloOk = true
                if (!ep.sentHello) reply = t.secret
            } else {
                if (secret == null || !ep.userConfirmed) {
                    drop = true
                    return@synchronized
                }
                trusted.put(Trusted(ep.deviceId, w.name ?: ep.name, secret))
                ep.helloOk = true
                reply = secret
            }
            if (reply != null) ep.sentHello = true
        }
        if (drop) {
            link.disconnect(endpointId)
            return
        }
        reply?.let { link.sendBytes(endpointId, Wire(Wire.HELLO, id = myId, name = myName, secret = it).toBytes()) }
    }

    private fun onRelease(ep: Ep, req: String) {
        val now = clock()
        val h = synchronized(lock) {
            dropExpiredLocked(now)
            held.values
                .filter { it.receiverId == ep.deviceId && it.handLeftAt?.let { t -> now - t <= windowMs } == true }
                .maxByOrNull { it.handLeftAt ?: 0L }
                ?.also { held.remove(it.transferId) }
        }
        if (h == null) {
            link.sendBytes(ep.endpointId, Wire(Wire.NONE, req = req).toBytes())
            return
        }
        val payload = link.newFilePayload(h.uri)
        link.sendBytes(
            ep.endpointId,
            fileMeta(h.transferId, req, h.name, h.mime, TransferIo.Measured(h.size, h.sha), payload).toBytes()
        )
        link.sendFile(ep.endpointId, payload)
    }

    private fun onFileDone(e: LinkEvent.FileDone) {
        val meta = synchronized(lock) {
            val m = metas.remove(e.payloadId)
            if (m == null) doneFiles[e.payloadId] = e
            m
        }
        if (meta != null) finish(meta, e)
    }

    private fun finish(meta: Meta, done: LinkEvent.FileDone) {
        val w = meta.wire
        val from = synchronized(lock) { endpoints[meta.endpointId]?.deviceId } ?: ""
        if (!done.ok) {
            runCatching { done.delete() }
            synchronized(lock) { waiters[w.req]?.result?.completeExceptionally(TransferIncompleteException()) }
            return
        }
        val received = Received(
            transferId = w.tid ?: newId(),
            fromDeviceId = from,
            name = w.name ?: "photo",
            mime = w.mime ?: "image/jpeg",
            size = w.size ?: 0L,
            sha256 = w.sha ?: "",
            open = done.open,
            delete = done.delete
        )
        val waiter = synchronized(lock) { waiters[w.req] }
        when {
            w.req == null -> if (!incomingFiles.tryEmit(received)) received.delete()
            // A release that already timed out: nobody is waiting, so the photo is discarded.
            waiter == null -> received.delete()
            else -> waiter.result.complete(received)
        }
    }

    private fun reconnectTick() {
        val now = clock()
        val dial = synchronized(lock) {
            endpoints.values.filter {
                it.found &&
                    !it.connected &&
                    !it.requesting &&
                    trusted.get(it.deviceId) != null &&
                    (myId < it.deviceId || now - it.foundAt >= reconnectMs)
            }.onEach { it.requesting = true }
        }
        dial.forEach { link.requestConnection(it.endpointId, myAdvertised) }
    }

    // ---- helpers ---------------------------------------------------------------------------------------------------

    private fun connected(deviceId: String): Ep? =
        synchronized(lock) { endpoints.values.firstOrNull { it.deviceId == deviceId && it.connected && it.helloOk } }

    private fun dropExpiredLocked(now: Long) {
        held.values.removeAll { now - (it.handLeftAt ?: it.createdAt) > HELD_TTL_MS }
    }

    private fun fileMeta(tid: String, req: String?, name: String, mime: String, m: TransferIo.Measured, payload: Long) =
        Wire(Wire.FILE, tid = tid, req = req, name = name, mime = mime, size = m.sizeBytes, sha = m.sha256, pid = payload)

    private fun publish() {
        val (list, near) = synchronized(lock) {
            val peers = trusted.all().map { t ->
                val ep = endpoints.values.firstOrNull { it.deviceId == t.deviceId }
                PeerDevice(
                    deviceId = t.deviceId,
                    name = ep?.name ?: t.name,
                    platform = "android",
                    online = ep?.connected == true && ep.helloOk
                )
            }
            val unpaired = endpoints.values
                .filter { it.found && trusted.get(it.deviceId) == null }
                .map { NearbyDevice(it.deviceId, it.name) }
                .distinctBy { it.deviceId }
            peers to unpaired
        }
        peersState.value = list
        nearbyState.value = near
    }

    companion object {
        /** How long after the source's hand leaves the receiver's open hand still claims the photo. */
        const val WINDOW_MS = 12_000L
        const val HOLD_GRACE_MS = 3_000L
        const val RELEASE_TIMEOUT_MS = 20_000L
        const val SEND_TIMEOUT_MS = 60_000L
        const val RECONNECT_MS = 6_000L
        private const val HELD_TTL_MS = 60_000L

        fun randomSecret(): String {
            val b = ByteArray(16)
            SecureRandom().nextBytes(b)
            return TransferIo.hex(b)
        }
    }
}
