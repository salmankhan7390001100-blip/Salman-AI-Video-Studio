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
 * - Chat completions (openai/gpt-oss-120b -> openai/gpt-oss-20b -> qwen/qwen3.8-27b)
 * - Vision Q&A (qwen/qwen3.8-27b -> meta-models/muse-spark-open)
 * - Multi-frame video understanding (all frames sent in one vision request)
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
        "openai/gpt-oss-20b",
        "qwen/qwen3.8-27b"
    )

    val GROQ_VISION_MODELS = listOf(
        "qwen/qwen3.8-27b",
        "meta-models/muse-spark-open"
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
            "if they write in Roman Urdu, reply in clear Roman Urdu; if in English, reply in English. " +
            "Keep answers simple, direct, and clean: avoid repeated sections, avoid headings unless the user asks for detail, " +
            "and never put English words in brackets after Urdu or Roman Urdu words."

    internal fun buildChatPayload(
        model: String,
        history: List<ChatTurn>,
        userMessage: String,
        maxTokens: Int? = null,
        systemInstruction: String? = null
    ): JSONObject {
        val effectiveSystem = systemInstruction?.trim()?.takeIf { it.isNotEmpty() } ?: SYSTEM_INSTRUCTION
        val messages = JSONArray().apply {
            put(
                JSONObject().apply {
                    put("role", "system")
                    put("content", effectiveSystem)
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
            if (maxTokens != null) put("max_tokens", maxTokens)
        }
    }

    internal fun buildVisionPayload(
        model: String,
        history: List<ChatTurn>,
        question: String,
        imageBase64: String,
        imageMimeType: String = "image/jpeg"
    ): JSONObject = buildMultiImageVisionPayload(
        model = model,
        history = history,
        question = question,
        imagesBase64 = listOf(imageBase64),
        imageMimeType = imageMimeType
    )

    internal fun buildMultiImageVisionPayload(
        model: String,
        history: List<ChatTurn>,
        question: String,
        imagesBase64: List<String>,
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
                imagesBase64.forEach { b64 ->
                    put(
                        JSONObject().apply {
                            put("type", "image_url")
                            put(
                                "image_url",
                                JSONObject().put("url", "data:$imageMimeType;base64,$b64")
                            )
                        }
                    )
                }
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

    suspend fun testConnection(
        context: Context,
        apiKey: String,
        onAttempt: ((AiAttemptLog) -> Unit)? = null
    ): AiResult<Int> = withContext(Dispatchers.IO) {
        val trimmed = apiKey.trim()
        if (trimmed.isEmpty()) {
            return@withContext AiResult.Error("Groq API key missing. Add it first.", isKeyIssue = true)
        }
        if (!PersonalAiClient.hasInternetConnection(context)) {
            return@withContext AiResult.Error("No internet connection. Check Wi-Fi or mobile data.")
        }
        var lastError: AiResult.Error? = null
        for (model in GROQ_CHAT_MODELS) {
            val payload = buildChatPayload(model, emptyList(), "Reply OK", maxTokens = 8)
            val attempt = executeChatRequest(
                apiKey = trimmed,
                model = model,
                payload = payload,
                taskLabel = "TEST",
                onAttempt = onAttempt
            )
            when (attempt) {
                is AiResult.Success -> return@withContext AiResult.Success(attempt.data.second)
                is AiResult.Error -> {
                    lastError = attempt
                    // Stop retrying models on auth errors
                    if (attempt.statusCode == 401 || attempt.statusCode == 403) {
                        return@withContext attempt
                    }
                }
            }
        }
        lastError ?: AiResult.Error("Groq test failed on all models.", providerName = "Groq")
    }

    suspend fun sendChat(
        context: Context,
        apiKey: String,
        history: List<ChatTurn>,
        userMessage: String,
        taskLabel: String = "CHAT",
        systemInstruction: String? = null,
        onAttempt: ((AiAttemptLog) -> Unit)? = null
    ): AiResult<String> = withContext(Dispatchers.IO) {
        val trimmedKey = apiKey.trim()
        if (trimmedKey.isEmpty()) {
            Log.w(TAG, "Skipping Groq chat: missing API key")
            return@withContext AiResult.Error("Groq API key missing.", isKeyIssue = true, providerName = "Groq")
        }
        val cleanPrompt = userMessage.trim()
        if (cleanPrompt.isEmpty()) {
            return@withContext AiResult.Error("Please write a message first.", providerName = "Groq")
        }
        if (!PersonalAiClient.hasInternetConnection(context)) {
            Log.w(TAG, "Groq chat skipped: no internet connection")
            return@withContext AiResult.Error("No internet connection. Check Wi-Fi or mobile data.", providerName = "Groq")
        }

        var lastError: AiResult.Error? = null
        for (model in GROQ_CHAT_MODELS) {
            val payload = buildChatPayload(model, history, cleanPrompt, systemInstruction = systemInstruction)
            val attempt = executeChatRequest(trimmedKey, model, payload, taskLabel, onAttempt)
            if (attempt is AiResult.Success) {
                return@withContext AiResult.Success(attempt.data.first)
            }
            lastError = attempt as AiResult.Error
            Log.w(TAG, "Groq chat model $model failed (code=${lastError.statusCode}): ${lastError.rawErrorBody.take(200)}")
        }
        lastError ?: AiResult.Error("Groq chat failed on all models.", providerName = "Groq")
    }

    suspend fun sendVisionChat(
        context: Context,
        apiKey: String,
        history: List<ChatTurn>,
        userMessage: String,
        imageBytes: ByteArray,
        imageMimeType: String = "image/jpeg",
        taskLabel: String = "VISION",
        onAttempt: ((AiAttemptLog) -> Unit)? = null
    ): AiResult<String> = sendMultiImageVisionChat(
        context = context,
        apiKey = apiKey,
        history = history,
        userMessage = userMessage,
        imagesBytes = listOf(imageBytes),
        imageMimeType = imageMimeType,
        taskLabel = taskLabel,
        extraInfo = "",
        onAttempt = onAttempt
    )

    suspend fun sendMultiImageVisionChat(
        context: Context,
        apiKey: String,
        history: List<ChatTurn>,
        userMessage: String,
        imagesBytes: List<ByteArray>,
        imageMimeType: String = "image/jpeg",
        taskLabel: String = "VISION",
        extraInfo: String = "",
        onAttempt: ((AiAttemptLog) -> Unit)? = null
    ): AiResult<String> = withContext(Dispatchers.IO) {
        val trimmedKey = apiKey.trim()
        if (trimmedKey.isEmpty()) {
            Log.w(TAG, "Skipping Groq vision: missing API key")
            return@withContext AiResult.Error("Groq API key missing.", isKeyIssue = true, providerName = "Groq")
        }
        val validImages = imagesBytes.filter { it.isNotEmpty() }
        if (validImages.isEmpty()) {
            return@withContext AiResult.Error("Selected image could not be read.", providerName = "Groq")
        }
        if (!PersonalAiClient.hasInternetConnection(context)) {
            Log.w(TAG, "Groq vision skipped: no internet connection")
            return@withContext AiResult.Error("No internet connection. Check Wi-Fi or mobile data.", providerName = "Groq")
        }

        val prompt = userMessage.trim().ifBlank { "Is tasveer mein kya hai?" }
        val encodedList = validImages.map { Base64.encodeToString(it, Base64.NO_WRAP) }
        var lastError: AiResult.Error? = null
        for (model in GROQ_VISION_MODELS) {
            val payload = buildMultiImageVisionPayload(model, history, prompt, encodedList, imageMimeType)
            val attempt = executeChatRequest(trimmedKey, model, payload, taskLabel, onAttempt, extraInfo)
            if (attempt is AiResult.Success) {
                return@withContext AiResult.Success(attempt.data.first)
            }
            lastError = attempt as AiResult.Error
            Log.w(TAG, "Groq vision model $model failed (code=${lastError.statusCode}): ${lastError.rawErrorBody.take(200)}")
        }
        lastError ?: AiResult.Error("Groq vision failed on all models.", providerName = "Groq")
    }

    private fun executeChatRequest(
        apiKey: String,
        model: String,
        payload: JSONObject,
        taskLabel: String,
        onAttempt: ((AiAttemptLog) -> Unit)?,
        extraInfo: String = ""
    ): AiResult<Pair<String, Int>> {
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
                val snippet = body.take(200)
                Log.e(TAG, "Groq HTTP $code on $model: $snippet")
                onAttempt?.invoke(
                    AiAttemptLog(
                        task = taskLabel,
                        provider = "Groq",
                        model = model,
                        status = code.toString(),
                        errorSnippet = snippet,
                        extraInfo = extraInfo
                    )
                )
                return PersonalAiClient.mapHttpError("Groq", code, body).copy(
                    providerName = "Groq",
                    modelName = model,
                    rawErrorBody = snippet
                )
            }
            val reply = parseChatReply(body)
            if (reply.isNullOrBlank()) {
                Log.w(TAG, "Groq returned empty reply on $model")
                val err = "Groq ($model) returned an empty reply."
                onAttempt?.invoke(
                    AiAttemptLog(
                        task = taskLabel,
                        provider = "Groq",
                        model = model,
                        status = "EMPTY",
                        errorSnippet = err,
                        extraInfo = extraInfo
                    )
                )
                AiResult.Error(err, statusCode = code, providerName = "Groq", modelName = model, rawErrorBody = err)
            } else {
                onAttempt?.invoke(
                    AiAttemptLog(
                        task = taskLabel,
                        provider = "Groq",
                        model = model,
                        status = code.toString(),
                        extraInfo = extraInfo
                    )
                )
                AiResult.Success(reply to code)
            }
        } catch (t: Throwable) {
            val snippet = (t.message ?: t::class.java.simpleName).take(200)
            Log.e(TAG, "Groq network error on $model: $snippet", t)
            onAttempt?.invoke(
                AiAttemptLog(
                    task = taskLabel,
                    provider = "Groq",
                    model = model,
                    status = "NET_ERR",
                    errorSnippet = snippet,
                    extraInfo = extraInfo
                )
            )
            PersonalAiClient.mapNetworkException("Groq", t).copy(
                providerName = "Groq",
                modelName = model,
                rawErrorBody = snippet
            )
        } finally {
            conn?.disconnect()
        }
    }

    suspend fun transcribeAudio(
        context: Context,
        apiKey: String,
        audioFile: File,
        onAttempt: ((AiAttemptLog) -> Unit)? = null
    ): AiResult<String> = withContext(Dispatchers.IO) {
        val trimmedKey = apiKey.trim()
        if (trimmedKey.isEmpty()) {
            Log.w(TAG, "Groq voice transcription skipped: missing API key")
            return@withContext AiResult.Error("Groq API Key missing.", isKeyIssue = true, providerName = "Groq", modelName = GROQ_WHISPER_MODEL)
        }
        if (!audioFile.exists() || audioFile.length() == 0L) {
            return@withContext AiResult.Error("No audio recorded.", providerName = "Groq", modelName = GROQ_WHISPER_MODEL)
        }
        if (!PersonalAiClient.hasInternetConnection(context)) {
            return@withContext AiResult.Error("No internet connection.", providerName = "Groq", modelName = GROQ_WHISPER_MODEL)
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
                out.writeBytes("--$boundary$crlf")
                out.writeBytes("Content-Disposition: form-data; name=\"model\"$crlf$crlf")
                out.writeBytes("$GROQ_WHISPER_MODEL$crlf")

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
                val snippet = body.take(200)
                Log.e(TAG, "Groq transcription HTTP $code: $snippet")
                onAttempt?.invoke(
                    AiAttemptLog("TRANSCRIBE", "Groq", GROQ_WHISPER_MODEL, code.toString(), snippet)
                )
                return@withContext PersonalAiClient.mapHttpError("Groq", code, body).copy(
                    providerName = "Groq",
                    modelName = GROQ_WHISPER_MODEL,
                    rawErrorBody = snippet
                )
            }
            val text = runCatching { JSONObject(body).optString("text", "").trim() }.getOrDefault("")
            if (text.isEmpty()) {
                onAttempt?.invoke(
                    AiAttemptLog("TRANSCRIBE", "Groq", GROQ_WHISPER_MODEL, "EMPTY", "Empty transcript")
                )
                AiResult.Error("Could not hear any speech. Please try again.", statusCode = code, providerName = "Groq", modelName = GROQ_WHISPER_MODEL)
            } else {
                onAttempt?.invoke(
                    AiAttemptLog("TRANSCRIBE", "Groq", GROQ_WHISPER_MODEL, code.toString())
                )
                AiResult.Success(text)
            }
        } catch (t: Throwable) {
            val snippet = (t.message ?: t::class.java.simpleName).take(200)
            Log.e(TAG, "Groq transcription failed: $snippet", t)
            onAttempt?.invoke(
                AiAttemptLog("TRANSCRIBE", "Groq", GROQ_WHISPER_MODEL, "NET_ERR", snippet)
            )
            PersonalAiClient.mapNetworkException("Groq", t).copy(
                providerName = "Groq",
                modelName = GROQ_WHISPER_MODEL,
                rawErrorBody = snippet
            )
        } finally {
            conn?.disconnect()
        }
    }
}
