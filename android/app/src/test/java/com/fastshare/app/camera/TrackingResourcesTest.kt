package com.fastshare.app.camera

import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackingResourcesTest {
    private val events = Collections.synchronizedList(mutableListOf<String>())
    private val executor = Executors.newSingleThreadExecutor()
    private val res = TrackingResources(executor).apply {
        landmarker = AutoCloseable { events += "close" }
    }

    private fun awaitIdle() {
        assertTrue("analysis thread did not stop", executor.awaitTermination(5, TimeUnit.SECONDS))
    }

    @Test
    fun releaseUnbindsTheCameraAndClosesTheLandmarkerOnce() {
        res.attachBinder { events += "unbind" }
        res.release()
        awaitIdle()
        assertEquals(listOf("unbind", "close"), events.toList())
        assertTrue(res.isReleased)
    }

    @Test
    fun aSecondReleaseDoesNothing() {
        res.attachBinder { events += "unbind" }
        res.release()
        res.release()
        awaitIdle()
        assertEquals(1, events.count { it == "unbind" })
        assertEquals(1, events.count { it == "close" })
    }

    @Test
    fun theLandmarkerClosesAfterTheFrameStillBeingAnalysed() {
        val started = CountDownLatch(1)
        val proceed = CountDownLatch(1)
        executor.execute {
            started.countDown()
            proceed.await(5, TimeUnit.SECONDS)
            events += "frame"
        }
        assertTrue(started.await(5, TimeUnit.SECONDS))
        res.release()
        proceed.countDown()
        awaitIdle()
        assertEquals(listOf("frame", "close"), events.toList())
    }

    @Test
    fun aCameraBoundAfterReleaseIsUnboundAtOnce() {
        res.release()
        // close runs on the analysis thread; wait for it so the order below is deterministic.
        awaitIdle()
        res.attachBinder { events += "late-unbind" }
        assertEquals(listOf("close", "late-unbind"), events.toList())
    }
}
