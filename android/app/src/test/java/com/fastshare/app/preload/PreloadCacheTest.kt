package com.fastshare.app.preload

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PreloadCacheTest {
    @get:Rule val tmp = TemporaryFolder()
    private var now = 1_000L
    private val id = "a".repeat(32)

    private fun cache(root: File = tmp.root) = PreloadCache(root, { now }, ttlMs = 60_000)

    @Test fun discardWipesTheCiphertext() {
        val c = cache()
        c.openPart(id, PreloadCache.FULL).use { it.write(byteArrayOf(1, 2, 3)) }
        assertTrue(c.has(id, PreloadCache.FULL))
        assertTrue(c.discard(id))
        assertFalse(c.has(id, PreloadCache.FULL))
        assertFalse(File(tmp.root, id).exists())
    }

    @Test fun ttlPurgeRemovesOnlyExpiredEntries() {
        val c = cache()
        c.openPart(id, PreloadCache.PREVIEW).use { it.write(1) }
        now += 30_000
        val young = "b".repeat(32)
        c.openPart(young, PreloadCache.PREVIEW).use { it.write(1) }
        now += 29_999
        assertEquals(0, c.purgeExpired())
        now += 1
        assertEquals(1, c.purgeExpired())
        assertFalse(c.has(id, PreloadCache.PREVIEW))
        assertTrue(c.has(young, PreloadCache.PREVIEW))
    }

    @Test fun appStartPurgesEverythingLeftByAnEarlierProcess() {
        cache().openPart(id, PreloadCache.FULL).use { it.write(1) }
        val fresh = cache()
        assertEquals(1, fresh.purgeAll())
        assertFalse(fresh.has(id, PreloadCache.FULL))
    }

    @Test fun idsCannotEscapeTheCacheDirectory() {
        val c = cache()
        assertThrows(IllegalArgumentException::class.java) { c.openPart("../../x", PreloadCache.FULL) }
        assertThrows(IllegalArgumentException::class.java) { c.openPart(id, "../evil") }
        assertFalse(c.discard(".."))
    }

    @Test fun aPartWrittenButNotMarkedIsNotComplete() {
        val id = "0123456789abcdef0123456789abcdef"
        val c = cache()
        c.openPart(id, PreloadCache.FULL).use { it.write(ByteArray(8)) }
        org.junit.Assert.assertFalse(c.isComplete(id))
        c.markComplete(id)
        org.junit.Assert.assertTrue(c.isComplete(id))
        c.discard(id)
        org.junit.Assert.assertFalse(c.isComplete(id))
        c.openPart(id, PreloadCache.FULL).use { it.write(ByteArray(8)) }
        org.junit.Assert.assertFalse(c.isComplete(id))
        c.markComplete(id)
        c.purgeAll()
        org.junit.Assert.assertFalse(c.isComplete(id))
    }

    @Test fun latestCompletePicksTheNewestFinishedPreloadOnly() {
        val c = cache()
        val old = "a".repeat(32)
        val newer = "b".repeat(32)
        val partial = "d".repeat(32)
        assertEquals(null, c.latestComplete())
        c.openPart(old, PreloadCache.FULL).use { it.write(1) }
        c.markComplete(old)
        now += 10
        c.openPart(newer, PreloadCache.FULL).use { it.write(1) }
        c.markComplete(newer)
        now += 10
        c.openPart(partial, PreloadCache.FULL).use { it.write(1) }
        assertEquals(newer, c.latestComplete())
        c.discard(newer)
        assertEquals(old, c.latestComplete())
        c.discard(old)
        assertEquals(null, c.latestComplete())
    }
}
