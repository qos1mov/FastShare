package com.fastshare.app.lan

import java.io.Closeable
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ExecutorService
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket

/**
 * Serves preload ciphertext to paired peers over the LAN while the app is in the foreground.
 *
 * Only the source of a preload runs this, and only for parts it actually holds: [part] returns the
 * ciphertext file for an id, or null, so a peer can never ask for anything else on this socket.
 * Every connection is mutually authenticated against the pins of paired devices ([trustedPins]),
 * read at handshake time, and handled on a bounded pool with a read timeout, so one peer cannot
 * exhaust the device. A connection that fails is dropped and logged by [onError]; the relay stays
 * available either way, so nothing here can break a transfer.
 */
class LanPartServer(
    private val identity: LanIdentity,
    private val trustedPins: () -> Set<String>,
    private val part: (preloadId: String, part: LanPartProtocol.Part) -> File?,
    private val onError: (Throwable) -> Unit = {},
    private val workers: Int = DEFAULT_WORKERS,
    private val soTimeoutMs: Int = DEFAULT_TIMEOUT_MS,
    private val bindAddress: InetAddress? = null
) : Closeable {
    private val running = AtomicBoolean(false)
    private var socket: SSLServerSocket? = null
    private var acceptor: Thread? = null
    private var pool: ExecutorService? = null

    /** The port the server listens on, for the NSD advertisement; -1 before [start]. */
    @Volatile
    var port: Int = -1
        private set

    /** Binds an ephemeral port and starts accepting. Idempotent; returns the port. */
    fun start(): Int {
        if (!running.compareAndSet(false, true)) return port
        try {
            val context = identity.sslContext(PinnedTrustManager.anyOf(trustedPins))
            val server = context.serverSocketFactory.createServerSocket(0, BACKLOG, bindAddress) as SSLServerSocket
            server.needClientAuth = true
            server.soTimeout = soTimeoutMs
            socket = server
            port = server.localPort
            // Bounded queue: a LAN flood is closed at accept instead of piling up sockets and memory.
            pool = ThreadPoolExecutor(workers, workers, 0L, TimeUnit.MILLISECONDS, ArrayBlockingQueue(QUEUE))
            acceptor = Thread({ acceptLoop(server) }, "fastshare-lan").apply {
                isDaemon = true
                start()
            }
            return port
        } catch (e: Exception) {
            running.set(false)
            closeQuietly()
            throw e
        }
    }

    private fun acceptLoop(server: ServerSocket) {
        while (running.get()) {
            val accepted = try {
                server.accept() as SSLSocket
            } catch (e: SocketTimeoutException) {
                continue
            } catch (e: IOException) {
                if (running.get()) onError(e)
                return
            }
            val submitted = try {
                pool?.execute { serve(accepted) }
                true
            } catch (e: RuntimeException) {
                onError(e)
                false
            }
            if (!submitted) runCatching { accepted.close() }
        }
    }

    private fun serve(client: SSLSocket) {
        try {
            client.use { s ->
                s.soTimeout = soTimeoutMs
                // Fails unless the peer presents a certificate matching a paired pin.
                s.startHandshake()
                val request = LanPartProtocol.readRequest(s.inputStream)
                if (request == null) {
                    LanPartProtocol.writeStatus(s.outputStream, LanPartProtocol.STATUS_BAD_REQUEST)
                    return
                }
                val file = part(request.preloadId, request.part)
                if (file == null || !file.isFile) {
                    LanPartProtocol.writeStatus(s.outputStream, LanPartProtocol.STATUS_NOT_FOUND)
                    return
                }
                // The length is taken once and the same snapshot is sent, so a file still growing
                // under an upload is never announced longer than what this response carries.
                val length = file.length()
                LanPartProtocol.writeFoundHeader(s.outputStream, length)
                var sent = 0L
                val buffer = ByteArray(BUFFER_BYTES)
                file.inputStream().use { input ->
                    while (sent < length) {
                        val n = input.read(buffer, 0, minOf(buffer.size.toLong(), length - sent).toInt())
                        if (n < 0) break
                        s.outputStream.write(buffer, 0, n)
                        sent += n
                    }
                }
                s.outputStream.flush()
            }
        } catch (e: Exception) {
            onError(e)
        }
    }

    override fun close() {
        running.set(false)
        closeQuietly()
    }

    private fun closeQuietly() {
        runCatching { socket?.close() }
        socket = null
        pool?.shutdownNow()
        runCatching { pool?.awaitTermination(SHUTDOWN_MS, TimeUnit.MILLISECONDS) }
        pool = null
        acceptor = null
        port = -1
    }

    private companion object {
        const val BACKLOG = 8
        const val QUEUE = 8
        const val DEFAULT_WORKERS = 2
        const val DEFAULT_TIMEOUT_MS = 4_000
        const val BUFFER_BYTES = 64 * 1024
        const val SHUTDOWN_MS = 500L
    }
}
