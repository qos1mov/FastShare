package com.fastshare.app.gesture

/**
 * Re-arms [GestureStateMachine] after a finished gesture (RELEASED or CANCELLED), states that only
 * [GestureStateMachine.reset] leaves. Without it a second gesture needs the mode to be toggled.
 * The machine is reset once the hand is gone, or once [delayMs] has passed and the hand is no
 * longer closed, so the fist that just finished a gesture cannot grab again at once.
 * Runs on the camera thread together with the machine. Pure Kotlin.
 */
class TerminalRearm(private val delayMs: Long = DEFAULT_DELAY_MS, private val config: GestureConfig = GestureConfig()) {
    init {
        require(delayMs >= 0L) { "delayMs must be >= 0" }
    }

    private var terminalSinceMs: Long? = null

    /** True when the caller should reset the machine before feeding [obs] to it. */
    fun shouldReset(state: GestureState, obs: HandObservation): Boolean {
        if (!state.isTerminal) {
            terminalSinceMs = null
            return false
        }
        val since = terminalSinceMs ?: obs.timestampMs.also { terminalSinceMs = it }
        val handGone = !obs.isHandPresent || obs.confidence < config.minConfidence
        val handOpen = obs.closedFistScore < config.grabClosedThreshold
        val ready = handGone || (obs.timestampMs - since >= delayMs && handOpen)
        if (ready) terminalSinceMs = null
        return ready
    }

    fun clear() {
        terminalSinceMs = null
    }

    companion object {
        const val DEFAULT_DELAY_MS = 600L
    }
}
