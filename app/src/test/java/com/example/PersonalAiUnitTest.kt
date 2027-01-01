package com.example

import com.example.ai.AiImageSize
import com.example.ai.AiImageStyle
import com.example.ai.ChatTurn
import com.example.ai.ImageUploadHelper
import com.example.ai.PersonalAiClient
import com.example.data.AiChatMessage
import com.example.data.AiChatSession
import com.example.data.AiGeneratedImageRecord
import com.example.data.AiHistoryJsonCodec
import com.example.utils.containsUrduOrArabic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.example.ai.ImageLoadResult
import kotlinx.coroutines.runBlocking
import org.robolectric.RuntimeEnvironment
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.SocketTimeoutException
import java.net.UnknownHostException

@RunWith(RobolectricTestRunner::class)
class PersonalAiUnitTest {

    @Test
    fun cloudflareAccountIdValidation_acceptsValidHexOnly() {
        assertTrue(PersonalAiClient.isValidCloudflareAccountId("a1b2c3d4e5f60718293a4b5c6d7e8f90"))
        assertTrue(PersonalAiClient.isValidCloudflareAccountId("  0123456789ABCDEF0123456789abcdef  "))
        assertFalse(PersonalAiClient.isValidCloudflareAccountId(""))
        assertFalse(PersonalAiClient.isValidCloudflareAccountId("short123"))
        assertFalse(PersonalAiClient.isValidCloudflareAccountId("../admin/accounts/1234567890abcdef"))
        assertFalse(PersonalAiClient.isValidCloudflareAccountId("not-valid-hex-account-id-123456"))
    }

    @Test
    fun modelConstants_matchRequiredModels() {
        assertEquals(
            listOf("gemini-3.5-flash-lite"),
            PersonalAiClient.GEMINI_CHAT_MODELS
        )
        assertFalse(PersonalAiClient.GEMINI_CHAT_MODELS.contains("gemini-2.5-flash"))
        assertFalse(PersonalAiClient.GEMINI_CHAT_MODELS.contains("gemini-2.5-flash-lite"))
        assertFalse(PersonalAiClient.GEMINI_CHAT_MODELS.contains("gemini-3.8-flash"))
        assertEquals(
            listOf("gemini-2.5-flash-image", "gemini-2.0-flash-preview-image-generation"),
            PersonalAiClient.GEMINI_IMAGE_EDIT_MODELS
        )
        assertEquals("@cf/black-forest-labs/flux-1-schnell", PersonalAiClient.CLOUDFLARE_IMAGE_MODEL)
        assertEquals(8, AiImageSize.entries.size)
        assertEquals(
            listOf("Cartoon 3D", "Realistic", "Anime", "Logo", "Poster"),
            AiImageStyle.entries.map { it.label }
        )
        assertEquals(
            "Hello world 1",
            com.example.ai.ChatTtsPlayer.sanitizeForSpeech("**Hello** `world` #1")
        )
    }

    @Test
    fun orderedModels_movesPreferredFirstWithoutDroppingFallbacks() {
        val defaults = listOf(
            "gemini-3.5-flash-lite",
            "fallback-model"
        )
        assertEquals(defaults, PersonalAiClient.orderedModels(defaults, null))
        assertEquals(
            listOf(
                "fallback-model",
                "gemini-3.5-flash-lite"
            ),
            PersonalAiClient.orderedModels(defaults, "fallback-model")
        )
        assertEquals(defaults, PersonalAiClient.orderedModels(defaults, "unknown-model"))
    }

    @Test
    fun isModelUnavailableError_detects404AndNotFound() {
        assertTrue(PersonalAiClient.isModelUnavailableError(404, ""))
        assertTrue(PersonalAiClient.isModelUnavailableError(400, """{"error":{"message":"Model not found"}}"""))
        assertFalse(PersonalAiClient.isModelUnavailableError(401, """{"error":{"message":"Unauthorized"}}"""))
        assertFalse(PersonalAiClient.isModelUnavailableError(429, """{"error":{"message":"Quota exceeded"}}"""))
    }

    @Test
    fun shouldRetryWithNextModel_retriesTransientAndModelErrorsOnly() {
        assertTrue(PersonalAiClient.shouldRetryWithNextModel(404, ""))
        assertTrue(PersonalAiClient.shouldRetryWithNextModel(408, ""))
        assertTrue(PersonalAiClient.shouldRetryWithNextModel(429, """{"error":{"message":"Quota exceeded"}}"""))
        assertTrue(PersonalAiClient.shouldRetryWithNextModel(500, """{"error":{"message":"Internal error"}}"""))
        assertTrue(PersonalAiClient.shouldRetryWithNextModel(502, ""))
        assertTrue(PersonalAiClient.shouldRetryWithNextModel(503, """{"error":{"message":"High demand"}}"""))
        assertTrue(PersonalAiClient.shouldRetryWithNextModel(504, ""))
        assertTrue(PersonalAiClient.shouldRetryWithNextModel(400, """{"error":{"message":"Model not found"}}"""))

        assertFalse(PersonalAiClient.shouldRetryWithNextModel(401, """{"error":{"message":"Unauthorized"}}"""))
        assertFalse(PersonalAiClient.shouldRetryWithNextModel(403, """{"error":{"message":"Forbidden"}}"""))
        assertFalse(
            PersonalAiClient.shouldRetryWithNextModel(
                400,
                """{"error":{"message":"API key not valid. Please pass a valid API key."}}"""
            )
        )
        assertFalse(
            PersonalAiClient.shouldRetryWithNextModel(
                400,
                """{"error":{"message":"Blocked due to safety"}}"""
            )
        )
    }

    @Test
    fun classifyChatIntent_routesEditsQuestionsAndGeneration() {
        assertEquals(
            PersonalAiClient.ChatIntent.IMAGE_EDIT,
            PersonalAiClient.classifyChatIntent("cartoon bana do", hasImage = true)
        )
        assertEquals(
            PersonalAiClient.ChatIntent.IMAGE_EDIT,
            PersonalAiClient.classifyChatIntent("is tarah ki image bana kar do", hasImage = true)
        )
        assertEquals(
            PersonalAiClient.ChatIntent.IMAGE_EDIT,
            PersonalAiClient.classifyChatIntent("background change karo", hasImage = true)
        )
        assertEquals(
            PersonalAiClient.ChatIntent.TEXT_CHAT,
            PersonalAiClient.classifyChatIntent("yeh kya hai?", hasImage = true)
        )
        // Unsure with photo attached defaults to editing the photo
        assertEquals(
            PersonalAiClient.ChatIntent.IMAGE_EDIT,
            PersonalAiClient.classifyChatIntent("sunset vibes", hasImage = true)
        )
        assertEquals(
            PersonalAiClient.ChatIntent.IMAGE_GENERATE,
            PersonalAiClient.classifyChatIntent("ek cute cat ki image bana do", hasImage = false)
        )
        assertEquals(
            PersonalAiClient.ChatIntent.TEXT_CHAT,
            PersonalAiClient.classifyChatIntent("YouTube short ke liye script likho", hasImage = false)
        )
    }

    @Test
    fun errorMapping_returnsSimpleUserMessages() {
        val quota = PersonalAiClient.mapHttpError("Gemini", 429, """{"error":{"message":"Quota exceeded"}}""")
        assertTrue(quota.message.contains("Daily free limit finished"))

        val wrongGemini = PersonalAiClient.mapHttpError(
            "Gemini",
            400,
            """{"error":{"message":"API key not valid. Please pass a valid API key."}}"""
        )
        assertTrue(wrongGemini.isKeyIssue)
        assertTrue(wrongGemini.message.contains("Wrong Gemini API key"))

        val badCfId = PersonalAiClient.mapHttpError("Cloudflare", 404, """{"errors":[{"message":"Not found"}]}""")
        assertTrue(badCfId.isKeyIssue)
        assertTrue(badCfId.message.contains("Account ID"))

        val offline = PersonalAiClient.mapNetworkException("Gemini", UnknownHostException("host"))
        assertTrue(offline.message.contains("No internet"))

        val timeout = PersonalAiClient.mapNetworkException("Cloudflare", SocketTimeoutException("timeout"))
        assertTrue(timeout.message.contains("too long"))
    }

    @Test
    fun urduDetection_identifiesRtlProperly() {
        assertTrue(containsUrduOrArabic("السلام علیکم، ایک ویڈیو اسکرپٹ لکھیں"))
        assertFalse(containsUrduOrArabic("Mujhe ek Islamic reel ki script likh do"))
        assertFalse(containsUrduOrArabic("Write 5 catchy YouTube titles"))
    }

    @Test
    fun chatHistoryCodec_roundTripsUrduAndEnglish() {
        val sessions = listOf(
            AiChatSession(
                id = "chat-1",
                title = "Reel Script",
                updatedAt = 123456L,
                messages = listOf(
                    AiChatMessage(id = "m1", role = "user", text = "Ek Urdu script likho", timestamp = 100L, isRtl = false),
                    AiChatMessage(id = "m2", role = "model", text = "یہ آپ کی ویڈیو کا اسکرپٹ ہے", timestamp = 200L, isRtl = true)
                )
            )
        )
        val encoded = AiHistoryJsonCodec.encodeSessions(sessions)
        val decoded = AiHistoryJsonCodec.decodeSessions(encoded)
        assertEquals(1, decoded.size)
        assertEquals("Reel Script", decoded[0].title)
        assertEquals(2, decoded[0].messages.size)
        assertTrue(decoded[0].messages[1].isRtl)
        assertEquals("یہ آپ کی ویڈیو کا اسکرپٹ ہے", decoded[0].messages[1].text)
    }

    @Test
    fun imageHistoryCodec_roundTripsRecords() {
        val records = listOf(
            AiGeneratedImageRecord(
                id = "img-1",
                originalPrompt = "مسجد کا خوبصورت منظر",
                expandedPrompt = "Serene mosque courtyard at golden hour, warm light",
                styleLabel = "Islamic",
                sizeLabel = "9:16 Short",
                width = 576,
                height = 1024,
                filePath = "/tmp/ai_img-1.jpg",
                mimeType = "image/jpeg",
                createdAt = 999L
            )
        )
        val encoded = AiHistoryJsonCodec.encodeImages(records)
        val decoded = AiHistoryJsonCodec.decodeImages(encoded)
        assertEquals(1, decoded.size)
        assertEquals("Islamic", decoded[0].styleLabel)
        assertEquals(576, decoded[0].width)
        assertEquals(1024, decoded[0].height)
    }

    @Test
    fun cloudflarePayload_containsOnlyPromptAndCompositionHint() {
        val portrait = PersonalAiClient.buildCloudflareImagePayload("golden mosque", AiImageSize.SHORT_9_16)
        assertEquals(1, portrait.length())
        assertTrue(portrait.has("prompt"))
        assertFalse(portrait.has("width"))
        assertFalse(portrait.has("height"))
        assertFalse(portrait.has("num_steps"))
        assertEquals("golden mosque, vertical portrait composition", portrait.getString("prompt"))

        val landscape = PersonalAiClient.buildCloudflareImagePayload("mountain sunrise", AiImageSize.LONG_16_9)
        assertEquals(1, landscape.length())
        assertEquals("mountain sunrise, wide landscape composition", landscape.getString("prompt"))

        val square = PersonalAiClient.buildCloudflareImagePayload("minimal logo", AiImageSize.SQUARE_1_1)
        assertEquals(1, square.length())
        assertEquals("minimal logo", square.getString("prompt"))

        val alreadyHinted = PersonalAiClient.buildCloudflareImagePayload(
            "city street, vertical portrait composition",
            AiImageSize.SHORT_9_16
        )
        assertEquals("city street, vertical portrait composition", alreadyHinted.getString("prompt"))
    }

    @Test
    fun cropImageToAspectRatio_cropsSquareToPortraitAndLandscape() {
        val src = Bitmap.createBitmap(1024, 1024, Bitmap.Config.ARGB_8888)
        val raw = ByteArrayOutputStream().apply {
            src.compress(Bitmap.CompressFormat.PNG, 100, this)
        }.toByteArray()
        src.recycle()

        val portraitBytes = PersonalAiClient.cropImageToAspectRatio(raw, AiImageSize.SHORT_9_16, isPng = true)
        val portraitOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(portraitBytes, 0, portraitBytes.size, portraitOpts)
        assertEquals(1024, portraitOpts.outHeight)
        assertTrue(portraitOpts.outWidth in 575..577)

        val landscapeBytes = PersonalAiClient.cropImageToAspectRatio(raw, AiImageSize.LONG_16_9, isPng = true)
        val landscapeOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(landscapeBytes, 0, landscapeBytes.size, landscapeOpts)
        assertEquals(1024, landscapeOpts.outWidth)
        assertTrue(landscapeOpts.outHeight in 575..577)

        val squareBytes = PersonalAiClient.cropImageToAspectRatio(raw, AiImageSize.SQUARE_1_1, isPng = true)
        assertEquals(raw.size, squareBytes.size)
    }

    @Test
    fun geminiVisionAndEditPayloads_includeInlineImageAndExpectedModels() {
        assertTrue(PersonalAiClient.GEMINI_CHAT_MODELS.contains("gemini-3.5-flash-lite"))
        assertTrue(PersonalAiClient.GEMINI_IMAGE_EDIT_MODELS.contains("gemini-2.5-flash-image"))

        val vision = PersonalAiClient.buildGeminiVisionPayload(
            history = listOf(ChatTurn("user", "Salam")),
            userMessage = "Is tasveer mein kya hai?",
            imageBase64 = "AAAA",
            imageMimeType = "image/jpeg"
        )
        val contents = vision.getJSONArray("contents")
        assertEquals(2, contents.length())
        val lastParts = contents.getJSONObject(1).getJSONArray("parts")
        assertEquals("image/jpeg", lastParts.getJSONObject(0).getJSONObject("inline_data").getString("mime_type"))
        assertEquals("AAAA", lastParts.getJSONObject(0).getJSONObject("inline_data").getString("data"))
        assertEquals("Is tasveer mein kya hai?", lastParts.getJSONObject(1).getString("text"))

        val edit = PersonalAiClient.buildGeminiImageEditPayload(
            userPrompt = "make this cartoon style",
            style = AiImageStyle.CARTOON,
            size = AiImageSize.SHORT_9_16,
            imageBase64 = "BBBB",
            imageMimeType = "image/jpeg"
        )
        val modalities = edit.getJSONObject("generationConfig").getJSONArray("responseModalities")
        assertEquals("TEXT", modalities.getString(0))
        assertEquals("IMAGE", modalities.getString(1))
        val editParts = edit.getJSONArray("contents").getJSONObject(0).getJSONArray("parts")
        assertEquals("BBBB", editParts.getJSONObject(0).getJSONObject("inline_data").getString("data"))
        assertTrue(editParts.getJSONObject(1).getString("text").contains("make this cartoon style"))
    }

    @Test
    fun parseGeminiImageReply_supportsCamelAndSnakeCase() {
        val camel = """{"candidates":[{"content":{"parts":[{"inlineData":{"mimeType":"image/png","data":"YWJj"}}]}}]}"""
        assertEquals("image/png" to "YWJj", PersonalAiClient.parseGeminiImageReply(camel))

        val snake = """{"candidates":[{"content":{"parts":[{"inline_data":{"mime_type":"image/jpeg","data":"eHl6"}}]}}]}"""
        assertEquals("image/jpeg" to "eHl6", PersonalAiClient.parseGeminiImageReply(snake))
    }

    @Test
    fun chatHistoryCodec_roundTripsOptionalImagePath() {
        val session = AiChatSession(
            id = "chat-img",
            title = "Photo Q&A",
            messages = listOf(
                AiChatMessage(role = "user", text = "What is this?", imagePath = "/files/att_1.jpg"),
                AiChatMessage(role = "model", text = "This is a mountain.")
            )
        )
        val decoded = AiHistoryJsonCodec.decodeSessions(AiHistoryJsonCodec.encodeSessions(listOf(session)))
        assertEquals("/files/att_1.jpg", decoded[0].messages[0].imagePath)
        assertEquals(null, decoded[0].messages[1].imagePath)
    }

    @Test
    fun imageUploadSampleSize_downscalesLargePhotos() {
        assertEquals(1, ImageUploadHelper.calculateInSampleSize(1024, 768, 1024))
        assertTrue(ImageUploadHelper.calculateInSampleSize(4032, 3024, 1024) >= 2)
    }

    @Test
    fun loadAndPrepareImage_returnsRealErrorOnEmptyOrCorruptFile(): Unit = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val emptyFile = File.createTempFile("empty_test_", ".jpg", context.cacheDir).apply {
            writeBytes(ByteArray(0))
        }
        val emptyResult = ImageUploadHelper.loadAndPrepareImage(context, Uri.fromFile(emptyFile))
        assertTrue(emptyResult is ImageLoadResult.Error)
        assertTrue((emptyResult as ImageLoadResult.Error).message.contains("empty", ignoreCase = true))
        emptyFile.delete()

        val missingFile = File(context.cacheDir, "does_not_exist_12345.jpg")
        val missingResult = ImageUploadHelper.loadAndPrepareImage(context, Uri.fromFile(missingFile))
        assertTrue("Expected Error for missing file but got $missingResult", missingResult is ImageLoadResult.Error)
        assertTrue((missingResult as ImageLoadResult.Error).message.isNotBlank())
    }

    @Test
    fun loadAndPrepareImage_loadsAndConvertsLargePngToJpegInCache(): Unit = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val srcFile = File.createTempFile("sample_src_", ".png", context.cacheDir)
        val bmp = Bitmap.createBitmap(1600, 1200, Bitmap.Config.ARGB_8888)
        srcFile.outputStream().use { out -> bmp.compress(Bitmap.CompressFormat.PNG, 100, out) }
        bmp.recycle()

        val result = ImageUploadHelper.loadAndPrepareImage(
            context = context,
            uri = Uri.fromFile(srcFile),
            folderName = "ai_edit_cache",
            useCacheDir = true
        )
        srcFile.delete()

        assertTrue("Expected Success but got $result", result is ImageLoadResult.Success)
        val prepared = (result as ImageLoadResult.Success).image
        assertTrue(prepared.file.exists())
        assertTrue(prepared.file.length() > 0L)
        assertEquals("image/jpeg", prepared.mimeType)
        assertTrue(prepared.width <= 1024)
        assertTrue(prepared.height <= 1024)
        prepared.file.delete()
    }

    @Test
    fun localSceneFallbackBitmap_createsNonEmptyJpegFile() {
        val context = RuntimeEnvironment.getApplication()
        val outFile = File(context.cacheDir, "scene_fallback_test_${System.currentTimeMillis()}.jpg")
        try {
            val generated = com.example.ai.VideoTrimmer.createStyledSceneBitmapFile(
                prompt = "A calm sunset over Lahore",
                width = 512,
                height = 512,
                sceneIndex = 0,
                outputFile = outFile
            )
            org.junit.Assert.assertNotNull("Expected styled fallback JPEG to be created", generated)
            assertTrue("Expected styled fallback JPEG to exist", generated!!.exists())
            assertTrue("Expected styled fallback JPEG to be non-empty", generated.length() > 0L)
        } finally {
            outFile.delete()
        }
    }

    @Test
    fun autoEditBeatMusic_generatesValidRiffWaveBytes() {
        val bytes = com.example.ai.SoundLibraryClient.generateCategoryToneWavBytes(
            presetId = "happy_bounce",
            durationSec = 3f
        )
        assertTrue("WAV output should contain header + PCM samples", bytes.size > 44)
        val riff = String(bytes, 0, 4, Charsets.US_ASCII)
        val wave = String(bytes, 8, 4, Charsets.US_ASCII)
        assertEquals("RIFF", riff)
        assertEquals("WAVE", wave)
    }

    @Test
    fun videoDownloadProgress_formatsPercentageAndMegabytes() {
        val withTotal = com.example.ai.AiVideoProviders.formatDownloadProgress(
            providerName = "BigModel",
            downloadedBytes = 5L * 1024L * 1024L,
            totalBytes = 10L * 1024L * 1024L
        )
        assertEquals("Downloading MP4 from BigModel... 50% (5.0 / 10.0 MB)", withTotal)

        val unknownTotal = com.example.ai.AiVideoProviders.formatDownloadProgress(
            providerName = "BigModel",
            downloadedBytes = 3L * 1024L * 1024L,
            totalBytes = -1L
        )
        assertEquals("Downloading MP4 from BigModel... 3.0 MB", unknownTotal)
    }
}
