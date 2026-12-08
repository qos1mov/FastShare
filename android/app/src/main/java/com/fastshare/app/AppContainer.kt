package com.fastshare.app

import android.content.Context
import com.fastshare.app.core.AndroidDeviceFacts
import com.fastshare.app.core.CapabilityProfile
import com.fastshare.app.device.AndroidDeviceKeyset
import com.fastshare.app.device.DeviceKeys
import com.fastshare.app.device.DeviceSession
import com.fastshare.app.device.KeystoreCryptoStore
import com.fastshare.app.device.PrefsSessionStorage
import com.fastshare.app.drop.IncomingCarry
import com.fastshare.app.gallery.GalleryImage
import com.fastshare.app.gallery.GalleryRepository
import com.fastshare.app.lan.AndroidLanIdentity
import com.fastshare.app.lan.LanIdentity
import com.fastshare.app.lan.LanPartClient
import com.fastshare.app.lan.LanPartProtocol
import com.fastshare.app.lan.LanPartServer
import com.fastshare.app.lan.LanPath
import com.fastshare.app.lan.LanPeers
import com.fastshare.app.lan.LanPublisher
import com.fastshare.app.lan.LanServedParts
import com.fastshare.app.lan.NsdLanDiscovery
import com.fastshare.app.lan.RacingPartSource
import com.fastshare.app.network.FastShareApi
import com.fastshare.app.network.NetworkModule
import com.fastshare.app.network.OfferSocket
import com.fastshare.app.network.PreloadResultRequest
import com.fastshare.app.network.PublicKeyRequest
import com.fastshare.app.network.TlsPinRequest
import com.fastshare.app.network.WsServerFrame
import com.fastshare.app.preload.PreloadCache
import com.fastshare.app.preload.PreloadInbox
import com.fastshare.app.preload.PreloadReceiver
import com.fastshare.app.preload.SuspendPreloadPort
import com.fastshare.app.transfer.IncomingReceiver
import com.fastshare.app.transfer.MediaStorePendingWriter
import com.fastshare.app.transfer.TransferRepository
import com.fastshare.app.update.UpdateChecker
import com.fastshare.app.update.UpdateFlow
import java.io.File
import java.io.InputStream
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

/**
 * Manual dependency container, created once in [FastShareApp].
 * There is exactly one OkHttpClient in the app (audit N3), and screens never
 * build their own API client or session.
 */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    val session: DeviceSession = DeviceSession(
        storage = PrefsSessionStorage(appContext),
        crypto = KeystoreCryptoStore()
    )

    val httpClient: OkHttpClient = NetworkModule.httpClient(session)

    val api: FastShareApi = NetworkModule.api(httpClient).also { session.api = it }

    val webSocketUrl: String = NetworkModule.webSocketUrl(BuildConfig.API_BASE_URL)

    val transfers: TransferRepository = TransferRepository(
        api,
        session,
        appContext.contentResolver,
        media = MediaStorePendingWriter(appContext.contentResolver, File(appContext.cacheDir, "incoming"))
    )

    /** Lives as long as the process; background work of the receiver runs here. */
    val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Non-gesture receive: offers from paired phones are taken, saved and shown. */
    val incoming: IncomingReceiver = IncomingReceiver(
        appScope,
        fetch = { session.withSession { api.incoming() }.items },
        receive = { transfers.receive(it) }
    )

    /** Started while the app is in the foreground; every offer frame triggers a resync. */
    val incomingCarry = IncomingCarry()
    val offerSocket: OfferSocket = OfferSocket(
        httpClient,
        webSocketUrl,
        session,
        appScope,
        onResync = { incoming.resync() },
        onIncoming = { _, windowMs -> incomingCarry.mark(windowMs) },
        onPreload = { frame ->
            lanFrame(frame)
            preloadInbox.onFrame(frame)
        }
    )

    /** Hidden ciphertext cache: app-private, never backed up, never in MediaStore. */
    val preloadCache: PreloadCache = PreloadCache(File(appContext.noBackupFilesDir, "preload"))

    /** Direct Wi-Fi path: pinned mTLS between paired phones, raced against the relay. */
    val lanPeers: LanPeers = LanPeers()
    val lanServed: LanServedParts = LanServedParts(preloadCache)
    private val lanIdentity: LanIdentity by lazy { AndroidLanIdentity.loadOrCreate(appContext) }
    private val lanClient: LanPartClient by lazy { LanPartClient(lanIdentity) }
    val lanPath: LanPath = LanPath(lanPeers) { peer, pin, id, part -> lanClient.open(peer.address, peer.port, pin, id, part) }
    private val lanPublisher = LanPublisher({ lanIdentity }) { pin -> session.withSession { api.publishTlsPin(TlsPinRequest(pin)) } }
    private val lanDiscovery: NsdLanDiscovery by lazy { NsdLanDiscovery(appContext, lanPeers, lanPath::isPaired, ::logLan) }
    private val lanMutex = Mutex()
    private var lanServer: LanPartServer? = null
    private val racingParts = RacingPartSource(
        lan = lanPath::fetch,
        relay = { id, part -> runBlocking { session.withSession { api.downloadPreloadPart(id, part.cacheName) } }.byteStream() },
        onLanOutcome = { id, used, error ->
            if (used) {
                android.util.Log.i("FastShare", "preload $id part came over Wi-Fi")
            } else if (error != null) {
                android.util.Log.d("FastShare", "preload $id used the relay", error)
            }
        }
    )

    /** This device's HPKE keyset (Android Keystore); only the public half is published. */
    val deviceKeys: DeviceKeys = DeviceKeys(
        loadOrCreate = { AndroidDeviceKeyset.loadOrCreate(appContext) },
        publish = { key -> session.withSession { api.publishPublicKey(PublicKeyRequest(key)) } }
    )

    /** True once this run published its public key; senders can only seal to published keys. */
    val preloadReady: MutableStateFlow<Boolean> = MutableStateFlow(false)
    private val startPurged = AtomicBoolean(false)

    /**
     * Built on the first preload frame. Frames only arrive on an authenticated socket,
     * so the device id exists; if not, the error reaches PreloadInbox.onFailure.
     */
    val preloadReceiver: PreloadReceiver by lazy {
        PreloadReceiver(
            myDeviceId = checkNotNull(session.deviceId) { "preload frame before registration" },
            keyset = deviceKeys.keyset,
            cache = preloadCache,
            media = MediaStorePendingWriter(appContext.contentResolver, File(appContext.cacheDir, "incoming")),
            port = SuspendPreloadPort(
                open = { id, part -> openPart(id, part) },
                claimCall = { id ->
                    val c = session.withSession { api.claimPreload(id) }
                    PreloadReceiver.Claimed(c.sourceDeviceId, c.wrappedKey)
                },
                report = { id, saved -> session.withSession { api.reportPreloadResult(id, PreloadResultRequest(saved)) } }
            )
        )
    }

    /** Turns preload frames into cache work; a failed pull wipes whatever it wrote. */
    /** Palm-open path tried before the held transfer. */
    val receiverPreload: com.fastshare.app.drop.ReceiverPreload =
        com.fastshare.app.preload.CachedReceiverPreload(preloadCache, { preloadReceiver })

    val preloadInbox: PreloadInbox = PreloadInbox(
        appScope,
        sink = { preloadReceiver },
        onFailure = { id, e ->
            preloadCache.discard(id)
            android.util.Log.w("FastShare", "preload pull failed, copy wiped", e)
        }
    )

    /**
     * Called on every foreground start. The first call wipes copies left by an earlier
     * process; each call publishes the public key until one succeeds (the server answers
     * 204 for the same key, 409 if another key is pinned, which keeps preloadReady false).
     */
    fun preparePreload() {
        appScope.launch {
            if (startPurged.compareAndSet(false, true)) preloadCache.purgeAll()
            if (preloadReady.value) return@launch
            try {
                deviceKeys.publishPublicKey()
                preloadReady.value = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                preloadReady.value = false
                android.util.Log.w("FastShare", "public key not published, retried on next start", e)
            }
        }
    }

    /** A preload part from the LAN or the relay, whichever opens first; unknown parts use the relay. */
    private suspend fun openPart(id: String, part: String): InputStream {
        val wire = LanPartProtocol.Part.entries.firstOrNull { it.cacheName == part }
            ?: return session.withSession { api.downloadPreloadPart(id, part) }.byteStream()
        return withContext(Dispatchers.IO) { racingParts.open(id, wire) }
    }

    private fun lanFrame(frame: WsServerFrame) {
        val id = frame.preloadId ?: return
        when (frame.type) {
            "preload_offer" -> frame.sourceDeviceId?.let { lanPath.onOffer(id, it) }
            "preload_discard" -> lanPath.onDiscard(id)
        }
    }

    private fun logLan(e: Throwable) {
        android.util.Log.w("FastShare", "direct Wi-Fi path unavailable, relay used", e)
    }

    /**
     * Foreground start of the direct path: refresh paired pins, publish this device's pin once, then
     * serve and advertise. Every failure is logged and leaves the relay as the only path.
     */
    fun startLan() {
        appScope.launch {
            lanMutex.withLock {
                try {
                    val devices = session.withSession { api.pairedDevices() }
                    lanPath.updatePins(devices.associate { it.deviceId to it.tlsPin })
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    logLan(e)
                }
                try {
                    if (!lanPath.enabled) {
                        when (val r = lanPublisher.publishPin()) {
                            is LanPublisher.LanPublication.Published -> lanPath.enabled = true
                            is LanPublisher.LanPublication.Refused -> logLan(r.error)
                            is LanPublisher.LanPublication.Unknown -> logLan(r.error)
                        }
                    }
                    val myId = session.deviceId
                    if (!lanPath.enabled || myId == null) return@withLock
                    val server = lanServer ?: LanPartServer(lanIdentity, lanPath::trustedPins, lanServed::open, ::logLan)
                    lanServer = server
                    lanDiscovery.advertise(myId, server.start())
                    lanDiscovery.discover()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    logLan(e)
                }
            }
        }
    }

    /** Foreground stop: no advertisement, no discovery and no listening socket in the background. */
    fun stopLan() {
        appScope.launch {
            lanMutex.withLock {
                val server = lanServer ?: return@withLock
                lanServer = null
                runCatching { lanDiscovery.stop() }.onFailure(::logLan)
                runCatching { server.close() }.onFailure(::logLan)
            }
        }
    }

    /** Foreground TTL purge of the hidden preload cache (started in onStart, stopped in onStop). */
    val preloadJanitor = com.fastshare.app.preload.PreloadJanitor(
        appScope,
        purge = preloadCache::purgeExpired,
        onError = { android.util.Log.w("FastShare", "preload purge failed", it) }
    )

    val gallery: GalleryRepository = GalleryRepository(appContext)

    /** The one photo picked in Gallery; Hand Mode offers it first on its shelf. */
    val pickedPhoto: MutableStateFlow<GalleryImage?> = MutableStateFlow(null)

    /** Measured once: whether this device runs Hand Transfer Mode fully, degraded or not at all. */
    val capability: CapabilityProfile by lazy { CapabilityProfile.of(AndroidDeviceFacts.read(appContext)) }

    /** A fresh checker per call; it compares the server manifest with the installed build. */
    fun updateChecker(): UpdateChecker = UpdateChecker(api, BuildConfig.VERSION_CODE.toLong())

    /** Downloads, verifies and installs updates; shares the one client without its auth. */
    val updates: UpdateFlow by lazy { UpdateFlow(appContext, httpClient) }
}
