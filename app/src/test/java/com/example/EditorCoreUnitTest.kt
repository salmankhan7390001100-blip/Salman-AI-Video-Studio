package com.example

import com.example.model.EasingType
import com.example.model.Keyframe
import com.example.model.TextStyleConfig
import com.example.model.TimelineClip
import com.example.model.TrackKind
import com.example.utils.applyEasing
import com.example.utils.buildWaveformPeaks
import com.example.utils.containsUrduOrArabic
import com.example.utils.createStarterDemoProject
import com.example.utils.evaluateKeyframes
import com.example.utils.formatDurationShort
import com.example.utils.formatTimecode
import com.example.utils.generateSrtContent
import com.example.utils.toSrtTimestamp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorCoreUnitTest {

    @Test
    fun formatTimecode_formatsMinutesSecondsFrames() {
        assertEquals("00:00:00", formatTimecode(0f, 30))
        assertEquals("01:05:15", formatTimecode(65.5f, 30))
        assertEquals("00:00:00", formatTimecode(-3f, 30))
        assertEquals("2:05", formatDurationShort(125f))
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
}
