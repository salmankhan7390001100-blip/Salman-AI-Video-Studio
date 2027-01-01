package com.example

import com.example.model.AspectRatioPreset
import com.example.model.EasingType
import com.example.model.Keyframe
import com.example.model.TextStyleConfig
import com.example.model.TimelineClip
import com.example.model.TrackKind
import com.example.model.VideoProject
import com.example.audio.computeFadeGain
import com.example.utils.applyEasing
import com.example.utils.buildWaveformPeaks
import com.example.utils.compactMagneticTrack
import com.example.utils.containsUrduOrArabic
import com.example.utils.createStarterDemoProject
import com.example.utils.detectAspectRatio
import com.example.utils.effectiveAdjustments
import com.example.utils.evaluateKeyframes
import com.example.utils.formatDurationShort
import com.example.utils.formatTimecode
import com.example.utils.generateSrtContent
import com.example.utils.reorderMainVideoClip
import com.example.utils.toSrtTimestamp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorCoreUnitTest {

    @Test
    fun formatTimecode_formatsSimpleMinutesSeconds() {
        assertEquals("0:00", formatTimecode(0f, 30))
        assertEquals("0:27", formatTimecode(27.2f, 30))
        assertEquals("1:05", formatTimecode(65.5f, 30))
        assertEquals("0:00", formatTimecode(-3f, 30))
        assertEquals("2:05", formatDurationShort(125f))
    }

    @Test
    fun exportQualityOptions_coverAllResolutionsAndOrderedEstimates() {
        assertEquals(
            listOf("480p", "720p", "1080p", "2K", "4K"),
            com.example.model.ExportResolution.entries.map { it.label }
        )
        val low = com.example.model.ExportBitrate.LOW.estimatedSizeMb(60f, com.example.model.ExportResolution.HD_720, 30)
        val rec = com.example.model.ExportBitrate.RECOMMENDED.estimatedSizeMb(60f, com.example.model.ExportResolution.HD_720, 30)
        val high = com.example.model.ExportBitrate.HIGH.estimatedSizeMb(60f, com.example.model.ExportResolution.HD_720, 30)
        assertTrue("Expected low < recommended < high MB estimates", low > 0f && low < rec && rec < high)
        val fps60 = com.example.model.ExportBitrate.RECOMMENDED.estimatedSizeMb(60f, com.example.model.ExportResolution.HD_720, 60)
        assertTrue("Expected 60fps estimate > 30fps estimate", fps60 > rec)
        assertEquals(
            "Video save ho gayi, voice nahi bani",
            com.example.viewmodel.VideoGeneratorViewModel.VOICE_FAILED_KEEP_VIDEO_MSG
        )
    }

    @Test
    fun easing_and_keyframe_interpolation_matchExpectations() {
        assertEquals(0f, applyEasing(-0.5f, EasingType.LINEAR), 0.001f)
        assertEquals(1f, applyEasing(1.5f, EasingType.LINEAR), 0.001f)
        assertEquals(0.25f, applyEasing(0.5f, EasingType.EASE_IN), 0.001f)
        assertEquals(0.75f, applyEasing(0.5f, EasingType.EASE_OUT), 0.001f)

        val kfs = listOf(
            Keyframe(time = 0f, value = 1.0f, easing = EasingType.LINEAR),
            Keyframe(time = 4f, value = 2.0f, easing = EasingType.LINEAR)
        )
        assertEquals(1.0f, evaluateKeyframes(kfs, -1f, 0.5f), 0.001f)
        assertEquals(1.5f, evaluateKeyframes(kfs, 2f, 0.5f), 0.001f)
        assertEquals(2.0f, evaluateKeyframes(kfs, 10f, 0.5f), 0.001f)
        assertEquals(0.5f, evaluateKeyframes(emptyList(), 2f, 0.5f), 0.001f)
    }

    @Test
    fun srt_generator_exports_english_and_urdu_subtitles_in_order() {
        assertEquals("00:01:02,500", toSrtTimestamp(62.5f))
        val clips = listOf(
            TimelineClip(
                id = "c2",
                trackId = "track_text",
                kind = TrackKind.TEXT,
                name = "Urdu",
                startTime = 5f,
                duration = 3f,
                text = TextStyleConfig(content = "خوش آمدید", rtl = true)
            ),
            TimelineClip(
                id = "c1",
                trackId = "track_text",
                kind = TrackKind.TEXT,
                name = "Intro",
                startTime = 0.5f,
                duration = 2.5f,
                text = TextStyleConfig(content = "Hello Studio")
            )
        )
        val srt = generateSrtContent(clips)
        assertTrue(srt.contains("1\n00:00:00,500 --> 00:00:03,000\nHello Studio"))
        assertTrue(srt.contains("2\n00:00:05,000 --> 00:00:08,000\nخوش آمدید"))
    }

    @Test
    fun urdu_detection_and_waveform_generation_work() {
        assertTrue(containsUrduOrArabic("اے آئی ویڈیو ایڈیٹر"))
        assertFalse(containsUrduOrArabic("Salman AI Video Studio"))

        val peaks = buildWaveformPeaks(seed = 42, count = 32)
        assertEquals(32, peaks.size)
        assertTrue(peaks.all { it in 0.15f..1f })
    }

    @Test
    fun demo_project_contains_valid_tracks_media_and_urdu_caption() {
        val demo = createStarterDemoProject()
        assertEquals(4, demo.tracks.size)
        assertEquals(2, demo.mediaAssets.size)
        assertTrue(demo.clips.any { it.text?.rtl == true })
        assertTrue(demo.totalDurationSec >= 9f)
    }

    @Test
    fun magnetic_timeline_closes_gaps_reorders_cleanly_and_sums_duration() {
        val gappedClips = listOf(
            TimelineClip(id = "v1", trackId = "track_video", kind = TrackKind.VIDEO, name = "A", startTime = 3f, duration = 4f),
            TimelineClip(id = "v2", trackId = "track_video", kind = TrackKind.VIDEO, name = "B", startTime = 12f, duration = 6f),
            TimelineClip(id = "v3", trackId = "track_video", kind = TrackKind.VIDEO, name = "C", startTime = 180f, duration = 5f)
        )
        val compacted = compactMagneticTrack(gappedClips)
        assertEquals(0f, compacted[0].startTime, 0.001f)
        assertEquals(4f, compacted[1].startTime, 0.001f)
        assertEquals(10f, compacted[2].startTime, 0.001f)

        val proj = VideoProject(name = "Magnetic Test", clips = compacted)
        assertEquals(15f, proj.totalDurationSec, 0.001f)

        // Ripple delete middle clip v2 -> v3 closes gap flush against v1
        val afterDelete = compactMagneticTrack(compacted.filterNot { it.id == "v2" })
        assertEquals(0f, afterDelete[0].startTime, 0.001f)
        assertEquals(4f, afterDelete[1].startTime, 0.001f)
        assertEquals(9f, VideoProject(name = "After Del", clips = afterDelete).totalDurationSec, 0.001f)

        // Drag reorder moves C to slot 0 with zero gaps
        val reordered = reorderMainVideoClip(compacted, "v3", 0)
        assertEquals(listOf("v3", "v1", "v2"), reordered.map { it.id })
        assertEquals(0f, reordered[0].startTime, 0.001f)
        assertEquals(5f, reordered[1].startTime, 0.001f)
        assertEquals(9f, reordered[2].startTime, 0.001f)
    }

    @Test
    fun detectAspectRatio_handles_vertical_landscape_and_square() {
        assertEquals(AspectRatioPreset.PORTRAIT_9_16, detectAspectRatio(1080, 1920))
        assertEquals(AspectRatioPreset.LANDSCAPE_16_9, detectAspectRatio(1920, 1080))
        assertEquals(AspectRatioPreset.SQUARE_1_1, detectAspectRatio(1080, 1080))
    }

    @Test
    fun audio_fade_gain_and_hd_enhance_adjustments_behave_correctly() {
        assertEquals(0f, computeFadeGain(0f, 10f, 2f, 2f), 0.001f)
        assertEquals(0.5f, computeFadeGain(1f, 10f, 2f, 2f), 0.001f)
        assertEquals(1f, computeFadeGain(5f, 10f, 2f, 2f), 0.001f)
        assertEquals(0.5f, computeFadeGain(9f, 10f, 2f, 2f), 0.001f)
        assertEquals(0f, computeFadeGain(10f, 10f, 2f, 2f), 0.001f)

        val base = TimelineClip(id = "c", trackId = "track_video", kind = TrackKind.VIDEO, name = "V", startTime = 0f, duration = 5f)
        val normalAdj = effectiveAdjustments(base)
        val hdAdj = effectiveAdjustments(base.copy(hdEnhanced = true))
        assertEquals(1f, normalAdj.contrast, 0.001f)
        assertTrue(hdAdj.contrast > normalAdj.contrast)
        assertTrue(hdAdj.saturation > normalAdj.saturation)
        assertTrue(hdAdj.brightness > normalAdj.brightness)
    }
}
