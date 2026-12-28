package com.example

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.example.ai.AiImageSize
import com.example.ai.AiProvider
import com.example.ai.AiResult
import com.example.ai.AiTaskType
import com.example.ai.CloudflareAiClient
import com.example.ai.ProviderHealthTracker
import com.example.ai.ProviderTestLabel
import com.example.ai.SharedAiService
import com.example.ai.classifyProviderTestError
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
            listOf(AiProvider.GROQ, AiProvider.GEMINI, AiProvider.CLOUDFLARE),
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

        // 404 does not trigger cooldown
        tracker.recordHttpFailure(AiProvider.GROQ, 404)
        assertFalse(tracker.isCoolingDown(AiProvider.GROQ))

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
        assertEquals("Server busy try later", ProviderTestLabel.SERVER_BUSY.text)
        assertEquals(
            ProviderTestLabel.SERVER_BUSY,
            classifyProviderTestError(AiResult.Error("Rate limit", statusCode = 429), hasKey = true)
        )
        assertEquals(
            ProviderTestLabel.SERVER_BUSY,
            classifyProviderTestError(AiResult.Error("Request took too long"), hasKey = true)
        )
    }

    @Test
    fun cloudflareFlux2Helpers_rewritePromptAndResizeBelow512() {
        val rewritten = CloudflareAiClient.rewriteFluxEditPrompt("make background sunset")
        assertEquals(
            "Edit image 0: make background sunset. Keep the same person, same face, same pose and same composition. Change only what was asked.",
            rewritten
        )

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
}
