package com.fold4llm.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val BgDark = Color(0xFF0B0F14)
val SurfaceDark = Color(0xFF131922)
val SurfaceVariantDark = Color(0xFF1B2430)
val AccentCyan = Color(0xFF38BDF8)
val AccentEmerald = Color(0xFF34D399)
val AccentAmber = Color(0xFFFBBF24)
val AccentRose = Color(0xFFFB7185)
val TextPrimary = Color(0xFFE6EDF3)
val TextSecondary = Color(0xFF94A3B8)

private val Fold4DarkScheme = darkColorScheme(
    primary = AccentCyan,
    onPrimary = Color(0xFF04131D),
    secondary = AccentEmerald,
    onSecondary = Color(0xFF041C13),
    tertiary = AccentAmber,
    background = BgDark,
    onBackground = TextPrimary,
    surface = SurfaceDark,
    onSurface = TextPrimary,
    surfaceVariant = SurfaceVariantDark,
    onSurfaceVariant = TextSecondary,
    error = AccentRose,
    onError = Color(0xFF2B060D)
)

@Composable
fun Fold4Theme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = Fold4DarkScheme,
        content = content
    )
}
