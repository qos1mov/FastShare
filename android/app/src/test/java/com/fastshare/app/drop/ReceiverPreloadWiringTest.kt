package com.fastshare.app.drop

import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReceiverPreloadWiringTest {
    private class Port : DropPort {
        var releases = 0

        override suspend fun createHeld(photoId: String, receiverId: String): String = error("receiver only")

        override suspend fun handLeft(transferId: String) = error("receiver only")

        override suspend fun cancel(transferId: String) = error("receiver only")

        override suspend fun release(): String? {
            releases++
            return "t-1"
        }
    }

    private class Preload(private val result: PreloadDrop, private val gate: CompletableDeferred<Unit>? = null) : ReceiverPreload {
        var drops = 0

        override suspend fun drop(): PreloadDrop {
            drops++
            gate?.await()
            return result
        }
    }

    private fun run(result: PreloadDrop): Triple<Port, List<DropEvent>, List<Throwable>> = runBlocking {
        val port = Port()
        val events = mutableListOf<DropEvent>()
        val fallbacks = mutableListOf<Throwable>()
        val r = ReceiverDropCoordinator(this, port) { events += it }
        r.preload = Preload(result)
        r.onPreloadFallback = { fallbacks += it }
        r.onReleaseGesture()
        r.awaitIdle()
        Triple(port, events, fallbacks)
    }

    @Test fun savedPreloadNeverRunsTheHeldTransfer() {
        val (port, events, fallbacks) = run(PreloadDrop.Saved("content://p"))
        assertEquals(listOf<DropEvent>(DropEvent.PreloadSaved("content://p")), events)
        assertEquals(0, port.releases)
        assertTrue(fallbacks.isEmpty())
    }

    @Test fun failureAfterKeyReleaseBoomerangsWithoutFallback() {
        val err = IOException("verify")
        val (port, events, fallbacks) = run(PreloadDrop.Failed(err))
        assertEquals(listOf<DropEvent>(DropEvent.Failed(DropEvent.Stage.PRELOAD, err)), events)
        assertEquals(0, port.releases)
        assertTrue(fallbacks.isEmpty())
    }

    @Test fun failureBeforeClaimIsReportedAndFallsBack() {
        val err = IOException("offline")
        val (port, events, fallbacks) = run(PreloadDrop.Fallback(err))
        assertEquals(listOf<Throwable>(err), fallbacks)
        assertEquals(1, port.releases)
        assertEquals(listOf<DropEvent>(DropEvent.Received("t-1")), events)
    }

    @Test fun noPreloadFallsBackSilently() {
        val (port, events, fallbacks) = run(PreloadDrop.Fallback(null))
        assertTrue(fallbacks.isEmpty())
        assertEquals(1, port.releases)
        assertEquals(listOf<DropEvent>(DropEvent.Received("t-1")), events)
    }

    @Test fun secondPalmOpenDuringAPreloadDropIsIgnored() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val port = Port()
        val preload = Preload(PreloadDrop.Saved("content://p"), gate)
        val events = mutableListOf<DropEvent>()
        val r = ReceiverDropCoordinator(this, port) { events += it }
        r.preload = preload
        r.onReleaseGesture()
        yield()
        r.onReleaseGesture()
        gate.complete(Unit)
        r.awaitIdle()
        assertEquals(1, preload.drops)
        assertEquals(0, port.releases)
        assertEquals(1, events.size)
    }
}
