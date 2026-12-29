package com.example

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.example.ai.AiAttemptHistoryBuffer
import com.example.ai.AiAttemptLog
import com.example.ai.AiImageSize
import com.example.ai.AiProvider
import com.example.ai.AiResult
import com.example.ai.AiTaskType
import com.example.ai.CloudflareAiClient
import com.example.ai.ProviderHealthTracker
import com.example.ai.ProviderTestLabel
import com.example.ai.SharedAiService
import com.example.ai.TestConnectionResult
import com.example.ai.VideoUnderstandingHelper
import com.example.ai.classifyProviderTestError
import com.example.data.AiChatMessage
import com.example.data.AiChatSession
import com.example.data.AiHistoryJsonCodec
import com.example.model.AiEditStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayOutputStream

@RunWith(RobolectricTestRunner::class)
class SharedAiServiceUnitTest {

    @Test
    fun providerOrder_matchesExactSpecificationForAllTasks() {
        assertEquals(
            listOf(AiProvider.GROQ, AiProvider.CLOUDFLARE, AiProvider.GEMINI),
            SharedAiService.providerOrderFor(AiTaskType.CHAT)
        )
        assertEquals(
            listOf(AiProvider.GROQ, AiProvider.CLOUDFLARE, AiProvider.GEMINI),
            SharedAiService.providerOrderFor(AiTaskType.VISION)
        )
        assertEquals(
            listOf(AiProvider.CLOUDFLARE, AiProvider.GEMINI),
            SharedAiService.providerOrderFor(AiTaskType.IMAGE_EDIT)
        )
        assertFalse(SharedAiService.providerOrderFor(AiTaskType.IMAGE_EDIT).contains(AiProvider.GROQ))
        assertEquals(
            listOf(AiProvider.CLOUDFLARE, AiProvider.POLLINATIONS),
            SharedAiService.providerOrderFor(AiTaskType.IMAGE_GENERATE)
        )
        assertEquals(
            listOf(AiProvider.GROQ, AiProvider.CLOUDFLARE, AiProvider.GEMINI),
            SharedAiService.providerOrderFor(AiTaskType.SCRIPT)
        )
        assertEquals(
            listOf(AiProvider.GROQ, AiProvider.CLOUDFLARE),
            SharedAiService.providerOrderFor(AiTaskType.TRANSCRIBE)
        )
        assertEquals(
            listOf(AiProvider.GROQ, AiProvider.CLOUDFLARE, AiProvider.GEMINI),
            SharedAiService.providerOrderFor(AiTaskType.VIDEO_HELP)
        )
    }

    @Test
    fun imageRatioOptions_matchExactPixelDimensions() {
        assertEquals(7, AiImageSize.GENERATE_OPTIONS.size)
        assertFalse(AiImageSize.GENERATE_OPTIONS.contains(AiImageSize.ORIGINAL))
        assertEquals(8, AiImageSize.EDIT_OPTIONS.size)
        assertEquals(AiImageSize.ORIGINAL, AiImageSize.EDIT_OPTIONS.first())

        assertEquals(1024 to 1024, AiImageSize.SQUARE_1_1.width to AiImageSize.SQUARE_1_1.height)
        assertEquals(1024 to 1280, AiImageSize.PORTRAIT_4_5.width to AiImageSize.PORTRAIT_4_5.height)
        assertEquals(960 to 1280, AiImageSize.PORTRAIT_3_4.width to AiImageSize.PORTRAIT_3_4.height)
        assertEquals(720 to 1280, AiImageSize.SHORT_9_16.width to AiImageSize.SHORT_9_16.height)
        assertEquals(1280 to 720, AiImageSize.LONG_16_9.width to AiImageSize.LONG_16_9.height)
        assertEquals(1280 to 960, AiImageSize.LANDSCAPE_4_3.width to AiImageSize.LANDSCAPE_4_3.height)
        assertEquals(1280 to 853, AiImageSize.LANDSCAPE_3_2.width to AiImageSize.LANDSCAPE_3_2.height)
    }

    @Test
    fun providerHealthTracker_coolsDownForTwoMinutesOn429Or503Only() {
        var now = 1_000_000L
        val tracker = ProviderHealthTracker(clockMs = { now })

        // 400, 401, 403, 404 must NEVER trigger cooldown
        listOf(400, 401, 403, 404).forEach { code ->
            tracker.recordHttpFailure(AiProvider.GROQ, code)
            assertFalse("Expected no cooldown for HTTP $code", tracker.isCoolingDown(AiProvider.GROQ))
        }

        // 503 triggers 2-minute cooldown
        tracker.recordHttpFailure(AiProvider.GROQ, 503)
        assertTrue(tracker.isCoolingDown(AiProvider.GROQ))
        now += 119_999L
        assertTrue(tracker.isCoolingDown(AiProvider.GROQ))
        now += 1L
        assertFalse(tracker.isCoolingDown(AiProvider.GROQ))

        // 429 triggers 2-minute cooldown and success clears it
        tracker.recordHttpFailure(AiProvider.CLOUDFLARE, 429)
        assertTrue(tracker.isCoolingDown(AiProvider.CLOUDFLARE))
        tracker.recordSuccess(AiProvider.CLOUDFLARE)
        assertFalse(tracker.isCoolingDown(AiProvider.CLOUDFLARE))
    }

    @Test
    fun classifyProviderTestError_returnsExactRequestedLabels() {
        assertEquals(
            ProviderTestLabel.KEY_MISSING,
            classifyProviderTestError(AiResult.Error("missing"), hasKey = false)
        )
        assertEquals(
            ProviderTestLabel.KEY_WRONG,
            classifyProviderTestError(AiResult.Error("Unauthorized", statusCode = 401, isKeyIssue = true), hasKey = true)
        )
        assertEquals(
            ProviderTestLabel.KEY_WRONG,
            classifyProviderTestError(AiResult.Error("Forbidden", statusCode = 403, isKeyIssue = true), hasKey = true)
        )
        assertEquals(
            ProviderTestLabel.SERVER_BUSY,
            classifyProviderTestError(AiResult.Error("High demand", statusCode = 503), hasKey = true)
        )
        assertEquals("Server busy", ProviderTestLabel.SERVER_BUSY.text)
        assertEquals(
            ProviderTestLabel.SERVER_BUSY,
            classifyProviderTestError(AiResult.Error("Rate limit", statusCode = 429), hasKey = true)
        )
        assertEquals(
            ProviderTestLabel.SERVER_BUSY,
            classifyProviderTestError(AiResult.Error("Request took too long"), hasKey = true)
        )

        assertEquals("Working (200)", TestConnectionResult(ProviderTestLabel.WORKING, 200).displayText)
        assertEquals("Key missing", TestConnectionResult(ProviderTestLabel.KEY_MISSING, null).displayText)
        assertEquals("Key wrong (401)", TestConnectionResult(ProviderTestLabel.KEY_WRONG, 401).displayText)
        assertEquals("Server busy (503)", TestConnectionResult(ProviderTestLabel.SERVER_BUSY, 503).displayText)
    }

    @Test
    fun cloudflareFlux2Helpers_rewritePromptAndResizeBelow512() {
        val rewritten = CloudflareAiClient.rewriteFluxEditPrompt("make background sunset")
        assertEquals(
            "Edit image 0: make background sunset. Keep the exact same face, same identity, same skin tone. Photorealistic. Change only what was asked.",
            rewritten
        )
    }

    @Test
    fun imagePromptTranslator_cleansOutputAndPreservesExactSystemRules() {
        assertEquals(
            "You convert image instructions into one clear English image prompt. " +
                "The user may write in Urdu, Roman Urdu or English. " +
                "Rules: output ONLY the English prompt, nothing else. Keep every detail the user asked for. " +
                "If user says same face, same person, do not make cartoon, realistic, write: photorealistic, keep the exact same face and identity. " +
                "If user asks animated or cartoon style, write that style clearly. Never include both realistic and cartoon. " +
                "Describe background, lighting, clothing, pose and camera angle. Maximum 60 words.",
            SharedAiService.IMAGE_PROMPT_TRANSLATOR_SYSTEM
        )
        assertEquals(
            "Photorealistic portrait at sunset",
            SharedAiService.cleanTranslatedImagePrompt("```\"Prompt: Photorealistic portrait at sunset\"```")
        )
        val eightyWords = (1..80).joinToString(" ") { "word$it" }
        assertEquals(60, SharedAiService.cleanTranslatedImagePrompt(eightyWords).split(" ").size)
    }

    @Test
    fun cloudflareResize_capsLongestSideAt512() {

        val large = Bitmap.createBitmap(1200, 800, Bitmap.Config.ARGB_8888)
        val raw = ByteArrayOutputStream().apply {
            large.compress(Bitmap.CompressFormat.JPEG, 90, this)
        }.toByteArray()
        large.recycle()

        val resized = CloudflareAiClient.resizeImageToMaxSide(raw, 512)
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(resized, 0, resized.size, opts)
        assertTrue(opts.outWidth <= 512)
        assertTrue(opts.outHeight <= 512)
        assertEquals(512, opts.outWidth)
    }

    @Test
    fun resolveOutputDimensions_preservesAspectRatioForOriginal() {
        val src = Bitmap.createBitmap(1600, 900, Bitmap.Config.ARGB_8888)
        val raw = ByteArrayOutputStream().apply {
            src.compress(Bitmap.CompressFormat.JPEG, 85, this)
        }.toByteArray()
        src.recycle()

        val (w, h) = SharedAiService.resolveOutputDimensions(AiImageSize.ORIGINAL, raw)
        assertEquals(1024, w)
        assertTrue(h in 560..592)

        val (fixedW, fixedH) = SharedAiService.resolveOutputDimensions(AiImageSize.PORTRAIT_4_5, raw)
        assertEquals(1024, fixedW)
        assertEquals(1280, fixedH)
    }

    @Test
    fun extractJsonObjectAndParsers_handleMarkdownFencesAndValidPayloads() {
        val fencedAutoEdit = """
            ```json
            {
              "summary": "Fast punchy reel",
              "decisions": [
                {
                  "assetId": "demo_city",
                  "assetName": "City Intro",
                  "sourceStart": 0.0,
                  "duration": 3.5,
                  "reason": "Strong hook",
                  "suggestedEffect": "ZOOM_IN",
                  "suggestedTransition": "CROSSFADE",
                  "caption": "Salaam doston"
                }
              ]
            }
            ```
        """.trimIndent()
        val plan = SharedAiService.parseAutoEditPlan(fencedAutoEdit, AiEditStyle.CINEMATIC_REEL, emptyList())
        assertNotNull(plan)
        assertEquals(1, plan!!.decisions.size)
        assertEquals("City Intro", plan.decisions[0].assetName)

        val scenesJson = """{"scenes":[{"sceneNumber":1,"narration":"السلام علیکم","visualPrompt":"Sunrise over mountains","duration":4.0,"suggestedTransition":"ZOOM","musicMood":"Calm"}]}"""
        val scenes = SharedAiService.parseScriptScenes(scenesJson)
        assertEquals(1, scenes.size)
        assertTrue(scenes[0].rtl)

        val cuesJson = """{"cues":[{"startTime":0.0,"duration":2.5,"text":"Welcome back"}]}"""
        val cues = SharedAiService.parseCaptionCues(cuesJson)
        assertEquals(1, cues.size)
        assertEquals("Welcome back", cues[0].text)
    }

    @Test
    fun cloudflareVision_usesTopLevelDataUriAndDetectsAgreementError() {
        val payload = CloudflareAiClient.buildVisionPayload(
            question = "Is tasveer mein kya hai?",
            imageBase64 = "YWJjMTIz"
        )
        assertEquals("data:image/jpeg;base64,YWJjMTIz", payload.getString("image"))
        val msgs = payload.getJSONArray("messages")
        assertEquals(1, msgs.length())
        assertEquals("user", msgs.getJSONObject(0).getString("role"))
        assertEquals("Is tasveer mein kya hai?", msgs.getJSONObject(0).getString("content"))

        assertTrue(CloudflareAiClient.isLicenseAgreementError(403, """{"errors":[{"code":5016,"message":"Please accept"}]}"""))
        assertTrue(CloudflareAiClient.isLicenseAgreementError(403, "You must accept the model agreement first"))
        assertFalse(CloudflareAiClient.isLicenseAgreementError(401, "agreement 5016"))
        assertFalse(CloudflareAiClient.isLicenseAgreementError(403, "Invalid API token"))
    }

    @Test
    fun attemptHistoryBuffer_capsAt20EntriesNewestFirst() {
        val buf = AiAttemptHistoryBuffer()
        for (i in 1..25) {
            buf.add(AiAttemptLog(task = "CHAT", provider = "Groq", model = "m$i", status = "200"))
        }
        val list = buf.snapshot()
        assertEquals(20, list.size)
        assertEquals("m25", list.first().model)
        assertEquals("m6", list.last().model)
    }

    @Test
    fun videoUnderstandingHelpers_computeTimestampsAndExactPrompt() {
        val shortTs = VideoUnderstandingHelper.calculateFrameTimestampsMs(1_500L)
        assertEquals(1, shortTs.size)

        val medTs = VideoUnderstandingHelper.calculateFrameTimestampsMs(10_000L)
        assertEquals(5, medTs.size)
        assertTrue(medTs.zipWithNext().all { (a, b) -> a < b })

        val longTs = VideoUnderstandingHelper.calculateFrameTimestampsMs(180_000L)
        assertEquals(8, longTs.size)
        assertTrue(longTs.first() > 0L && longTs.last() < 180_000L)

        val speechPrompt = VideoUnderstandingHelper.buildVideoUnderstandingPrompt(
            durationSec = 24,
            transcript = "Assalam o alaikum dosto aaj hum Lahore dekhein ge",
            question = "Is video mein kya hai?"
        )
        assertTrue(speechPrompt.contains("24 seconds"))
        assertTrue(speechPrompt.contains("Assalam o alaikum dosto aaj hum Lahore dekhein ge"))
        assertTrue(speechPrompt.contains("5 se 8 lines"))
        assertTrue(speechPrompt.contains("Mercedes G-Wagon"))
        assertTrue(speechPrompt.contains("flags ya badges"))
        assertTrue(speechPrompt.contains("number plates"))
        assertTrue(speechPrompt.contains("bracket mein English"))
        assertTrue(speechPrompt.contains("Is video mein kya hai?"))

        val silentPrompt = VideoUnderstandingHelper.buildVideoUnderstandingPrompt(
            durationSec = 15,
            transcript = "[Music] hi there",
            question = "Is video mein kya ho raha hai?"
        )
        assertTrue(silentPrompt.contains("background music ya sound hai, koi guftagu nahi"))
        assertFalse(silentPrompt.contains("hi there"))
    }

    @Test
    fun cleanTranscript_rejectsNoiseShortAndHallucinations() {
        assertEquals("", VideoUnderstandingHelper.cleanTranscript(""))
        assertEquals("", VideoUnderstandingHelper.cleanTranscript("[Music] (applause)"))
        assertEquals("", VideoUnderstandingHelper.cleanTranscript("hello world"))
        assertEquals("", VideoUnderstandingHelper.cleanTranscript("la la la la"))
        assertEquals("", VideoUnderstandingHelper.cleanTranscript("Thank you for watching"))
        assertEquals("", VideoUnderstandingHelper.cleanTranscript("Subtitles by Amara.org"))
        assertEquals(
            "Aaj hum karachi beach gaye",
            VideoUnderstandingHelper.cleanTranscript("[Music] Aaj hum karachi beach gaye")
        )
    }

    @Test
    fun isRefusalOrErrorText_filtersRefusalsAndAllowsFactualDescriptions() {
        assertTrue(VideoUnderstandingHelper.isRefusalOrErrorText(""))
        assertTrue(VideoUnderstandingHelper.isRefusalOrErrorText("I'm sorry, I cannot analyze this image."))
        assertTrue(VideoUnderstandingHelper.isRefusalOrErrorText("As an AI, I can't assist with that."))
        assertTrue(VideoUnderstandingHelper.isRefusalOrErrorText("This violates safety policy."))
        assertTrue(VideoUnderstandingHelper.isRefusalOrErrorText("Error: server busy"))
        assertTrue(VideoUnderstandingHelper.isRefusalOrErrorText("معذرت، میں اس تصویر کا تجزیہ نہیں کر سکتا۔"))
        assertFalse(
            VideoUnderstandingHelper.isRefusalOrErrorText(
                "A black Mercedes G-Wagon drives down a tree-lined street past a shop sign."
            )
        )
    }

    @Test
    fun buildPolishedImagePrompt_enforcesCleanStyleAndDetails() {
        val shortPrompt = SharedAiService.buildPolishedImagePrompt("Is tasveer mein kya hai?")
        assertTrue(shortPrompt.contains("Is tasveer mein kya hai?"))
        assertTrue(shortPrompt.contains("ek hi summary"))
        assertTrue(shortPrompt.contains("Mercedes G-Wagon"))
        assertTrue(shortPrompt.contains("bracket mein English"))

        val detailPrompt = SharedAiService.buildPolishedImagePrompt("Detail se batao is photo mein kya hai")
        assertTrue(detailPrompt.contains("detail maangi hai"))
    }

    @Test
    fun aiHistoryJsonCodec_roundTripsVideoFieldsAndAttempts() {
        val session = AiChatSession(
            id = "s1",
            title = "Video Test",
            messages = listOf(
                AiChatMessage(
                    id = "m1",
                    role = "user",
                    text = "Explain this clip",
                    videoPath = "/tmp/vid_1.mp4",
                    videoDurationSec = 42,
                    mediaContext = "Summary: sunset beach walk"
                )
            )
        )
        val encoded = AiHistoryJsonCodec.encodeSessions(listOf(session))
        val decoded = AiHistoryJsonCodec.decodeSessions(encoded)
        assertEquals(1, decoded.size)
        val msg = decoded.first().messages.first()
        assertEquals("/tmp/vid_1.mp4", msg.videoPath)
        assertEquals(42, msg.videoDurationSec)
        assertEquals("Summary: sunset beach walk", msg.mediaContext)

        val attempts = listOf(
            AiAttemptLog(
                task = "VIDEO_QA",
                provider = "Groq",
                model = "qwen/qwen3.8-27b",
                status = "200",
                errorSnippet = "",
                timestampMs = 123456L,
                extraInfo = "frames=6, tx=OK"
            )
        )
        val attDecoded = AiHistoryJsonCodec.decodeAttempts(AiHistoryJsonCodec.encodeAttempts(attempts))
        assertEquals(1, attDecoded.size)
        assertEquals("VIDEO_QA", attDecoded.first().task)
        assertEquals("frames=6, tx=OK", attDecoded.first().extraInfo)
    }
}
