package com.fastshare.app.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FrameStatsTest {
    @Test
    fun noDataGivesNullNotZero() {
        val s = FrameStats()
        assertNull(s.fps())
        assertNull(s.meanLatencyMs())
    }

    @Test
    fun latencyIsMeanOfMatchedFrames() {
        val s = FrameStats()
        s.onSubmit(1, 100)
        s.onSubmit(2, 133)
        s.onResult(1, 120)
        s.onResult(2, 173)
        assertEquals(30.0, s.meanLatencyMs()!!, 1e-9)
    }

    @Test
    fun unknownResultIsIgnored() {
        val s = FrameStats()
        s.onResult(99, 500)
        assertNull(s.meanLatencyMs())
    }

    @Test
    fun fpsFromResultSpacing() {
        val s = FrameStats()
        for (i in 0 until 31) {
            s.onSubmit(i.toLong(), i * 33L)
            s.onResult(i.toLong(), i * 33L + 10)
        }
        assertEquals(1000.0 / 33.0, s.fps()!!, 1e-6)
    }

    @Test
    fun oldResultsLeaveTheWindow() {
        val s = FrameStats(windowMs = 1000)
        s.onSubmit(1, 0)
        s.onResult(1, 0)
        s.onSubmit(2, 100)
        s.onResult(2, 100)
        s.onSubmit(3, 5000)
        s.onResult(3, 5000)
        assertNull(s.fps())
    }

    @Test
    fun pendingIsBounded() {
        val s = FrameStats(maxPending = 2)
        s.onSubmit(1, 0)
        s.onSubmit(2, 0)
        s.onSubmit(3, 0)
        s.onResult(1, 10)
        assertNull(s.meanLatencyMs())
        s.onResult(3, 10)
        assertEquals(10.0, s.meanLatencyMs()!!, 1e-9)
    }

    @Test
    fun resetClears() {
        val s = FrameStats()
        s.onSubmit(1, 0)
        s.onResult(1, 5)
        s.reset()
        assertNull(s.meanLatencyMs())
    }
}
