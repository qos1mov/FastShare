package com.fastshare.app

import android.content.Context
import com.fastshare.app.core.AndroidDeviceFacts
import com.fastshare.app.core.CapabilityProfile
import com.fastshare.app.device.DeviceSession
import com.fastshare.app.device.KeystoreCryptoStore
import com.fastshare.app.device.PrefsSessionStorage
import com.fastshare.app.drop.IncomingCarry
import com.fastshare.app.gallery.GalleryImage
import com.fastshare.app.gallery.GalleryRepository
import com.fastshare.app.network.FastShareApi
import com.fastshare.app.network.NetworkModule
import com.fastshare.app.network.OfferSocket
import com.fastshare.app.transfer.IncomingReceiver
import com.fastshare.app.transfer.MediaStorePendingWriter
import com.fastshare.app.transfer.TransferRepository
import com.fastshare.app.update.UpdateChecker
import com.fastshare.app.update.UpdateFlow
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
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
        onIncoming = { _, windowMs -> incomingCarry.mark(windowMs) }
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
