package com.fastshare.app.effects

import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.DrawScope
import kotlin.math.roundToInt

/**
 * Pre-allocated stepped [BlurEffect] pool so animating background blur from 0..maxRadiusPx
 * allocates zero objects per display frame.
 */
class BackdropBlurPool(maxRadiusPx: Float, steps: Int = DEFAULT_STEPS) {
    private val effects: Array<RenderEffect?> = Array(steps.coerceAtLeast(2)) { i ->
        if (i == 0 || maxRadiusPx <= 0.5f) {
            null
        } else {
            val r = maxRadiusPx * (i.toFloat() / (steps.coerceAtLeast(2) - 1).toFloat())
            BlurEffect(r, r, TileMode.Clamp)
        }
    }

    fun forFraction(fraction: Float): RenderEffect? {
        val clamped = fraction.coerceIn(0f, 1f)
        val idx = (clamped * (effects.size - 1)).roundToInt().coerceIn(0, effects.lastIndex)
        return effects[idx]
    }

    private companion object {
        const val DEFAULT_STEPS = 10
    }
}

/**
 * Pre-compiled AGSL RuntimeShader + ShaderBrush for the grab and landing luminous ring.
 * Constructed once off the frame loop; [update] mutates only float uniforms with zero allocations.
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
class AgslRingBrush(private val color: Color) {
    private val shader: RuntimeShader = RuntimeShader(AGSL_RING_SHADER)
    val brush: ShaderBrush = ShaderBrush(shader)

    fun update(centerX: Float, centerY: Float, radius: Float, thickness: Float, alpha: Float) {
        shader.setFloatUniform("uCenter", centerX, centerY)
        shader.setFloatUniform("uRadius", radius)
        shader.setFloatUniform("uThickness", thickness)
        shader.setFloatUniform("uAlpha", alpha)
        shader.setFloatUniform("uColor", color.red, color.green, color.blue, 1f)
    }

    companion object {
        private const val AGSL_RING_SHADER = """
            uniform float2 uCenter;
            uniform float uRadius;
            uniform float uThickness;
            uniform float uAlpha;
            uniform half4 uColor;

            half4 main(float2 fragCoord) {
                float d = abs(length(fragCoord - uCenter) - uRadius);
                float t = max(1.0, uThickness);
                float halo = exp(-(d * d) / (t * t * 2.2));
                float core = smoothstep(t * 0.65, 0.0, d);
                float a = clamp((halo * 0.55 + core * 0.65) * uAlpha, 0.0, 1.0);
                return half4(uColor.rgb * a, a);
            }
        """
    }
}

/**
 * One-shot flag for warming the ring shader: the overlay draws it once, fully transparent, on its
 * first frame so the GPU pipeline is compiled before the grab instead of stalling the grab frame.
 */
class ShaderWarmup {
    var warmed: Boolean = false
        private set

    /** True exactly once, the first time it is asked. */
    fun shouldWarm(): Boolean {
        if (warmed) return false
        warmed = true
        return true
    }
}

/** Draws [ringBrush] once, fully transparent, so its AGSL pipeline compiles before the grab frame. */
fun DrawScope.warmRingShader(warmup: ShaderWarmup, ringBrush: Any?) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || ringBrush !is AgslRingBrush) return
    if (!warmup.shouldWarm()) return
    ringBrush.update(0f, 0f, 1f, 1f, 0f)
    drawCircle(brush = ringBrush.brush, radius = 1f, center = Offset.Zero)
}

/** Safely pre-compiles [AgslRingBrush] when API 33+ and [enabled]; returns null otherwise. */
fun createRingBrushOrNull(enabled: Boolean, color: Color): Any? {
    if (!enabled || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
    return runCatching { AgslRingBrush(color) }.getOrNull()
}
