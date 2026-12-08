package com.fastshare.app.preload

import com.fastshare.app.network.WsServerFrame
import java.io.IOException
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PreloadInboxTest {
    private class Sink(val fail: Boolean = false) : PreloadSink {
        val calls = mutableListOf<String>()

        override fun onOffer(preloadId: String, mimeType: String) {
            calls += "offer:$preloadId:$mimeType"
            if (fail) throw IOException("network down")
        }

        override fun onDiscard(preloadId: String) {
            calls += "discard:$preloadId"
        }
    }

    private val scope = CoroutineScope(Dispatchers.Unconfined + SupervisorJob())

    private fun frame(type: String, id: String? = "p1", mime: String? = "image/jpeg") =
        WsServerFrame(type = type, preloadId = id, mimeType = mime)

    @Test fun offerPullsIntoTheSink() {
        val sink = Sink()
        PreloadInbox(scope, { sink }, { _, e -> throw e }).onFrame(frame("preload_offer"))
        assertEquals(listOf("offer:p1:image/jpeg"), sink.calls)
    }

    @Test fun failedPullIsReportedNotDropped() {
        val failures = mutableListOf<String>()
        PreloadInbox(scope, { Sink(fail = true) }, { id, _ -> failures += id }).onFrame(frame("preload_offer"))
        assertEquals(listOf("p1"), failures)
    }

    @Test fun discardWipesTheCopy() {
        val sink = Sink()
        val inbox = PreloadInbox(scope, { sink }, { _, e -> throw e })
        inbox.onFrame(frame("preload_offer"))
        inbox.onFrame(frame("preload_discard", mime = null))
        assertEquals(listOf("offer:p1:image/jpeg", "discard:p1"), sink.calls)
    }

    @Test fun framesWithoutIdOrMimeAreIgnored() {
        val sink = Sink()
        val inbox = PreloadInbox(scope, { sink }, { _, e -> throw e })
        inbox.onFrame(frame("preload_offer", id = null))
        inbox.onFrame(frame("preload_offer", mime = null))
        inbox.onFrame(frame("preload_claimed"))
        assertTrue(sink.calls.isEmpty())
    }

    @Test fun discardWaitsForARunningPullBeforeWiping() {
        val calls = Collections.synchronizedList(mutableListOf<String>())
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val done = CountDownLatch(1)
        val sink = object : PreloadSink {
            override fun onOffer(preloadId: String, mimeType: String) {
                calls += "offer-start"
                started.countDown()
                release.await(5, TimeUnit.SECONDS)
                calls += "offer-end"
            }

            override fun onDiscard(preloadId: String) {
                calls += "discard"
                done.countDown()
            }
        }
        val io = CoroutineScope(Dispatchers.IO + SupervisorJob())
        try {
            val inbox = PreloadInbox(io, { sink }, { _, e -> throw e })
            inbox.onFrame(frame("preload_offer"))
            assertTrue(started.await(5, TimeUnit.SECONDS))
            inbox.onFrame(frame("preload_discard", mime = null))
            Thread.sleep(SETTLE_MS)
            release.countDown()
            assertTrue(done.await(5, TimeUnit.SECONDS))
            assertEquals(listOf("offer-start", "offer-end", "discard"), calls.toList())
        } finally {
            io.cancel()
        }
    }

    private companion object {
        const val SETTLE_MS = 200L
    }

    @Test fun duplicateOfferStartsOnePull() {
        val sink = Sink()
        val inbox = PreloadInbox(scope, { sink }, { _, e -> throw e })
        inbox.onFrame(frame("preload_offer"))
        inbox.onFrame(frame("preload_offer"))
        assertEquals(listOf("offer:p1:image/jpeg"), sink.calls)
    }
}
