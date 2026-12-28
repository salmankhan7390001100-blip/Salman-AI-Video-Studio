package com.example.ai

import android.content.Context
import android.util.Base64
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.DataOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/**
 * Groq OpenAI-compatible client for:
 * - Chat completions (openai/gpt-oss-120b -> llama-3.3-70b-versatile -> llama-3.1-8b-instant)
 * - Vision Q&A (qwen/qwen3.6-27b -> llama-4-scout-17b-16e-instruct -> llama-4-maverick-17b-128e-instruct)
 * - Voice transcription (whisper-large-v3-turbo via multipart form-data)
 *
 * Groq does NOT support image editing; never route image edit requests here.
 * API keys are sent only via Authorization header and are never logged.
 */
object GroqClient {

    private const val TAG = "GroqClient"
    private const val CHAT_ENDPOINT = "https://api.groq.com/openai/v1/chat/completions"
    private const val TRANSCRIPTION_ENDPOINT = "https://api.groq.com/openai/v1/audio/transcriptions"

    val GROQ_CHAT_MODELS = listOf(
        "openai/gpt-oss-120b",
        "llama-3.3-70b-versatile",
        "llama-3.1-8b-instant"
    )

    val GROQ_VISION_MODELS = listOf(
        "qwen/qwen3.6-27b",
        "meta-llama/llama-4-scout-17b-16e-instruct",
        "meta-llama/llama-4-maverick-17b-128e-instruct"
    )

    const val GROQ_WHISPER_MODEL = "whisper-large-v3-turbo"

    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val READ_TIMEOUT_CHAT_MS = 60_000
    private const val READ_TIMEOUT_AUDIO_MS = 60_000

    private const val SYSTEM_INSTRUCTION =
        "You are Salman AI Assistant, a helpful general-purpose AI assistant inside a mobile video editing app. " +
            "Answer ANY question accurately and clearly, whether general knowledge, daily life, tech, study, or video creation. " +
            "You fluently understand and reply in Urdu script, Roman Urdu, and English. " +
            "Match the user's language naturally: if they write in Urdu script, reply in clean Urdu script; " +
            "if they write in Roman Urdu, reply in clear Roman Urdu; if in English, reply in English."

    internal fun buildChatPayload(
        model: String,
        history: List<ChatTurn>,
        userMessage: String
    ): JSONObject {
        val messages = JSONArray().apply {
            put(
                JSONObject().apply {
                    put("role", "system")
                    put("content", SYSTEM_INSTRUCTION)
                }
            )
            history.takeLast(12).forEach { turn ->
                if (turn.text.isNotBlank()) {
                    put(
                        JSONObject().apply {
                            put("role", if (turn.role == "model" || turn.role == "assistant") "assistant" else "user")
                            put("content", turn.text)
                        }
                    )
                }
            }
            put(
                JSONObject().apply {
                    put("role", "user")
                    put("content", userMessage)
                }
            )
        }
        return JSONObject().apply {
            put("model", model)
            put("messages", messages)
        }
    }

    internal fun buildVisionPayload(
        model: String,
        history: List<ChatTurn>,
        question: String,
        imageBase64: String,
        imageMimeType: String = "image/jpeg"
    ): JSONObject {
        val messages = JSONArray().apply {
            put(
                JSONObject().apply {
                    put("role", "system")
                    put("content", SYSTEM_INSTRUCTION)
                }
            )
            history.takeLast(12).forEach { turn ->
                if (turn.text.isNotBlank()) {
                    put(
                        JSONObject().apply {
                            put("role", if (turn.role == "model" || turn.role == "assistant") "assistant" else "user")
                            put("content", turn.text)
                        }
                    )
                }
            }
            val contentArray = JSONArray().apply {
                put(
                    JSONObject().apply {
                        put("type", "text")
                        put("text", question)
                    }
                )
                put(
                    JSONObject().apply {
                        put("type", "image_url")
                        put(
                            "image_url",
                            JSONObject().put("url", "data:$imageMimeType;base64,$imageBase64")
                        )
                    }
                )
            }
            put(
                JSONObject().apply {
                    put("role", "user")
                    put("content", contentArray)
                }
            )
        }
        return JSONObject().apply {
            put("model", model)
            put("messages", messages)
        }
    }

    internal fun parseChatReply(body: String): String? = runCatching {
        val obj = JSONObject(body)
        val choices = obj.optJSONArray("choices") ?: return@runCatching null
        if (choices.length() == 0) return@runCatching null
        val message = choices.optJSONObject(0)?.optJSONObject("message") ?: return@runCatching null
        val rawContent = message.opt("content")
        when (rawContent) {
            is String -> rawContent.trim().takeIf { it.isNotEmpty() }
            is JSONArray -> buildString {
                for (i in 0 until rawContent.length()) {
                    val item = rawContent.optJSONObject(i) ?: continue
                    val part = item.optString("text", "")
                    if (part.isNotEmpty()) append(part)
                }
            }.trim().takeIf { it.isNotEmpty() }
            else -> null
        }
    }.getOrNull()

    suspend fun testConnection(context: Context, apiKey: String): AiResult<String> =
        withContext(Dispatchers.IO) {
            val trimmed = apiKey.trim()
            if (trimmed.isEmpty()) {
                return@withContext AiResult.Error("Groq API key missing. Add it first.", isKeyIssue = true)
            }
            if (!PersonalAiClient.hasInternetConnection(context)) {
                return@withContext AiResult.Error("No internet connection. Check Wi-Fi or mobile data.")
            }
            val result = sendChat(
                context = context,
                apiKey = trimmed,
                history = emptyList(),
                userMessage = "Reply with just: OK"
            )
            when (result) {
                is AiResult.Success -> AiResult.Success("Connected")
                is AiResult.Error -> result
            }
        }

    suspend fun sendChat(
        context: Context,
        apiKey: String,
        history: List<ChatTurn>,
        userMessage: String
    ): AiResult<String> = withContext(Dispatchers.IO) {
        val trimmedKey = apiKey.trim()
        if (trimmedKey.isEmpty()) {
            Log.w(TAG, "Skipping Groq chat: missing API key")
            return@withContext AiResult.Error("Groq API key missing.", isKeyIssue = true)
        }
        val cleanPrompt = userMessage.trim()
        if (cleanPrompt.isEmpty()) {
            return@withContext AiResult.Error("Please write a message first.")
        }
        if (!PersonalAiClient.hasInternetConnection(context)) {
            Log.w(TAG, "Groq chat skipped: no internet connection")
            return@withContext AiResult.Error("No internet connection. Check Wi-Fi or mobile data.")
        }

        var lastError: AiResult.Error? = null
        for (model in GROQ_CHAT_MODELS) {
            val payload = buildChatPayload(model, history, cleanPrompt)
            val attempt = executeChatRequest(trimmedKey, model, payload)
            if (attempt is AiResult.Success) {
                return@withContext attempt
            }
            lastError = attempt as AiResult.Error
            Log.w(TAG, "Groq chat model $model failed: ${lastError.message}")
        }
        lastError ?: AiResult.Error("Groq chat failed on all models.")
    }

    suspend fun sendVisionChat(
        context: Context,
        apiKey: String,
        history: List<ChatTurn>,
        userMessage: String,
        imageBytes: ByteArray,
        imageMimeType: String = "image/jpeg"
    ): AiResult<String> = withContext(Dispatchers.IO) {
        val trimmedKey = apiKey.trim()
        if (trimmedKey.isEmpty()) {
            Log.w(TAG, "Skipping Groq vision: missing API key")
            return@withContext AiResult.Error("Groq API key missing.", isKeyIssue = true)
        }
        if (imageBytes.isEmpty()) {
            return@withContext AiResult.Error("Selected image could not be read.")
        }
        if (!PersonalAiClient.hasInternetConnection(context)) {
            Log.w(TAG, "Groq vision skipped: no internet connection")
            return@withContext AiResult.Error("No internet connection. Check Wi-Fi or mobile data.")
        }

        val prompt = userMessage.trim().ifBlank { "Describe this image in detail." }
        val base64 = Base64.encodeToString(imageBytes, Base64.NO_WRAP)
        var lastError: AiResult.Error? = null
        for (model in GROQ_VISION_MODELS) {
            val payload = buildVisionPayload(model, history, prompt, base64, imageMimeType)
            val attempt = executeChatRequest(trimmedKey, model, payload)
            if (attempt is AiResult.Success) {
                return@withContext attempt
            }
            lastError = attempt as AiResult.Error
            Log.w(TAG, "Groq vision model $model failed: ${lastError.message}")
        }
        lastError ?: AiResult.Error("Groq vision failed on all models.")
    }

    private fun executeChatRequest(
        apiKey: String,
        model: String,
        payload: JSONObject
    ): AiResult<String> {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(CHAT_ENDPOINT).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_CHAT_MS
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                setRequestProperty("Authorization", "Bearer $apiKey")
            }
            conn.outputStream.bufferedWriter(Charsets.UTF_8).use { writer ->
                writer.write(payload.toString())
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                Log.e(TAG, "Groq HTTP $code on $model: ${body.take(300)}")
                return PersonalAiClient.mapHttpError("Groq", code, body)
            }
            val reply = parseChatReply(body)
            if (reply.isNullOrBlank()) {
                Log.w(TAG, "Groq returned empty reply on $model")
                AiResult.Error("Groq ($model) returned an empty reply.")
            } else {
                AiResult.Success(reply)
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Groq network error on $model: ${t.message}", t)
            PersonalAiClient.mapNetworkException("Groq", t)
        } finally {
            conn?.disconnect()
        }
    }

    suspend fun transcribeAudio(
        context: Context,
        apiKey: String,
        audioFile: File
    ): AiResult<String> = withContext(Dispatchers.IO) {
        val trimmedKey = apiKey.trim()
        if (trimmedKey.isEmpty()) {
            Log.w(TAG, "Groq voice transcription skipped: missing API key")
            return@withContext AiResult.Error("Groq API Key missing. Add it in AI Settings to use voice input.", isKeyIssue = true)
        }
        if (!audioFile.exists() || audioFile.length() == 0L) {
            return@withContext AiResult.Error("No audio recorded. Tap mic, speak, then tap again.")
        }
        if (!PersonalAiClient.hasInternetConnection(context)) {
            return@withContext AiResult.Error("No internet connection. Check Wi-Fi or mobile data.")
        }

        val boundary = "----SalmanAIGroq${UUID.randomUUID().toString().replace("-", "")}"
        val crlf = "\r\n"
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(TRANSCRIPTION_ENDPOINT).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_AUDIO_MS
                doOutput = true
                useCaches = false
                setRequestProperty("Authorization", "Bearer $trimmedKey")
                setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            }

            val mimeType = when (audioFile.extension.lowercase()) {
                "mp3" -> "audio/mpeg"
                "wav" -> "audio/wav"
                "ogg" -> "audio/ogg"
                "webm" -> "audio/webm"
                else -> "audio/m4a"
            }

            DataOutputStream(conn.outputStream).use { out ->
                // Field: model
                out.writeBytes("--$boundary$crlf")
                out.writeBytes("Content-Disposition: form-data; name=\"model\"$crlf$crlf")
                out.writeBytes("$GROQ_WHISPER_MODEL$crlf")

                // Field: file
                out.writeBytes("--$boundary$crlf")
                out.writeBytes(
                    "Content-Disposition: form-data; name=\"file\"; filename=\"${audioFile.name}\"$crlf"
                )
                out.writeBytes("Content-Type: $mimeType$crlf$crlf")
                audioFile.inputStream().use { input ->
                    val buf = ByteArray(8192)
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        out.write(buf, 0, read)
                    }
                }
                out.writeBytes(crlf)
                out.writeBytes("--$boundary--$crlf")
                out.flush()
            }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                Log.e(TAG, "Groq transcription HTTP $code: ${body.take(300)}")
                return@withContext PersonalAiClient.mapHttpError("Groq", code, body)
            }
            val text = runCatching { JSONObject(body).optString("text", "").trim() }.getOrDefault("")
            if (text.isEmpty()) {
                AiResult.Error("Could not hear any speech. Please try again.")
            } else {
                AiResult.Success(text)
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Groq transcription failed: ${t.message}", t)
            PersonalAiClient.mapNetworkException("Groq", t)
        } finally {
            conn?.disconnect()
        }
    }
}
