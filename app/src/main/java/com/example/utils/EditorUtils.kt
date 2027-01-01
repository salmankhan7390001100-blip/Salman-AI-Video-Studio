package com.example.utils

import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import com.example.model.AspectRatioPreset
import com.example.model.BrandLogoSettings
import com.example.model.ClipAdjustments
import com.example.model.ColorFilterPreset
import com.example.model.EasingType
import com.example.model.EffectPreset
import com.example.model.Keyframe
import com.example.model.KeyframeChannels
import com.example.model.MediaAsset
import com.example.model.MediaKind
import com.example.model.ProjectSettings
import com.example.model.TextAnimation
import com.example.model.TextFontOption
import com.example.model.TextStyleConfig
import com.example.model.TimelineClip
import com.example.model.TrackKind
import com.example.model.TransitionType
import com.example.model.VideoProject
import com.example.model.defaultTracks
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

fun formatTimecode(seconds: Float, fps: Int = 30): String {
    val clamped = if (seconds.isFinite()) seconds.coerceAtLeast(0f) else 0f
    val mins = floor(clamped / 60f).toInt()
    val secs = floor(clamped % 60f).toInt()
    val frames = floor((clamped - floor(clamped)) * fps).toInt().coerceIn(0, (fps - 1).coerceAtLeast(0))
    return "%02d:%02d:%02d".format(mins, secs, frames)
}

fun formatDurationShort(seconds: Float): String {
    val clamped = if (seconds.isFinite()) seconds.coerceAtLeast(0f) else 0f
    val mins = (clamped / 60f).toInt()
    val secs = (clamped % 60f).toInt()
    return "%d:%02d".format(mins, secs)
}

fun formatFileSize(bytes: Long): String = when {
    bytes <= 0L -> "—"
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "%.1f KB".format(bytes / 1024f)
    else -> "%.1f MB".format(bytes / (1024f * 1024f))
}

fun applyEasing(t: Float, easing: EasingType): Float {
    val c = t.coerceIn(0f, 1f)
    return when (easing) {
        EasingType.LINEAR -> c
        EasingType.EASE_IN -> c * c
        EasingType.EASE_OUT -> 1f - (1f - c) * (1f - c)
        EasingType.EASE_IN_OUT -> if (c < 0.5f) 2f * c * c else 1f - (-2f * c + 2f).pow(2) / 2f
    }
}

fun evaluateKeyframes(keyframes: List<Keyframe>, localTime: Float, fallback: Float): Float {
    if (keyframes.isEmpty()) return fallback
    val sorted = keyframes.sortedBy { it.time }
    if (localTime <= sorted.first().time) return sorted.first().value
    if (localTime >= sorted.last().time) return sorted.last().value
    for (i in 0 until sorted.lastIndex) {
        val k1 = sorted[i]
        val k2 = sorted[i + 1]
        if (localTime in k1.time..k2.time) {
            val span = k2.time - k1.time
            if (span <= 0.0001f) return k2.value
            val progress = applyEasing((localTime - k1.time) / span, k2.easing)
            return k1.value + (k2.value - k1.value) * progress
        }
    }
    return fallback
}

fun toSrtTimestamp(seconds: Float): String {
    val msTotal = (seconds * 1000f).roundToInt().coerceAtLeast(0)
    val hrs = msTotal / 3_600_000
    val mins = (msTotal % 3_600_000) / 60_000
    val secs = (msTotal % 60_000) / 1_000
    val ms = msTotal % 1_000
    return "%02d:%02d:%02d,%03d".format(hrs, mins, secs, ms)
}

fun generateSrtContent(clips: List<TimelineClip>): String {
    val textClips = clips
        .filter { it.kind == TrackKind.TEXT && !it.text?.content.isNullOrBlank() }
        .sortedBy { it.startTime }

    return textClips.mapIndexed { index, clip ->
        val start = toSrtTimestamp(clip.startTime)
        val end = toSrtTimestamp(clip.endTime)
        "${index + 1}\n$start --> $end\n${clip.text?.content?.trim().orEmpty()}\n"
    }.joinToString("\n")
}

fun containsUrduOrArabic(text: String): Boolean =
    text.any { ch -> ch in '\u0600'..'\u06FF' || ch in '\u0750'..'\u077F' || ch in '\uFB50'..'\uFDFF' || ch in '\uFE70'..'\uFEFF' }

fun buildWaveformPeaks(seed: Int, count: Int = 44): List<Float> =
    List(count) { i ->
        val v = abs(sin((i * 0.43f + seed * 1.17f).toDouble())).toFloat()
        val envelope = abs(sin((i * 0.14f + 0.8f).toDouble())).toFloat()
        (0.18f + 0.82f * v * (0.45f + 0.55f * envelope)).coerceIn(0.15f, 1f)
    }

/**
 * Magnetic timeline core: guarantees the main VIDEO track NEVER has gaps or overlaps.
 * First video clip always starts at 0.0f; every subsequent video clip snaps flush to
 * the previous clip's endTime. Non-video tracks remain untouched.
 */
fun compactMagneticTrack(clips: List<TimelineClip>): List<TimelineClip> {
    if (clips.isEmpty()) return emptyList()
    val videoClips = clips.filter { it.kind == TrackKind.VIDEO }
    if (videoClips.isEmpty()) return clips

    // Stable sort by startTime while preserving original order for ties
    val sortedVideo = videoClips
        .mapIndexed { idx, clip -> idx to clip }
        .sortedWith(compareBy<Pair<Int, TimelineClip>> { it.second.startTime }.thenBy { it.first })
        .map { it.second }

    var cursor = 0f
    val compactedVideo = sortedVideo.map { clip ->
        val safeDur = if (clip.duration.isFinite() && clip.duration >= 0.25f) clip.duration else 0.5f
        val placed = clip.copy(startTime = cursor, duration = safeDur)
        cursor += safeDur
        placed
    }
    val others = clips.filter { it.kind != TrackKind.VIDEO }
    return compactedVideo + others
}

/**
 * Moves a main-video clip to [targetIndex] in the ordered main video sequence and
 * compacts all main video clips from 0:00 with zero gaps.
 */
fun reorderMainVideoClip(clips: List<TimelineClip>, clipId: String, targetIndex: Int): List<TimelineClip> {
    val videoClips = clips
        .filter { it.kind == TrackKind.VIDEO }
        .sortedBy { it.startTime }
        .toMutableList()
    val fromIndex = videoClips.indexOfFirst { it.id == clipId }
    if (fromIndex < 0) return compactMagneticTrack(clips)

    val safeTarget = targetIndex.coerceIn(0, videoClips.lastIndex)
    if (fromIndex == safeTarget) return compactMagneticTrack(clips)

    val moved = videoClips.removeAt(fromIndex)
    videoClips.add(safeTarget, moved)

    var cursor = 0f
    val compactedVideo = videoClips.map { clip ->
        val safeDur = if (clip.duration.isFinite() && clip.duration >= 0.25f) clip.duration else 0.5f
        val placed = clip.copy(startTime = cursor, duration = safeDur)
        cursor += safeDur
        placed
    }
    val others = clips.filter { it.kind != TrackKind.VIDEO }
    return compactedVideo + others
}

/** Picks the best project canvas aspect ratio from a video/photo's display dimensions. */
fun detectAspectRatio(width: Int, height: Int): AspectRatioPreset {
    if (width <= 0 || height <= 0) return AspectRatioPreset.PORTRAIT_9_16
    if (height > width) return AspectRatioPreset.PORTRAIT_9_16
    val ratioDiff = abs(width - height).toFloat() / maxOf(width, height).toFloat()
    return if (ratioDiff < 0.12f) AspectRatioPreset.SQUARE_1_1 else AspectRatioPreset.LANDSCAPE_16_9
}

/** Computes final color adjustments including the one-tap CapCut-style HD Enhance boost. */
fun effectiveAdjustments(clip: TimelineClip): ClipAdjustments {
    val a = clip.adjustments
    if (!clip.hdEnhanced) return a
    return a.copy(
        brightness = (a.brightness + 0.05f).coerceIn(-1f, 1f),
        contrast = (a.contrast * 1.24f).coerceIn(0.5f, 2.2f),
        saturation = (a.saturation * 1.28f).coerceIn(0f, 2.2f),
        exposure = (a.exposure + 0.07f).coerceIn(-1f, 1f),
        temperature = (a.temperature - 0.05f).coerceIn(-1f, 1f)
    )
}

fun buildComposeColorFilter(filter: ColorFilterPreset, adj: ClipAdjustments): ColorFilter {
    val matrix = ColorMatrix()

    // Base filter matrix
    when (filter) {
        ColorFilterPreset.NONE -> Unit
        ColorFilterPreset.BRIGHT -> {
            val bright = ColorMatrix(
                floatArrayOf(
                    1.12f, 0f, 0f, 0f, 22f,
                    0f, 1.12f, 0f, 0f, 22f,
                    0f, 0f, 1.12f, 0f, 22f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
            matrix.timesAssign(bright)
        }
        ColorFilterPreset.CARTOON -> {
            matrix.setToSaturation(1.75f)
            val pop = ColorMatrix(
                floatArrayOf(
                    1.24f, 0f, 0f, 0f, -14f,
                    0f, 1.24f, 0f, 0f, -14f,
                    0f, 0f, 1.24f, 0f, -14f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
            matrix.timesAssign(pop)
        }
        ColorFilterPreset.VIVID -> matrix.setToSaturation(1.45f)
        ColorFilterPreset.WARM -> {
            val warm = ColorMatrix(
                floatArrayOf(
                    1.12f, 0f, 0f, 0f, 12f,
                    0f, 1.03f, 0f, 0f, 4f,
                    0f, 0f, 0.86f, 0f, -10f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
            matrix.timesAssign(warm)
        }
        ColorFilterPreset.COOL -> {
            val cool = ColorMatrix(
                floatArrayOf(
                    0.88f, 0f, 0f, 0f, -8f,
                    0f, 1.02f, 0f, 0f, 4f,
                    0f, 0f, 1.18f, 0f, 16f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
            matrix.timesAssign(cool)
        }
        ColorFilterPreset.NOIR -> {
            matrix.setToSaturation(0f)
            val c = ColorMatrix(
                floatArrayOf(
                    1.2f, 0f, 0f, 0f, -12f,
                    0f, 1.2f, 0f, 0f, -12f,
                    0f, 0f, 1.2f, 0f, -12f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
            matrix.timesAssign(c)
        }
        ColorFilterPreset.VINTAGE -> {
            val sep = ColorMatrix(
                floatArrayOf(
                    0.95f, 0.25f, 0.08f, 0f, 12f,
                    0.12f, 0.86f, 0.08f, 0f, 8f,
                    0.06f, 0.14f, 0.68f, 0f, -4f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
            matrix.timesAssign(sep)
        }
    }

    // Saturation adjustment
    if (abs(adj.saturation - 1f) > 0.01f) {
        val sat = ColorMatrix().apply { setToSaturation(adj.saturation.coerceIn(0f, 2.5f)) }
        matrix.timesAssign(sat)
    }

    // Brightness, exposure, contrast, temperature
    val contrast = adj.contrast.coerceIn(0.4f, 2.2f)
    val brightOffset = (adj.brightness + adj.exposure * 0.6f) * 110f + (1f - contrast) * 128f
    val tempR = adj.temperature * 20f
    val tempB = -adj.temperature * 20f
    val bc = ColorMatrix(
        floatArrayOf(
            contrast, 0f, 0f, 0f, brightOffset + tempR,
            0f, contrast, 0f, 0f, brightOffset,
            0f, 0f, contrast, 0f, brightOffset + tempB,
            0f, 0f, 0f, 1f, 0f
        )
    )
    matrix.timesAssign(bc)

    return ColorFilter.colorMatrix(matrix)
}

fun buildAndroidColorFilter(filter: ColorFilterPreset, adj: ClipAdjustments): android.graphics.ColorMatrix {
    val cm = android.graphics.ColorMatrix()
    when (filter) {
        ColorFilterPreset.NONE -> Unit
        ColorFilterPreset.BRIGHT -> cm.postConcat(
            android.graphics.ColorMatrix(
                floatArrayOf(
                    1.12f, 0f, 0f, 0f, 22f,
                    0f, 1.12f, 0f, 0f, 22f,
                    0f, 0f, 1.12f, 0f, 22f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
        )
        ColorFilterPreset.CARTOON -> {
            cm.setSaturation(1.75f)
            cm.postConcat(
                android.graphics.ColorMatrix(
                    floatArrayOf(
                        1.24f, 0f, 0f, 0f, -14f,
                        0f, 1.24f, 0f, 0f, -14f,
                        0f, 0f, 1.24f, 0f, -14f,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
            )
        }
        ColorFilterPreset.VIVID -> cm.setSaturation(1.45f)
        ColorFilterPreset.WARM -> cm.postConcat(
            android.graphics.ColorMatrix(
                floatArrayOf(
                    1.12f, 0f, 0f, 0f, 12f,
                    0f, 1.03f, 0f, 0f, 4f,
                    0f, 0f, 0.86f, 0f, -10f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
        )
        ColorFilterPreset.COOL -> cm.postConcat(
            android.graphics.ColorMatrix(
                floatArrayOf(
                    0.88f, 0f, 0f, 0f, -8f,
                    0f, 1.02f, 0f, 0f, 4f,
                    0f, 0f, 1.18f, 0f, 16f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
        )
        ColorFilterPreset.NOIR -> {
            cm.setSaturation(0f)
            cm.postConcat(
                android.graphics.ColorMatrix(
                    floatArrayOf(
                        1.2f, 0f, 0f, 0f, -12f,
                        0f, 1.2f, 0f, 0f, -12f,
                        0f, 0f, 1.2f, 0f, -12f,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
            )
        }
        ColorFilterPreset.VINTAGE -> cm.postConcat(
            android.graphics.ColorMatrix(
                floatArrayOf(
                    0.95f, 0.25f, 0.08f, 0f, 12f,
                    0.12f, 0.86f, 0.08f, 0f, 8f,
                    0.06f, 0.14f, 0.68f, 0f, -4f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
        )
    }
    if (abs(adj.saturation - 1f) > 0.01f) {
        val sat = android.graphics.ColorMatrix().apply { setSaturation(adj.saturation.coerceIn(0f, 2.5f)) }
        cm.postConcat(sat)
    }
    val contrast = adj.contrast.coerceIn(0.4f, 2.2f)
    val brightOffset = (adj.brightness + adj.exposure * 0.6f) * 110f + (1f - contrast) * 128f
    cm.postConcat(
        android.graphics.ColorMatrix(
            floatArrayOf(
                contrast, 0f, 0f, 0f, brightOffset + adj.temperature * 20f,
                0f, contrast, 0f, 0f, brightOffset,
                0f, 0f, contrast, 0f, brightOffset - adj.temperature * 20f,
                0f, 0f, 0f, 1f, 0f
            )
        )
    )
    return cm
}

fun createStarterDemoProject(): VideoProject {
    val cityAsset = MediaAsset(
        id = "demo_city",
        name = "Cyber Skyline Intro",
        kind = MediaKind.IMAGE,
        uriString = "",
        drawableResName = "img_demo_scene_city_1798193459255",
        mimeType = "image/jpeg",
        sizeBytes = 420_000L,
        durationSec = 5f,
        width = 1920,
        height = 1080
    )
    val studioAsset = MediaAsset(
        id = "demo_studio",
        name = "Creator Studio Shot",
        kind = MediaKind.IMAGE,
        uriString = "",
        drawableResName = "img_demo_scene_studio_1798193459375",
        mimeType = "image/jpeg",
        sizeBytes = 385_000L,
        durationSec = 5f,
        width = 1920,
        height = 1080
    )
    val tracks = defaultTracks()
    return VideoProject(
        id = "demo_project_stv",
        name = "STV Showcase Reel",
        settings = ProjectSettings(),
        branding = BrandLogoSettings(enabled = true, label = "STV", subLabel = "SALMAN AI"),
        tracks = tracks,
        mediaAssets = listOf(cityAsset, studioAsset),
        clips = listOf(
            TimelineClip(
                id = "clip_v1",
                trackId = "track_video",
                kind = TrackKind.VIDEO,
                name = "Cyber Skyline Intro",
                assetId = cityAsset.id,
                accentHex = 0xFF0EA5E9,
                startTime = 0f,
                duration = 5f,
                sourceDuration = 5f,
                effect = EffectPreset.ZOOM_IN,
                colorFilter = ColorFilterPreset.VIVID,
                transitionIn = TransitionType.CROSSFADE,
                transitionDuration = 0.7f,
                keyframes = KeyframeChannels(
                    scale = listOf(
                        Keyframe(id = "kf1", time = 0f, value = 1.0f),
                        Keyframe(id = "kf2", time = 5f, value = 1.12f, easing = EasingType.EASE_OUT)
                    )
                )
            ),
            TimelineClip(
                id = "clip_v2",
                trackId = "track_video",
                kind = TrackKind.VIDEO,
                name = "Creator Studio Shot",
                assetId = studioAsset.id,
                accentHex = 0xFF0284C7,
                startTime = 5f,
                duration = 5f,
                sourceDuration = 5f,
                effect = EffectPreset.CINEMATIC,
                colorFilter = ColorFilterPreset.COOL,
                transitionIn = TransitionType.WIPE_LEFT,
                transitionDuration = 0.6f
            ),
            TimelineClip(
                id = "clip_t1",
                trackId = "track_text",
                kind = TrackKind.TEXT,
                name = "Title Caption",
                accentHex = 0xFFA855F7,
                startTime = 0.4f,
                duration = 4.2f,
                text = TextStyleConfig(
                    content = "SALMAN AI VIDEO STUDIO",
                    font = TextFontOption.MONTSERRAT,
                    fontSizeSp = 22f,
                    colorHex = 0xFFFFFFFF,
                    backgroundColorHex = 0xB8060913,
                    animation = TextAnimation.POP,
                    rtl = false,
                    yOffset = 0.28f
                )
            ),
            TimelineClip(
                id = "clip_t2",
                trackId = "track_text",
                kind = TrackKind.TEXT,
                name = "Urdu Subtitle",
                accentHex = 0xFF9333EA,
                startTime = 5.3f,
                duration = 4.4f,
                text = TextStyleConfig(
                    content = "اے آئی سے شاندار ویڈیوز بنائیں",
                    font = TextFontOption.URDU_ARABIC,
                    fontSizeSp = 22f,
                    colorHex = 0xFF00D4FF,
                    backgroundColorHex = 0xC8060913,
                    animation = TextAnimation.SLIDE_UP,
                    rtl = true,
                    yOffset = 0.30f
                )
            )
        )
    )
}
