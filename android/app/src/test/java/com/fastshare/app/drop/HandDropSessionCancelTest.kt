package com.fastshare.app.drop

import com.fastshare.app.gesture.HandObservation
import com.fastshare.app.network.ReleaseResponse
import com.fastshare.app.network.TransferView
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Leaving the screen cancels the session scope; a cancelled drop reports nothing, not a failure. */
class HandDropSessionCancelTest {
    private class Port(private val blockRelease: Boolean, val releaseStarted: CompletableDeferred<Unit>) : DropPort {
        override suspend fun createHeld(photoId: String, receiverId: String): String = "t1"

        override suspend fun handLeft(transferId: String) = Unit

        override suspend fun cancel(transferId: String) = Unit

        override suspend fun release(): String? {
            releaseStarted.complete(Unit)
            if (blockRelease) awaitCancellation()
            return "t1"
        }
    }

    private val claim = ReleaseResponse(
        TransferView("t1", "a", "b", "p.png", "image/png", 1L, "00", "ready", "x", "y"),
        "g",
        "z"
    )
    private val statuses = mutableListOf<DropStatusKind>()
    private val failures = mutableListOf<Throwable>()
    private val saved = mutableListOf<String>()

    private fun obs(t: Long, open: Float, closed: Float) = HandObservation(
        timestampMs = t,
        isHandPresent = true,
        confidence = 0.9f,
        openPalmScore = open,
        closedFistScore = closed,
        fingerCountEstimate = 0,
        handCenterX = 0.5f,
        handCenterY = 0.5f
    )

    private fun releaseGesture(s: HandDropSession) {
        var t = 0L
        repeat(4) { s.onReceiverObservation(obs(t, 0f, 0.9f)).also { t += 33 } }
        repeat(8) { s.onReceiverObservation(obs(t, 0.9f, 0f)).also { t += 33 } }
    }

    private fun session(scope: CoroutineScope, port: DropPort, save: suspend (ReleaseResponse) -> String) = HandDropSession(
        scope = scope,
        port = port,
        takeClaim = { claim },
        save = save,
        onStatus = { statuses += it },
        onHaptic = {},
        onSaved = { saved += it },
        onFailure = { failures += it }
    )

    @Test
    fun cancelWhileSavingReportsNeitherSavedNorFailed() = runBlocking {
        val job = Job()
        val scope = CoroutineScope(coroutineContext + job)
        val saveStarted = CompletableDeferred<Unit>()
        val s = session(scope, Port(blockRelease = false, releaseStarted = CompletableDeferred())) {
            saveStarted.complete(Unit)
            awaitCancellation()
        }
        releaseGesture(s)
        withTimeout(5_000) { saveStarted.await() }
        job.cancel()
        job.join()
        assertTrue(saved.isEmpty())
        assertEquals(emptyList<Throwable>(), failures)
        assertTrue(DropStatusKind.FAILED !in statuses)
        assertTrue(DropStatusKind.SAVED !in statuses)
    }

    @Test
    fun cancelWhileReleasingReportsNothing() = runBlocking {
        val job = Job()
        val scope = CoroutineScope(coroutineContext + job)
        val port = Port(blockRelease = true, releaseStarted = CompletableDeferred())
        var saveCalls = 0
        val s = session(scope, port) {
            saveCalls++
            "content://media/1"
        }
        releaseGesture(s)
        withTimeout(5_000) { port.releaseStarted.await() }
        job.cancel()
        job.join()
        assertEquals(0, saveCalls)
        assertEquals(emptyList<DropStatusKind>(), statuses)
        assertEquals(emptyList<Throwable>(), failures)
    }
}
