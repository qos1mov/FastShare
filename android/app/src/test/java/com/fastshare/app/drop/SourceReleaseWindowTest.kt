package com.fastshare.app.drop

import com.fastshare.app.gesture.GestureState
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceReleaseWindowTest {
    private class RecordingPort : DropPort {
        val calls = mutableListOf<String>()

        override suspend fun createHeld(photoId: String, receiverId: String): String {
            calls += "create:$photoId:$receiverId"
            return "t1"
        }

        override suspend fun handLeft(transferId: String) {
            calls += "handLeft:$transferId"
        }

        override suspend fun cancel(transferId: String) {
            calls += "cancel:$transferId"
        }

        override suspend fun release(): String? = null
    }

    @Test
    fun releaseWhileCarryingOpensTheWindowAndNeverCompletes() = runBlocking {
        val port = RecordingPort()
        val events = mutableListOf<DropEvent>()
        val c = SourceDropCoordinator(this, port, "r1") { events += it }
        c.onTransition(GestureState.GRAB_CONFIRMING, GestureState.HOLDING, "7")
        c.onTransition(GestureState.RELEASE_CONFIRMING, GestureState.RELEASED, "7")
        c.awaitIdle()
        assertEquals(listOf("create:7:r1", "handLeft:t1"), port.calls)
        assertTrue(events.any { it is DropEvent.WindowOpened })
    }

    @Test
    fun releaseWithoutAGrabDoesNothing() = runBlocking {
        val port = RecordingPort()
        val c = SourceDropCoordinator(this, port, "r1") { }
        c.onTransition(GestureState.HOLDING, GestureState.RELEASED, null)
        c.awaitIdle()
        assertTrue(port.calls.isEmpty())
    }

    @Test
    fun trackingLostAfterReleaseDoesNotSendASecondHandLeft() = runBlocking {
        val port = RecordingPort()
        val c = SourceDropCoordinator(this, port, "r1") { }
        c.onTransition(GestureState.GRAB_CONFIRMING, GestureState.HOLDING, "7")
        c.onTransition(GestureState.RELEASE_CONFIRMING, GestureState.RELEASED, "7")
        c.onTransition(GestureState.RELEASED, GestureState.TRACKING_LOST, "7")
        c.awaitIdle()
        assertEquals(1, port.calls.count { it.startsWith("handLeft") })
    }

    @Test
    fun cancelWhileCarryingWithdrawsTheTransferWithoutOpeningTheWindow() = runBlocking {
        val port = RecordingPort()
        val c = SourceDropCoordinator(this, port, "r1") { }
        c.onTransition(GestureState.GRAB_CONFIRMING, GestureState.HOLDING, "7")
        c.userCancel()
        c.awaitIdle()
        assertEquals(listOf("create:7:r1", "cancel:t1"), port.calls)
    }
}
