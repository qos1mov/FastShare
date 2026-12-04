package com.fastshare.app.gesture

import kotlin.math.sqrt

/** One MediaPipe landmark in normalized image coordinates. */
data class Landmark(val x: Double, val y: Double, val z: Double = 0.0)

/** One detected hand in one camera frame. Pure data; no Android or MediaPipe types. */
data class HandFrame(val landmarks: List<Landmark>, val score: Double, val timestampMs: Long) {
    init {
        require(landmarks.size == LANDMARK_COUNT) { "expected $LANDMARK_COUNT landmarks, got ${landmarks.size}" }
    }

    companion object {
        const val LANDMARK_COUNT = 21
    }
}

enum class HandGesture { NONE, OPEN_PALM, FIST, PINCH }

/** Geometry derived from one frame. Extension is 0 (curled) to 1 (straight) per finger. */
data class HandFeatures(
    val indexExtension: Double,
    val middleExtension: Double,
    val ringExtension: Double,
    val pinkyExtension: Double,
    /** Thumb tip to index tip distance divided by palm size. */
    val pinchRatio: Double,
    val palmCenter: Landmark
) {
    val openness: Double get() = (indexExtension + middleExtension + ringExtension + pinkyExtension) / 4.0

    companion object {
        private const val WRIST = 0
        private const val THUMB_TIP = 4
        private const val INDEX_TIP = 8
        private const val MIDDLE_MCP = 9
        private val PALM = intArrayOf(0, 5, 9, 13, 17)

        private fun dist(a: Landmark, b: Landmark): Double {
            val dx = a.x - b.x
            val dy = a.y - b.y
            return sqrt(dx * dx + dy * dy)
        }

        /** Tip-to-wrist over pip-to-wrist: straight fingers reach further than their middle joint. */
        private fun extension(l: List<Landmark>, pip: Int, tip: Int): Double {
            val base = dist(l[WRIST], l[pip])
            if (base <= 1e-6) return 0.0
            val ratio = dist(l[WRIST], l[tip]) / base
            return ((ratio - 0.9) / 0.5).coerceIn(0.0, 1.0)
        }

        fun from(frame: HandFrame): HandFeatures {
            val l = frame.landmarks
            val palmSize = dist(l[WRIST], l[MIDDLE_MCP]).coerceAtLeast(1e-6)
            val cx = PALM.sumOf { l[it].x } / PALM.size
            val cy = PALM.sumOf { l[it].y } / PALM.size
            val cz = PALM.sumOf { l[it].z } / PALM.size
            return HandFeatures(
                indexExtension = extension(l, 6, 8),
                middleExtension = extension(l, 10, 12),
                ringExtension = extension(l, 14, 16),
                pinkyExtension = extension(l, 18, 20),
                pinchRatio = dist(l[THUMB_TIP], l[INDEX_TIP]) / palmSize,
                palmCenter = Landmark(cx, cy, cz)
            )
        }
    }
}

data class ClassifierConfig(
    val minScore: Double = 0.6,
    val smoothing: Double = 0.5,
    val openEnter: Double = 0.7,
    val openExit: Double = 0.55,
    val fistEnter: Double = 0.25,
    val fistExit: Double = 0.4,
    val pinchEnter: Double = 0.25,
    val pinchExit: Double = 0.35,
    val minStableFrames: Int = 3
)

/**
 * Turns hand frames into a stable gesture label.
 * - Low confidence or no hand gives NONE at once and clears history (never a guess).
 * - Openness is smoothed with an EMA; labels use separate enter and exit thresholds.
 * - A new label is emitted only after minStableFrames consecutive frames agree.
 * - Duplicate and backwards timestamps are ignored.
 */
class GestureClassifier(private val config: ClassifierConfig = ClassifierConfig()) {
    var current: HandGesture = HandGesture.NONE
        private set
    private var smoothed: Double? = null
    private var pending: HandGesture = HandGesture.NONE
    private var pendingCount = 0
    private var lastTimestampMs: Long? = null

    fun reset() {
        current = HandGesture.NONE
        smoothed = null
        pending = HandGesture.NONE
        pendingCount = 0
        lastTimestampMs = null
    }

    /** Call when the detector reports no hand in a frame. */
    fun onNoHand(timestampMs: Long): HandGesture {
        if (!accept(timestampMs)) return current
        clearHistory()
        return current
    }

    fun onFrame(frame: HandFrame): HandGesture {
        if (!accept(frame.timestampMs)) return current
        if (frame.score < config.minScore) {
            clearHistory()
            return current
        }
        val f = HandFeatures.from(frame)
        val s = smoothed?.let { config.smoothing * f.openness + (1 - config.smoothing) * it } ?: f.openness
        smoothed = s
        val candidate = candidate(s, f.pinchRatio)
        if (candidate == pending) {
            pendingCount++
        } else {
            pending = candidate
            pendingCount = 1
        }
        if (pendingCount >= config.minStableFrames) current = pending
        return current
    }

    private fun accept(ts: Long): Boolean {
        val last = lastTimestampMs
        if (last != null && ts <= last) return false
        lastTimestampMs = ts
        return true
    }

    private fun clearHistory() {
        current = HandGesture.NONE
        smoothed = null
        pending = HandGesture.NONE
        pendingCount = 0
    }

    private fun candidate(s: Double, pinch: Double): HandGesture {
        val inPinch = if (current == HandGesture.PINCH) pinch < config.pinchExit else pinch < config.pinchEnter
        if (inPinch) return HandGesture.PINCH
        return when {
            current == HandGesture.OPEN_PALM && s >= config.openExit -> HandGesture.OPEN_PALM
            current == HandGesture.FIST && s <= config.fistExit -> HandGesture.FIST
            s >= config.openEnter -> HandGesture.OPEN_PALM
            s <= config.fistEnter -> HandGesture.FIST
            else -> HandGesture.NONE
        }
    }
}
