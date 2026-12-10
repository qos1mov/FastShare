package com.fastshare.app

import android.content.Context
import android.net.Uri
import android.util.Log
import com.fastshare.app.core.AndroidDeviceFacts
import com.fastshare.app.core.CapabilityProfile
import com.fastshare.app.drop.IncomingCarry
import com.fastshare.app.gallery.GalleryImage
import com.fastshare.app.gallery.GalleryRepository
import com.fastshare.app.nearby.GmsNearbyLink
import com.fastshare.app.nearby.LocalIdentity
import com.fastshare.app.nearby.NearbyClaims
import com.fastshare.app.nearby.NearbyEngine
import com.fastshare.app.nearby.NearbyIncoming
import com.fastshare.app.nearby.NearbyPermissions
import com.fastshare.app.nearby.PrefsTrustedPeers
import com.fastshare.app.nearby.ReceivedSaver
import com.fastshare.app.transfer.MediaStorePendingWriter
import com.fastshare.app.transfer.TransferIo
import com.fastshare.app.update.UpdateFlow
import java.io.File
import java.io.FileNotFoundException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Manual dependency container, created once in [FastShareApp]. There is no server: phones find each
 * other over Bluetooth and move photos over Wi-Fi Direct (see the nearby package).
 */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    /** Lives as long as the process; background work of the receiver runs here. */
    val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** A paired phone's hand left its frame with a photo for this phone: this phone must receive. */
    val incomingCarry = IncomingCarry()

    private val identity = LocalIdentity(appContext)

    val nearby: NearbyEngine = NearbyEngine(
        scope = appScope,
        link = GmsNearbyLink(appContext),
        trusted = PrefsTrustedPeers(appContext),
        myId = identity.deviceId,
        myName = identity.name,
        measure = ::measurePhoto,
        onIncomingWindow = { incomingCarry.mark(it) },
        log = { message, error -> if (error != null) Log.w("FastShare", message, error) else Log.i("FastShare", message) }
    )

    private val saver = ReceivedSaver(MediaStorePendingWriter(appContext.contentResolver, File(appContext.cacheDir, "incoming")))

    /** Receiver half of the gesture drop. */
    val claims: NearbyClaims = NearbyClaims(nearby, saver)

    /** Photos sent straight to this phone from the gallery. */
    val incoming: NearbyIncoming = NearbyIncoming(appScope, nearby, saver)

    /** In-app updates straight from GitHub Releases. */
    val updates: UpdateFlow = UpdateFlow(appContext)

    val gallery: GalleryRepository = GalleryRepository(appContext)

    /** The one photo picked in Gallery; Hand Mode offers it first on its shelf. */
    val pickedPhoto: MutableStateFlow<GalleryImage?> = MutableStateFlow(null)

    /** Measured once: whether this device runs Hand Transfer Mode fully, degraded or not at all. */
    val capability: CapabilityProfile by lazy { CapabilityProfile.of(AndroidDeviceFacts.read(appContext)) }

    /** Foreground start: look for the other phone, but only once the user allowed Nearby devices. */
    fun startNearby() {
        if (NearbyPermissions.granted(appContext)) nearby.start()
    }

    fun stopNearby() = nearby.stop()

    private fun measurePhoto(uri: String): TransferIo.Measured {
        val input = appContext.contentResolver.openInputStream(Uri.parse(uri)) ?: throw FileNotFoundException(uri)
        return input.use { TransferIo.measure(it, MAX_PHOTO_BYTES) }
    }

    private companion object {
        const val MAX_PHOTO_BYTES = 50L * 1024 * 1024
    }
}
