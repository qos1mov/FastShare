package com.fastshare.app.drop

import com.fastshare.app.gesture.GestureState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class ReceiverReleaseDetectorTest {
    private fun feed(d: ReceiverReleaseDetector, start: Long, vararg poses: HandPose): List<Boolean> =
        poses.mapIndexed { i, p -> d.onFrame(start + i * 33L, p) }

    @Test
    fun closedThenOpenFiresOnce() {
        val d = ReceiverReleaseDetector()
        val r = feed(d, 0, HandPose.CLOSED, HandPose.CLOSED, HandPose.CLOSED, HandPose.OPEN, HandPose.OPEN, HandPose.OPEN)
        assertEquals(listOf(false, false, false, false, false, true), r)
    }

    @Test
    fun openAloneNeverFires() {
        val d = ReceiverReleaseDetector()
        assertFalse(feed(d, 0, *Array(10) { HandPose.OPEN }).any { it })
    }

    @Test
    fun tooFewClosedFramesNeverFires() {
        val d = ReceiverReleaseDetector()
        assertFalse(feed(d, 0, HandPose.CLOSED, HandPose.CLOSED, HandPose.OPEN, HandPose.OPEN, HandPose.OPEN).any { it })
    }

    @Test
    fun missingHandDisarms() {
        val d = ReceiverReleaseDetector()
        val r = feed(d, 0, HandPose.CLOSED, HandPose.CLOSED, HandPose.CLOSED, HandPose.NONE, HandPose.OPEN, HandPose.OPEN, HandPose.OPEN)
        assertFalse(r.any { it })
    }

    @Test
    fun gapLongerThanLimitDisarms() {
        val d = ReceiverReleaseDetector()
        feed(d, 0, HandPose.CLOSED, HandPose.CLOSED, HandPose.CLOSED)
        assertFalse(d.onFrame(66 + 601, HandPose.OPEN))
        assertFalse(d.onFrame(700, HandPose.OPEN))
        assertFalse(d.onFrame(733, HandPose.OPEN))
    }

    @Test
    fun gapExactlyAtLimitStillFires() {
        val d = ReceiverReleaseDetector()
        feed(d, 0, HandPose.CLOSED, HandPose.CLOSED, HandPose.CLOSED)
        assertFalse(d.onFrame(66 + 600, HandPose.OPEN))
        assertFalse(d.onFrame(700, HandPose.OPEN))
        assertTrue(d.onFrame(733, HandPose.OPEN))
    }

    @Test
    fun cooldownBlocksSecondRelease() {
        val d = ReceiverReleaseDetector()
        val pattern = arrayOf(HandPose.CLOSED, HandPose.CLOSED, HandPose.CLOSED, HandPose.OPEN, HandPose.OPEN, HandPose.OPEN)
        assertTrue(feed(d, 0, *pattern).last())
        assertFalse(feed(d, 300, *pattern).any { it })
        assertTrue(feed(d, 3000, *pattern).last())
    }

    @Test
    fun duplicateAndBackwardsTimestampsIgnored() {
        val d = ReceiverReleaseDetector()
        feed(d, 0, HandPose.CLOSED, HandPose.CLOSED, HandPose.CLOSED, HandPose.OPEN, HandPose.OPEN)
        assertFalse(d.onFrame(132, HandPose.OPEN))
        assertFalse(d.onFrame(100, HandPose.OPEN))
        assertTrue(d.onFrame(170, HandPose.OPEN))
    }
}

private class FakePort : DropPort {
    val calls = mutableListOf<String>()
    var failCreate = false
    var releaseResult: String? = "t-1"
    var releaseGate: CompletableDeferred<Unit>? = null

    override suspend fun createHeld(photoId: String, receiverId: String): String {
        calls += "create:$photoId:$receiverId"
        if (failCreate) throw IOException("offline")
        return "t-1"
    }

    override suspend fun handLeft(transferId: String) {
        calls += "handLeft:$transferId"
    }

    override suspend fun cancel(transferId: String) {
        calls += "cancel:$transferId"
    }

    override suspend fun release(): String? {
        calls += "release"
        releaseGate?.await()
        return releaseResult
    }
}

class DropCoordinatorTest {
    @Test
    fun holdingCreatesOneHeldTransferAndHandLeftOpensWindow() = runBlocking {
        val port = FakePort()
        val events = mutableListOf<DropEvent>()
        val c = SourceDropCoordinator(this, port, "rx") { events += it }
        c.onTransition(GestureState.GRAB_CONFIRMING, GestureState.HOLDING, "p1")
        c.onTransition(GestureState.HOLDING, GestureState.NEAR_RECEIVER, "p1")
        c.onTransition(GestureState.NEAR_RECEIVER, GestureState.TRACKING_LOST, "p1")
        c.awaitIdle()
        assertEquals(listOf("create:p1:rx", "handLeft:t-1"), port.calls)
        assertEquals(DropEvent.WindowOpened("t-1"), events.last())
    }

    @Test
    fun failedCreateNeverOpensWindow() = runBlocking {
        val port = FakePort().apply { failCreate = true }
        val events = mutableListOf<DropEvent>()
        val c = SourceDropCoordinator(this, port, "rx") { events += it }
        c.onTransition(GestureState.GRAB_CONFIRMING, GestureState.HOLDING, "p1")
        c.onTransition(GestureState.HOLDING, GestureState.TRACKING_LOST, "p1")
        c.awaitIdle()
        assertEquals(listOf("create:p1:rx"), port.calls)
        assertTrue(events.any { it is DropEvent.Failed && it.stage == DropEvent.Stage.CREATE })
    }

    @Test
    fun trackingLossWithoutHoldDoesNothing() = runBlocking {
        val port = FakePort()
        val c = SourceDropCoordinator(this, port, "rx") {}
        c.onTransition(GestureState.HAND_DETECTED, GestureState.TRACKING_LOST, null)
        c.awaitIdle()
        assertTrue(port.calls.isEmpty())
    }

    @Test
    fun userCancelWithdrawsHeldTransfer() = runBlocking {
        val port = FakePort()
        val events = mutableListOf<DropEvent>()
        val c = SourceDropCoordinator(this, port, "rx") { events += it }
        c.onTransition(GestureState.GRAB_CONFIRMING, GestureState.HOLDING, "p1")
        c.userCancel()
        c.awaitIdle()
        assertEquals(listOf("create:p1:rx", "cancel:t-1"), port.calls)
        assertEquals(DropEvent.Cancelled("t-1"), events.last())
    }

    @Test
    fun receiverReleaseClaimsOrReportsNothing() = runBlocking {
        val port = FakePort()
        val events = mutableListOf<DropEvent>()
        val r = ReceiverDropCoordinator(this, port) { events += it }
        r.onReleaseGesture()
        r.awaitIdle()
        port.releaseResult = null
        r.onReleaseGesture()
        r.awaitIdle()
        assertEquals(listOf(DropEvent.Received("t-1"), DropEvent.NothingToReceive), events)
    }

    @Test
    fun secondGestureWhileReleaseInFlightIsIgnored() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val port = FakePort().apply { releaseGate = gate }
        val r = ReceiverDropCoordinator(this, port) {}
        r.onReleaseGesture()
        yield()
        r.onReleaseGesture()
        gate.complete(Unit)
        r.awaitIdle()
        assertEquals(listOf("release"), port.calls)
    }
}
