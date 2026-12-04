package com.fastshare.app

import android.content.Context
import com.fastshare.app.device.DeviceSession
import com.fastshare.app.device.KeystoreCryptoStore
import com.fastshare.app.device.PrefsSessionStorage
import com.fastshare.app.gallery.GalleryRepository
import com.fastshare.app.network.FastShareApi
import com.fastshare.app.network.NetworkModule
import com.fastshare.app.transfer.TransferRepository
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
        crypto = KeystoreCryptoStore(),
    )

    val httpClient: OkHttpClient = NetworkModule.httpClient(session)

    val api: FastShareApi = NetworkModule.api(httpClient).also { session.api = it }

    val webSocketUrl: String = NetworkModule.webSocketUrl(BuildConfig.API_BASE_URL)

    val transfers: TransferRepository = TransferRepository(api, session, appContext.contentResolver)

    val gallery: GalleryRepository = GalleryRepository(appContext)
}
