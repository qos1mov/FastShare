package com.fastshare.app.preload

import com.fastshare.app.transfer.PendingMediaWriter
import com.fastshare.app.transfer.TransferIo
import com.google.crypto.tink.KeysetHandle
import java.io.InputStream
import java.security.DigestOutputStream
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException

/**
 * Receiver side of a speculative preload. Ciphertext is cached while the hand is still on
 * the source; at the drop this device claims, opens its sealed bundle, decrypts straight
 * into a pending gallery entry and publishes it only when the SHA-256 matches. Any
 * failure removes the entry and reports saved=false so the photo flies back to the source.
 * Callers run these on an IO dispatcher.
 */
class PreloadReceiver(
    private val myDeviceId: String,
    private val keyset: KeysetHandle,
    private val cache: PreloadCache,
    private val media: PendingMediaWriter,
    private val port: Port
) : PreloadSink {
    interface Port {
        fun openPart(preloadId: String, part: String): InputStream

        fun claim(preloadId: String): Claimed

        fun reportResult(preloadId: String, saved: Boolean)
    }

    data class Claimed(val sourceDeviceId: String, val wrappedKey: String)

    sealed interface Outcome {
        data class Saved(val location: String) : Outcome

        data object Failed : Outcome

        data object NotPreloaded : Outcome

        /** The claim itself failed (offline, lost race, timeout); no key was used. */
        data class NotClaimed(val error: Throwable) : Outcome
    }

    private val mimes = ConcurrentHashMap<String, String>()

    /** Pulls preview then full ciphertext into the hidden cache; a failed pull leaves nothing behind. */
    override fun onOffer(preloadId: String, mimeType: String) {
        mimes[preloadId] = mimeType
        try {
            for (part in listOf(PreloadCache.PREVIEW, PreloadCache.FULL)) {
                port.openPart(preloadId, part).use { input ->
                    cache.openPart(preloadId, part).use { input.copyTo(it, TransferIo.BUFFER_BYTES) }
                }
            }
            cache.markComplete(preloadId)
        } catch (e: Exception) {
            onDiscard(preloadId)
            throw e
        }
    }

    override fun onDiscard(preloadId: String) {
        mimes.remove(preloadId)
        cache.discard(preloadId)
    }

    fun onDrop(preloadId: String): Outcome {
        val mime = mimes[preloadId]
        if (mime == null || !cache.isComplete(preloadId)) return Outcome.NotPreloaded
        try {
            // Before the key is released nothing was spent: the caller may fall back to the held transfer.
            val claimed = try {
                port.claim(preloadId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return Outcome.NotClaimed(e)
            }
            val entry = media.begin("FastShare_${preloadId.take(DISPLAY_ID_CHARS)}", mime)
            try {
                val sealed = Base64.getUrlDecoder().decode(claimed.wrappedKey)
                val bundle = KeyWrap.unwrapBundle(sealed, keyset, KeyWrap.context(preloadId, myDeviceId))
                val digest = MessageDigest.getInstance("SHA-256")
                entry.openOutput().use { out ->
                    cache.partFile(preloadId, PreloadCache.FULL).inputStream().use { input ->
                        ContentCipher.decrypt(bundle.contentKey, input, DigestOutputStream(out, digest))
                    }
                }
                if (!MessageDigest.isEqual(digest.digest(), bundle.fullSha256)) {
                    throw GeneralSecurityException("sha256 mismatch")
                }
                val location = entry.publish()
                port.reportResult(preloadId, true)
                return Outcome.Saved(location)
            } catch (e: GeneralSecurityException) {
                entry.discard()
                port.reportResult(preloadId, false)
                return Outcome.Failed
            } catch (e: Exception) {
                entry.discard()
                port.reportResult(preloadId, false)
                throw e
            }
        } finally {
            onDiscard(preloadId)
        }
    }

    private companion object {
        const val DISPLAY_ID_CHARS = 8
    }
}
