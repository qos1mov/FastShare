package com.fastshare.app.preload

import com.fastshare.app.network.PreloadCreateRequest
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * Source side of a speculative preload. On grab it picks a fresh preload id and content key, seals the
 * key and both plaintext hashes to every peer that published a public key, declares the exact
 * ciphertext sizes and streams the preview, then the full original. The server never sees the key or
 * the hashes. A failure after create discards the preload and rethrows, so no receiver keeps a copy
 * and the UI can send the photo back (boomerang).
 */
class PreloadSender(private val port: Port, private val random: SecureRandom = SecureRandom()) {
    interface Port {
        /** POST /api/v1/preloads; returns the recipients the server accepted. */
        fun create(request: PreloadCreateRequest): List<String>

        /** PUT /api/v1/preloads/{id}/parts/{part}; [body] writes exactly [size] bytes. */
        fun upload(preloadId: String, part: String, size: Long, body: (OutputStream) -> Unit)

        fun discard(preloadId: String)
    }

    class Peer(val deviceId: String, val publicKey: ByteArray)

    /** [preview] is the small EXIF-free WebP; [openFull] reopens the original bytes unchanged. */
    class Photo(val mimeType: String, val preview: ByteArray, val fullSize: Long, val openFull: () -> InputStream)

    class Started(val preloadId: String, val recipients: List<String>)

    /** Returns null when no peer can receive (none published a public key). */
    fun start(photo: Photo, peers: List<Peer>): Started? {
        if (peers.isEmpty()) return null
        val fullHash = hashFull(photo)
        val preloadId = newId()
        val key = ContentCipher.newKey(random)
        try {
            val bundle = KeyBundle(key, fullHash, sha256(photo.preview))
            val wrapped = peers.associate { p ->
                val sealed = KeyWrap.wrapBundle(bundle, p.publicKey, KeyWrap.context(preloadId, p.deviceId))
                p.deviceId to ENCODER.encodeToString(sealed)
            }
            val previewSize = ContentCipher.sealedSize(photo.preview.size.toLong())
            val fullSize = ContentCipher.sealedSize(photo.fullSize)
            val request = PreloadCreateRequest(preloadId, photo.mimeType, previewSize, fullSize, wrapped)
            val recipients = port.create(request)
            try {
                port.upload(preloadId, PREVIEW, previewSize) { out ->
                    ContentCipher.encrypt(key, photo.preview.inputStream(), out, random = random)
                }
                port.upload(preloadId, FULL, fullSize) { out ->
                    photo.openFull().use { ContentCipher.encrypt(key, it, out, random = random) }
                }
            } catch (e: Exception) {
                try {
                    port.discard(preloadId)
                } catch (d: Exception) {
                    e.addSuppressed(d)
                }
                throw e
            }
            return Started(preloadId, recipients)
        } finally {
            key.fill(0)
        }
    }

    private fun hashFull(photo: Photo): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        var total = 0L
        val buffer = ByteArray(64 * 1024)
        photo.openFull().use { input ->
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
                total += n
            }
        }
        check(total == photo.fullSize) { "photo is $total bytes, declared ${photo.fullSize}" }
        return digest.digest()
    }

    private fun newId(): String = ByteArray(16).also { random.nextBytes(it) }.joinToString("") { "%02x".format(it) }

    private fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)

    companion object {
        const val PREVIEW = "preview"
        const val FULL = "full"
        private val ENCODER = Base64.getUrlEncoder().withoutPadding()
    }
}
