package com.fastshare.app.network

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OfferSocketTest {
    private val server = MockWebServer()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val client = OkHttpClient()

    @After
    fun tearDown() {
        scope.cancel()
        client.dispatcher.cancelAll()
        client.dispatcher.executorService.shutdown()
        server.shutdown()
    }

    private fun url() = server.url("/api/v1/ws").toString()

    private fun upgrade(onOpen: (WebSocket) -> Unit, onText: (String) -> Unit = {}) = MockResponse().withWebSocketUpgrade(
        object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) = onOpen(webSocket)

            override fun onMessage(webSocket: WebSocket, text: String) = onText(text)

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
            }
        }
    )

    @Test
    fun readyAndOfferFramesResyncWithBearerAuthAndPings() {
        val pinged = CountDownLatch(1)
        server.enqueue(
            upgrade(
                onOpen = {
                    it.send("{\"type\":\"ready\",\"device_id\":\"d\"}")
                    it.send("{\"type\":\"transfer_offer\",\"transfer_id\":\"t1\"}")
                    it.send("{\"type\":\"pong\"}")
                },
                onText = { if (it == "{\"type\":\"ping\"}") pinged.countDown() }
            )
        )
        val resyncs = CountDownLatch(2)
        val socket = OfferSocket(client, url(), { "tok" }, scope, { resyncs.countDown() }, pingIntervalMs = 100)
        socket.start()
        assertTrue("resyncs", resyncs.await(5, TimeUnit.SECONDS))
        assertTrue("ping", pinged.await(5, TimeUnit.SECONDS))
        assertEquals("Bearer tok", server.takeRequest(5, TimeUnit.SECONDS)?.getHeader("Authorization"))
        socket.stop()
    }

    @Test
    fun reconnectsAfterTheServerClosesTheSocket() {
        server.enqueue(upgrade(onOpen = { it.close(4408, "idle") }))
        server.enqueue(upgrade(onOpen = { it.send("{\"type\":\"ready\",\"device_id\":\"d\"}") }))
        val resynced = CountDownLatch(1)
        val socket = OfferSocket(
            client,
            url(),
            { "tok" },
            scope,
            { resynced.countDown() },
            backoff = ReconnectBackoff(baseMs = 50, maxMs = 100)
        )
        socket.start()
        assertTrue("resync after reconnect", resynced.await(5, TimeUnit.SECONDS))
        assertEquals(2, server.requestCount)
        socket.stop()
    }

    @Test
    fun noTokenMeansNoConnection() {
        val socket = OfferSocket(client, url(), { null }, scope, {}, backoff = ReconnectBackoff(baseMs = 5_000))
        socket.start()
        assertNull(server.takeRequest(300, TimeUnit.MILLISECONDS))
        socket.stop()
    }

    @Test
    fun stopAfterADropMeansNoReconnect() {
        val dropped = CountDownLatch(1)
        server.enqueue(
            upgrade(onOpen = {
                it.close(4408, "idle")
                dropped.countDown()
            })
        )
        server.enqueue(upgrade(onOpen = {}))
        val socket = OfferSocket(client, url(), { "tok" }, scope, {}, backoff = ReconnectBackoff(baseMs = 300, maxMs = 300))
        socket.start()
        assertTrue("first connection", dropped.await(5, TimeUnit.SECONDS))
        // Let the close reach the client so a reconnect is scheduled, then stop like ON_STOP does.
        Thread.sleep(100)
        socket.stop()
        assertEquals(false, socket.isRunning)
        Thread.sleep(1_000)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun backoffDoublesAndIsCapped() {
        val b = ReconnectBackoff(baseMs = 1_000, maxMs = 30_000)
        assertEquals(1_000, b.delayMs(1))
        assertEquals(2_000, b.delayMs(2))
        assertEquals(4_000, b.delayMs(3))
        assertEquals(30_000, b.delayMs(10))
        assertEquals(30_000, b.delayMs(1_000))
    }
}
