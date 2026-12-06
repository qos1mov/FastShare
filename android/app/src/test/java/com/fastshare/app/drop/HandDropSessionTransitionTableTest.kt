package com.fastshare.app.drop

import com.fastshare.app.gesture.GestureState
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/** Every (before, next) gesture state pair fed to the sender side of [HandDropSession]. */
class HandDropSessionTransitionTableTest {
    private class Port : DropPort {
        val calls = mutableListOf<String>()
        private var n = 0

        override suspend fun createHeld(photoId: String, receiverId: String): String {
            calls += "create:$photoId"
            n++
            return "t$n"
        }

        override suspend fun handLeft(transferId: String) {
            calls += "handLeft:$transferId"
        }

        override suspend fun cancel(transferId: String) {
            calls += "cancel:$transferId"
        }

        override suspend fun release(): String? {
            calls += "release"
            return null
        }
    }

    private fun held(s: GestureState): String? = if (s.carriesPhoto || s == GestureState.RELEASED) "7" else null

    private fun expected(before: GestureState, next: GestureState): List<String> = when {
        before == next -> emptyList()
        !before.carriesPhoto && next == GestureState.HOLDING -> listOf("create:7")
        before.carriesPhoto && (next == GestureState.TRACKING_LOST || next == GestureState.RELEASED) -> listOf("handLeft:t1")
        before.carriesPhoto && next == GestureState.CANCELLED -> listOf("cancel:t1")
        else -> emptyList()
    }

    @Test
    fun everySenderTransitionCallsThePortAndHapticsAsSpecified() = runBlocking {
        var cases = 0
        for (before in GestureState.values()) {
            for (next in GestureState.values()) {
                val port = Port()
                val haptics = mutableListOf<HapticCue>()
                val s = HandDropSession(this, port, { null }, { "x" }, {}, { haptics += it }, {}).also { it.receiverId = "r1" }
                if (before.carriesPhoto) {
                    s.onSenderState(GestureState.HOLDING, "7")
                    if (before != GestureState.HOLDING) s.onSenderState(before, "7")
                } else {
                    s.onSenderState(before, held(before))
                }
                s.awaitIdle()
                val mark = port.calls.size
                haptics.clear()
                s.onSenderState(next, held(next))
                s.awaitIdle()
                assertEquals("$before -> $next", expected(before, next), port.calls.drop(mark))
                assertEquals("haptic $before -> $next", HapticCues.forTransition(before, next), haptics.single())
                cases++
            }
        }
        assertEquals(100, cases)
    }

    @Test
    fun rapidRearmGivesTwoIndependentHeldTransfers() = runBlocking {
        val port = Port()
        val s = HandDropSession(this, port, { null }, { "x" }, {}, {}, {}).also { it.receiverId = "r1" }
        for (photo in listOf("7", "8")) {
            s.onSenderState(GestureState.HOLDING, photo)
            s.onSenderState(GestureState.NEAR_RECEIVER, photo)
            s.onSenderState(GestureState.RELEASED, photo)
            s.onSenderState(GestureState.IDLE, null)
        }
        s.awaitIdle()
        assertEquals(listOf("create:7", "handLeft:t1", "create:8", "handLeft:t2"), port.calls)
    }

    @Test
    fun aGrabWithoutReceiverNeverTouchesTheServer() = runBlocking {
        val port = Port()
        val statuses = mutableListOf<DropStatusKind>()
        val s = HandDropSession(this, port, { null }, { "x" }, { statuses += it }, {}, {})
        s.onSenderState(GestureState.HOLDING, "7")
        s.onSenderState(GestureState.RELEASED, "7")
        s.awaitIdle()
        assertEquals(emptyList<String>(), port.calls)
        assertEquals(DropStatusKind.NO_RECEIVER, statuses.first())
    }
}
