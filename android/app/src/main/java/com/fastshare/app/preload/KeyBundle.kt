package com.fastshare.app.preload

import java.security.GeneralSecurityException

/**
 * What the source seals to the chosen receiver: the content key and the SHA-256 of both
 * plaintexts. The hashes travel inside HPKE so the server never learns them either.
 */
class KeyBundle(val contentKey: ByteArray, val fullSha256: ByteArray, val previewSha256: ByteArray) {
    init {
        require(contentKey.size == ContentCipher.KEY_BYTES) { "content key must be 32 bytes" }
        require(fullSha256.size == HASH_BYTES && previewSha256.size == HASH_BYTES) { "hashes must be 32 bytes" }
    }

    fun encode(): ByteArray = contentKey + fullSha256 + previewSha256

    companion object {
        const val HASH_BYTES = 32
        const val BYTES = ContentCipher.KEY_BYTES + 2 * HASH_BYTES

        fun decode(bytes: ByteArray): KeyBundle {
            if (bytes.size != BYTES) throw GeneralSecurityException("bad key bundle")
            val k = ContentCipher.KEY_BYTES
            return KeyBundle(
                bytes.copyOfRange(0, k),
                bytes.copyOfRange(k, k + HASH_BYTES),
                bytes.copyOfRange(k + HASH_BYTES, BYTES)
            )
        }
    }
}
