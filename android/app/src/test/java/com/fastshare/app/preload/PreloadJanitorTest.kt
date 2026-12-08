package com.fastshare.app.preload

import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class PreloadJanitorTest {
    @get:Rule val tmp = TemporaryFolder()
    private val id = "e".repeat(32)

    @Test fun expiredCopyIsPurgedWithoutAnyCall() = runTest {
        val cache = PreloadCache(tmp.root, { testScheduler.currentTime }, ttlMs = 60_000)
        cache.openPart(id, PreloadCache.FULL).use { it.write(1) }
        val j = PreloadJanitor(backgroundScope, cache::purgeExpired, { throw AssertionError(it) }, periodMs = 10_000)
        j.start()
        advanceTimeBy(59_999)
        runCurrent()
        assertTrue(cache.has(id, PreloadCache.FULL))
        advanceTimeBy(10_001)
        runCurrent()
        assertFalse(cache.has(id, PreloadCache.FULL))
        assertFalse(File(tmp.root, id).exists())
        j.stop()
    }

    @Test fun stopHaltsPurging() = runTest {
        var runs = 0
        val j = PreloadJanitor(backgroundScope, {
            runs++
            0
        }, { throw AssertionError(it) }, periodMs = 1_000)
        j.start()
        runCurrent()
        assertEquals(1, runs)
        j.stop()
        assertFalse(j.running)
        advanceTimeBy(10_000)
        runCurrent()
        assertEquals(1, runs)
    }

    @Test fun secondStartKeepsOneLoop() = runTest {
        var runs = 0
        val j = PreloadJanitor(backgroundScope, {
            runs++
            0
        }, { throw AssertionError(it) }, periodMs = 1_000)
        j.start()
        j.start()
        advanceTimeBy(3_500)
        runCurrent()
        assertEquals(4, runs)
        j.stop()
    }

    @Test fun failureIsReportedAndTheLoopGoesOn() = runTest {
        var runs = 0
        val errors = mutableListOf<Throwable>()
        val j = PreloadJanitor(backgroundScope, {
            runs++
            if (runs == 1) throw IllegalStateException("disk")
            0
        }, { errors += it }, periodMs = 1_000)
        j.start()
        advanceTimeBy(1_500)
        runCurrent()
        assertEquals(2, runs)
        assertEquals(1, errors.size)
        j.stop()
    }
}
