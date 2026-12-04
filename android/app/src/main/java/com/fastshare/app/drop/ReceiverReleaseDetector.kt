package com.fastshare.app.drop

/** Coarse hand pose fed to the receiver detector (mapped from the gesture classifier). */
enum class HandPose { OPEN, CLOSED, OTHER, NONE }

data class ReleaseDetectorConfig(
    val minClosedFrames: Int = 3,
    val minOpenFrames: Int = 3,
    val maxClosedToOpenGapMs: Long = 600L,
    val cooldownMs: Long = 2000L,
) {
    init {
        require(minClosedFrames >= 1 && minOpenFrames >= 1) { "frame counts must be >= 1" }
        require(maxClosedToOpenGapMs > 0 && cooldownMs >= 0) { "durations must be positive" }
    }
}

/**
 * Receiver-side release gesture: a confirmed closed hand followed by a confirmed open
 * hand within [ReleaseDetectorConfig.maxClosedToOpenGapMs]. Pure Kotlin.
 * - A missing hand disarms at once, so uncertain tracking never fires.
 * - Duplicate and backwards timestamps are ignored.
 * - After firing, a cooldown blocks a second release from the same motion.
 */
class ReceiverReleaseDetector(private val config: ReleaseDetectorConfig = ReleaseDetectorConfig()) {
    private var closedRun = 0
    private var openRun = 0
    private var armedAtMs: Long? = null
    private var lastTimestampMs: Long? = null
    private var lastFiredMs: Long? = null

    /** Returns true exactly on the frame that completes a release gesture. */
    fun onFrame(timestampMs: Long, pose: HandPose): Boolean {
        val previous = lastTimestampMs
        if (previous != null && timestampMs <= previous) return false
        lastTimestampMs = timestampMs

        val fired = lastFiredMs
        if (fired != null && timestampMs - fired < config.cooldownMs) {
            disarm()
            return false
        }

        when (pose) {
            HandPose.CLOSED -> {
                openRun = 0
                closedRun++
                if (closedRun >= config.minClosedFrames) armedAtMs = timestampMs
            }
            HandPose.OPEN -> {
                closedRun = 0
                val armed = armedAtMs ?: run {
                    openRun = 0
                    return false
                }
                if (openRun == 0 && timestampMs - armed > config.maxClosedToOpenGapMs) {
                    disarm()
                    return false
                }
                openRun++
                if (openRun >= config.minOpenFrames) {
                    lastFiredMs = timestampMs
                    disarm()
                    return true
                }
            }
            HandPose.OTHER -> {
                closedRun = 0
                openRun = 0
                val armed = armedAtMs
                if (armed != null && timestampMs - armed > config.maxClosedToOpenGapMs) armedAtMs = null
            }
            HandPose.NONE -> disarm()
        }
        return false
    }

    fun reset() {
        disarm()
        lastTimestampMs = null
        lastFiredMs = null
    }

    private fun disarm() {
        closedRun = 0
        openRun = 0
        armedAtMs = null
    }
}
