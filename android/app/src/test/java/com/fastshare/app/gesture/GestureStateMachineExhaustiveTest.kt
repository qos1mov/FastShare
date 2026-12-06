package com.fastshare.app.gesture

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Every state x every event of [GestureStateMachine], each with its expected next state.
 * Time comes only from observation and tick timestamps (the fake clock); nothing sleeps.
 * One observation may take several legal hops (for example HOLDING -> NEAR_RECEIVER ->
 * RELEASE_CONFIRMING); every hop is checked by the machine's own transition table.
 */
class GestureStateMachineExhaustiveTest {
    private enum class Ev {
        CANCEL,
        MISSING_SHORT,
        MISSING_LONG,
        TICK_SHORT,
        TICK_LONG,
        DUPLICATE,
        BACKWARDS,
        OPEN_EMPTY,
        CLOSED_ON_PHOTO,
        OPEN_AT_RECEIVER
    }

    private fun obs(
        t: Long,
        present: Boolean = true,
        open: Float = 0f,
        closed: Float = 0f,
        photo: String? = null,
        receiver: String? = null
    ) = HandObservation(t, present, if (present) 0.9f else 0f, open, closed, 0, 0.5f, 0.5f, photo, receiver)

    private class Setup(val machine: GestureStateMachine, val lastMs: Long?)

    private fun reach(target: GestureState): Setup {
        val m = GestureStateMachine()
        var t = 0L
        fun hold() {
            repeat(4) {
                m.onObservation(obs(t, closed = 0.9f, photo = "p"))
                t += 33
            }
        }
        val last: Long? = when (target) {
            GestureState.IDLE -> null
            GestureState.HAND_DETECTED -> m.onObservation(obs(0, open = 0.9f)).let { 0L }
            GestureState.APPROACHING_PHOTO -> m.onObservation(obs(0, photo = "p")).let { 0L }
            GestureState.GRAB_CONFIRMING -> m.onObservation(obs(0, closed = 0.9f, photo = "p")).let { 0L }
            GestureState.HOLDING -> hold().let { t - 33 }
            GestureState.NEAR_RECEIVER -> {
                hold()
                m.onObservation(obs(t, closed = 0.9f, receiver = "edge"))
                t
            }
            GestureState.RELEASE_CONFIRMING -> {
                hold()
                m.onObservation(obs(t, open = 0.9f, receiver = "edge"))
                t
            }
            GestureState.RELEASED -> {
                hold()
                repeat(3) {
                    m.onObservation(obs(t, open = 0.9f, receiver = "edge"))
                    t += 33
                }
                t - 33
            }
            GestureState.CANCELLED -> {
                hold()
                m.onEvent(GestureEvent.Cancel)
                t - 33
            }
            GestureState.TRACKING_LOST -> {
                m.onObservation(obs(0, open = 0.9f))
                m.onObservation(obs(900, present = false))
                900L
            }
        }
        assertEquals("setup reaches $target", target, m.state)
        return Setup(m, last)
    }

    private fun apply(m: GestureStateMachine, last: Long?, ev: Ev): GestureState {
        val base = last ?: 0L
        return when (ev) {
            Ev.CANCEL -> m.onEvent(GestureEvent.Cancel)
            Ev.MISSING_SHORT -> m.onObservation(obs(base + 33, present = false))
            Ev.MISSING_LONG -> m.onObservation(obs(base + 1000, present = false))
            Ev.TICK_SHORT -> m.onTick(base + 33)
            Ev.TICK_LONG -> m.onTick(base + 1000)
            Ev.DUPLICATE -> m.onObservation(obs(base, present = false))
            Ev.BACKWARDS -> m.onObservation(obs(base - 1, present = false))
            Ev.OPEN_EMPTY -> m.onObservation(obs(base + 33, open = 0.9f))
            Ev.CLOSED_ON_PHOTO -> m.onObservation(obs(base + 33, closed = 0.9f, photo = "p"))
            Ev.OPEN_AT_RECEIVER -> m.onObservation(obs(base + 33, open = 0.9f, receiver = "edge"))
        }
    }

    private fun expected(from: GestureState, ev: Ev): GestureState {
        if (from.isTerminal) return from
        fun pick(vararg pairs: Pair<GestureState, GestureState>) = pairs.toMap()[from] ?: from
        return when (ev) {
            Ev.CANCEL -> if (from == GestureState.IDLE) from else GestureState.CANCELLED
            Ev.MISSING_SHORT, Ev.TICK_SHORT, Ev.DUPLICATE, Ev.BACKWARDS -> from
            Ev.MISSING_LONG, Ev.TICK_LONG -> when {
                from.carriesPhoto -> GestureState.CANCELLED
                from == GestureState.IDLE || from == GestureState.TRACKING_LOST -> from
                else -> GestureState.TRACKING_LOST
            }
            Ev.OPEN_EMPTY -> pick(
                GestureState.IDLE to GestureState.HAND_DETECTED,
                GestureState.TRACKING_LOST to GestureState.HAND_DETECTED,
                GestureState.GRAB_CONFIRMING to GestureState.APPROACHING_PHOTO,
                GestureState.RELEASE_CONFIRMING to GestureState.NEAR_RECEIVER
            )
            Ev.CLOSED_ON_PHOTO -> pick(
                GestureState.IDLE to GestureState.GRAB_CONFIRMING,
                GestureState.HAND_DETECTED to GestureState.GRAB_CONFIRMING,
                GestureState.TRACKING_LOST to GestureState.GRAB_CONFIRMING,
                GestureState.APPROACHING_PHOTO to GestureState.GRAB_CONFIRMING,
                GestureState.RELEASE_CONFIRMING to GestureState.NEAR_RECEIVER
            )
            Ev.OPEN_AT_RECEIVER -> pick(
                GestureState.IDLE to GestureState.HAND_DETECTED,
                GestureState.TRACKING_LOST to GestureState.HAND_DETECTED,
                GestureState.GRAB_CONFIRMING to GestureState.APPROACHING_PHOTO,
                GestureState.HOLDING to GestureState.RELEASE_CONFIRMING,
                GestureState.NEAR_RECEIVER to GestureState.RELEASE_CONFIRMING
            )
        }
    }

    private fun assertHeldInvariant(m: GestureStateMachine, context: String) {
        val carries = m.state.carriesPhoto || m.state == GestureState.RELEASED
        assertEquals("held photo iff carrying ($context, ${m.state})", carries, m.heldPhotoId() != null)
    }

    @Test
    fun everyStateTimesEveryEventGoesWhereTheTableSays() {
        var cases = 0
        for (from in GestureState.values()) {
            for (ev in Ev.values()) {
                val setup = reach(from)
                assertEquals("$from + $ev", expected(from, ev), apply(setup.machine, setup.lastMs, ev))
                assertHeldInvariant(setup.machine, "$from + $ev")
                cases++
            }
        }
        assertEquals(GestureState.values().size * Ev.values().size, cases)
    }

    @Test
    fun terminalStatesIgnoreEverythingButResetAndCountTheDrop() {
        for (from in listOf(GestureState.RELEASED, GestureState.CANCELLED)) {
            val setup = reach(from)
            val before = setup.machine.droppedFrameCount()
            setup.machine.onObservation(obs((setup.lastMs ?: 0L) + 33, closed = 0.9f, photo = "q"))
            assertEquals(from, setup.machine.state)
            assertEquals(before + 1, setup.machine.droppedFrameCount())
            assertEquals(DroppedFrameReason.TERMINAL_STATE, setup.machine.lastDropReason())
            setup.machine.reset()
            assertEquals(GestureState.IDLE, setup.machine.state)
        }
    }

    @Test
    fun aHeldPhotoSurvivesExactlyTheTrackingLostTimeout() {
        val setup = reach(GestureState.HOLDING)
        val last = requireNotNull(setup.lastMs)
        assertEquals(GestureState.HOLDING, setup.machine.onObservation(obs(last + 800, present = false)))
        assertEquals(GestureState.CANCELLED, setup.machine.onTick(last + 801))
        assertEquals(null, setup.machine.heldPhotoId())
    }

    @Test
    fun randomFramesNeverBreakTheTableOrTheHeldPhotoInvariant() {
        val rnd = Random(20261205)
        val m = GestureStateMachine()
        var t = 0L
        repeat(20_000) { i ->
            if (m.state.isTerminal && rnd.nextInt(4) == 0) m.reset()
            t += when (rnd.nextInt(10)) {
                0 -> 0L
                1 -> -5L
                2 -> 900L
                else -> 33L
            }
            // An illegal hop throws from the machine's own check(), which fails this test.
            when (rnd.nextInt(12)) {
                0 -> m.onEvent(GestureEvent.Cancel)
                1 -> m.onTick(t)
                else -> m.onObservation(
                    obs(
                        t,
                        present = rnd.nextInt(8) != 0,
                        open = rnd.nextFloat(),
                        closed = rnd.nextFloat(),
                        photo = listOf(null, "p", "q").random(rnd),
                        receiver = listOf(null, null, "edge", "other").random(rnd)
                    )
                )
            }
            assertHeldInvariant(m, "step $i")
        }
    }
}
