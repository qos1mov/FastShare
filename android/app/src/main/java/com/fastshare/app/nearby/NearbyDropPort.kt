package com.fastshare.app.nearby

import com.fastshare.app.drop.DropPort
import com.fastshare.app.gallery.GalleryImage

/**
 * [DropPort] over Nearby. The source only keeps the photo, opens the window and cancels; the receiver's
 * open hand asks for it (see [NearbyEngine]). [resolve] maps the gesture's photo id to the photo.
 */
class NearbyDropPort(private val engine: NearbyEngine, private val claims: NearbyClaims, private val resolve: (String) -> GalleryImage?) :
    DropPort {
    override suspend fun createHeld(photoId: String, receiverId: String): String {
        val image = resolve(photoId) ?: throw IllegalStateException("photo $photoId is not available")
        return engine.createHeld(image.uri.toString(), image.displayName, image.mimeType, receiverId)
    }

    override suspend fun handLeft(transferId: String) = engine.handLeft(transferId)

    override suspend fun cancel(transferId: String) = engine.cancel(transferId)

    override suspend fun release(): String? = claims.release()

    fun takeClaim(transferId: String): ReleaseResponse? = claims.takeClaim(transferId)
}
