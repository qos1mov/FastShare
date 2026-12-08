package com.fastshare.app.device

import com.fastshare.app.preload.KeyWrap
import com.google.crypto.tink.KeysetHandle

/**
 * This device's HPKE keyset. The private part never leaves the device; only the public
 * keyset is published so paired sources can seal a preload key to this receiver.
 * A 409 from the server (another key already pinned) is not swallowed: it propagates.
 */
class DeviceKeys(private val loadOrCreate: () -> KeysetHandle, private val publish: suspend (String) -> Unit) {
    val keyset: KeysetHandle by lazy { loadOrCreate() }

    fun encodedPublicKey(): String = KeyWrap.encodePublicKey(KeyWrap.publicKey(keyset))

    /** Idempotent on the server: the same key again answers 204. */
    suspend fun publishPublicKey() = publish(encodedPublicKey())
}
