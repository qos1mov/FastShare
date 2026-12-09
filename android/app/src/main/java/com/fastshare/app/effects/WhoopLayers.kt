package com.fastshare.app.effects

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Layer transform of one drawn photo, in pixels and degrees. Translation stays fractional: rounding
 * it to whole pixels is what made a slowly carried photo step and shimmer.
 */
data class LayerTransform(
    val translationX: Float,
    val translationY: Float,
    val scaleX: Float,
    val scaleY: Float,
    val rotationZ: Float,
    val rotationX: Float,
    val rotationY: Float,
    val alpha: Float
) {
    companion object {
        val HIDDEN = LayerTransform(0f, 0f, 1f, 1f, 0f, 0f, 0f, 0f)
    }
}

/** Pre-allocated mutable transform buffer for zero-allocation graphicsLayer updates. */
class MutableLayerTransform {
    var translationX: Float = 0f
    var translationY: Float = 0f
    var scaleX: Float = 1f
    var scaleY: Float = 1f
    var rotationZ: Float = 0f
    var alpha: Float = 0f

    fun setHidden() {
        translationX = 0f
        translationY = 0f
        scaleX = 1f
        scaleY = 1f
        rotationZ = 0f
        alpha = 0f
    }
}

/** Pure mapping from a [WhoopFrame] / [MutableWhoopFrame] to graphicsLayer transforms. */
object WhoopLayers {
    /** Zero-allocation main layer transform. */
    fun writeMain(f: MutableWhoopFrame, w: Float, h: Float, sizePx: Float, density: Float, out: MutableLayerTransform) {
        if (!f.visible) {
            out.setHidden()
            return
        }
        val rad = f.directionDeg * PI.toFloat() / 180f
        val extra = f.stretch - 1f
        val thin = f.across
        val c = abs(cos(rad))
        val s = abs(sin(rad))
        out.translationX = f.x * w + f.handOffsetXDp * density - sizePx / 2f
        out.translationY = f.y * h + f.handOffsetYDp * density - sizePx / 2f
        out.scaleX = f.scale * (1f + extra * c) * (thin + (1f - thin) * c)
        out.scaleY = f.scale * (1f + extra * s) * (thin + (1f - thin) * s)
        out.rotationZ = f.rotationDeg
        out.alpha = f.alpha.coerceIn(0f, 1f)
    }

    /** Zero-allocation ghost layer transform. */
    fun writeGhost(f: MutableWhoopFrame, index: Int, w: Float, h: Float, sizePx: Float, density: Float, out: MutableLayerTransform) {
        if (!f.visible || index < 0 || index >= f.trailCount) {
            out.setHidden()
            return
        }
        val g = f.trail[index]
        out.translationX = g.x * w + f.handOffsetXDp * density - sizePx / 2f
        out.translationY = g.y * h + f.handOffsetYDp * density - sizePx / 2f
        out.scaleX = g.scale
        out.scaleY = g.scale
        out.rotationZ = 0f
        out.alpha = g.alpha.coerceIn(0f, 1f)
    }

    /** Pure immutable version for unit tests. */
    fun main(f: WhoopFrame, w: Float, h: Float, sizePx: Float, density: Float = 1f): LayerTransform {
        if (!f.visible) return LayerTransform.HIDDEN
        val rad = f.directionDeg * PI.toFloat() / 180f
        val extra = f.stretch - 1f
        val thin = f.across
        val c = abs(cos(rad))
        val s = abs(sin(rad))
        return LayerTransform(
            translationX = f.x * w + f.handOffsetXDp * density - sizePx / 2f,
            translationY = f.y * h + f.handOffsetYDp * density - sizePx / 2f,
            scaleX = f.scale * (1f + extra * c) * (thin + (1f - thin) * c),
            scaleY = f.scale * (1f + extra * s) * (thin + (1f - thin) * s),
            rotationZ = f.rotationDeg,
            rotationX = 0f,
            rotationY = 0f,
            alpha = f.alpha.coerceIn(0f, 1f)
        )
    }

    /** Pure immutable ghost version for unit tests. */
    fun ghost(f: WhoopFrame, index: Int, w: Float, h: Float, sizePx: Float, density: Float = 1f): LayerTransform {
        val g = (if (f.visible) f.trail.getOrNull(index) else null) ?: return LayerTransform.HIDDEN
        return LayerTransform(
            translationX = g.x * w + f.handOffsetXDp * density - sizePx / 2f,
            translationY = g.y * h + f.handOffsetYDp * density - sizePx / 2f,
            scaleX = g.scale,
            scaleY = g.scale,
            rotationZ = 0f,
            rotationX = 0f,
            rotationY = 0f,
            alpha = g.alpha.coerceIn(0f, 1f)
        )
    }
}
