package com.fastshare.app.lan

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream

/**
 * Wire format of the direct LAN path. One request per connection, so a slow or hostile peer can
 * never hold a stream open and starve another: the socket is the unit of work.
 *
 * Request:  magic | version | preload_id (32 ASCII hex) | part (1 byte: 0 preview, 1 full)
 * Response: status (1 byte) | length (8 bytes, only when status is FOUND) | length bytes of ciphertext
 *
 * The bytes carried are the same AES-256-GCM ciphertext the relay carries; the content key never
 * travels on this path. The id is validated before it reaches the cache, so no request can escape
 * the preload directory, and the length is declared so a truncated transfer is detected as such.
 */
object LanPartProtocol {
    const val MAGIC = 0x46534C31 // "FSL1"
    const val VERSION = 1
    const val ID_CHARS = 32

    const val STATUS_FOUND: Int = 0
    const val STATUS_NOT_FOUND: Int = 1
    const val STATUS_BAD_REQUEST: Int = 2

    private val ID = Regex("^[0-9a-f]{$ID_CHARS}$")

    enum class Part(val code: Int, val cacheName: String) {
        PREVIEW(0, "preview"),
        FULL(1, "full");

        companion object {
            fun of(code: Int): Part? = entries.firstOrNull { it.code == code }
        }
    }

    data class Request(val preloadId: String, val part: Part)

    fun isValidId(preloadId: String): Boolean = ID.matches(preloadId)

    fun writeRequest(out: OutputStream, request: Request) {
        require(isValidId(request.preloadId)) { "bad preload id" }
        val sink = DataOutputStream(out)
        sink.writeInt(MAGIC)
        sink.writeByte(VERSION)
        sink.write(request.preloadId.toByteArray(Charsets.US_ASCII))
        sink.writeByte(request.part.code)
        sink.flush()
    }

    /** Returns null when the bytes are not a request this version serves; the caller answers BAD_REQUEST. */
    fun readRequest(input: InputStream): Request? {
        val source = DataInputStream(input)
        return try {
            if (source.readInt() != MAGIC || source.readUnsignedByte() != VERSION) return null
            val id = ByteArray(ID_CHARS).also { source.readFully(it) }.toString(Charsets.US_ASCII)
            val part = Part.of(source.readUnsignedByte()) ?: return null
            if (!isValidId(id)) return null
            Request(id, part)
        } catch (e: EOFException) {
            null
        }
    }

    fun writeStatus(out: OutputStream, status: Int) {
        DataOutputStream(out).apply {
            writeByte(status)
            flush()
        }
    }

    fun writeFoundHeader(out: OutputStream, length: Long) {
        DataOutputStream(out).apply {
            writeByte(STATUS_FOUND)
            writeLong(length)
            flush()
        }
    }

    /** Reads the response header; returns the declared length, or null when the peer has no such part. */
    fun readFoundLength(input: InputStream): Long? {
        val source = DataInputStream(input)
        return when (val status = source.readUnsignedByte()) {
            STATUS_FOUND -> source.readLong().also { if (it < 0) throw LanProtocolException("negative length") }
            STATUS_NOT_FOUND, STATUS_BAD_REQUEST -> null
            else -> throw LanProtocolException("unknown status $status")
        }
    }
}

/** The peer spoke something other than this protocol; the caller falls back to the relay. */
class LanProtocolException(message: String) : java.io.IOException(message)
