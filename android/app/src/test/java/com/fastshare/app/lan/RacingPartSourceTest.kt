package com.fastshare.app.lan

import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** The race between the direct LAN path and the server relay, and what the user is told about it. */
class RacingPartSourceTest {
    private val id = "b".repeat(32)
    private val part = LanPartProtocol.Part.FULL

    private class Tracked(bytes: ByteArray) : InputStream() {
        private val data = ByteArrayInputStream(bytes)
        val closed = AtomicBoolean(false)
        val read = AtomicBoolean(false)

        override fun read(): Int {
            read.set(true)
            return data.read()
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            read.set(true)
            return data.read(b, off, len)
        }

        override fun close() {
            closed.set(true)
        }
    }

    private class Outcome {
        val used = mutableListOf<Boolean>()
        val errors = mutableListOf<Throwable?>()

        fun record(): (String, Boolean, Throwable?) -> Unit = { _, u, e ->
            synchronized(this) {
                used += u
                errors += e
            }
        }
    }

    @Test fun theLanStreamWinsAndTheRelayStreamIsNeverRead() {
        val lan = Tracked("lan".toByteArray())
        val relay = Tracked("relay".toByteArray())
        val o = Outcome()
        val source = RacingPartSource({ _, _ -> lan }, { _, _ -> relay }, o.record())
        val won = source.open(id, part)
        assertSame(lan, won)
        assertEquals("lan", won.readBytes().decodeToString())
        assertEquals(listOf(true), o.used)
        assertEquals(listOf<Throwable?>(null), o.errors)
        // The loser is closed in the background without a single byte taken from it.
        for (i in 1..100) {
            if (relay.closed.get()) break
            Thread.sleep(10)
        }
        assertTrue(relay.closed.get())
        assertFalse(relay.read.get())
    }

    @Test fun aRefusedLanPeerFallsBackToTheRelaySilently() {
        val relay = Tracked("relay".toByteArray())
        val boom = LanProtocolException("peer has no usable tls pin")
        val o = Outcome()
        val source = RacingPartSource({ _, _ -> throw boom }, { _, _ -> relay }, o.record())
        val won = source.open(id, part)
        assertSame(relay, won)
        assertEquals("relay", won.readBytes().decodeToString())
        assertEquals(listOf(false), o.used)
        assertEquals(listOf<Throwable?>(boom), o.errors)
    }

    @Test fun aPeerWithoutThePartYetFallsBackToTheRelay() {
        val relay = Tracked("relay".toByteArray())
        val o = Outcome()
        val source = RacingPartSource({ _, _ -> null }, { _, _ -> relay }, o.record())
        assertSame(relay, source.open(id, part))
        assertEquals(listOf(false), o.used)
        assertTrue(o.errors.single() is LanProtocolException)
    }

    @Test fun aSlowLanPeerDoesNotHoldBackTheRelay() {
        val relay = Tracked("relay".toByteArray())
        val release = CountDownLatch(1)
        val o = Outcome()
        val source = RacingPartSource(
            { _, _ ->
                release.await(5, TimeUnit.SECONDS)
                Tracked("late".toByteArray())
            },
            { _, _ -> relay },
            o.record()
        )
        val started = System.nanoTime()
        val won = source.open(id, part)
        val tookMs = (System.nanoTime() - started) / 1_000_000
        release.countDown()
        assertSame(relay, won)
        assertTrue("took ${tookMs}ms", tookMs < 3_000)
        assertEquals(listOf(false), o.used)
    }

    @Test fun aSlowRelayLosesToTheLanPeer() {
        val lan = Tracked("lan".toByteArray())
        val release = CountDownLatch(1)
        val o = Outcome()
        val source = RacingPartSource(
            { _, _ -> lan },
            { _, _ ->
                release.await(5, TimeUnit.SECONDS)
                Tracked("slow relay".toByteArray())
            },
            o.record()
        )
        assertSame(lan, source.open(id, part))
        release.countDown()
        assertEquals(listOf(true), o.used)
    }

    @Test fun whenBothFailTheRelayErrorIsWhatSurfaces() {
        val lanError = LanProtocolException("no route")
        val relayError = IOException("relay offline")
        val o = Outcome()
        val source = RacingPartSource({ _, _ -> throw lanError }, { _, _ -> throw relayError }, o.record())
        val thrown = assertThrows(IOException::class.java) { source.open(id, part) }
        assertSame(relayError, thrown)
        assertEquals(listOf(false), o.used)
        assertEquals(listOf<Throwable?>(lanError), o.errors)
    }

    @Test fun aFailedRelayStillLetsTheLanPeerWin() {
        val lan = Tracked("lan".toByteArray())
        val o = Outcome()
        val source = RacingPartSource({ _, _ -> lan }, { _, _ -> throw IOException("relay offline") }, o.record())
        assertSame(lan, source.open(id, part))
        assertEquals("lan", lan.readBytes().decodeToString())
        assertEquals(listOf(true), o.used)
    }
}
