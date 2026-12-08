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

    /**
     * Streams [body] into [upload] and, best effort, into a temporary copy that becomes servable only
     * once the whole part was written: a peer can never be handed a half-written part. An upload
     * error propagates unchanged and leaves nothing servable; a copy error is silent and only means
     * this part is not offered over the LAN.
     */
    fun tee(preloadId: String, part: String, upload: OutputStream, body: (OutputStream) -> Unit) {
        val target = runCatching {
            // Registers the entry for the TTL janitor; the empty file is "not held" until replaced.
            cache.openPart(preloadId, part).close()
            cache.partFile(preloadId, part)
        }.getOrNull()
        val tmp = target?.let { File(it.path + ".tmp") }
        val copy: OutputStream? = tmp?.let { runCatching { it.outputStream() }.getOrNull() }
        var copyOk = copy != null
        val both = object : OutputStream() {
            override fun write(b: Int) {
                upload.write(b)
                if (copyOk && copy != null) copyOk = runCatching { copy.write(b) }.isSuccess
            }

            override fun write(b: ByteArray, off: Int, len: Int) {
                upload.write(b, off, len)
                if (copyOk && copy != null) copyOk = runCatching { copy.write(b, off, len) }.isSuccess
            }

            override fun flush() = upload.flush()
        }
        try {
            body(both)
        } catch (e: Throwable) {
            copy?.let { runCatching { it.close() } }
            tmp?.delete()
            throw e
        }
        if (copy == null) return
        val closed = runCatching { copy.close() }.isSuccess
        if (!(copyOk && closed && tmp.renameTo(target))) tmp.delete()
    }

    /** The file a paired peer may fetch, or null when this device does not hold that part. */
    fun open(preloadId: String, part: LanPartProtocol.Part): File? {
        val file = runCatching { cache.partFile(preloadId, part.cacheName) }.getOrNull() ?: return null
        return file.takeIf { it.isFile && it.length() > 0 }
    }
}
