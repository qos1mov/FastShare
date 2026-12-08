package com.fastshare.app.network

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

/** Reconnect delays: [baseMs] after the first loss, doubling up to [maxMs]. */
class ReconnectBackoff(private val baseMs: Long = 1_000, private val maxMs: Long = 30_000) {
    fun delayMs(failures: Int): Long {
        if (failures <= 1) return baseMs
        val shift = minOf(failures - 1, 20)
        return minOf(maxMs, baseMs shl shift)
    }
}

/**
 * One authenticated WebSocket to the backend while the app is in the foreground.
 * Every `ready` or `transfer_offer` frame calls [onResync], which re-reads
 * GET /transfers/incoming, so an offer pushed while the socket was down is not lost.
 * Callbacks of a replaced or stopped socket are ignored by generation.
 */
class OfferSocket(
    private val client: OkHttpClient,
    private val url: String,
    private val tokens: TokenProvider,
    private val scope: CoroutineScope,
    private val onResync: () -> Unit,
    private val pingIntervalMs: Long = 15_000,
    private val backoff: ReconnectBackoff = ReconnectBackoff(),
    private val onIncoming: (transferId: String, windowMs: Long) -> Unit = { _, _ -> },
    private val onPreload: (WsServerFrame) -> Unit = {}
) {
    private val lock = Any()
    private var running = false
    private var generation = 0
    private var socket: WebSocket? = null
    private var pinger: Job? = null
    private var retry: Job? = null
    private var failures = 0
    private val frames = NetworkModule.moshi.adapter(WsServerFrame::class.java)

    val isRunning: Boolean
        get() = synchronized(lock) { running }

    fun start() {
        synchronized(lock) {
            if (running) return
            running = true
            failures = 0
            connectLocked()
        }
    }

    fun stop() {
        synchronized(lock) {
            running = false
            generation++
            retry?.cancel()
            retry = null
            pinger?.cancel()
            pinger = null
            socket?.close(NORMAL_CLOSURE, null)
            socket = null
        }
    }

    private fun connectLocked() {
        val gen = ++generation
        val token = tokens.token()
        if (token == null) {
            failures++
            scheduleRetryLocked(gen)
            return
        }
        val request = Request.Builder().url(url).header("Authorization", "Bearer $token").build()
        socket = client.newWebSocket(request, Listener(gen))
    }

    private fun scheduleRetryLocked(gen: Int) {
        retry?.cancel()
        val wait = backoff.delayMs(failures)
        retry = scope.launch {
            delay(wait)
            synchronized(lock) {
                if (running && generation == gen) connectLocked()
            }
        }
    }

    private fun isCurrent(gen: Int): Boolean = synchronized(lock) { running && gen == generation }

    private fun lost(gen: Int) {
        synchronized(lock) {
            if (!running || gen != generation) return
            pinger?.cancel()
            pinger = null
            socket = null
            generation++
            failures++
            scheduleRetryLocked(generation)
        }
    }

    private inner class Listener(private val gen: Int) : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            synchronized(lock) {
                if (gen != generation) return
                pinger?.cancel()
                pinger = scope.launch {
                    while (isActive) {
                        delay(pingIntervalMs)
                        webSocket.send(PING)
                    }
                }
            }
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            if (!isCurrent(gen)) return
            val frame = runCatching { frames.fromJson(text) }.getOrNull() ?: return
            when (frame.type) {
                "ready" -> {
                    synchronized(lock) { failures = 0 }
                    onResync()
                }
                "transfer_offer" -> onResync()
                "transfer_incoming" -> frame.transferId?.let { id ->
                    onIncoming(id, ((frame.windowSeconds ?: 0.0) * MS_PER_SECOND).toLong())
                }
                "preload_offer", "preload_discard", "preload_claimed", "preload_saved", "preload_failed" ->
                    if (frame.preloadId != null) onPreload(frame)
            }
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(NORMAL_CLOSURE, null)
            lost(gen)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            lost(gen)
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            lost(gen)
        }
    }

    private companion object {
        const val NORMAL_CLOSURE = 1000
        const val MS_PER_SECOND = 1000.0
        const val PING = "{\"type\":\"ping\"}"
    }
}
