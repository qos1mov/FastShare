package com.fastshare.app.drop

import com.fastshare.app.gesture.GestureConfig
import com.fastshare.app.gesture.GestureState
import com.fastshare.app.gesture.GestureStateMachine
import com.fastshare.app.gesture.HandObservation
import com.fastshare.app.gesture.StallWatchdog
import com.fastshare.app.network.ReleaseResponse
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * A stalled camera makes the screen's watchdog loop tick every poll. Once the machine is CANCELLED
 * every later tick returns CANCELLED again; the session must withdraw the transfer and buzz once.
 */
class StallCancelDedupeTest {
    private class Port : DropPort {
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
            return null
        }
    }

    private fun obs(t: Long) = HandObservation(t, true, 0.9f, 0.1f, 0.9f, 0, 0.5f, 0.5f, "7", null)

    @Test
    fun repeatedStallTicksWithdrawOnceAndBuzzOnce() = runBlocking {
        val port = Port()
        val cues = mutableListOf<HapticCue>()
        val statuses = mutableListOf<DropStatusKind>()
        val session = HandDropSession(
            scope = this,
            port = port,
            takeClaim = { _: String -> null as ReleaseResponse? },
            save = { "unused" },
            onStatus = { statuses += it },
            onHaptic = { cues += it },
            onSaved = {}
        ).also { it.receiverId = "r1" }
        val machine = GestureStateMachine()
        val watchdog = StallWatchdog(GestureConfig().trackingLostTimeoutMs)
        var t = 0L
        repeat(4) {
            val s = machine.onObservation(obs(t))
            watchdog.onObservation(t, nowMs = t)
            session.onSenderState(s, machine.heldPhotoId())
            t += 33
        }
        assertEquals(GestureState.HOLDING, machine.state)
        val last = t - 33
        var ticks = 0
        // Ten polls of a camera that delivers nothing, like the screen's 200 ms loop.
        for (i in 1..10) {
            val ts = watchdog.tickTimestamp(last + 800 + i * 200L) ?: continue
            ticks++
            val s = machine.onTick(ts)
            assertEquals(GestureState.CANCELLED, s)
            session.onSenderState(s, machine.heldPhotoId())
        }
        assertEquals(10, ticks)
        session.cancelHeld()
        session.awaitIdle()
        assertEquals(listOf("create:7", "cancel"), port.calls)
        assertEquals(listOf(HapticCue.PRIME, HapticCue.GRAB, HapticCue.CANCEL), cues.filter { it != HapticCue.NONE })
        assertEquals(1, cues.count { it == HapticCue.CANCEL })
        assertEquals(1, statuses.count { it == DropStatusKind.CANCELLED })
    }

    @Test
    fun cancelHeldAfterAReleaseWithdrawsNothing() = runBlocking {
        val port = Port()
        val statuses = mutableListOf<DropStatusKind>()
        val session = HandDropSession(
            scope = this,
            port = port,
            takeClaim = { _: String -> null as ReleaseResponse? },
            save = { "unused" },
            onStatus = { statuses += it },
            onHaptic = {},
            onSaved = {}
        ).also { it.receiverId = "r1" }
        session.onSenderState(GestureState.HOLDING, "7")
        session.onSenderState(GestureState.RELEASED, null)
        session.cancelHeld()
        session.cancelHeld()
        session.awaitIdle()
        assertEquals(listOf("create:7", "handLeft"), port.calls)
        assertEquals(0, statuses.count { it == DropStatusKind.CANCELLED })
    }
}
