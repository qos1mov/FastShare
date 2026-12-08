package com.fastshare.app.drop

import com.fastshare.app.gesture.GestureState
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PreloadHookWiringTest {
    private class Port : DropPort {
        val created = mutableListOf<String>()

        override suspend fun createHeld(photoId: String, receiverId: String): String {
            created += photoId
            return "t-$photoId"
        }

        override suspend fun handLeft(transferId: String) = Unit

        override suspend fun cancel(transferId: String) = Unit

        override suspend fun release(): String? = null
    }

    private class Hook(private val fail: Boolean = false) : PreloadHook {
        val started = mutableListOf<String>()
        val discarded = mutableListOf<String>()

        override suspend fun start(photoId: String): String? {
            started += photoId
            if (fail) throw IllegalStateException("relay down")
            return "pre-$photoId"
        }

        override suspend fun discard(preloadId: String) {
            discarded += preloadId
        }
    }

    @Test
    fun grabStartsThePreloadNextToTheHeldTransfer() = runBlocking {
        val port = Port()
        val hook = Hook()
        val c = SourceDropCoordinator(this, port, "b") {}
        c.preload = hook
        c.onTransition(GestureState.IDLE, GestureState.HOLDING, "p1")
        c.awaitIdle()
        assertEquals(listOf("p1"), hook.started)
        assertEquals(listOf("p1"), port.created)
    }

    @Test
    fun cancelDiscardsThePreload() = runBlocking {
        val hook = Hook()
        val c = SourceDropCoordinator(this, Port(), "b") {}
        c.preload = hook
        c.onTransition(GestureState.IDLE, GestureState.HOLDING, "p1")
        c.userCancel()
        c.awaitIdle()
        assertEquals(listOf("pre-p1"), hook.discarded)
    }

    @Test
    fun preloadFailureIsReportedAndTheHeldTransferStillRuns() = runBlocking {
        val port = Port()
        val hook = Hook(fail = true)
        val failures = mutableListOf<Throwable>()
        val c = SourceDropCoordinator(this, port, "b") {}
        c.preload = hook
        c.onPreloadFailure = { failures += it }
        c.onTransition(GestureState.IDLE, GestureState.HOLDING, "p1")
        c.userCancel()
        c.awaitIdle()
        assertEquals(listOf("p1"), port.created)
        assertEquals(1, failures.size)
        assertTrue(hook.discarded.isEmpty())
    }

    @Test
    fun releaseKeepsThePreloadClaimable() = runBlocking {
        val hook = Hook()
        val c = SourceDropCoordinator(this, Port(), "b") {}
        c.preload = hook
        c.onTransition(GestureState.IDLE, GestureState.HOLDING, "p1")
        c.onTransition(GestureState.HOLDING, GestureState.RELEASED, "p1")
        c.reset()
        c.awaitIdle()
        assertEquals(listOf("p1"), hook.started)
        assertTrue(hook.discarded.isEmpty())
    }
}
