package com.fastshare.app.effects

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp

/**
 * AGSL source for the glass behind a held photo: the background is sampled with a small
 * refraction offset that falls off toward the edges, plus a soft top-left sheen. Android 13+ only.
 */
private const val GLASS_AGSL = """
    uniform shader content;
    uniform float2 size;
    uniform float strength;

    half4 main(float2 coord) {
        float2 uv = coord / size;
        float2 centred = uv - 0.5;
        // Refraction: stronger in the middle of the pane, nothing at the very edge.
        float falloff = 1.0 - smoothstep(0.25, 0.5, length(centred));
        float2 offset = centred * strength * falloff * size * 0.08;
        half4 base = content.eval(coord - offset);
        // Sheen across the top-left corner, the way light catches real glass.
        float sheen = clamp(1.0 - (uv.x + uv.y), 0.0, 1.0);
        return half4(base.rgb + half3(sheen * 0.10), base.a);
    }
"""

/**
 * Shadow under the held photo on every tier. The glass itself is [GlassBacked]: a RenderEffect on a
 * layer only changes that layer's own pixels, so it must never sit on the photo, or the photo itself
 * would be blurred or warped. The tiers of [GlassBacked]:
 *
 * - [GlassTier.AGSL] refracts the background with a RuntimeShader (Android 13+).
 * - [GlassTier.BLUR] blurs it with RenderEffect.createBlurEffect (Android 12).
 * - [GlassTier.PLAIN] adds no effect: older phones simply show the photo, nothing broken.
 *
 * Every tier keeps a shadow, so the photo reads as lifted even with no effect at all.
 */
@Composable
fun Modifier.glassSurface(tier: GlassTier, shape: Shape = RectangleShape): Modifier {
    val shadow = GlassSupport.shadowDp(tier).dp
    return this.shadow(elevation = shadow, shape = shape, clip = false)
}

/**
 * The glass pane: a slightly larger copy of [content] behind it, refracted (AGSL, 13+) or blurred
 * (12), while [content] itself is drawn on top untouched. [GlassTier.PLAIN] draws [content] only.
 */
@Composable
fun GlassBacked(tier: GlassTier, strength: Float = 1f, content: @Composable () -> Unit) {
    val blur = GlassSupport.blurRadiusDp(tier)
    val shader = remember(tier) {
        if (tier == GlassTier.AGSL && Build.VERSION.SDK_INT >= GlassSupport.MIN_SDK_AGSL) runtimeShaderOrNull() else null
    }
    // The SDK_INT comparisons are spelled out so lint can prove each effect is only called on a version that has it.
    val pane: Modifier? = when {
        shader != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> Modifier.agslGlass(shader, strength)
        blur > 0f && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> Modifier.blurGlass(blur)
        else -> null
    }
    Box {
        if (pane != null) {
            val backing = Modifier
                .matchParentSize()
                .graphicsLayer {
                    scaleX = PANE_SCALE
                    scaleY = PANE_SCALE
                    alpha = PANE_ALPHA
                }
                .then(pane)
            Box(backing) {
                content()
            }
        }
        content()
    }
}

private const val PANE_SCALE = 1.1f
private const val PANE_ALPHA = 0.75f

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun runtimeShaderOrNull(): RuntimeShader? = runCatching { RuntimeShader(GLASS_AGSL) }.getOrNull()

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun Modifier.agslGlass(shader: RuntimeShader, strength: Float): Modifier = this.graphicsLayer {
    shader.setFloatUniform("size", size.width, size.height)
    shader.setFloatUniform("strength", strength)
    renderEffect = RenderEffect
        .createRuntimeShaderEffect(shader, "content")
        .asComposeRenderEffect()
    clip = true
}

@RequiresApi(Build.VERSION_CODES.S)
private fun Modifier.blurGlass(radiusDp: Float): Modifier = this.graphicsLayer {
    val radius = radiusDp * density
    renderEffect = RenderEffect
        .createBlurEffect(radius, radius, Shader.TileMode.CLAMP)
        .asComposeRenderEffect()
    clip = true
}

/** Scrim under the sheen so a bright photo keeps its contrast on the glass tiers. */
val GlassScrim: Color = Color.Black.copy(alpha = 0.12f)
