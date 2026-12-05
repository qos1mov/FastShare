package com.fastshare.app.drop

import com.fastshare.app.device.DeviceSession
import com.fastshare.app.gallery.GalleryImage
import com.fastshare.app.network.FastShareApi
import com.fastshare.app.network.ReleaseResponse
import com.fastshare.app.transfer.SendResult
import com.fastshare.app.transfer.TransferRepository
import retrofit2.HttpException

/**
 * [DropPort] over the real backend. The sender only creates a held transfer, uploads it,
 * opens the window (hand-left) or cancels. It never completes anything: the receiver's
 * release claim inside the correlation window does (see docs/API.md, Paired drop).
 * [resolve] maps the gesture's photo id (the MediaStore id as text) to the photo.
 */
class RealDropPort(
    private val api: FastShareApi,
    private val session: DeviceSession,
    private val transfers: TransferRepository,
    private val resolve: (String) -> GalleryImage?
) : DropPort {
    @Volatile
    private var claim: ReleaseResponse? = null

    override suspend fun createHeld(photoId: String, receiverId: String): String {
        val image = resolve(photoId) ?: throw IllegalStateException("photo $photoId is not available")
        return when (val r = transfers.send(image.uri, receiverId, image.displayName, image.mimeType, held = true)) {
            is SendResult.Sent -> r.transfer.transferId
            SendResult.AlreadyInFlight -> throw IllegalStateException("photo $photoId is already being sent")
        }
    }

    override suspend fun handLeft(transferId: String) {
        session.withSession { api.handLeft(transferId) }
    }

    override suspend fun cancel(transferId: String) {
        session.withSession { api.cancel(transferId) }
    }

    /** 404 means no held transfer matched the window; it is not an error. */
    override suspend fun release(): String? {
        val response = try {
            session.withSession { api.release() }
        } catch (e: HttpException) {
            if (e.code() == 404) return null
            throw e
        }
        claim = response
        return response.transfer.transferId
    }

    /** The claim returned by the last successful [release], handed over once. */
    fun takeClaim(transferId: String): ReleaseResponse? {
        val c = claim
        if (c == null || c.transfer.transferId != transferId) return null
        claim = null
        return c
    }
}
