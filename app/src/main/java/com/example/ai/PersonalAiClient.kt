package com.example.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import kotlin.math.abs

sealed interface AiResult<out T> {
    data class Success<T>(val data: T) : AiResult<T>
    data class Error(val message: String, val isKeyIssue: Boolean = false) : AiResult<Nothing>
}

data class ChatTurn(
    val role: String, // "user" or "model"
    val text: String
)

data class GeneratedImagePayload(
    val bytes: ByteArray,
    val extension: String, // "jpg" or "png"
    val mimeType: String
)

enum class AiImageSize(
    val label: String,
    val shortLabel: String,
    val width: Int,
    val height: Int
) {
    SHORT_9_16("9:16 Short", "9:16", 576, 1024),
    LONG_16_9("16:9 Long", "16:9", 1024, 576),
    SQUARE_1_1("1:1 Square", "1:1", 1024, 1024)
}

enum class AiImageStyle(
    val label: String,
    val promptHint: String
) {
    REAL_PHOTO("Real Photo", "ultra-realistic DSLR photograph, natural lighting, authentic textures, sharp focus"),
    CARTOON("Cartoon", "colorful polished 2D cartoon illustration, clean outlines, expressive characters, vibrant shading"),
    ANIME("Anime", "high quality anime art style, crisp cel shading, dramatic lighting, detailed background"),
    THREE_D("3D", "3D Pixar-style CGI render, global illumination, soft shadows, rich materials, octane render look"),
    ISLAMIC("Islamic", "respectful Islamic art aesthetic, warm golden light, intricate geometric arches, serene atmosphere, no depictions of prophets"),
    CINEMATIC("Cinematic", "cinematic movie still, dramatic moody lighting, shallow depth of field, rich color grading, 35mm lens")
}

object PersonalAiClient {

    const val GEMINI_MODEL = "gemini-3.5-flash-lite"
    const val GEMINI_VISION_MODEL = "gemini-2.5-flash"
    const val GEMINI_IMAGE_EDIT_MODEL = "gemini-2.5-flash-image"
    const val CLOUDFLARE_IMAGE_MODEL = "@cf/black-forest-labs/flux-1-schnell"

    private const val GEMINI_ENDPOINT =
        "https://generativelanguage.googleapis.com/v1beta/models/$GEMINI_MODEL:generateContent"
    private const val GEMINI_VISION_ENDPOINT =
        "https://generativelanguage.googleapis.com/v1beta/models/$GEMINI_VISION_MODEL:generateContent"
    private const val GEMINI_IMAGE_EDIT_ENDPOINT =
        "https://generativelanguage.googleapis.com/v1beta/models/$GEMINI_IMAGE_EDIT_MODEL:generateContent"
    private const val CF_BASE = "https://api.cloudflare.com/client/v4/accounts"

    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val READ_TIMEOUT_GEMINI_MS = 45_000
    private const val READ_TIMEOUT_IMAGE_MS = 90_000

    private val ACCOUNT_ID_REGEX = Regex("^[a-fA-F0-9]{16,64}$")

    private const val CHAT_SYSTEM_INSTRUCTION =
        "You are Salman AI Assistant inside a mobile video editing app for content creators. " +
            "You fluently understand and reply in Urdu script, Roman Urdu, and English. " +
            "Match the user's language naturally: if they write in Urdu script, reply in clean Urdu script; " +
            "if they write in Roman Urdu, reply in clear Roman Urdu; if in English, reply in English. " +
            "Give practical, ready-to-use scripts, titles, hashtags, captions, and video ideas."

    private const val IMAGE_PROMPT_SYSTEM_INSTRUCTION =
        "You convert a user's image idea (which may be in Urdu script, Roman Urdu, or English) into ONE detailed, " +
            "vivid English text-to-image prompt for Flux. Keep the exact subject and meaning requested. " +
            "Integrate the requested visual style naturally. Include lighting, camera angle, mood, and composition details. " +
            "Output ONLY the final English prompt text, with no quotes, no preamble, and no markdown."

    fun isValidCloudflareAccountId(raw: String): Boolean =
        ACCOUNT_ID_REGEX.matches(raw.trim())

    fun hasInternetConnection(context: Context): Boolean = runCatching {
        val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return true
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }.getOrDefault(true)

    fun mapHttpError(
        provider: String,
        statusCode: Int,
        body: String
    ): AiResult.Error {
        val lower = body.lowercase()
        val apiDetail = extractErrorMessage(body)
        return when {
            statusCode == 429 || lower.contains("quota") || lower.contains("rate limit") || lower.contains("resource_exhausted") ->
                AiResult.Error("Daily free limit finished for $provider. Please wait and try again later.")

            statusCode == 401 ->
                AiResult.Error("Wrong $provider API key or token. Please check it in Settings.", isKeyIssue = true)

            statusCode == 403 ->
                AiResult.Error("$provider key does not have permission. Check your key in Settings.", isKeyIssue = true)

            statusCode == 400 && (lower.contains("api_key_invalid") || lower.contains("api key not valid") || lower.contains("invalid api key")) ->
                AiResult.Error("Wrong Gemini API key. Please check it in Settings.", isKeyIssue = true)

            statusCode == 404 && provider == "Cloudflare" ->
                AiResult.Error("Wrong Cloudflare Account ID or AI model not available. Check your Account ID.", isKeyIssue = true)

            statusCode == 404 && provider == "Gemini" ->
                AiResult.Error("Gemini model ($GEMINI_MODEL) is not available for this key right now.")

            statusCode in 500..599 ->
                AiResult.Error("$provider server is busy right now. Please try again in a moment.")

            statusCode == 400 && lower.contains("safety") ->
                AiResult.Error("Request was blocked by safety rules. Try describing it differently.")

            else -> {
                val safeMsg = apiDetail?.take(140)
                if (!safeMsg.isNullOrBlank()) {
                    AiResult.Error("$provider error ($statusCode): $safeMsg")
                } else {
                    AiResult.Error("$provider request failed (code $statusCode). Please try again.")
                }
            }
        }
    }

    fun mapNetworkException(provider: String, error: Throwable): AiResult.Error = when (error) {
        is UnknownHostException, is ConnectException ->
            AiResult.Error("No internet connection. Check Wi-Fi or mobile data.")
        is SocketTimeoutException ->
            AiResult.Error("$provider took too long to reply. Please try again.")
        is SSLException ->
            AiResult.Error("Secure connection to $provider failed. Check your internet and phone date/time.")
        else ->
            AiResult.Error("Could not reach $provider. Check your internet and try again.")
    }

    private fun extractErrorMessage(body: String): String? {
        if (body.isBlank()) return null
        return runCatching {
            val obj = JSONObject(body)
            // Gemini format: { "error": { "message": "..." } }
            obj.optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() }
                // Cloudflare format: { "errors": [ { "message": "..." } ] }
                ?: obj.optJSONArray("errors")?.let { arr ->
                    if (arr.length() > 0) arr.optJSONObject(0)?.optString("message")?.takeIf { it.isNotBlank() }
                    else null
                }
        }.getOrNull()
    }

    suspend fun testGeminiConnection(context: Context, apiKey: String): AiResult<String> =
        withContext(Dispatchers.IO) {
            val trimmed = apiKey.trim()
            if (trimmed.isEmpty()) {
                return@withContext AiResult.Error("Gemini API key missing. Add it first.", isKeyIssue = true)
            }
            if (!hasInternetConnection(context)) {
                return@withContext AiResult.Error("No internet connection. Check Wi-Fi or mobile data.")
            }
            val payload = JSONObject().apply {
                put(
                    "contents",
                    JSONArray().put(
                        JSONObject().apply {
                            put("role", "user")
                            put("parts", JSONArray().put(JSONObject().put("text", "Reply with just: OK")))
                        }
                    )
                )
                put("generationConfig", JSONObject().put("maxOutputTokens", 8))
            }
            val result = executeGeminiRequest(trimmed, payload)
            when (result) {
                is AiResult.Success -> AiResult.Success("Connected")
                is AiResult.Error -> result
            }
        }

    suspend fun sendGeminiChat(
        context: Context,
        apiKey: String,
        history: List<ChatTurn>,
        userMessage: String
    ): AiResult<String> = withContext(Dispatchers.IO) {
        val trimmedKey = apiKey.trim()
        if (trimmedKey.isEmpty()) {
            return@withContext AiResult.Error("Gemini API key missing. Add it in AI Settings first.", isKeyIssue = true)
        }
        val cleanPrompt = userMessage.trim()
        if (cleanPrompt.isEmpty()) {
            return@withContext AiResult.Error("Please write a message first.")
        }
        if (!hasInternetConnection(context)) {
            return@withContext AiResult.Error("No internet connection. Check Wi-Fi or mobile data.")
        }

        val contents = JSONArray()
        // Keep last 12 turns for fast, focused replies
        history.takeLast(12).forEach { turn ->
            if (turn.text.isNotBlank()) {
                contents.put(
                    JSONObject().apply {
                        put("role", if (turn.role == "model") "model" else "user")
                        put("parts", JSONArray().put(JSONObject().put("text", turn.text)))
                    }
                )
            }
        }
        contents.put(
            JSONObject().apply {
                put("role", "user")
                put("parts", JSONArray().put(JSONObject().put("text", cleanPrompt)))
            }
        )

        val payload = JSONObject().apply {
            put(
                "system_instruction",
                JSONObject().put("parts", JSONArray().put(JSONObject().put("text", CHAT_SYSTEM_INSTRUCTION)))
            )
            put("contents", contents)
            put(
                "generationConfig",
                JSONObject().apply {
                    put("temperature", 0.7)
                    put("maxOutputTokens", 1400)
                }
            )
        }

        executeGeminiRequest(trimmedKey, payload)
    }

    suspend fun expandImagePromptWithGemini(
        context: Context,
        apiKey: String,
        userDescription: String,
        style: AiImageStyle
    ): AiResult<String> = withContext(Dispatchers.IO) {
        val trimmedKey = apiKey.trim()
        if (trimmedKey.isEmpty()) {
            return@withContext AiResult.Error("Gemini API key missing. Add it in AI Settings to prepare image prompts.", isKeyIssue = true)
        }
        val cleanDesc = userDescription.trim()
        if (cleanDesc.isEmpty()) {
            return@withContext AiResult.Error("Please describe the image you want to create.")
        }
        if (!hasInternetConnection(context)) {
            return@withContext AiResult.Error("No internet connection. Check Wi-Fi or mobile data.")
        }

        val requestText = "User description: $cleanDesc\nTarget style: ${style.label} (${style.promptHint})"
        val payload = JSONObject().apply {
            put(
                "system_instruction",
                JSONObject().put("parts", JSONArray().put(JSONObject().put("text", IMAGE_PROMPT_SYSTEM_INSTRUCTION)))
            )
            put(
                "contents",
                JSONArray().put(
                    JSONObject().apply {
                        put("role", "user")
                        put("parts", JSONArray().put(JSONObject().put("text", requestText)))
                    }
                )
            )
            put(
                "generationConfig",
                JSONObject().apply {
                    put("temperature", 0.6)
                    put("maxOutputTokens", 260)
                }
            )
        }

        executeGeminiRequest(trimmedKey, payload)
    }

    private fun executeGeminiRequest(
        apiKey: String,
        payload: JSONObject,
        endpoint: String = GEMINI_ENDPOINT,
        readTimeoutMs: Int = READ_TIMEOUT_GEMINI_MS
    ): AiResult<String> {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = readTimeoutMs
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                // Header auth avoids leaking API keys inside request URLs
                setRequestProperty("x-goog-api-key", apiKey)
            }
            conn.outputStream.bufferedWriter(Charsets.UTF_8).use { writer ->
                writer.write(payload.toString())
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                return mapHttpError("Gemini", code, body)
            }
            val text = parseGeminiReply(body)
            if (text.isNullOrBlank()) {
                AiResult.Error("Gemini returned an empty reply. Please try rephrasing your message.")
            } else {
                AiResult.Success(text.trim())
            }
        } catch (t: Throwable) {
            mapNetworkException("Gemini", t)
        } finally {
            conn?.disconnect()
        }
    }

    suspend fun sendGeminiChatWithImage(
        context: Context,
        apiKey: String,
        history: List<ChatTurn>,
        userMessage: String,
        imageBytes: ByteArray,
        imageMimeType: String = "image/jpeg"
    ): AiResult<String> = withContext(Dispatchers.IO) {
        val trimmedKey = apiKey.trim()
        if (trimmedKey.isEmpty()) {
            return@withContext AiResult.Error("Gemini API key missing. Add it in AI Settings first.", isKeyIssue = true)
        }
        if (imageBytes.isEmpty()) {
            return@withContext AiResult.Error("Selected image could not be read. Please pick another image.")
        }
        if (!hasInternetConnection(context)) {
            return@withContext AiResult.Error("No internet connection. Check Wi-Fi or mobile data.")
        }
        val prompt = userMessage.trim().ifBlank { "Describe this image in detail." }
        val base64 = Base64.encodeToString(imageBytes, Base64.NO_WRAP)
        val payload = buildGeminiVisionPayload(history, prompt, base64, imageMimeType)
        executeGeminiRequest(
            apiKey = trimmedKey,
            payload = payload,
            endpoint = GEMINI_VISION_ENDPOINT,
            readTimeoutMs = READ_TIMEOUT_GEMINI_MS
        )
    }

    internal fun buildGeminiVisionPayload(
        history: List<ChatTurn>,
        userMessage: String,
        imageBase64: String,
        imageMimeType: String
    ): JSONObject {
        val contents = JSONArray()
        history.takeLast(12).forEach { turn ->
            if (turn.text.isNotBlank()) {
                contents.put(
                    JSONObject().apply {
                        put("role", if (turn.role == "model") "model" else "user")
                        put("parts", JSONArray().put(JSONObject().put("text", turn.text)))
                    }
                )
            }
        }
        val userParts = JSONArray().apply {
            put(
                JSONObject().put(
                    "inline_data",
                    JSONObject().apply {
                        put("mime_type", imageMimeType)
                        put("data", imageBase64)
                    }
                )
            )
            put(JSONObject().put("text", userMessage))
        }
        contents.put(
            JSONObject().apply {
                put("role", "user")
                put("parts", userParts)
            }
        )
        return JSONObject().apply {
            put(
                "system_instruction",
                JSONObject().put("parts", JSONArray().put(JSONObject().put("text", CHAT_SYSTEM_INSTRUCTION)))
            )
            put("contents", contents)
            put(
                "generationConfig",
                JSONObject().apply {
                    put("temperature", 0.7)
                    put("maxOutputTokens", 1400)
                }
            )
        }
    }

    suspend fun editImageWithGemini(
        context: Context,
        apiKey: String,
        userPrompt: String,
        style: AiImageStyle,
        size: AiImageSize,
        imageBytes: ByteArray,
        imageMimeType: String = "image/jpeg"
    ): AiResult<GeneratedImagePayload> = withContext(Dispatchers.IO) {
        val trimmedKey = apiKey.trim()
        if (trimmedKey.isEmpty()) {
            return@withContext AiResult.Error("Gemini API key missing. Add it in AI Settings first.", isKeyIssue = true)
        }
        val cleanPrompt = userPrompt.trim()
        if (cleanPrompt.isEmpty()) {
            return@withContext AiResult.Error("Please write what edit you want on your image.")
        }
        if (imageBytes.isEmpty()) {
            return@withContext AiResult.Error("Selected image could not be read. Please pick another image.")
        }
        if (!hasInternetConnection(context)) {
            return@withContext AiResult.Error("No internet connection. Check Wi-Fi or mobile data.")
        }

        val base64 = Base64.encodeToString(imageBytes, Base64.NO_WRAP)
        val payload = buildGeminiImageEditPayload(cleanPrompt, style, size, base64, imageMimeType)

        var conn: HttpURLConnection? = null
        try {
            conn = (URL(GEMINI_IMAGE_EDIT_ENDPOINT).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_IMAGE_MS
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                setRequestProperty("x-goog-api-key", trimmedKey)
            }
            conn.outputStream.bufferedWriter(Charsets.UTF_8).use { writer ->
                writer.write(payload.toString())
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                return@withContext mapHttpError("Gemini", code, body)
            }

            val parsed = parseGeminiImageReply(body)
            if (parsed == null) {
                val fallbackText = parseGeminiReply(body)?.trim()
                val msg = if (!fallbackText.isNullOrBlank()) {
                    fallbackText.take(180)
                } else {
                    "Gemini did not return an edited image. Try describing your edit differently."
                }
                return@withContext AiResult.Error(msg)
            }

            val decoded = runCatching { Base64.decode(parsed.second, Base64.DEFAULT) }.getOrNull()
            if (decoded == null || decoded.isEmpty()) {
                return@withContext AiResult.Error("Could not decode the edited image. Please try again.")
            }
            val isPng = parsed.first.contains("png", ignoreCase = true) || isPngMagicBytes(decoded)
            val cropped = cropImageToAspectRatio(decoded, size, isPng)
            AiResult.Success(
                GeneratedImagePayload(
                    bytes = cropped,
                    extension = if (isPng) "png" else "jpg",
                    mimeType = if (isPng) "image/png" else "image/jpeg"
                )
            )
        } catch (t: Throwable) {
            mapNetworkException("Gemini", t)
        } finally {
            conn?.disconnect()
        }
    }

    internal fun buildGeminiImageEditPayload(
        userPrompt: String,
        style: AiImageStyle,
        size: AiImageSize,
        imageBase64: String,
        imageMimeType: String
    ): JSONObject {
        val composition = when (size) {
            AiImageSize.SHORT_9_16 -> "vertical portrait composition"
            AiImageSize.LONG_16_9 -> "wide landscape composition"
            AiImageSize.SQUARE_1_1 -> "balanced square composition"
        }
        val combinedInstruction =
            "Edit the provided image according to this instruction: $userPrompt. " +
                "Visual style: ${style.label} (${style.promptHint}). " +
                "Framing: $composition. Return the edited image."
        val parts = JSONArray().apply {
            put(
                JSONObject().put(
                    "inline_data",
                    JSONObject().apply {
                        put("mime_type", imageMimeType)
                        put("data", imageBase64)
                    }
                )
            )
            put(JSONObject().put("text", combinedInstruction))
        }
        return JSONObject().apply {
            put(
                "contents",
                JSONArray().put(
                    JSONObject().apply {
                        put("role", "user")
                        put("parts", parts)
                    }
                )
            )
            put(
                "generationConfig",
                JSONObject().apply {
                    put("responseModalities", JSONArray().put("TEXT").put("IMAGE"))
                }
            )
        }
    }

    internal fun parseGeminiImageReply(body: String): Pair<String, String>? = runCatching {
        val obj = JSONObject(body)
        val candidates = obj.optJSONArray("candidates") ?: return@runCatching null
        for (c in 0 until candidates.length()) {
            val parts = candidates.optJSONObject(c)
                ?.optJSONObject("content")
                ?.optJSONArray("parts") ?: continue
            for (i in 0 until parts.length()) {
                val part = parts.optJSONObject(i) ?: continue
                val inline = part.optJSONObject("inlineData") ?: part.optJSONObject("inline_data") ?: continue
                val data = inline.optString("data", "").trim()
                if (data.isNotEmpty()) {
                    val mime = inline.optString("mimeType", "")
                        .ifBlank { inline.optString("mime_type", "image/png") }
                    return@runCatching mime to data
                }
            }
        }
        null
    }.getOrNull()

    private fun parseGeminiReply(body: String): String? = runCatching {
        val obj = JSONObject(body)
        val candidates = obj.optJSONArray("candidates") ?: return@runCatching null
        if (candidates.length() == 0) return@runCatching null
        val content = candidates.optJSONObject(0)?.optJSONObject("content") ?: return@runCatching null
        val parts = content.optJSONArray("parts") ?: return@runCatching null
        buildString {
            for (i in 0 until parts.length()) {
                val partText = parts.optJSONObject(i)?.optString("text").orEmpty()
                if (partText.isNotEmpty()) append(partText)
            }
        }
    }.getOrNull()

    suspend fun testCloudflareConnection(
        context: Context,
        accountId: String,
        apiToken: String
    ): AiResult<String> = withContext(Dispatchers.IO) {
        val cleanId = accountId.trim()
        val cleanToken = apiToken.trim()
        if (cleanId.isEmpty() || cleanToken.isEmpty()) {
            return@withContext AiResult.Error("Cloudflare Account ID or API Token missing.", isKeyIssue = true)
        }
        if (!isValidCloudflareAccountId(cleanId)) {
            return@withContext AiResult.Error("Account ID format looks wrong. Copy the hex Account ID from Cloudflare dashboard.", isKeyIssue = true)
        }
        if (!hasInternetConnection(context)) {
            return@withContext AiResult.Error("No internet connection. Check Wi-Fi or mobile data.")
        }

        val endpoint = "$CF_BASE/$cleanId/ai/models/search?per_page=1"
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = 25_000
                setRequestProperty("Authorization", "Bearer $cleanToken")
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                return@withContext mapHttpError("Cloudflare", code, body)
            }
            val ok = runCatching { JSONObject(body).optBoolean("success", true) }.getOrDefault(true)
            if (ok) AiResult.Success("Connected")
            else mapHttpError("Cloudflare", code, body)
        } catch (t: Throwable) {
            mapNetworkException("Cloudflare", t)
        } finally {
            conn?.disconnect()
        }
    }

    suspend fun generateCloudflareImage(
        context: Context,
        accountId: String,
        apiToken: String,
        englishPrompt: String,
        size: AiImageSize
    ): AiResult<GeneratedImagePayload> = withContext(Dispatchers.IO) {
        val cleanId = accountId.trim()
        val cleanToken = apiToken.trim()
        if (cleanId.isEmpty() || cleanToken.isEmpty()) {
            return@withContext AiResult.Error("Cloudflare Account ID or API Token missing. Add them in AI Settings first.", isKeyIssue = true)
        }
        if (!isValidCloudflareAccountId(cleanId)) {
            return@withContext AiResult.Error("Wrong Cloudflare Account ID format. Check it in AI Settings.", isKeyIssue = true)
        }
        if (!hasInternetConnection(context)) {
            return@withContext AiResult.Error("No internet connection. Check Wi-Fi or mobile data.")
        }

        val endpoint = "$CF_BASE/$cleanId/ai/run/$CLOUDFLARE_IMAGE_MODEL"
        val payload = buildCloudflareImagePayload(englishPrompt, size)

        var conn: HttpURLConnection? = null
        try {
            conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_IMAGE_MS
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                setRequestProperty("Authorization", "Bearer $cleanToken")
            }
            conn.outputStream.bufferedWriter(Charsets.UTF_8).use { writer ->
                writer.write(payload.toString())
            }
            val code = conn.responseCode
            val contentType = conn.contentType.orEmpty().lowercase()
            if (code !in 200..299) {
                val errBody = conn.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                return@withContext mapHttpError("Cloudflare", code, errBody)
            }

            if (contentType.startsWith("image/")) {
                val rawBytes = readAllBytes(conn)
                if (rawBytes.isEmpty()) {
                    return@withContext AiResult.Error("Cloudflare returned an empty image. Please try again.")
                }
                val isPng = contentType.contains("png") || isPngMagicBytes(rawBytes)
                val cropped = cropImageToAspectRatio(rawBytes, size, isPng)
                return@withContext AiResult.Success(
                    GeneratedImagePayload(
                        bytes = cropped,
                        extension = if (isPng) "png" else "jpg",
                        mimeType = if (isPng) "image/png" else "image/jpeg"
                    )
                )
            }

            // Standard flux-1-schnell JSON response: { "result": { "image": "<base64>" }, "success": true }
            val body = conn.inputStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            val obj = JSONObject(body)
            if (!obj.optBoolean("success", true)) {
                return@withContext mapHttpError("Cloudflare", code, body)
            }
            val base64Img = obj.optJSONObject("result")?.optString("image").orEmpty()
            if (base64Img.isBlank()) {
                return@withContext AiResult.Error("Cloudflare did not return image data. Please try again.")
            }
            val cleanBase64 = base64Img.substringAfter("base64,", base64Img)
            val decoded = Base64.decode(cleanBase64, Base64.DEFAULT)
            if (decoded.isEmpty()) {
                return@withContext AiResult.Error("Could not decode the generated image. Please try again.")
            }
            val isPng = isPngMagicBytes(decoded)
            val cropped = cropImageToAspectRatio(decoded, size, isPng)
            AiResult.Success(
                GeneratedImagePayload(
                    bytes = cropped,
                    extension = if (isPng) "png" else "jpg",
                    mimeType = if (isPng) "image/png" else "image/jpeg"
                )
            )
        } catch (t: Throwable) {
            mapNetworkException("Cloudflare", t)
        } finally {
            conn?.disconnect()
        }
    }

    private fun readAllBytes(conn: HttpURLConnection): ByteArray {
        val out = ByteArrayOutputStream()
        conn.inputStream.use { input ->
            val buf = ByteArray(8192)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                out.write(buf, 0, n)
            }
        }
        return out.toByteArray()
    }

    internal fun buildCloudflareImagePayload(englishPrompt: String, size: AiImageSize): JSONObject {
        val trimmed = englishPrompt.trim()
        val compositionHint = when (size) {
            AiImageSize.SHORT_9_16 -> "vertical portrait composition"
            AiImageSize.LONG_16_9 -> "wide landscape composition"
            AiImageSize.SQUARE_1_1 -> ""
        }
        val finalPrompt = if (
            compositionHint.isNotEmpty() &&
            !trimmed.contains(compositionHint, ignoreCase = true)
        ) {
            if (trimmed.isEmpty()) compositionHint else "$trimmed, $compositionHint"
        } else {
            trimmed
        }
        // @cf/black-forest-labs/flux-1-schnell only accepts "prompt"
        return JSONObject().apply {
            put("prompt", finalPrompt)
        }
    }

    internal fun cropImageToAspectRatio(
        bytes: ByteArray,
        size: AiImageSize,
        isPng: Boolean
    ): ByteArray {
        val src = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return bytes
        var cropped: Bitmap? = null
        return try {
            val srcW = src.width
            val srcH = src.height
            if (srcW <= 0 || srcH <= 0) return bytes

            val targetRatio = size.width.toFloat() / size.height.toFloat()
            val currentRatio = srcW.toFloat() / srcH.toFloat()
            if (abs(currentRatio - targetRatio) < 0.01f) {
                return bytes
            }

            val cropW: Int
            val cropH: Int
            val cropX: Int
            val cropY: Int
            if (currentRatio > targetRatio) {
                cropH = srcH
                cropW = (srcH * targetRatio).toInt().coerceIn(1, srcW)
                cropX = (srcW - cropW) / 2
                cropY = 0
            } else {
                cropW = srcW
                cropH = (srcW / targetRatio).toInt().coerceIn(1, srcH)
                cropX = 0
                cropY = (srcH - cropH) / 2
            }

            cropped = Bitmap.createBitmap(src, cropX, cropY, cropW, cropH)
            val out = ByteArrayOutputStream()
            val format = if (isPng) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
            val quality = if (isPng) 100 else 92
            val ok = cropped.compress(format, quality, out)
            if (ok && out.size() > 0) out.toByteArray() else bytes
        } finally {
            if (cropped != null && cropped !== src) {
                cropped.recycle()
            }
            src.recycle()
        }
    }

    private fun isPngMagicBytes(bytes: ByteArray): Boolean =
        bytes.size >= 4 &&
            bytes[0] == 0x89.toByte() &&
            bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() &&
            bytes[3] == 0x47.toByte()
}
