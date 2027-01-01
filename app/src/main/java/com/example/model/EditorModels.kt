package com.example.model

import java.util.UUID

enum class MediaKind { VIDEO, IMAGE, AUDIO }

enum class TrackKind(val label: String) {
    VIDEO("Video"),
    OVERLAY("Overlay"),
    TEXT("Text / Captions"),
    AUDIO("Audio")
}

enum class AspectRatioPreset(val label: String, val width: Int, val height: Int, val ratio: Float) {
    LANDSCAPE_16_9("16:9", 1920, 1080, 16f / 9f),
    PORTRAIT_9_16("9:16", 1080, 1920, 9f / 16f),
    SQUARE_1_1("1:1", 1080, 1080, 1f)
}

enum class EasingType(val label: String) {
    LINEAR("Linear"),
    EASE_IN("Ease In"),
    EASE_OUT("Ease Out"),
    EASE_IN_OUT("Ease In/Out")
}

enum class TransitionType(val label: String) {
    NONE("None"),
    CROSSFADE("Crossfade"),
    ZOOM("Zoom"),
    WIPE_LEFT("Wipe Left"),
    WIPE_RIGHT("Wipe Right"),
    DISSOLVE("Dissolve"),
    SLIDE_LEFT("Slide Left"),
    SLIDE_UP("Slide Up")
}

enum class EffectPreset(val label: String) {
    NONE("None"),
    ZOOM_IN("Zoom In"),
    ZOOM_OUT("Zoom Out"),
    SHAKE("Shake"),
    BLUR("Soft Blur"),
    GLOW("Neon Glow"),
    FADE("Fade"),
    GLITCH("Glitch"),
    CINEMATIC("Cinematic")
}

enum class ColorFilterPreset(val label: String) {
    NONE("Original"),
    BRIGHT("Bright"),
    VIVID("Vivid"),
    WARM("Warm"),
    CARTOON("Cartoon"),
    COOL("Cool"),
    NOIR("Noir B&W"),
    VINTAGE("Vintage")
}

enum class MaskShape(val label: String) {
    NONE("None"),
    RECTANGLE("Rounded"),
    CIRCLE("Circle"),
    STAR("Star"),
    HEART("Heart")
}

enum class TextAnimation(val label: String) {
    NONE("Static"),
    FADE("Fade"),
    POP("Pop"),
    SLIDE_UP("Slide Up"),
    TYPEWRITER("Typewriter")
}

enum class TextFontOption(val label: String) {
    SPACE_GROTESK("Display"),
    MONTSERRAT("Impact"),
    INTER("Clean"),
    JETBRAINS_MONO("Mono"),
    URDU_ARABIC("Urdu / Arabic")
}

enum class ClipFitMode(val label: String) {
    FILL("Fill"),
    FIT("Fit")
}

enum class ExportResolution(val label: String, val shortSidePx: Int, val bitrateBps: Int) {
    SD_480("480p", 480, 2_000_000),
    HD_720("720p", 720, 4_000_000),
    FHD_1080("1080p", 1080, 8_000_000),
    QHD_2K("2K", 1440, 14_000_000),
    UHD_4K("4K", 2160, 28_000_000);

    companion object {
        const val HD_ENHANCED_BITRATE_BPS = 10_000_000
    }
}

enum class ExportBitrate(val label: String, val multiplier: Float) {
    LOW("Low", 0.65f),
    RECOMMENDED("Recommended", 1.0f),
    HIGH("High", 1.55f);

    fun bitrateFor(resolution: ExportResolution, fps: Int): Int {
        val fpsScale = when {
            fps >= 60 -> 1.35f
            fps <= 24 -> 0.90f
            else -> 1.0f
        }
        return (resolution.bitrateBps * multiplier * fpsScale).toInt().coerceIn(800_000, 60_000_000)
    }

    fun estimatedSizeMb(durationSec: Float, resolution: ExportResolution, fps: Int): Float {
        val safeDur = durationSec.coerceAtLeast(1f)
        val totalBps = bitrateFor(resolution, fps).toDouble() + 128_000.0
        return ((totalBps * safeDur) / 8.0 / (1024.0 * 1024.0)).toFloat().coerceAtLeast(0.1f)
    }
}

enum class AiEditStyle(val label: String, val description: String) {
    CINEMATIC_REEL("Cinematic Reel", "Smooth pacing, zoom ins & warm crossfades"),
    VIRAL_SHORTS("Fast Viral Shorts", "Punchy cuts, dynamic pop captions & zoom beats"),
    NEWS_STV("STV Broadcast", "Crisp transitions, lower-third captions & polish"),
    DOCUMENTARY("Documentary", "Calm dissolves, storytelling captions & narrative flow"),
    VLOG("Creator Vlog", "Upbeat transitions, vivid filter & crisp titles")
}

data class Keyframe(
    val id: String = UUID.randomUUID().toString(),
    val time: Float,
    val value: Float,
    val easing: EasingType = EasingType.EASE_IN_OUT
)

data class KeyframeChannels(
    val x: List<Keyframe> = emptyList(),
    val y: List<Keyframe> = emptyList(),
    val scale: List<Keyframe> = emptyList(),
    val rotation: List<Keyframe> = emptyList(),
    val opacity: List<Keyframe> = emptyList()
) {
    fun allTimes(): List<Float> = (x + y + scale + rotation + opacity).map { it.time }.distinct().sorted()
    val isEmpty: Boolean get() = x.isEmpty() && y.isEmpty() && scale.isEmpty() && rotation.isEmpty() && opacity.isEmpty()
}

data class MediaAsset(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val kind: MediaKind,
    val uriString: String,
    val drawableResName: String? = null,
    val mimeType: String,
    val sizeBytes: Long = 0L,
    val durationSec: Float = 5f,
    val width: Int = 1920,
    val height: Int = 1080,
    val waveformPeaks: List<Float> = emptyList(),
    val createdAt: Long = System.currentTimeMillis()
)

data class ClipAdjustments(
    val brightness: Float = 0f,     // -1f..1f
    val contrast: Float = 1f,       // 0.5f..2f
    val saturation: Float = 1f,     // 0f..2f
    val exposure: Float = 0f,       // -1f..1f
    val temperature: Float = 0f,    // -1f..1f
    val blur: Float = 0f,           // 0f..16f dp
    val opacity: Float = 1f         // 0f..1f
)

data class ClipTransform(
    val x: Float = 0f,              // -1f..1f normalized
    val y: Float = 0f,              // -1f..1f normalized
    val scale: Float = 1f,          // 0.25f..3f
    val rotation: Float = 0f,       // -180f..180f
    val flipH: Boolean = false,
    val flipV: Boolean = false
)

data class ChromaKeyConfig(
    val enabled: Boolean = false,
    val colorHex: Long = 0xFF00C853,
    val similarity: Float = 0.35f,
    val replacementColorHex: Long = 0xFF060913
)

data class MaskConfig(
    val shape: MaskShape = MaskShape.NONE,
    val invert: Boolean = false
)

data class TextStyleConfig(
    val content: String = "Salman AI Video Studio",
    val font: TextFontOption = TextFontOption.MONTSERRAT,
    val fontSizeSp: Float = 24f,
    val colorHex: Long = 0xFFFFFFFF,
    val backgroundColorHex: Long = 0xB3060913,
    val showBackground: Boolean = true,
    val align: String = "center", // left, center, right
    val bold: Boolean = true,
    val italic: Boolean = false,
    val animation: TextAnimation = TextAnimation.POP,
    val rtl: Boolean = false,
    val yOffset: Float = 0.30f // normalized -0.45..0.45
)

data class TimelineClip(
    val id: String = UUID.randomUUID().toString(),
    val trackId: String,
    val kind: TrackKind,
    val name: String,
    val assetId: String? = null,
    val accentHex: Long = 0xFF0EA5E9,
    val startTime: Float,
    val duration: Float,
    val sourceStart: Float = 0f,
    val sourceDuration: Float = duration,
    val speed: Float = 1f,
    val reverse: Boolean = false,
    val freezeFrame: Boolean = false,
    val volume: Float = 1f,
    val muted: Boolean = false,
    val fadeIn: Float = 0f,
    val fadeOut: Float = 0f,
    val effect: EffectPreset = EffectPreset.NONE,
    val effectIntensity: Float = 0.7f,
    val colorFilter: ColorFilterPreset = ColorFilterPreset.NONE,
    val transitionIn: TransitionType = TransitionType.NONE,
    val transitionDuration: Float = 0.6f,
    val transform: ClipTransform = ClipTransform(),
    val adjustments: ClipAdjustments = ClipAdjustments(),
    val chromaKey: ChromaKeyConfig = ChromaKeyConfig(),
    val mask: MaskConfig = MaskConfig(),
    val keyframes: KeyframeChannels = KeyframeChannels(),
    val text: TextStyleConfig? = null,
    val fitMode: ClipFitMode = ClipFitMode.FILL,
    val hdEnhanced: Boolean = false
) {
    val endTime: Float get() = startTime + duration
}

data class TimelineTrack(
    val id: String,
    val name: String,
    val kind: TrackKind,
    val order: Int,
    val muted: Boolean = false,
    val hidden: Boolean = false,
    val locked: Boolean = false
)

data class BrandLogoSettings(
    val enabled: Boolean = true,
    val label: String = "STV",
    val subLabel: String = "SALMAN AI",
    val primaryColorHex: Long = 0xFF00D4FF,
    val accentColorHex: Long = 0xFF3B82F6,
    val x: Float = 0.36f,           // normalized -0.45..0.45
    val y: Float = -0.36f,          // normalized -0.45..0.45
    val scale: Float = 1f,
    val opacity: Float = 0.9f,
    val showWatermarkInExport: Boolean = true
)

data class ProjectSettings(
    val aspectRatio: AspectRatioPreset = AspectRatioPreset.LANDSCAPE_16_9,
    val fps: Int = 30,
    val backgroundColorHex: Long = 0xFF060913,
    val snapEnabled: Boolean = true
)

data class VideoProject(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val settings: ProjectSettings = ProjectSettings(),
    val branding: BrandLogoSettings = BrandLogoSettings(),
    val tracks: List<TimelineTrack> = defaultTracks(),
    val clips: List<TimelineClip> = emptyList(),
    val mediaAssets: List<MediaAsset> = emptyList()
) {
    val totalDurationSec: Float
        get() {
            val videoClips = clips.filter { it.kind == TrackKind.VIDEO }
            if (videoClips.isNotEmpty()) {
                return videoClips.sumOf { it.duration.coerceAtLeast(0f).toDouble() }.toFloat()
            }
            return clips.maxOfOrNull { it.endTime }?.coerceAtLeast(0f) ?: 0f
        }
}

fun defaultTracks(): List<TimelineTrack> = listOf(
    TimelineTrack(id = "track_video", name = "Main Video", kind = TrackKind.VIDEO, order = 0),
    TimelineTrack(id = "track_overlay", name = "Overlay", kind = TrackKind.OVERLAY, order = 1),
    TimelineTrack(id = "track_text", name = "Captions", kind = TrackKind.TEXT, order = 2),
    TimelineTrack(id = "track_audio", name = "Audio", kind = TrackKind.AUDIO, order = 3)
)

// AI structured output models
data class AiEditDecision(
    val id: String = UUID.randomUUID().toString(),
    val assetId: String,
    val assetName: String,
    val sourceStart: Float,
    val duration: Float,
    val reason: String,
    val suggestedEffect: EffectPreset,
    val suggestedTransition: TransitionType,
    val caption: String,
    val accepted: Boolean = true
)

data class AiEditPlan(
    val style: String,
    val summary: String,
    val decisions: List<AiEditDecision>
)

data class ScriptScenePlan(
    val id: String = UUID.randomUUID().toString(),
    val sceneNumber: Int,
    val narration: String,
    val visualPrompt: String,
    val duration: Float,
    val suggestedTransition: TransitionType,
    val musicMood: String,
    val rtl: Boolean = false
)

data class CaptionCue(
    val id: String = UUID.randomUUID().toString(),
    val startTime: Float,
    val duration: Float,
    val text: String,
    val rtl: Boolean = false
)
