package com.fastshare.app.lan

import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import javax.net.ssl.SSLSocket

/**
 * Pulls one preload part straight from the peer that holds it, over mutually authenticated TLS
 * pinned to the certificate pin the backend published for that device.
 *
 * [open] returns a stream of exactly the declared length, or null when the peer does not have the
 * part (it may still be uploading); anything else throws, and every caller treats a throw as "use
 * the relay". The bytes are the same AES-256-GCM ciphertext the relay serves, so whatever this
 * returns is still verified against the sealed SHA-256 before anything is saved.
 */
class LanPartClient(
    private val identity: LanIdentity,
    private val connectTimeoutMs: Int = DEFAULT_CONNECT_MS,
    private val readTimeoutMs: Int = DEFAULT_READ_MS
) {
    /**
     * @param pin the peer's published tls_pin; a malformed or absent pin is refused without dialling.
     */
    fun open(address: InetAddress, port: Int, pin: String?, preloadId: String, part: LanPartProtocol.Part): InputStream? {
        if (!LanPin.isValid(pin)) throw LanProtocolException("peer has no usable tls pin")
        if (!LanPartProtocol.isValidId(preloadId)) throw LanProtocolException("bad preload id")
        val socket = identity.sslContext(PinnedTrustManager.exactly(checkNotNull(pin))).socketFactory.createSocket() as SSLSocket
        var ok = false
        try {
            socket.connect(InetSocketAddress(address, port), connectTimeoutMs)
            socket.soTimeout = readTimeoutMs
            socket.startHandshake()
            LanPartProtocol.writeRequest(socket.outputStream, LanPartProtocol.Request(preloadId, part))
            val length = LanPartProtocol.readFoundLength(socket.inputStream) ?: return null
            ok = true
            return BoundedSocketStream(socket, length)
        } finally {
            if (!ok) runCatching { socket.close() }
        }
    }

    /**
     * Exactly [length] bytes, then end of stream; closing it closes the socket. A peer that sends
     * fewer bytes than it declared ends as an [IOException], never as a short but "complete" part.
     */
    private class BoundedSocketStream(private val socket: Socket, private val length: Long) : InputStream() {
        private val source = socket.inputStream
        private var read = 0L

        override fun read(): Int {
            if (read >= length) return -1
            val b = source.read()
            if (b < 0) throw IOException("peer closed after $read of $length bytes")
            read++
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (read >= length) return -1
            val want = minOf(len.toLong(), length - read).toInt()
            val n = source.read(b, off, want)
            if (n < 0) throw IOException("peer closed after $read of $length bytes")
            read += n
            return n
        }

        override fun available(): Int = minOf(source.available().toLong(), length - read).toInt()

        override fun close() {
            socket.close()
        }
    }

    private companion object {
        const val DEFAULT_CONNECT_MS = 600
        const val DEFAULT_READ_MS = 4_000
    }
}
