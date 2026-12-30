package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.ai.AiKeyStore
import com.example.ai.AiVideoProviders
import com.example.ai.SharedVideoService
import com.example.ai.VideoAspectRatio
import com.example.ai.VideoProviderId
import com.example.ai.VideoTrimmer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class VideoGeneratorUnitTest {

    @Test
    fun aspectRatiosMatchRequiredDefaultsAndSet() {
        assertEquals(VideoAspectRatio.PORTRAIT_9_16, VideoAspectRatio.DEFAULT)
        assertEquals(
            listOf("9:16", "16:9", "1:1", "4:5", "3:4"),
            VideoAspectRatio.ALL_RATIOS.map { it.label }
        )
        VideoAspectRatio.ALL_RATIOS.forEach { ratio ->
            assertTrue("HD width must be >= 720 for ${ratio.label}", ratio.widthHd >= 720)
            assertTrue("HD height must be >= 720 for ${ratio.label}", ratio.heightHd >= 720)
        }
    }

    @Test
    fun hiddenProviderOrderIsExact() {
        assertEquals(
            listOf(
                VideoProviderId.AGNES,
                VideoProviderId.CLOD,
                VideoProviderId.MAGIC_HOUR,
                VideoProviderId.FREE_SCENE
            ),
            SharedVideoService.providerOrder()
        )
    }

    @Test
    fun capabilityHandlesAllDurationsThreeToTenSeconds() {
        val agnes = AiVideoProviders.CAPABILITIES.getValue(VideoProviderId.AGNES)
        assertEquals(4, agnes.requestDurationFor(3))
        assertTrue(agnes.canServe(3, VideoAspectRatio.PORTRAIT_9_16, true))
        for (sec in 3..10) {
            VideoProviderId.entries.forEach { id ->
                val cap = AiVideoProviders.CAPABILITIES.getValue(id)
                assertTrue("$id must serve ${sec}s", cap.canServe(sec, VideoAspectRatio.PORTRAIT_9_16, true))
            }
        }
    }

    @Test
    fun exactDurationHelpersRejectShortAndAcceptExact() {
        assertTrue(VideoTrimmer.isDurationAcceptable(5_000L, 5))
        assertTrue(VideoTrimmer.isDurationAcceptable(5_200L, 5))
        assertFalse(VideoTrimmer.isDurationAcceptable(4_000L, 5))
        assertTrue(VideoTrimmer.isShorterThanTarget(4_000L, 5))
        assertFalse(VideoTrimmer.isShorterThanTarget(6_500L, 5))
    }

    @Test
    fun outputFileNameHasExactFormatAndNoProviderName() {
        val name = VideoTrimmer.buildOutputFileName(seconds = 7, nowMs = 1_767_110_400_000L)
        assertTrue("Expected video_<date>_7s.mp4, got $name", name.matches(Regex("^video_\\d{8}_\\d{6}_7s\\.mp4$")))
        val lower = name.lowercase()
        assertFalse(lower.contains("agnes"))
        assertFalse(lower.contains("clod"))
        assertFalse(lower.contains("magic"))
        assertFalse(lower.contains("groq"))
        assertFalse(lower.contains("gemini"))
    }

    @Test
    fun imageToVideoPromptIncludesFaceLock() {
        val normal = SharedVideoService.buildEffectiveVideoPrompt("Man smiles", isImageToVideo = true, strongerFaceLock = false)
        assertTrue(normal.contains("exact same person"))
        assertTrue(normal.contains("no face morphing"))

        val strict = SharedVideoService.buildEffectiveVideoPrompt("Man smiles", isImageToVideo = true, strongerFaceLock = true)
        assertTrue(strict.contains("STRICT FACE LOCK"))
        assertTrue(strict.contains("Zero face morphing"))

        val t2v = SharedVideoService.buildEffectiveVideoPrompt("City street at night", isImageToVideo = false)
        assertEquals("City street at night", t2v)
    }

    @Test
    fun urduStatusAndErrorContainNoProviderNames() {
        assertEquals("ویڈیو بن رہی ہے، تھوڑا انتظار کریں", SharedVideoService.URDU_STATUS_GENERATING)
        assertEquals("ویڈیو نہیں بن سکی، دوبارہ کوشش کریں", SharedVideoService.URDU_ERROR_FAILED)
        val combined = "${SharedVideoService.URDU_STATUS_GENERATING} ${SharedVideoService.URDU_ERROR_FAILED}".lowercase()
        assertFalse(combined.contains("agnes"))
        assertFalse(combined.contains("clod"))
        assertFalse(combined.contains("magic"))
    }

    @Test
    fun providerPayloadsMatchSpecifications() {
        val agnes = AiVideoProviders.buildAgnesCreatePayload("Walking", 5, VideoAspectRatio.PORTRAIT_9_16, "data:image/jpeg;base64,abc")
        assertEquals("agnes-video-2.5-flash", agnes.getString("model"))
        assertEquals(5, agnes.getInt("seconds"))
        assertEquals(720, agnes.getInt("width"))
        assertEquals(1280, agnes.getInt("height"))
        assertEquals("data:image/jpeg;base64,abc", agnes.getString("first_frame_image"))

        val clod = AiVideoProviders.buildClodCreatePayload("Walking", 6, VideoAspectRatio.LANDSCAPE_16_9, null)
        assertEquals(6, clod.getInt("duration"))
        assertEquals("16:9", clod.getString("aspect_ratio"))
        assertEquals("720p", clod.getString("resolution"))

        val mhI2v = AiVideoProviders.buildMagicHourCreatePayload("Walking", 8, VideoAspectRatio.SQUARE_1_1, "data:image/jpeg;base64,xyz")
        assertEquals(8, mhI2v.getInt("end_seconds"))
        assertEquals("data:image/jpeg;base64,xyz", mhI2v.getJSONObject("assets").getString("image_file_path"))

        val mhT2v = AiVideoProviders.buildMagicHourCreatePayload("Walking", 4, VideoAspectRatio.PORTRAIT_4_5, null)
        assertEquals("4:5", mhT2v.getString("aspect_ratio"))
        assertEquals(4, mhT2v.getInt("end_seconds"))
    }

    @Test
    fun clodDailyLimitIsTrackedInternallyAndResetsNextDay() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = AiKeyStore(context)
        val day1 = "2026-12-30"
        val day2 = "2026-12-31"
        assertEquals(0, store.getClodDailyUseCount(day1))
        assertTrue(store.canUseClodToday(maxDailyUses = 2, dayKey = day1))
        store.recordClodUse(day1)
        assertTrue(store.canUseClodToday(maxDailyUses = 2, dayKey = day1))
        store.recordClodUse(day1)
        assertFalse(store.canUseClodToday(maxDailyUses = 2, dayKey = day1))
        assertTrue(store.canUseClodToday(maxDailyUses = 2, dayKey = day2))
    }
}
