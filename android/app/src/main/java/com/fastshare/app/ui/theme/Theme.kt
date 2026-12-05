package com.fastshare.app.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/** TIMELESS v1.0 tokens. The app has one dark appearance; colour is reserved for meaning. */
object Timeless {
    val Background = Color(0xFF000000)
    val Secondary = Color(0xFF080808)
    val Elevated = Color(0xFF101010)
    val Border = Color(0xFF222222)
    val BorderSubtle = Color(0xFF181818)
    val TextPrimary = Color(0xFFF5F5F5)
    val TextSecondary = Color(0xFFA0A0A0)

    /** Boundaries of interactive controls; too dim for body text on black. */
    val TextMuted = Color(0xFF737373)

    val Success = Color(0xFF6FAE84)
    val Warning = Color(0xFFC9A45C)
    val Error = Color(0xFFD9776B)
    val Info = Color(0xFF7FA6D6)
}

private val ColorScheme = darkColorScheme(
    primary = Timeless.TextPrimary,
    onPrimary = Timeless.Background,
    primaryContainer = Timeless.Border,
    onPrimaryContainer = Timeless.TextPrimary,
    inversePrimary = Timeless.Background,
    secondary = Timeless.TextSecondary,
    onSecondary = Timeless.Background,
    secondaryContainer = Timeless.Border,
    onSecondaryContainer = Timeless.TextPrimary,
    tertiary = Timeless.Info,
    onTertiary = Timeless.Background,
    tertiaryContainer = Timeless.Elevated,
    onTertiaryContainer = Timeless.TextPrimary,
    background = Timeless.Background,
    onBackground = Timeless.TextPrimary,
    surface = Timeless.Background,
    onSurface = Timeless.TextPrimary,
    surfaceVariant = Timeless.Elevated,
    onSurfaceVariant = Timeless.TextSecondary,
    surfaceTint = Color.Transparent,
    inverseSurface = Timeless.TextPrimary,
    inverseOnSurface = Timeless.Background,
    error = Timeless.Error,
    onError = Timeless.Background,
    errorContainer = Timeless.Elevated,
    onErrorContainer = Timeless.Error,
    outline = Timeless.TextMuted,
    outlineVariant = Timeless.Border,
    scrim = Timeless.Background,
    surfaceBright = Timeless.Border,
    surfaceDim = Timeless.Background,
    surfaceContainerLowest = Timeless.Background,
    surfaceContainerLow = Timeless.Secondary,
    surfaceContainer = Timeless.Secondary,
    surfaceContainerHigh = Timeless.Elevated,
    surfaceContainerHighest = Timeless.Elevated
)

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(4.dp),
    medium = RoundedCornerShape(8.dp),
    large = RoundedCornerShape(8.dp),
    extraLarge = RoundedCornerShape(8.dp)
)

@Composable
fun FastShareTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = ColorScheme,
        typography = Typography,
        shapes = AppShapes,
        content = content
    )
}
