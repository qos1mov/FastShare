package com.fastshare.app.gesture

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * Geometry of one hand in display coordinates: palm size (for scale), in-plane rotation (wrist to
 * middle-finger base, 0 when upright, positive clockwise) and tilt out of the screen from the
 * landmark depths (positive when the right or the top side of the palm is farther away).
 */
data class HandPose(val palmSize: Double, val rotationDeg: Double, val tiltXDeg: Double, val tiltYDeg: Double)

object HandPoseMath {
    const val MIN_SCALE = 0.4
    const val MAX_SCALE = 2.2
    const val MAX_TILT_DEG = 30.0
    private const val WRIST = 0
    private const val INDEX_MCP = 5
    private const val MIDDLE_MCP = 9
    private const val PINKY_MCP = 17
    private const val EPS = 1e-6
    private val MIN_LOG = ln(MIN_SCALE)
    private val MAX_LOG = ln(MAX_SCALE)

    private fun deg(rad: Double): Double = rad * 180.0 / PI

    /** Natural log of the palm size relative to [reference]; 0 when either size is unusable. */
    fun logScale(palmSize: Double, reference: Double): Double = if (palmSize <= EPS || reference <= EPS) 0.0 else ln(palmSize / reference)

    /** Photo scale for a log palm ratio, clamped to [MIN_SCALE]..[MAX_SCALE]. */
    fun scaleOf(logScale: Double): Double = exp(logScale.coerceIn(MIN_LOG, MAX_LOG))

    /** [next] moved by whole turns so it is within 180 degrees of [previous] (no jump at +-180). */
    fun unwrap(previous: Double?, next: Double): Double {
        if (previous == null) return next
        var v = next
        while (v - previous > 180.0) v -= 360.0
        while (v - previous < -180.0) v += 360.0
        return v
    }

    fun from(landmarks: List<Landmark>, rotationDegrees: Int, mirror: Boolean): HandPose {
        require(landmarks.size == HandFrame.LANDMARK_COUNT) { "expected ${HandFrame.LANDMARK_COUNT} landmarks" }
        fun display(i: Int): Landmark {
            val (x, y) = CoordinateMapper.toDisplay(landmarks[i].x, landmarks[i].y, rotationDegrees, mirror)
            return Landmark(x, y, landmarks[i].z)
        }
        val wrist = display(WRIST)
        val middle = display(MIDDLE_MCP)
        val index = display(INDEX_MCP)
        val pinky = display(PINKY_MCP)
        val length = dist(wrist, middle)
        val width = dist(index, pinky)
        val rotation = if (length <= EPS) 0.0 else deg(atan2(middle.x - wrist.x, wrist.y - middle.y))
        val (right, left) = if (index.x >= pinky.x) index to pinky else pinky to index
        val (top, bottom) = if (middle.y <= wrist.y) middle to wrist else wrist to middle
        val tiltY = if (width <= EPS) 0.0 else deg(atan2(right.z - left.z, width))
        val tiltX = if (length <= EPS) 0.0 else deg(atan2(top.z - bottom.z, length))
        return HandPose(
            palmSize = (length + width) / 2.0,
            rotationDeg = rotation,
            tiltXDeg = tiltX.coerceIn(-MAX_TILT_DEG, MAX_TILT_DEG),
            tiltYDeg = tiltY.coerceIn(-MAX_TILT_DEG, MAX_TILT_DEG)
        )
    }

    private fun dist(a: Landmark, b: Landmark): Double {
        val dx = a.x - b.x
        val dy = a.y - b.y
        return sqrt(dx * dx + dy * dy)
    }
}

/** One filtered, latency-compensated pose sample; [logPalmSize] is ln of the palm size. */
data class HandPoseSample(
    val x: Float,
    val y: Float,
    val logPalmSize: Float,
    val rotationDeg: Float,
    val tiltXDeg: Float,
    val tiltYDeg: Float
)

/**
 * Filters every pose channel with a [OneEuroFilter] and predicts position, size and rotation
 * [leadMs] ahead (at most 50 ms) to hide camera latency. Size is filtered in log space so growing
 * and shrinking feel symmetric. Reset when the hand is lost.
 */
class HandPoseTracker(
    positionFilter: () -> OneEuroFilter = { OneEuroFilter(minCutoffHz = 1.2, beta = POSITION_BETA) },
    shapeFilter: () -> OneEuroFilter = { OneEuroFilter(minCutoffHz = 1.0, beta = 0.3) }
) {
    private val fx = positionFilter()
    private val fy = positionFilter()
    private val fSize = shapeFilter()
    private val fRot = shapeFilter()
    private val fTiltX = shapeFilter()
    private val fTiltY = shapeFilter()
    private var lastRotation: Double? = null

    fun reset() {
        listOf(fx, fy, fSize, fRot, fTiltX, fTiltY).forEach { it.reset() }
        lastRotation = null
    }

    fun update(pose: HandPose, centerX: Double, centerY: Double, timeMs: Long, leadMs: Long): HandPoseSample {
        val rotation = HandPoseMath.unwrap(lastRotation, pose.rotationDeg)
        lastRotation = rotation
        val logSize = ln(pose.palmSize.coerceAtLeast(1e-6))
        fun OneEuroFilter.ahead(v: Double, minSpeed: Double): Double =
            OneEuroFilter.predictGated(filter(v, timeMs), velocityPerSec, leadMs, minSpeed)
        return HandPoseSample(
            x = fx.ahead(centerX, LEAD_MIN_POSITION_SPEED).toFloat(),
            y = fy.ahead(centerY, LEAD_MIN_POSITION_SPEED).toFloat(),
            logPalmSize = fSize.ahead(logSize, LEAD_MIN_LOG_SIZE_SPEED).toFloat(),
            rotationDeg = fRot.ahead(rotation, LEAD_MIN_ROTATION_SPEED).toFloat(),
            tiltXDeg = fTiltX.filter(pose.tiltXDeg, timeMs).toFloat(),
            tiltYDeg = fTiltY.filter(pose.tiltYDeg, timeMs).toFloat()
        )
    }

    internal companion object {
        /** Speed sensitivity of the position cutoff: 4.0 opened the filter on mere landmark noise. */
        const val POSITION_BETA = 2.0

        /** Below these filtered speeds (per second) the pose is not predicted ahead at all. */
        const val LEAD_MIN_POSITION_SPEED = 0.15
        const val LEAD_MIN_LOG_SIZE_SPEED = 0.3
        const val LEAD_MIN_ROTATION_SPEED = 20.0
    }
}
