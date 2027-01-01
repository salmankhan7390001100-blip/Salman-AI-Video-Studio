package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.ai.AiAttemptLog
import com.example.ai.AiKeyStore
import com.example.ai.AiVideoProviders
import com.example.ai.SavedAiKeys
import com.example.ai.SharedVideoService
import com.example.ai.VideoAspectRatio
import com.example.ai.VideoProviderId
import com.example.ai.VideoTrimmer
import com.example.data.AiHistoryJsonCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
    fun providerOrderIsAgnesBigModelClodMagicHour() {
        val order = SharedVideoService.providerOrder()
        assertEquals(
            listOf(
                VideoProviderId.AGNES,
                VideoProviderId.BIGMODEL,
                VideoProviderId.CLOD
            ),
            order
        )
        assertFalse("Magic Hour must be excluded from auto generation (Has Logo)", order.contains(VideoProviderId.MAGIC_HOUR))
    }

    @Test
    fun geminiTtsSupportsAllSevenVoicesDialogueParsingAndWavHeader() {
        val voiceNames = com.example.ai.StudioVoice.entries.map { it.voiceName }
        assertEquals(
            listOf("Aoede", "Charon", "Puck", "Kore", "Fenrir", "Leda", "Orus"),
            voiceNames
        )
        val parsed = com.example.ai.GeminiTtsClient.parseDialogueLines(
            "Rabbit: Salam dost!\nCat: Kya haal hai?\nElephant: Sab theek!",
            com.example.ai.StudioVoice.AOEDE
        )
        assertEquals(3, parsed.size)
        assertEquals(com.example.ai.StudioVoice.PUCK, parsed[0].voice)
        assertEquals(com.example.ai.StudioVoice.KORE, parsed[1].voice)
        assertEquals(com.example.ai.StudioVoice.FENRIR, parsed[2].voice)

        val wav = com.example.ai.GeminiTtsClient.wrapPcmAsWav(ByteArray(100))
        assertEquals(144, wav.size)
        assertEquals("RIFF", String(wav.copyOfRange(0, 4), Charsets.US_ASCII))
        assertEquals("WAVE", String(wav.copyOfRange(8, 12), Charsets.US_ASCII))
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
        assertFalse(lower.contains("bigmodel"))
        assertFalse(lower.contains("clod"))
        assertFalse(lower.contains("magic"))
        assertFalse(lower.contains("groq"))
        assertFalse(lower.contains("gemini"))
    }

    @Test
    fun shortPromptIsExpandedInternallyAndLongPromptUnchanged() {
        val shortExpanded = SharedVideoService.expandShortPromptIfNeeded("A man smiling")
        assertTrue(shortExpanded.startsWith("A man smiling, "))
        assertTrue(shortExpanded.contains("natural realistic motion"))
        assertTrue(shortExpanded.contains("keep the exact same face"))

        val longPrompt = "A cinematic wide angle shot of a young chef walking slowly through a sunlit bakery kitchen while carrying a warm tray of bread toward the wooden counter with soft dust motes floating in golden morning light"
        assertEquals(longPrompt, SharedVideoService.expandShortPromptIfNeeded(longPrompt))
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
        assertTrue(t2v.startsWith("City street at night"))
        assertFalse(t2v.contains("STRICT FACE LOCK"))
    }

    @Test
    fun agnesTextKeyframeAndReferencePayloadsMatchStrictSpec() {
        // Text to Video: mode="text", NO media fields
        val textPayload = AiVideoProviders.buildAgnesCreatePayload("Walking in park", 5, VideoAspectRatio.PORTRAIT_9_16)
        assertEquals("agnes-video-2.5-flash", textPayload.getString("model"))
        assertEquals("text", textPayload.getString("mode"))
        assertEquals("5", textPayload.getString("seconds"))
        assertEquals("720P", textPayload.getString("size"))
        assertEquals("9:16", textPayload.getString("aspect_ratio"))
        assertFalse(textPayload.has("first_frame"))
        assertFalse(textPayload.has("images"))
        assertFalse(textPayload.has("reference_images"))
        assertFalse(textPayload.has("width"))
        assertFalse(textPayload.has("height"))

        // Image to Video: mode="keyframe", first_frame ONLY, NO images/width/height/reference_images/aspect_ratio
        val keyframePayload = AiVideoProviders.buildAgnesCreatePayload(
            prompt = "Walking",
            requestSec = 6,
            ratio = VideoAspectRatio.PORTRAIT_9_16,
            firstFrameDataUri = "data:image/jpeg;base64,abc"
        )
        assertEquals("agnes-video-2.5-flash", keyframePayload.getString("model"))
        assertEquals("keyframe", keyframePayload.getString("mode"))
        assertEquals("6", keyframePayload.getString("seconds"))
        assertEquals("720P", keyframePayload.getString("size"))
        assertEquals("data:image/jpeg;base64,abc", keyframePayload.getString("first_frame"))
        assertFalse(keyframePayload.has("images"))
        assertFalse(keyframePayload.has("width"))
        assertFalse(keyframePayload.has("height"))
        assertFalse(keyframePayload.has("reference_images"))
        assertFalse(keyframePayload.has("aspect_ratio"))

        // Reference images only: mode="reference", max 5 images
        val refs = (1..7).map { "data:image/jpeg;base64,ref$it" }
        val refPayload = AiVideoProviders.buildAgnesCreatePayload(
            prompt = "Style reference",
            requestSec = 5,
            ratio = VideoAspectRatio.LANDSCAPE_16_9,
            referenceImageDataUris = refs
        )
        assertEquals("reference", refPayload.getString("mode"))
        assertEquals("16:9", refPayload.getString("aspect_ratio"))
        assertEquals(5, refPayload.getJSONArray("images").length())
        assertFalse(refPayload.has("first_frame"))
    }

    @Test
    fun bigModelPayloadMatchesCogVideoXFlashSpec() {
        val t2v = AiVideoProviders.buildBigModelCreatePayload("Ocean waves", VideoAspectRatio.LANDSCAPE_16_9)
        assertEquals("cogvideox-flash", t2v.getString("model"))
        assertEquals("quality", t2v.getString("quality"))
        assertEquals(false, t2v.getBoolean("with_audio"))
        assertEquals("1920x1080", t2v.getString("size"))
        assertEquals(30, t2v.getInt("fps"))
        assertFalse(t2v.has("image_url"))

        val i2vPortrait = AiVideoProviders.buildBigModelCreatePayload("Person waves", VideoAspectRatio.PORTRAIT_9_16, "data:image/jpeg;base64,xyz")
        assertEquals("1080x1920", i2vPortrait.getString("size"))
        assertEquals("data:image/jpeg;base64,xyz", i2vPortrait.getString("image_url"))

        val square = AiVideoProviders.buildBigModelCreatePayload("Cube rotates", VideoAspectRatio.SQUARE_1_1)
        assertEquals("1024x1024", square.getString("size"))
    }

    @Test
    fun clodVideoModelPickerPicksOnlyExplicitlyFreeVideoModels() {
        val paidOnly = """{"data":[{"id":"clod/minimax-h3","pricing":{"per_second":0.15}},{"id":"wan/3.0"}]}"""
        assertNull(AiVideoProviders.pickClodVideoModel(paidOnly))

        val paidAndFree = """{"data":[{"id":"clod/minimax-h3","pricing":{"price":0.2}},{"id":"clod/free-video-v1","pricing":{"price":0}}]}"""
        assertEquals("clod/free-video-v1", AiVideoProviders.pickClodVideoModel(paidAndFree))

        val freeFlag = """{"data":[{"id":"acme/video-gen","is_free":true}]}"""
        assertEquals("acme/video-gen", AiVideoProviders.pickClodVideoModel(freeFlag))

        val freeSuffix = """{"data":[{"id":"acme/video-fast:free"}]}"""
        assertEquals("acme/video-fast:free", AiVideoProviders.pickClodVideoModel(freeSuffix))

        val freeSuffixButPaidPrice = """{"data":[{"id":"acme/video-fast:free","pricing":{"cost":"0.05"}}]}"""
        assertNull(AiVideoProviders.pickClodVideoModel(freeSuffixButPaidPrice))

        val onlyWan21 = """{"data":[{"id":"wan-2.1","pricing":{"price":0}}]}"""
        assertNull(AiVideoProviders.pickClodVideoModel(onlyWan21))
    }

    @Test
    fun magicHourUsesFreeTierLtx25AndRejectsBase64() {
        val mhI2v = AiVideoProviders.buildMagicHourCreatePayload("Walking", 8, VideoAspectRatio.SQUARE_1_1, "api-assets/123/input.jpg")
        assertEquals("ltx-2.5", mhI2v.getString("model"))
        assertEquals("480p", mhI2v.getString("resolution"))
        assertEquals(8, mhI2v.getInt("end_seconds"))
        assertEquals("api-assets/123/input.jpg", mhI2v.getJSONObject("assets").getString("image_file_path"))

        val mhT2v = AiVideoProviders.buildMagicHourCreatePayload("Walking", 4, VideoAspectRatio.PORTRAIT_4_5, null)
        assertEquals("ltx-2.5", mhT2v.getString("model"))
        assertEquals("4:5", mhT2v.getString("aspect_ratio"))
        assertEquals(4, mhT2v.getInt("end_seconds"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun magicHourRejectsBase64DataUri() {
        AiVideoProviders.buildMagicHourCreatePayload(
            prompt = "Walking",
            requestSec = 5,
            ratio = VideoAspectRatio.PORTRAIT_9_16,
            uploadedImageFilePath = "data:image/jpeg;base64,xyz"
        )
    }

    @Test
    fun sanitizeJsonReplacesImageDataWithPlaceholder() {
        val agnes = AiVideoProviders.buildAgnesCreatePayload("Test", 5, VideoAspectRatio.PORTRAIT_9_16, "data:image/jpeg;base64,SECRETBASE64")
        val sanitizedAgnes = AiVideoProviders.sanitizeJsonForDebugLog(agnes)
        assertTrue(sanitizedAgnes.contains("[image]"))
        assertFalse(sanitizedAgnes.contains("SECRETBASE64"))
        assertTrue(sanitizedAgnes.contains("\"mode\":\"keyframe\""))

        val bigModel = AiVideoProviders.buildBigModelCreatePayload("Test", VideoAspectRatio.PORTRAIT_9_16, "data:image/jpeg;base64,OTHERBASE64")
        val sanitizedBm = AiVideoProviders.sanitizeJsonForDebugLog(bigModel)
        assertTrue(sanitizedBm.contains("\"image_url\":\"[image]\""))
        assertFalse(sanitizedBm.contains("OTHERBASE64"))

        val refs = AiVideoProviders.buildAgnesCreatePayload("Refs", 5, VideoAspectRatio.SQUARE_1_1, referenceImageDataUris = listOf("data:image/png;base64,R1", "data:image/png;base64,R2"))
        val sanitizedRefs = AiVideoProviders.sanitizeJsonForDebugLog(refs)
        assertTrue(sanitizedRefs.contains("[\"[image]\",\"[image]\"]"))
        assertFalse(sanitizedRefs.contains("R1"))
    }

    @Test
    fun attemptLogCodecPreservesModeRequestBodyAndFullError() {
        val longError = "HTTP 400 error body: " + "x".repeat(350)
        val logs = listOf(
            AiAttemptLog(
                task = "VIDEO_GEN",
                provider = "Agnes",
                model = "agnes-video-2.5-flash",
                status = "400",
                errorSnippet = longError,
                timestampMs = 123456L,
                mode = "keyframe",
                requestBody = """{"model":"agnes-video-2.5-flash","mode":"keyframe","first_frame":"[image]"}"""
            )
        )
        val decoded = AiHistoryJsonCodec.decodeAttempts(AiHistoryJsonCodec.encodeAttempts(logs))
        assertEquals(1, decoded.size)
        assertEquals("keyframe", decoded[0].mode)
        assertEquals(longError, decoded[0].errorSnippet)
        assertTrue(decoded[0].requestBody.contains("[image]"))
    }

    @Test
    fun savedAiKeysTracksBigModelPresence() {
        assertFalse(SavedAiKeys().hasBigModelKey)
        assertTrue(SavedAiKeys(bigModelApiKey = "test-key").hasBigModelKey)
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
