package com.fastshare.app.gesture

/** A point in view coordinates, 0..1 across the camera preview (values outside 0..1 are off-screen). */
data class NormPoint(val x: Float, val y: Float)

/** Axis-aligned rectangle in 0..1 view coordinates. */
data class NormRect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    init {
        require(right >= left && bottom >= top) { "rect must not be inverted" }
    }

    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f

    fun contains(x: Float, y: Float, slop: Float = 0f): Boolean =
        x >= left - slop && x <= right + slop && y >= top - slop && y <= bottom + slop
}

/**
 * Maps upright camera coordinates (0..1, already rotated and mirrored by [CoordinateMapper])
 * to the coordinates of the preview view. The preview uses FILL_CENTER: the camera image is
 * scaled until it covers the view and the overflow is cropped equally on both sides, so a hand
 * near the camera edge can be off-screen. Both aspect ratios are width / height.
 * The aspects are volatile because the camera thread reads them while the UI thread sets them.
 */
class Viewport(cameraAspect: Float = 3f / 4f, viewAspect: Float = 3f / 4f) {
    @Volatile
    var cameraAspect: Float = cameraAspect

    @Volatile
    var viewAspect: Float = viewAspect

    fun map(x: Float, y: Float): NormPoint = fillCenter(x, y, cameraAspect, viewAspect)

    companion object {
        fun fillCenter(x: Float, y: Float, cameraAspect: Float, viewAspect: Float): NormPoint {
            if (cameraAspect <= 0f || viewAspect <= 0f) return NormPoint(x, y)
            return if (cameraAspect > viewAspect) {
                val visible = viewAspect / cameraAspect
                NormPoint((x - (1f - visible) / 2f) / visible, y)
            } else {
                val visible = cameraAspect / viewAspect
                NormPoint(x, (y - (1f - visible) / 2f) / visible)
            }
        }
    }
}

/** Which screen edge faces the paired phone. Chosen by the user; the default is the right edge. */
enum class ReceiverSide { LEFT, RIGHT, TOP }

object ReceiverZone {
    const val ID = "receiver-edge"
    const val DEFAULT_DEPTH = 0.2f

    fun rect(side: ReceiverSide, depth: Float = DEFAULT_DEPTH): NormRect {
        require(depth > 0f && depth <= 1f) { "depth must be in (0, 1]" }
        return when (side) {
            ReceiverSide.RIGHT -> NormRect(1f - depth, 0f, 1f + OVERSHOOT, 1f)
            ReceiverSide.LEFT -> NormRect(-OVERSHOOT, 0f, depth, 1f)
            ReceiverSide.TOP -> NormRect(0f, -OVERSHOOT, 1f, depth)
        }
    }

    // Beyond the edge counts too: swinging the hand off the screen toward the other phone.
    private const val OVERSHOOT = 0.5f
}

/**
 * Hit tester over the on-screen rectangles of the photo shelf. The UI replaces the rectangles
 * after each layout; the camera thread reads the immutable list through a volatile field.
 * The first entry that contains the point wins, so overlapping rectangles are stable.
 */
class RectHitTester(private val slop: Float = 0.02f) : HitTester {
    @Volatile
    private var entries: List<Pair<String, NormRect>> = emptyList()

    fun update(newEntries: List<Pair<String, NormRect>>) {
        entries = newEntries
    }

    override fun hit(x: Float, y: Float): String? {
        val current = entries
        for (i in current.indices) {
            if (current[i].second.contains(x, y, slop)) return current[i].first
        }
        return null
    }
}

/** Hit tester for one fixed rectangle, e.g. the receiver edge. */
class ZoneHitTester(private val id: String, private val rect: NormRect) : HitTester {
    override fun hit(x: Float, y: Float): String? = if (rect.contains(x, y)) id else null
}
