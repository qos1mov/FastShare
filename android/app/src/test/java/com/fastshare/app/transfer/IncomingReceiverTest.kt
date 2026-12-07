package com.fastshare.app.transfer

import com.fastshare.app.network.TransferView
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IncomingReceiverTest {
    private fun offer(id: String) = TransferView(
        transferId = id,
        sourceDeviceId = "a",
        targetDeviceId = "b",
        displayName = "$id.jpg",
        mimeType = "image/jpeg",
        sizeBytes = 10,
        sha256 = "0".repeat(64),
        state = "offered",
        createdAt = "2026-12-06T00:00:00Z",
        expiresAt = "2026-12-06T01:00:00Z"
    )

    @Test
    fun eachOfferIsReceivedOnceAcrossResyncs() = runBlocking {
        val received = mutableListOf<String>()
        val r = IncomingReceiver(this, fetch = { listOf(offer("t1"), offer("t2")) }, receive = {
            received += it.transferId
            "content://media/${it.transferId}"
        })
        r.resync().join()
        r.resync().join()
        assertEquals(listOf("t1", "t2"), received)
        val last = r.events.value as IncomingEvent.Saved
        assertEquals("t2", last.offer.transferId)
        assertEquals("content://media/t2", last.uri)
    }

    @Test
    fun fetchFailureReceivesNothing() = runBlocking {
        var calls = 0
        val r = IncomingReceiver(this, fetch = { throw IOException("offline") }, receive = {
            calls++
            "x"
        })
        r.resync().join()
        assertEquals(0, calls)
        assertNull(r.events.value)
    }

    @Test
    fun receiveFailureIsReportedAndNotRetried() = runBlocking {
        var calls = 0
        val r = IncomingReceiver(this, fetch = { listOf(offer("t1")) }, receive = {
            calls++
            throw IOException("broken")
        })
        r.resync().join()
        r.resync().join()
        assertEquals(1, calls)
        assertTrue(r.events.value is IncomingEvent.Failed)
        r.dismiss()
        assertNull(r.events.value)
    }
}
