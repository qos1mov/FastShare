package com.fastshare.app.gesture

/**
 * Maps a point from the camera buffer's normalized coordinates to upright display
 * coordinates. rotationDegrees is CameraX imageInfo.rotationDegrees (clockwise
 * rotation needed to make the buffer upright); mirror is true for the front camera.
 */
object CoordinateMapper {
    fun toDisplay(x: Double, y: Double, rotationDegrees: Int, mirror: Boolean): Pair<Double, Double> {
        val (rx, ry) = when (((rotationDegrees % 360) + 360) % 360) {
            0 -> x to y
            90 -> (1.0 - y) to x
            180 -> (1.0 - x) to (1.0 - y)
            270 -> y to (1.0 - x)
            else -> throw IllegalArgumentException("rotation must be a multiple of 90, got $rotationDegrees")
        }
        return (if (mirror) 1.0 - rx else rx) to ry
    }
}

/** Returns the id of the photo or receiver under a display point (0..1 coordinates), or null. */
fun interface HitTester {
    fun hit(x: Float, y: Float): String?
}

/**
 * Turns detected hands into [HandObservation] values for [GestureStateMachine].
 * The palm position is smoothed here with an EMA (not by UI animation), so the
 * held thumbnail follows the hand without jitter. Pure Kotlin; no Android types.
 */
class HandObservationMapper(
    private val photoHit: HitTester = HitTester { _, _ -> null },
    private val receiverHit: HitTester = HitTester { _, _ -> null },
    private val centerSmoothing: Double = 0.5,
    private val viewport: Viewport = Viewport(),
    private val poseTracker: HandPoseTracker = HandPoseTracker()
) {
    init {
        require(centerSmoothing > 0.0 && centerSmoothing <= 1.0) { "centerSmoothing must be in (0, 1]" }
    }

    private var cx: Double? = null
    private var cy: Double? = null

    fun reset() {
        cx = null
        cy = null
        poseTracker.reset()
    }

    fun noHand(timestampMs: Long): HandObservation {
        reset()
        return HandObservation(
            timestampMs = timestampMs,
            isHandPresent = false,
            confidence = 0f,
            openPalmScore = 0f,
            closedFistScore = 0f,
            fingerCountEstimate = 0,
            handCenterX = 0f,
            handCenterY = 0f
        )
    }

    /** [leadMs] is the measured camera latency; the pose is predicted that far ahead (at most 50 ms). */
    fun map(frame: HandFrame, rotationDegrees: Int, mirror: Boolean, leadMs: Long = 0L): HandObservation {
        val f = HandFeatures.from(frame)
        val (dx, dy) = CoordinateMapper.toDisplay(f.palmCenter.x, f.palmCenter.y, rotationDegrees, mirror)
        val sx = cx?.let { centerSmoothing * dx + (1 - centerSmoothing) * it } ?: dx
        val sy = cy?.let { centerSmoothing * dy + (1 - centerSmoothing) * it } ?: dy
        cx = sx
        cy = sy
        val raw = HandPoseMath.from(frame.landmarks, rotationDegrees, mirror)
        val tracked = poseTracker.update(raw, dx, dy, frame.timestampMs, leadMs)
        val poseView = viewport.map(tracked.x, tracked.y)
        val fingers = listOf(f.indexExtension, f.middleExtension, f.ringExtension, f.pinkyExtension).count { it >= 0.5 }
        // The preview crops the camera image (FILL_CENTER); everything downstream uses view coordinates.
        val view = viewport.map(sx.toFloat(), sy.toFloat())
        val x = view.x
        val y = view.y
        return HandObservation(
            timestampMs = frame.timestampMs,
            isHandPresent = true,
            confidence = frame.score.toFloat(),
            openPalmScore = f.openness.toFloat(),
            closedFistScore = (1.0 - f.openness).toFloat(),
            fingerCountEstimate = fingers,
            handCenterX = x,
            handCenterY = y,
            nearPhotoId = photoHit.hit(x, y),
            nearReceiverId = receiverHit.hit(x, y),
            pose = tracked.copy(x = poseView.x, y = poseView.y)
        )
    }
}
