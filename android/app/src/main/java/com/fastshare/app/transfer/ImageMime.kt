package com.fastshare.app.transfer

import java.io.InputStream

/**
 * Image type from magic bytes. Mirrors backend/app/media.py exactly, so the type the app declares
 * is the type the server detects and an upload is never refused with 415 because a gallery entry
 * carries the wrong MIME label.
 */
object ImageMime {
    const val SNIFF_BYTES = 16

    private val HEIC_BRANDS = setOf("heic", "heix", "hevc", "hevx", "heim", "heis")
    private val HEIF_BRANDS = setOf("mif1", "msf1")

    fun detect(head: ByteArray): String? {
        if (head.startsWith(0xFF, 0xD8, 0xFF)) return "image/jpeg"
        if (head.startsWith(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)) return "image/png"
        if (head.size >= 12 && ascii(head, 0, 4) == "RIFF" && ascii(head, 8, 12) == "WEBP") return "image/webp"
        if (head.size >= 12 && ascii(head, 4, 8) == "ftyp") {
            val brand = ascii(head, 8, 12)
            if (brand in HEIC_BRANDS) return "image/heic"
            if (brand in HEIF_BRANDS) return "image/heif"
        }
        return null
    }

    /** The type to declare for [head]; [label] is the gallery's claim, kept only for the error. */
    fun resolve(head: ByteArray, label: String): String = detect(head) ?: throw UnsupportedImageFormatException(label)

    /** Reads up to [SNIFF_BYTES] bytes, however the stream chunks them. */
    fun readHead(input: InputStream): ByteArray {
        val buf = ByteArray(SNIFF_BYTES)
        var n = 0
        while (n < SNIFF_BYTES) {
            val r = input.read(buf, n, SNIFF_BYTES - n)
            if (r < 0) break
            n += r
        }
        return buf.copyOf(n)
    }

    private fun ByteArray.startsWith(vararg bytes: Int): Boolean =
        size >= bytes.size && bytes.indices.all { this[it] == bytes[it].toByte() }

    private fun ascii(b: ByteArray, from: Int, to: Int): String = String(b, from, to - from, Charsets.ISO_8859_1)
}

class UnsupportedImageFormatException(val label: String) : Exception("unsupported image format (labelled $label)")
