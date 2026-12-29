package com.example

import com.example.ai.AiImageSize
import com.example.ai.ChatTurn
import com.example.ai.GroqClient
import com.example.ai.PersonalAiClient
import com.example.ai.SavedAiKeys
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class GroqIntegrationUnitTest {

    @Test
    fun groqModelLists_matchExactRequiredOrder() {
        assertEquals(
            listOf(
                "openai/gpt-oss-120b",
                "openai/gpt-oss-20b",
                "qwen/qwen3.8-27b"
            ),
            GroqClient.GROQ_CHAT_MODELS
        )
        assertEquals(
            listOf(
                "qwen/qwen3.8-27b",
                "meta-models/muse-spark-open"
            ),
            GroqClient.GROQ_VISION_MODELS
        )
        assertEquals("whisper-large-v3-turbo", GroqClient.GROQ_WHISPER_MODEL)
    }

    @Test
    fun groqChatPayload_andReplyParser_workCorrectly() {
        val payload = GroqClient.buildChatPayload(
            model = "openai/gpt-oss-120b",
            history = listOf(
                ChatTurn("user", "Salam"),
                ChatTurn("model", "Wa Alaikum Salam")
            ),
            userMessage = "How are you?"
        )
        assertEquals("openai/gpt-oss-120b", payload.getString("model"))
        val messages = payload.getJSONArray("messages")
        // system + 2 history + 1 current user
        assertEquals(4, messages.length())
        assertEquals("assistant", messages.getJSONObject(2).getString("role"))
        assertEquals("user", messages.getJSONObject(3).getString("role"))
        assertEquals("How are you?", messages.getJSONObject(3).getString("content"))

        val replyJson = """{"choices":[{"message":{"role":"assistant","content":"I am doing great!"}}]}"""
        assertEquals("I am doing great!", GroqClient.parseChatReply(replyJson))

        val overridePayload = GroqClient.buildChatPayload(
            model = "openai/gpt-oss-120b",
            history = emptyList(),
            userMessage = "sunset car",
            systemInstruction = "Custom translator system"
        )
        assertEquals(
            "Custom translator system",
            overridePayload.getJSONArray("messages").getJSONObject(0).getString("content")
        )
    }

    @Test
    fun groqVisionPayload_usesRequiredContentArrayFormat() {
        val payload = GroqClient.buildVisionPayload(
            model = "qwen/qwen3.8-27b",
            history = emptyList(),
            question = "What is in this photo?",
            imageBase64 = "YWJjMTIz",
            imageMimeType = "image/jpeg"
        )
        assertEquals("qwen/qwen3.8-27b", payload.getString("model"))
        val userMsg = payload.getJSONArray("messages").getJSONObject(1)
        assertEquals("user", userMsg.getString("role"))
        val content = userMsg.getJSONArray("content")
        assertEquals(2, content.length())
        assertEquals("text", content.getJSONObject(0).getString("type"))
        assertEquals("What is in this photo?", content.getJSONObject(0).getString("text"))
        assertEquals("image_url", content.getJSONObject(1).getString("type"))
        assertEquals(
            "data:image/jpeg;base64,YWJjMTIz",
            content.getJSONObject(1).getJSONObject("image_url").getString("url")
        )
    }

    @Test
    fun groqMultiImageVisionPayload_includesAllFramesInOrder() {
        val payload = GroqClient.buildMultiImageVisionPayload(
            model = "qwen/qwen3.8-27b",
            history = emptyList(),
            question = "Describe this video",
            imagesBase64 = listOf("ZnJhbWUx", "ZnJhbWUy", "ZnJhbWUz"),
            imageMimeType = "image/jpeg"
        )
        assertEquals("qwen/qwen3.8-27b", payload.getString("model"))
        val userMsg = payload.getJSONArray("messages").getJSONObject(1)
        val content = userMsg.getJSONArray("content")
        assertEquals(4, content.length())
        assertEquals("text", content.getJSONObject(0).getString("type"))
        assertEquals("data:image/jpeg;base64,ZnJhbWUx", content.getJSONObject(1).getJSONObject("image_url").getString("url"))
        assertEquals("data:image/jpeg;base64,ZnJhbWUy", content.getJSONObject(2).getJSONObject("image_url").getString("url"))
        assertEquals("data:image/jpeg;base64,ZnJhbWUz", content.getJSONObject(3).getJSONObject("image_url").getString("url"))
    }

    @Test
    fun cloudflareChatParser_andPollinationsUrl_workCorrectly() {
        val cfReply = """{"result":{"response":"Hello from Cloudflare"},"success":true}"""
        assertEquals("Hello from Cloudflare", PersonalAiClient.parseCloudflareChatReply(cfReply))

        val cfOpenAiReply = """{"result":{"choices":[{"message":{"content":"Hi via choices"}}]},"success":true}"""
        assertEquals("Hi via choices", PersonalAiClient.parseCloudflareChatReply(cfOpenAiReply))

        val pollUrl = PersonalAiClient.buildPollinationsImageUrl("golden sunset mosque", AiImageSize.SHORT_9_16)
        assertTrue(pollUrl.startsWith("https://image.pollinations.ai/prompt/golden%20sunset%20mosque"))
        assertTrue(pollUrl.contains("width=720"))
        assertTrue(pollUrl.contains("height=1280"))
        assertFalse(pollUrl.contains("nologo=true"))
    }

    @Test
    fun savedAiKeys_tracksGroqKeyFlag() {
        assertFalse(SavedAiKeys().hasGroqKey)
        assertTrue(SavedAiKeys(groqApiKey = "gsk_example_placeholder").hasGroqKey)
    }
}
