package com.fastshare.app.ui

import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fastshare.app.R

private const val SPLASH_MS = 1250
private val EaseOut = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
private val Overshoot = CubicBezierEasing(0.34f, 1.56f, 0.64f, 1f)

/** Fraction of [t] that lies inside [from]..[to], 0..1, shaped by [easing]. */
private fun seg(t: Float, from: Float, to: Float, easing: CubicBezierEasing): Float =
    easing.transform(((t - from) / (to - from)).coerceIn(0f, 1f))

/**
 * Cold-start brand animation drawn over the app while it loads: the hand rises, the photo
 * pops out of it, the name fades in, then everything lifts away. One progress value drives
 * every layer inside graphicsLayer lambdas, so the animation never recomposes.
 */
@Composable
fun BrandSplash(onFinished: () -> Unit) {
    val context = LocalContext.current
    val animationsOff = remember {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        if (animationsOff) {
            onFinished()
        } else {
            progress.animateTo(1f, tween(SPLASH_MS, easing = LinearEasing))
            onFinished()
        }
    }
    if (animationsOff) return

    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer { alpha = 1f - seg(progress.value, 0.86f, 1f, EaseOut) }
            .background(Color.Black)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier.graphicsLayer {
                val lift = seg(progress.value, 0.86f, 1f, EaseOut)
                scaleX = 1f + 0.06f * lift
                scaleY = scaleX
            },
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(modifier = Modifier.size(width = 240.dp, height = 233.dp)) {
                Image(
                    painter = painterResource(R.drawable.logo_hand),
                    contentDescription = null,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val p = seg(progress.value, 0f, 0.3f, EaseOut)
                            alpha = p
                            translationY = (1f - p) * 36.dp.toPx()
                        }
                )
                Image(
                    painter = painterResource(R.drawable.logo_photo),
                    contentDescription = null,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val p = seg(progress.value, 0.14f, 0.56f, Overshoot)
                            alpha = seg(progress.value, 0.14f, 0.3f, EaseOut)
                            translationY = (1f - p) * 70.dp.toPx()
                            rotationZ = (1f - p) * -14f
                            scaleX = 0.78f + 0.22f * p
                            scaleY = scaleX
                        }
                )
            }
            Text(
                text = buildAnnotatedString {
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append("Fast") }
                    withStyle(SpanStyle(fontWeight = FontWeight.Normal)) { append("Share") }
                },
                fontSize = 40.sp,
                color = Color(0xFFF5F5F5),
                letterSpacing = 0.5.sp,
                modifier = Modifier
                    .width(240.dp)
                    .graphicsLayer {
                        val p = seg(progress.value, 0.5f, 0.78f, EaseOut)
                        alpha = p
                        translationY = (1f - p) * 14.dp.toPx()
                    },
                textAlign = TextAlign.Center
            )
        }
    }
}
