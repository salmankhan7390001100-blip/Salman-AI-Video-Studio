package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val StudioLightColorScheme = lightColorScheme(
    primary = StudioNeon,
    onPrimary = StudioOnPrimary,
    primaryContainer = Color(0xFFD6F1FA),
    onPrimaryContainer = Color(0xFF004C66),
    secondary = StudioAccent,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFDBEAFE),
    onSecondaryContainer = Color(0xFF1E3A8A),
    tertiary = TrackTextColor,
    onTertiary = Color.White,
    background = StudioBg,
    onBackground = StudioTextPrimary,
    surface = StudioBg,
    onSurface = StudioTextPrimary,
    surfaceVariant = StudioSurface,
    onSurfaceVariant = StudioTextSecondary,
    surfaceContainerLowest = StudioBg,
    surfaceContainerLow = StudioPanel,
    surfaceContainer = StudioSurface,
    surfaceContainerHigh = StudioSurfaceElevated,
    surfaceContainerHighest = Color(0xFFE5E5E5),
    outline = StudioBorder,
    outlineVariant = Color(0xFFEAEAEA),
    error = StudioError,
    onError = Color.White,
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color(0xFF7F1D1D)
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
        colorScheme = StudioLightColorScheme,
        typography = StudioTypography,
        shapes = StudioShapes,
        content = content
    )
}
