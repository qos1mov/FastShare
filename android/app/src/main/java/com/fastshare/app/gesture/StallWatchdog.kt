package com.fastshare.app.gesture

/**
 * Detects a camera that stopped delivering results, so a held photo still times out
 * (GestureStateMachine only advances on events). Pure Kotlin; the caller passes its clock.
 * The tick timestamp is expressed in the observation clock (last frame timestamp plus the
 * wall time elapsed since it arrived), so it never runs ahead of the camera by more than the
 * real stall. A frame that arrives after the tick finds the machine terminal and is dropped.
 */
class StallWatchdog(private val timeoutMs: Long = GestureConfig().trackingLostTimeoutMs) {
    init {
        require(timeoutMs > 0L) { "timeoutMs must be > 0" }
    }

    private var lastFrameTs: Long? = null
    private var lastFrameAtMs = 0L

    fun onObservation(frameTimestampMs: Long, nowMs: Long) {
        lastFrameTs = frameTimestampMs
        lastFrameAtMs = nowMs
    }

    /** The timestamp to feed to GestureStateMachine.onTick, or null while frames still arrive. */
    fun tickTimestamp(nowMs: Long): Long? {
        val ts = lastFrameTs ?: return null
        val elapsed = nowMs - lastFrameAtMs
        return if (elapsed > timeoutMs) ts + elapsed else null
    }

    fun reset() {
        lastFrameTs = null
        lastFrameAtMs = 0L
    }
}
