package com.fastshare.app.effects

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.translate
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/** The one shape of a held or landing photo: the photo clip and its shadow use the same outline. */
val HeldPhotoShape: Shape = RoundedCornerShape(12.dp)

/**
 * Shadow under a held photo on every tier, in the photo's own rounded shape so no square shadow
 * corner shows past the rounded photo. The glass tiers only get a deeper shadow: the earlier
 * refracted 1.1x copy behind the photo doubled its edge, and a clean single edge reads better.
 */
@Composable
fun Modifier.glassSurface(tier: GlassTier, shape: Shape = HeldPhotoShape): Modifier {
    val shadow = GlassSupport.shadowDp(tier).dp
    return this.shadow(elevation = shadow, shape = shape, clip = false)
}

/**
 * [inner] drawn [inset] inside the bounds. A layer a little larger than its photo keeps a
 * transparent margin, so a turned photo is filtered against transparency (soft, anti-aliased edge)
 * instead of being cut at the layer border; the shadow still follows the photo exactly.
 */
class InsetShape(private val inset: Dp, private val inner: Shape) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val px = with(density) { inset.toPx() }
        val innerSize = Size((size.width - 2f * px).coerceAtLeast(0f), (size.height - 2f * px).coerceAtLeast(0f))
        val o = Offset(px, px)
        return when (val outline = inner.createOutline(innerSize, layoutDirection, density)) {
            is Outline.Rectangle -> Outline.Rectangle(outline.rect.translate(o))
            is Outline.Rounded -> Outline.Rounded(outline.roundRect.translate(o))
            is Outline.Generic -> Outline.Generic(Path().apply { addPath(outline.path, o) })
        }
    }
}
