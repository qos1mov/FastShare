package com.fastshare.app.camera

/**
 * Measures camera analysis rate and inference latency from real frames only.
 * Pure Kotlin so it is unit-testable; numbers are never invented or defaulted.
 */
class FrameStats(private val windowMs: Long = 2_000L, private val maxPending: Int = 64) {
    private val submitted = LinkedHashMap<Long, Long>()
    private val resultTimes = ArrayDeque<Long>()
    private var latencySumMs = 0L
    private var latencyCount = 0

    @Synchronized
    fun onSubmit(frameTs: Long, nowMs: Long) {
        submitted[frameTs] = nowMs
        while (submitted.size > maxPending) submitted.remove(submitted.keys.first())
    }

    @Synchronized
    fun onResult(frameTs: Long, nowMs: Long) {
        val start = submitted.remove(frameTs) ?: return
        latencySumMs += nowMs - start
        latencyCount++
        resultTimes.addLast(nowMs)
        while (resultTimes.isNotEmpty() && nowMs - resultTimes.first() > windowMs) resultTimes.removeFirst()
    }

    /** Results per second over the window, or null before two results exist. */
    @Synchronized
    fun fps(): Double? {
        if (resultTimes.size < 2) return null
        val span = resultTimes.last() - resultTimes.first()
        if (span <= 0L) return null
        return (resultTimes.size - 1) * 1000.0 / span
    }

    /** Mean submit-to-result latency in ms, or null before any result. */
    @Synchronized
    fun meanLatencyMs(): Double? = if (latencyCount == 0) null else latencySumMs.toDouble() / latencyCount

    @Synchronized
    fun reset() {
        submitted.clear()
        resultTimes.clear()
        latencySumMs = 0L
        latencyCount = 0
    }
}
