package com.example.ui.theme

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

// Dark purple-violet theme matching the Salman AI Video Studio logo
val StudioBg = Color(0xFF0F0F1A)
val StudioPanel = Color(0xFF18182A)
val StudioSurface = Color(0xFF1E1E32)
val StudioSurfaceElevated = Color(0xFF26263F)
val StudioBorder = Color(0xFF2E2E4A)
val StudioBorderActive = Color(0xFF8B5CF6)

val StudioPurpleStart = Color(0xFF7C3AED)
val StudioPurpleEnd = Color(0xFFA855F7)
val StudioNeon = Color(0xFFA855F7)      // Bright violet highlight for icons/labels on dark bg
val StudioNeonDim = Color(0xFF7C3AED)   // Deep purple primary
val StudioAccent = Color(0xFF7C3AED)    // Purple-violet gradient partner
val StudioOnPrimary = Color(0xFFFFFFFF)

val StudioGradientBrush: Brush = Brush.horizontalGradient(
    listOf(StudioPurpleStart, StudioPurpleEnd)
)

val StudioTextPrimary = Color(0xFFFFFFFF)
val StudioTextSecondary = Color(0xFFC4C4D8)
val StudioTextMuted = Color(0xFF8E8EA8)

// Track & semantic studio accents
val TrackVideoColor = Color(0xFF7C3AED)
val TrackOverlayColor = Color(0xFF10B981)
val TrackTextColor = Color(0xFFA855F7)
val TrackAudioColor = Color(0xFFF59E0B)
val StudioPlayhead = Color(0xFFF43F5E)
val StudioSuccess = Color(0xFF10B981)
val StudioWarning = Color(0xFFF59E0B)
val StudioError = Color(0xFFEF4444)
