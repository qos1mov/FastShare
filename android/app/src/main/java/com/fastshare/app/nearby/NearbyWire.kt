package com.fastshare.app.nearby

import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory

/** The name a phone advertises: stable device id, then a display name. */
data class AdvertisedId(val deviceId: String, val name: String) {
    fun encode(): String = "$deviceId|${name.take(MAX_NAME)}"

    companion object {
        const val MAX_NAME = 60

        fun parse(raw: String): AdvertisedId? {
            val i = raw.indexOf('|')
            if (i <= 0 || i == raw.length - 1) return null
            return AdvertisedId(raw.substring(0, i), raw.substring(i + 1))
        }
    }
}

/**
 * One small JSON message between two connected phones (a Nearby BYTES payload).
 * - hello: who I am and the pairing secret both sides share after the first, user-confirmed pairing.
 * - release: the receiver's open-hand gesture asks the source for the held photo.
 * - none: the source has nothing held for that receiver inside the window.
 * - file: metadata sent right before the file payload with id [pid].
 * - incoming: the source phone now carries a photo for you; switch to receiving for [win] ms.
 */
data class Wire(
    val t: String,
    val id: String? = null,
    val name: String? = null,
    val secret: String? = null,
    val req: String? = null,
    val tid: String? = null,
    val mime: String? = null,
    val size: Long? = null,
    val sha: String? = null,
    val pid: Long? = null,
    val win: Long? = null
) {
    fun toBytes(): ByteArray = adapter.toJson(this).toByteArray(Charsets.UTF_8)

    companion object {
        const val HELLO = "hello"
        const val RELEASE = "release"
        const val NONE = "none"
        const val FILE = "file"
        const val INCOMING = "incoming"

        private val adapter = Moshi.Builder().add(KotlinJsonAdapterFactory()).build().adapter(Wire::class.java)

        fun parse(bytes: ByteArray): Wire? = runCatching { adapter.fromJson(String(bytes, Charsets.UTF_8)) }.getOrNull()
    }
}
