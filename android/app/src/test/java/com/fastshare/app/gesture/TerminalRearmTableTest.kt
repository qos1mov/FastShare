package com.fastshare.app.gesture

import org.junit.Assert.assertEquals
import org.junit.Test

/** Every gesture state x hand presence x fist score x elapsed time for [TerminalRearm]. */
class TerminalRearmTableTest {
    private fun obs(t: Long, present: Boolean, closed: Float) =
        HandObservation(t, present, if (present) 0.9f else 0f, 1f - closed, closed, 0, 0.5f, 0.5f)

    @Test
    fun rearmFollowsTheRuleForEveryCombination() {
        val config = GestureConfig()
        var cases = 0
        for (state in GestureState.values()) {
            for (present in listOf(true, false)) {
                for (closed in listOf(0.1f, 0.54f, 0.55f, 0.9f)) {
                    for (dt in listOf(0L, 599L, 600L, 5000L)) {
                        val r = TerminalRearm(delayMs = 600)
                        assertEquals(false, r.shouldReset(state, obs(0, present = true, closed = 0.9f)))
                        val want = state.isTerminal && (!present || (dt >= 600 && closed < config.grabClosedThreshold))
                        assertEquals("$state present=$present closed=$closed dt=$dt", want, r.shouldReset(state, obs(dt, present, closed)))
                        cases++
                    }
                }
            }
        }
        assertEquals(GestureState.values().size * 2 * 4 * 4, cases)
    }

    @Test
    fun aLiveStateClearsTheTerminalAnchor() {
        val r = TerminalRearm(delayMs = 600)
        r.shouldReset(GestureState.RELEASED, obs(0, present = true, closed = 0.9f))
        r.shouldReset(GestureState.IDLE, obs(100, present = true, closed = 0.1f))
        assertEquals(false, r.shouldReset(GestureState.CANCELLED, obs(700, present = true, closed = 0.1f)))
        assertEquals(true, r.shouldReset(GestureState.CANCELLED, obs(1300, present = true, closed = 0.1f)))
    }
}
