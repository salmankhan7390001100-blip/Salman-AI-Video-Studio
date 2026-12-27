package com.example

import com.example.ai.AiImageSize
import com.example.ai.AiImageStyle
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
import java.io.ByteArrayOutputStream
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
        assertEquals("gemini-3.5-flash-lite", PersonalAiClient.GEMINI_MODEL)
        assertEquals("@cf/black-forest-labs/flux-1-schnell", PersonalAiClient.CLOUDFLARE_IMAGE_MODEL)
        assertEquals(3, AiImageSize.entries.size)
        assertEquals(6, AiImageStyle.entries.size)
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
}
