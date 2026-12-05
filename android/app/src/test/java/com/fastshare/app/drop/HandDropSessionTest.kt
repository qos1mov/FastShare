package com.fastshare.app.drop

import com.fastshare.app.gesture.GestureState
import com.fastshare.app.gesture.HandObservation
import com.fastshare.app.network.ReleaseResponse
import com.fastshare.app.network.TransferView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HandDropSessionTest {
    private class Port(var releaseId: String? = "t1") : DropPort {
        val calls = mutableListOf<String>()

        override suspend fun createHeld(photoId: String, receiverId: String): String {
            calls += "create:$photoId"
            return "t1"
        }

        override suspend fun handLeft(transferId: String) {
            calls += "handLeft"
        }

        override suspend fun cancel(transferId: String) {
            calls += "cancel"
        }

        override suspend fun release(): String? {
            calls += "release"
            return releaseId
        }
    }

    private val claim = ReleaseResponse(
        TransferView("t1", "a", "b", "p.png", "image/png", 1L, "00", "ready", "x", "y"),
        "g",
        "z"
    )
    private val statuses = mutableListOf<DropStatusKind>()
    private val haptics = mutableListOf<HapticCue>()
    private val saved = mutableListOf<String>()
    private var saveCalls = 0

    private fun session(scope: CoroutineScope, port: Port, claimOnce: Boolean = true): HandDropSession {
        var available: ReleaseResponse? = claim
        return HandDropSession(
            scope = scope,
            port = port,
            takeClaim = { if (claimOnce) available.also { available = null } else claim },
            save = {
                saveCalls++
                "content://media/1"
            },
            onStatus = { statuses += it },
            onHaptic = { if (it != HapticCue.NONE) haptics += it },
            onSaved = { saved += it }
        )
    }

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

    @Test
    fun grabCreatesOneHeldTransferEvenWhenTheStateFlaps() = runBlocking {
        val port = Port()
        val s = session(this, port).also { it.receiverId = "r1" }
        s.onSenderState(GestureState.HOLDING, "7")
        s.onSenderState(GestureState.NEAR_RECEIVER, "7")
        s.onSenderState(GestureState.HOLDING, "7")
        s.awaitIdle()
        assertEquals(1, port.calls.count { it.startsWith("create") })
        assertEquals(listOf(HapticCue.GRAB), haptics)
    }

    @Test
    fun releaseOpensTheWindowOnceAndPlaysTheReleaseCue() = runBlocking {
        val port = Port()
        val s = session(this, port).also { it.receiverId = "r1" }
        s.onSenderState(GestureState.HOLDING, "7")
        s.onSenderState(GestureState.RELEASE_CONFIRMING, "7")
        s.onSenderState(GestureState.RELEASED, "7")
        s.awaitIdle()
        assertEquals(listOf("create:7", "handLeft"), port.calls)
        assertTrue(DropStatusKind.WINDOW_OPEN in statuses)
        assertEquals(listOf(HapticCue.GRAB, HapticCue.RELEASE), haptics)
    }

    @Test
    fun grabWithoutAPairedReceiverSendsNothingAndSaysSo() = runBlocking {
        val port = Port()
        val s = session(this, port)
        s.onSenderState(GestureState.HOLDING, "7")
        s.awaitIdle()
        assertTrue(port.calls.isEmpty())
        assertEquals(listOf(DropStatusKind.NO_RECEIVER), statuses)
    }

    @Test
    fun directCancelWhileCarryingWithdrawsTheTransfer() = runBlocking {
        val port = Port()
        val s = session(this, port).also { it.receiverId = "r1" }
        s.onSenderState(GestureState.HOLDING, "7")
        s.onSenderState(GestureState.CANCELLED, null)
        s.awaitIdle()
        assertEquals(listOf("create:7", "cancel"), port.calls)
        assertEquals(listOf(HapticCue.GRAB, HapticCue.CANCEL), haptics)
    }

    @Test
    fun modeOffWhileCarryingWithdrawsTheTransfer() = runBlocking {
        val port = Port()
        val s = session(this, port).also { it.receiverId = "r1" }
        s.onSenderState(GestureState.HOLDING, "7")
        s.cancelHeld()
        s.awaitIdle()
        assertEquals(listOf("create:7", "cancel"), port.calls)
    }

    @Test
    fun receiverReleaseGestureClaimsOnceAndSavesOnce() = runBlocking {
        val port = Port()
        val s = session(this, port)
        var t = 0L
        repeat(4) { s.onReceiverObservation(obs(t, 0f, 0.9f)).also { t += 33 } }
        repeat(8) { s.onReceiverObservation(obs(t, 0.9f, 0f)).also { t += 33 } }
        s.awaitIdle()
        assertEquals(1, port.calls.count { it == "release" })
        assertEquals(1, saveCalls)
        assertEquals(listOf("content://media/1"), saved)
        assertTrue(DropStatusKind.SAVED in statuses)
    }

    @Test
    fun nothingToReceiveSavesNothing() = runBlocking {
        val port = Port(releaseId = null)
        val s = session(this, port)
        var t = 0L
        repeat(4) { s.onReceiverObservation(obs(t, 0f, 0.9f)).also { t += 33 } }
        repeat(4) { s.onReceiverObservation(obs(t, 0.9f, 0f)).also { t += 33 } }
        s.awaitIdle()
        assertEquals(0, saveCalls)
        assertEquals(listOf(DropStatusKind.NOTHING_TO_RECEIVE), statuses)
    }

    @Test
    fun aSecondReleaseWithinTheCooldownDoesNotClaimAgain() = runBlocking {
        val port = Port()
        val s = session(this, port, claimOnce = false)
        var t = 0L
        repeat(2) {
            repeat(4) { s.onReceiverObservation(obs(t, 0f, 0.9f)).also { t += 33 } }
            repeat(4) { s.onReceiverObservation(obs(t, 0.9f, 0f)).also { t += 33 } }
        }
        s.awaitIdle()
        assertEquals(1, port.calls.count { it == "release" })
    }

    @Test
    fun aSecondGrabAfterAReleaseCreatesANewHeldTransfer() = runBlocking {
        val port = Port()
        val s = session(this, port).also { it.receiverId = "r1" }
        s.onSenderState(GestureState.HOLDING, "7")
        s.onSenderState(GestureState.RELEASED, "7")
        s.onSenderState(GestureState.HAND_DETECTED, null)
        s.onSenderState(GestureState.HOLDING, "8")
        s.awaitIdle()
        assertEquals(listOf("create:7", "create:8"), port.calls.filter { it.startsWith("create") })
        assertTrue("handLeft" in port.calls)
    }
}
