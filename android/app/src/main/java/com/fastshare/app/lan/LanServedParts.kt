package com.fastshare.app.lan

import com.fastshare.app.preload.PreloadCache
import java.io.File
import java.io.OutputStream

/**
 * Source side of the direct path: the ciphertext a sender uploads is also kept as a file so a
 * paired peer can fetch the very same bytes over the LAN.
 *
 * It is the same hidden, app-private, never-backed-up cache the receiver uses ([PreloadCache]),
 * so a sender's spare copy lives under exactly the rules a received copy does and is removed by
 * discard, by the TTL janitor and by the purge on app start. Nothing is written to MediaStore and
 * nothing is readable by another app.
 *
 * The bytes are ciphertext only. A peer that fetches them without the sealed key learns nothing,
 * which is why serving them needs no decision from the user.
 */
class LanServedParts(private val cache: PreloadCache) {
    /**
     * Writes the ciphertext of one part into the cache while [body] streams it to the relay upload.
     * Returns false when the spare copy could not be kept: an upload must never fail because of the
     * LAN path, so the caller carries on and simply serves nothing for this part.
     */
    fun keep(preloadId: String, part: String, body: (OutputStream) -> Unit): Boolean = runCatching {
        cache.openPart(preloadId, part).use(body)
    }.isSuccess

    /** The file a paired peer may fetch, or null when this device does not hold that part. */
    fun open(preloadId: String, part: LanPartProtocol.Part): File? {
        val file = runCatching { cache.partFile(preloadId, part.cacheName) }.getOrNull() ?: return null
        return file.takeIf { it.isFile && it.length() > 0 }
    }
}
