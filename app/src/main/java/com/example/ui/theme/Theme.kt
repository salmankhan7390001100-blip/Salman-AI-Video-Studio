package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val StudioDarkColorScheme = darkColorScheme(
    primary = StudioPurpleStart,
    onPrimary = StudioOnPrimary,
    primaryContainer = Color(0xFF2E1A5E),
    onPrimaryContainer = Color(0xFFE9D5FF),
    secondary = StudioPurpleEnd,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFF3B1D6E),
    onSecondaryContainer = Color(0xFFF3E8FF),
    tertiary = TrackOverlayColor,
    onTertiary = Color.White,
    background = StudioBg,
    onBackground = StudioTextPrimary,
    surface = StudioBg,
    onSurface = StudioTextPrimary,
    surfaceVariant = StudioSurface,
    onSurfaceVariant = StudioTextSecondary,
    surfaceContainerLowest = Color(0xFF0A0A12),
    surfaceContainerLow = StudioPanel,
    surfaceContainer = StudioSurface,
    surfaceContainerHigh = StudioSurfaceElevated,
    surfaceContainerHighest = Color(0xFF313152),
    outline = StudioBorder,
    outlineVariant = Color(0xFF252540),
    error = StudioError,
    onError = Color.White,
    errorContainer = Color(0xFF45121A),
    onErrorContainer = Color(0xFFFECACA)
)

private val StudioShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(24.dp)
)

@Composable
fun SalmanStudioTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = StudioDarkColorScheme,
        typography = StudioTypography,
        shapes = StudioShapes,
        content = content
    )
}
