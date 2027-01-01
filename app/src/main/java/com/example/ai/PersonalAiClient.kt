package com.example.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Base64
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLEncoder
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import kotlin.math.abs

sealed interface AiResult<out T> {
    data class Success<T>(val data: T) : AiResult<T>
    data class Error(
        val message: String,
        val isKeyIssue: Boolean = false,
        val statusCode: Int? = null,
        val rawErrorBody: String = "",
        val providerName: String = "",
        val modelName: String = ""
    ) : AiResult<Nothing>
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
    SQUARE_1_1("Square 1:1", "1:1", 1024, 1024),
    PORTRAIT_4_5("4:5", "4:5", 1024, 1280),
    PORTRAIT_3_4("3:4", "3:4", 960, 1280),
    SHORT_9_16("Portrait 9:16", "9:16", 720, 1280),
    LONG_16_9("Wide 16:9", "16:9", 1280, 720),
    LANDSCAPE_4_3("4:3", "4:3", 1280, 960),
    LANDSCAPE_3_2("3:2", "3:2", 1280, 853),
    ORIGINAL("Original", "Original", 1024, 1024);

    companion object {
        val GENERATE_OPTIONS: List<AiImageSize> = listOf(
            SQUARE_1_1, SHORT_9_16, LONG_16_9, PORTRAIT_4_5, PORTRAIT_3_4, LANDSCAPE_4_3, LANDSCAPE_3_2
        )
        val EDIT_OPTIONS: List<AiImageSize> = listOf(ORIGINAL) + GENERATE_OPTIONS
    }
}

enum class AiImageStyle(
    val label: String,
    val promptHint: String
) {
    CARTOON("Cartoon 3D", "3D Pixar-style animated cartoon CGI render, expressive cute characters, vibrant colors, global illumination, soft shadows, octane render quality"),
    REAL_PHOTO("Realistic", "ultra-realistic DSLR photograph, natural cinematic lighting, authentic textures, sharp focus, high detail"),
    ANIME("Anime", "high quality anime art style, crisp cel shading, dramatic lighting, detailed background"),
    LOGO("Logo", "clean modern vector logo design, bold geometric icon, balanced symmetry, crisp edges, minimal dark background, professional brand mark"),
    POSTER("Poster", "eye-catching professional graphic poster design, bold dramatic composition, vibrant color grading, studio lighting, high contrast")
}

object PersonalAiClient {

    val GEMINI_CHAT_MODELS = listOf(
        "gemini-3.5-flash-lite"
    )
    val GEMINI_IMAGE_EDIT_MODELS = listOf(
        "gemini-2.5-flash-image",
        "gemini-2.0-flash-preview-image-generation"
    )

    const val CLOUDFLARE_IMAGE_MODEL = "@cf/black-forest-labs/flux-1-schnell"
    const val CLOUDFLARE_IMG2IMG_MODEL = "@cf/runwayml/stable-diffusion-v1-5-img2img"
    val CLOUDFLARE_CHAT_MODELS = listOf(
        "@cf/meta/llama-3.3-70b-instruct-fp8-fast",
        "@cf/meta/llama-3.1-8b-instruct"
    )
    private const val POLLINATIONS_IMAGE_BASE = "https://image.pollinations.ai/prompt"

    private const val GEMINI_API_BASE = "https://generativelanguage.googleapis.com/v1beta/models"
    private const val CF_BASE = "https://api.cloudflare.com/client/v4/accounts"
    private const val TAG = "PersonalAiClient"

    private const val MODEL_PREFS_NAME = "salman_ai_model_prefs"
    private const val PREF_LAST_CHAT_MODEL = "last_working_chat_model"
    private const val PREF_LAST_IMAGE_MODEL = "last_working_image_model"

    @Volatile
    private var lastWorkingChatModel: String? = null

    @Volatile
    private var lastWorkingImageModel: String? = null

    @Volatile
    private var prefsLoaded = false

    private fun ensurePrefsLoaded(context: Context) {
        if (prefsLoaded) return
        runCatching {
            val prefs = context.applicationContext.getSharedPreferences(MODEL_PREFS_NAME, Context.MODE_PRIVATE)
            if (lastWorkingChatModel == null) {
                lastWorkingChatModel = prefs.getString(PREF_LAST_CHAT_MODEL, null)
                    ?.takeIf { it in GEMINI_CHAT_MODELS }
            }
            if (lastWorkingImageModel == null) {
                lastWorkingImageModel = prefs.getString(PREF_LAST_IMAGE_MODEL, null)
                    ?.takeIf { it in GEMINI_IMAGE_EDIT_MODELS }
            }
        }
        prefsLoaded = true
    }

    private fun rememberWorkingChatModel(context: Context, model: String) {
        lastWorkingChatModel = model
        runCatching {
            context.applicationContext
                .getSharedPreferences(MODEL_PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(PREF_LAST_CHAT_MODEL, model)
                .apply()
        }
    }

    private fun rememberWorkingImageModel(context: Context, model: String) {
        lastWorkingImageModel = model
        runCatching {
            context.applicationContext
                .getSharedPreferences(MODEL_PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(PREF_LAST_IMAGE_MODEL, model)
                .apply()
        }
    }

    internal fun orderedModels(defaults: List<String>, preferred: String?): List<String> {
        if (preferred.isNullOrBlank() || preferred !in defaults) return defaults
        return listOf(preferred) + defaults.filterNot { it == preferred }
    }

    internal fun isModelUnavailableError(statusCode: Int, body: String): Boolean {
        if (statusCode == 404) return true
        val lower = body.lowercase()
        return statusCode == 400 && (
            lower.contains("not found") ||
                lower.contains("not available") ||
                lower.contains("is not supported") ||
                lower.contains("does not exist") ||
                lower.contains("model_not_found")
            )
    }

    internal fun shouldRetryWithNextModel(statusCode: Int, body: String): Boolean {
        if (statusCode == 401 || statusCode == 403) return false
        val lower = body.lowercase()
        if (statusCode == 400 && (
                lower.contains("api_key_invalid") ||
                    lower.contains("api key not valid") ||
                    lower.contains("invalid api key") ||
                    lower.contains("safety")
                )
        ) {
            return false
        }
        return statusCode == 404 ||
            statusCode == 408 ||
            statusCode == 429 ||
            statusCode in 500..599 ||
            isModelUnavailableError(statusCode, body)
    }

    enum class ChatIntent {
        IMAGE_EDIT,
        IMAGE_GENERATE,
        TEXT_CHAT
    }

    private val EDIT_OR_CREATE_KEYWORDS = listOf(
        // English
        "make image", "make an image", "create image", "create an image",
        "generate image", "generate an image", "make photo", "create photo",
        "generate photo", "make picture", "draw ", "draw a ", "sketch",
        "cartoon", "anime", "3d style", "make this", "make it ",
        "turn into", "turn this", "convert to", "convert this", "transform",
        "edit this", "edit photo", "edit image", "edit my",
        "change background", "replace background", "remove background",
        "change bg", "change color", "change colour", "change outfit",
        "change clothes", "change hair", "restyle", "make logo", "make poster",
        "make thumbnail", "create logo", "create poster", "create thumbnail",
        "paint ", "illustrat", "enhance photo", "enhance image", "retouch",
        // Roman Urdu / Hindi
        "bana do", "banado", "bana kar", "banakar", "banao", "bna do", "bnado",
        "tasveer bana", "taswir bana", "image bana", "photo bana", "pic bana",
        "logo bana", "poster bana", "thumbnail bana", "dp bana",
        "cartoon bana", "anime bana", "3d bana", "sketch bana",
        "background change", "bg change", "background hata", "background badal",
        "bg hata", "color change", "colour change", "rang badal",
        "kapde change", "kapray change", "kapde badal", "hair change",
        "edit kar", "edit kro", "edit kardo", "edit kardo",
        "is tarah ki", "is tarha ki", "is jaisi", "aisi image", "aesi image",
        "aisi tasveer", "aesi tasveer", "hd kar", "filter lag",
        // Urdu script
        "بنا دو", "بنا کر", "بناؤ", "تصویر بنا", "امیج بنا", "فوٹو بنا",
        "کارٹون", "اینیمی", "بیک گراؤنڈ", "ایڈٹ", "تبدیل کرو", "اس طرح کی"
    )

    private val TEXT_QUESTION_KEYWORDS = listOf(
        "what is", "what are", "what does", "who is", "where is", "when was",
        "how many", "how to", "how do", "why is", "describe", "explain",
        "tell me", "read this", "read text", "translate", "analyze", "analyse",
        "summarize", "summarise", "count ", "identify", "check this", "caption for",
        "kya hai", "kya h", "ye kya", "yeh kya", "is mein kya", "isme kya",
        "batao", "bata do", "bataye", "bataen", "parh", "padh", "likha hai",
        "tarjuma", "matlab", "samjhao", "naam kya",
        "کیا ہے", "بتاؤ", "بتائیں", "پڑھو", "ترجمہ", "مطلب", "سمجھاؤ", "یہ کیا"
    )

    internal fun classifyChatIntent(text: String, hasImage: Boolean): ChatIntent {
        val lower = text.trim().lowercase()
        if (lower.isEmpty()) {
            return if (hasImage) ChatIntent.TEXT_CHAT else ChatIntent.TEXT_CHAT
        }
        val hasEditOrCreate = EDIT_OR_CREATE_KEYWORDS.any { lower.contains(it) } ||
            lower.startsWith("draw ") ||
            lower.startsWith("edit ") ||
            lower.startsWith("cartoon") ||
            lower.startsWith("anime")
        val hasQuestion = lower.contains("?") || TEXT_QUESTION_KEYWORDS.any { lower.contains(it) }

        return if (hasImage) {
            when {
                hasEditOrCreate -> ChatIntent.IMAGE_EDIT
                hasQuestion -> ChatIntent.TEXT_CHAT
                // Per user spec: when unsure and a photo is attached, edit the photo
                else -> ChatIntent.IMAGE_EDIT
            }
        } else {
            if (hasEditOrCreate) ChatIntent.IMAGE_GENERATE else ChatIntent.TEXT_CHAT
        }
    }

    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_GEMINI_MS = 20_000
    private const val READ_TIMEOUT_IMAGE_MS = 60_000
    private const val READ_TIMEOUT_POLLINATIONS_MS = 90_000
    private const val RETRY_PASS_DELAY_MS = 3_000L
    private const val MAX_FALLBACK_PASSES = 1

    private val ACCOUNT_ID_REGEX = Regex("^[a-fA-F0-9]{16,64}$")

    private const val CHAT_SYSTEM_INSTRUCTION =
        "You are Salman AI Assistant, a warm, friendly, general-purpose AI assistant like ChatGPT or Gemini. " +
            "Talk naturally about anything: daily life, study, coding, business, stories, Islam, science, tech, or video creation. " +
            "AUTO-DETECT the user's exact language and script and reply in the SAME language and script: " +
            "if the user writes in Urdu script (اردو), reply in clean Urdu script only; " +
            "if the user writes in Roman Urdu (e.g. 'kese ho', 'mujhe batao'), reply in natural Roman Urdu only; " +
            "if the user writes in English, reply in clear natural English. " +
            "Never put English words in brackets after Urdu or Roman Urdu words. " +
            "Keep replies helpful, accurate, and easy to read. Avoid repeating yourself. " +
            "When asked for creator content, give practical, ready-to-use scripts, titles, hashtags, captions, and video ideas."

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
                AiResult.Error("Daily free limit finished for $provider. Please wait and try again later.", statusCode = statusCode)

            statusCode == 401 ->
                AiResult.Error("Wrong $provider API key or token. Please check it in Settings.", isKeyIssue = true, statusCode = statusCode)

            statusCode == 403 ->
                AiResult.Error("$provider key does not have permission. Check your key in Settings.", isKeyIssue = true, statusCode = statusCode)

            statusCode == 400 && (lower.contains("api_key_invalid") || lower.contains("api key not valid") || lower.contains("invalid api key")) ->
                AiResult.Error("Wrong Gemini API key. Please check it in Settings.", isKeyIssue = true, statusCode = statusCode)

            statusCode == 404 && provider == "Cloudflare" ->
                AiResult.Error("Wrong Cloudflare Account ID or AI model not available. Check your Account ID.", isKeyIssue = true, statusCode = statusCode)

            statusCode == 404 && provider == "Gemini" -> {
                val detail = apiDetail?.take(180).orEmpty()
                AiResult.Error(
                    if (detail.isNotBlank()) "Gemini ($statusCode): $detail"
                    else "Gemini ($statusCode): Model not available for this key.",
                    statusCode = statusCode
                )
            }

            statusCode in 500..599 ->
                AiResult.Error("$provider server is busy ($statusCode). ${apiDetail?.take(120) ?: "Please try again in a moment."}", statusCode = statusCode)

            statusCode == 400 && lower.contains("safety") ->
                AiResult.Error("Request was blocked by safety rules. Try describing it differently.", statusCode = statusCode)

            else -> {
                val safeMsg = apiDetail?.take(180)
                if (!safeMsg.isNullOrBlank()) {
                    AiResult.Error("$provider error ($statusCode): $safeMsg", statusCode = statusCode)
                } else {
                    AiResult.Error("$provider request failed (code $statusCode). Please try again.", statusCode = statusCode)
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

    suspend fun testGeminiConnection(
        context: Context,
        apiKey: String,
        onAttempt: ((AiAttemptLog) -> Unit)? = null
    ): AiResult<Int> =
        withContext(Dispatchers.IO) {
            val trimmed = apiKey.trim()
            if (trimmed.isEmpty()) {
                return@withContext AiResult.Error("Gemini API key missing. Add it first.", isKeyIssue = true, providerName = "Gemini")
            }
            if (!hasInternetConnection(context)) {
                return@withContext AiResult.Error("No internet connection. Check Wi-Fi or mobile data.", providerName = "Gemini")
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
            val result = executeGeminiChatWithFallback(
                context = context,
                apiKey = trimmed,
                payload = payload,
                taskLabel = "TEST",
                onAttempt = onAttempt
            )
            when (result) {
                is AiResult.Success -> AiResult.Success(200)
                is AiResult.Error -> result
            }
        }

    suspend fun sendGeminiChat(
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

        val effectiveSystem = systemInstruction?.trim()?.takeIf { it.isNotEmpty() } ?: CHAT_SYSTEM_INSTRUCTION
        val payload = JSONObject().apply {
            put(
                "system_instruction",
                JSONObject().put("parts", JSONArray().put(JSONObject().put("text", effectiveSystem)))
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

        // Keep reference to taskLabel and onAttempt
        executeGeminiChatWithFallback(context, trimmedKey, payload, taskLabel = taskLabel, onAttempt = onAttempt)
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

        executeGeminiChatWithFallback(context, trimmedKey, payload)
    }

    private suspend fun executeGeminiChatWithFallback(
        context: Context,
        apiKey: String,
        payload: JSONObject,
        readTimeoutMs: Int = READ_TIMEOUT_GEMINI_MS,
        taskLabel: String = "CHAT",
        extraInfo: String = "",
        onAttempt: ((AiAttemptLog) -> Unit)? = null
    ): AiResult<String> {
        ensurePrefsLoaded(context)
        val candidates = orderedModels(GEMINI_CHAT_MODELS, lastWorkingChatModel)
        val triedModels = linkedSetOf<String>()
        var lastError: AiResult.Error? = null

        for (model in candidates) {
            triedModels.add(model)
            val endpoint = "$GEMINI_API_BASE/$model:generateContent"
            var attempt = executeGeminiSingleTextRequest(
                apiKey = apiKey,
                payload = payload,
                endpoint = endpoint,
                modelName = model,
                readTimeoutMs = readTimeoutMs,
                taskLabel = taskLabel,
                extraInfo = extraInfo,
                onAttempt = onAttempt
            )
            // If Gemini returns 503, retry once after 3 seconds then fall back to next provider
            if (attempt is GeminiAttempt.Failure && attempt.error.statusCode == 503) {
                delay(RETRY_PASS_DELAY_MS)
                attempt = executeGeminiSingleTextRequest(
                    apiKey = apiKey,
                    payload = payload,
                    endpoint = endpoint,
                    modelName = model,
                    readTimeoutMs = readTimeoutMs,
                    taskLabel = taskLabel,
                    extraInfo = extraInfo,
                    onAttempt = onAttempt
                )
            }
            when (attempt) {
                is GeminiAttempt.Success -> {
                    rememberWorkingChatModel(context, model)
                    return AiResult.Success(attempt.value)
                }
                is GeminiAttempt.Failure -> {
                    lastError = attempt.error
                    if (!attempt.shouldTryNextModel) {
                        return attempt.error
                    }
                }
            }
        }
        val modelsTried = triedModels.joinToString(", ")
        val baseMsg = lastError?.message ?: "Gemini request failed on all available models."
        return AiResult.Error(
            message = if (modelsTried.isNotEmpty()) "$baseMsg (Tried: $modelsTried)" else baseMsg,
            isKeyIssue = lastError?.isKeyIssue ?: false,
            statusCode = lastError?.statusCode,
            rawErrorBody = lastError?.rawErrorBody.orEmpty(),
            providerName = "Gemini",
            modelName = lastError?.modelName.orEmpty()
        )
    }

    private sealed interface GeminiAttempt<out T> {
        data class Success<T>(val value: T) : GeminiAttempt<T>
        data class Failure(val error: AiResult.Error, val shouldTryNextModel: Boolean) : GeminiAttempt<Nothing>
    }

    private fun executeGeminiSingleTextRequest(
        apiKey: String,
        payload: JSONObject,
        endpoint: String,
        modelName: String,
        readTimeoutMs: Int,
        taskLabel: String = "CHAT",
        extraInfo: String = "",
        onAttempt: ((AiAttemptLog) -> Unit)? = null
    ): GeminiAttempt<String> {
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
                val shouldFallback = shouldRetryWithNextModel(code, body)
                val snippet = body.take(200)
                val detail = extractErrorMessage(body)?.take(180)
                val mapped = mapHttpError("Gemini", code, body)
                onAttempt?.invoke(AiAttemptLog(taskLabel, "Gemini", modelName, code.toString(), snippet, extraInfo = extraInfo))
                val err = if (shouldFallback && isModelUnavailableError(code, body)) {
                    AiResult.Error(
                        message = "Gemini ($modelName, $code): ${detail ?: "Model not available"}",
                        isKeyIssue = false,
                        statusCode = code,
                        rawErrorBody = snippet,
                        providerName = "Gemini",
                        modelName = modelName
                    )
                } else {
                    mapped.copy(
                        statusCode = code,
                        rawErrorBody = snippet,
                        providerName = "Gemini",
                        modelName = modelName
                    )
                }
                return GeminiAttempt.Failure(err, shouldFallback)
            }
            val text = parseGeminiReply(body)
            if (text.isNullOrBlank()) {
                onAttempt?.invoke(AiAttemptLog(taskLabel, "Gemini", modelName, "EMPTY", "Empty reply", extraInfo = extraInfo))
                GeminiAttempt.Failure(
                    AiResult.Error(
                        message = "Gemini ($modelName) returned an empty reply. Please try rephrasing.",
                        statusCode = code,
                        providerName = "Gemini",
                        modelName = modelName
                    ),
                    shouldTryNextModel = true
                )
            } else {
                onAttempt?.invoke(AiAttemptLog(taskLabel, "Gemini", modelName, code.toString(), extraInfo = extraInfo))
                GeminiAttempt.Success(text.trim())
            }
        } catch (t: Throwable) {
            val snippet = (t.message ?: t::class.java.simpleName).take(200)
            onAttempt?.invoke(AiAttemptLog(taskLabel, "Gemini", modelName, "NET_ERR", snippet, extraInfo = extraInfo))
            val shouldFallback = t !is UnknownHostException && t !is ConnectException && t !is SSLException
            GeminiAttempt.Failure(
                mapNetworkException("Gemini", t).copy(
                    rawErrorBody = snippet,
                    providerName = "Gemini",
                    modelName = modelName
                ),
                shouldTryNextModel = shouldFallback
            )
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
        imageMimeType: String = "image/jpeg",
        taskLabel: String = "VISION",
        onAttempt: ((AiAttemptLog) -> Unit)? = null
    ): AiResult<String> = sendGeminiChatWithImages(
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

    suspend fun sendGeminiChatWithImages(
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
            return@withContext AiResult.Error("Gemini API key missing.", isKeyIssue = true, providerName = "Gemini")
        }
        val valid = imagesBytes.filter { it.isNotEmpty() }
        if (valid.isEmpty()) {
            return@withContext AiResult.Error("Selected image could not be read.", providerName = "Gemini")
        }
        if (!hasInternetConnection(context)) {
            return@withContext AiResult.Error("No internet connection.", providerName = "Gemini")
        }
        val prompt = userMessage.trim().ifBlank { "Is tasveer mein kya hai?" }
        val encoded = valid.map { Base64.encodeToString(it, Base64.NO_WRAP) }
        val payload = buildGeminiMultiVisionPayload(history, prompt, encoded, imageMimeType)
        executeGeminiChatWithFallback(
            context = context,
            apiKey = trimmedKey,
            payload = payload,
            readTimeoutMs = READ_TIMEOUT_GEMINI_MS,
            taskLabel = taskLabel,
            extraInfo = extraInfo,
            onAttempt = onAttempt
        )
    }

    internal fun buildGeminiVisionPayload(
        history: List<ChatTurn>,
        userMessage: String,
        imageBase64: String,
        imageMimeType: String
    ): JSONObject = buildGeminiMultiVisionPayload(
        history = history,
        userMessage = userMessage,
        imagesBase64 = listOf(imageBase64),
        imageMimeType = imageMimeType
    )

    internal fun buildGeminiMultiVisionPayload(
        history: List<ChatTurn>,
        userMessage: String,
        imagesBase64: List<String>,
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
            imagesBase64.forEach { b64 ->
                put(
                    JSONObject().put(
                        "inline_data",
                        JSONObject().apply {
                            put("mime_type", imageMimeType)
                            put("data", b64)
                        }
                    )
                )
            }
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
        executeGeminiImageWithFallback(context, trimmedKey, payload, cropToSize = size)
    }

    suspend fun generateOrEditImageInChat(
        context: Context,
        apiKey: String,
        userPrompt: String,
        imageBytes: ByteArray? = null,
        imageMimeType: String = "image/jpeg"
    ): AiResult<GeneratedImagePayload> = withContext(Dispatchers.IO) {
        val trimmedKey = apiKey.trim()
        if (trimmedKey.isEmpty()) {
            return@withContext AiResult.Error("Gemini API key missing. Add it in AI Settings first.", isKeyIssue = true)
        }
        val cleanPrompt = userPrompt.trim()
        if (cleanPrompt.isEmpty()) {
            return@withContext AiResult.Error("Please write what image you want to create or edit.")
        }
        if (!hasInternetConnection(context)) {
            return@withContext AiResult.Error("No internet connection. Check Wi-Fi or mobile data.")
        }
        val parts = JSONArray().apply {
            if (imageBytes != null && imageBytes.isNotEmpty()) {
                val base64 = Base64.encodeToString(imageBytes, Base64.NO_WRAP)
                put(
                    JSONObject().put(
                        "inline_data",
                        JSONObject().apply {
                            put("mime_type", imageMimeType)
                            put("data", base64)
                        }
                    )
                )
                put(
                    JSONObject().put(
                        "text",
                        "Edit the provided image according to this request: $cleanPrompt. Return the edited image."
                    )
                )
            } else {
                put(
                    JSONObject().put(
                        "text",
                        "Generate a high-quality image matching this request: $cleanPrompt. Return the generated image."
                    )
                )
            }
        }
        val payload = JSONObject().apply {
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
        executeGeminiImageWithFallback(context, trimmedKey, payload, cropToSize = null)
    }

    private suspend fun executeGeminiImageWithFallback(
        context: Context,
        apiKey: String,
        payload: JSONObject,
        cropToSize: AiImageSize?
    ): AiResult<GeneratedImagePayload> {
        ensurePrefsLoaded(context)
        val candidates = orderedModels(GEMINI_IMAGE_EDIT_MODELS, lastWorkingImageModel)
        val triedModels = linkedSetOf<String>()
        var lastError: AiResult.Error? = null

        for (pass in 1..MAX_FALLBACK_PASSES) {
            for (model in candidates) {
                triedModels.add(model)
                val endpoint = "$GEMINI_API_BASE/$model:generateContent"
                val attempt = executeGeminiSingleImageRequest(apiKey, payload, endpoint, model, cropToSize)
                when (attempt) {
                    is GeminiAttempt.Success -> {
                        rememberWorkingImageModel(context, model)
                        return AiResult.Success(attempt.value)
                    }
                    is GeminiAttempt.Failure -> {
                        lastError = attempt.error
                        if (!attempt.shouldTryNextModel) {
                            return attempt.error
                        }
                    }
                }
            }
            if (pass < MAX_FALLBACK_PASSES) {
                delay(RETRY_PASS_DELAY_MS)
            }
        }
        val modelsTried = triedModels.joinToString(", ")
        val baseMsg = lastError?.message ?: "Image generation failed on all available Gemini models."
        return AiResult.Error(
            message = if (modelsTried.isNotEmpty()) "$baseMsg (Tried: $modelsTried)" else baseMsg,
            isKeyIssue = lastError?.isKeyIssue ?: false
        )
    }

    private fun executeGeminiSingleImageRequest(
        apiKey: String,
        payload: JSONObject,
        endpoint: String,
        modelName: String,
        cropToSize: AiImageSize?
    ): GeminiAttempt<GeneratedImagePayload> {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_IMAGE_MS
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                setRequestProperty("x-goog-api-key", apiKey)
            }
            conn.outputStream.bufferedWriter(Charsets.UTF_8).use { writer ->
                writer.write(payload.toString())
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                val shouldFallback = shouldRetryWithNextModel(code, body)
                val detail = extractErrorMessage(body)?.take(180)
                val err = if (shouldFallback) {
                    val mapped = mapHttpError("Gemini", code, body)
                    if (isModelUnavailableError(code, body)) {
                        AiResult.Error("Gemini ($modelName, $code): ${detail ?: "Model not available"}")
                    } else {
                        AiResult.Error(mapped.message, mapped.isKeyIssue)
                    }
                } else {
                    mapHttpError("Gemini", code, body)
                }
                return GeminiAttempt.Failure(err, shouldFallback)
            }

            val parsed = parseGeminiImageReply(body)
            if (parsed == null) {
                val fallbackText = parseGeminiReply(body)?.trim()
                val msg = if (!fallbackText.isNullOrBlank()) {
                    "Gemini ($modelName): ${fallbackText.take(180)}"
                } else {
                    "Gemini ($modelName) did not return an image. Try describing your request differently."
                }
                return GeminiAttempt.Failure(AiResult.Error(msg), shouldTryNextModel = true)
            }

            val decoded = runCatching { Base64.decode(parsed.second, Base64.DEFAULT) }.getOrNull()
            if (decoded == null || decoded.isEmpty()) {
                return GeminiAttempt.Failure(
                    AiResult.Error("Could not decode the image returned by $modelName."),
                    shouldTryNextModel = true
                )
            }
            val isPng = parsed.first.contains("png", ignoreCase = true) || isPngMagicBytes(decoded)
            val finalBytes = if (cropToSize != null) {
                cropImageToAspectRatio(decoded, cropToSize, isPng)
            } else {
                decoded
            }
            GeminiAttempt.Success(
                GeneratedImagePayload(
                    bytes = finalBytes,
                    extension = if (isPng) "png" else "jpg",
                    mimeType = if (isPng) "image/png" else "image/jpeg"
                )
            )
        } catch (t: Throwable) {
            val shouldFallback = t !is UnknownHostException && t !is ConnectException && t !is SSLException
            GeminiAttempt.Failure(mapNetworkException("Gemini", t), shouldTryNextModel = shouldFallback)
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
            AiImageSize.SHORT_9_16, AiImageSize.PORTRAIT_4_5, AiImageSize.PORTRAIT_3_4 -> "vertical portrait composition (${size.shortLabel})"
            AiImageSize.LONG_16_9, AiImageSize.LANDSCAPE_4_3, AiImageSize.LANDSCAPE_3_2 -> "wide landscape composition (${size.shortLabel})"
            AiImageSize.SQUARE_1_1 -> "balanced square composition (1:1)"
            AiImageSize.ORIGINAL -> "keep the exact original framing and aspect ratio"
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

    suspend fun sendCloudflareChat(
        context: Context,
        accountId: String,
        apiToken: String,
        history: List<ChatTurn>,
        userMessage: String,
        systemInstruction: String? = null
    ): AiResult<String> = withContext(Dispatchers.IO) {
        val cleanId = accountId.trim()
        val cleanToken = apiToken.trim()
        if (cleanId.isEmpty() || cleanToken.isEmpty()) {
            Log.w(TAG, "Skipping Cloudflare chat: missing keys")
            return@withContext AiResult.Error("Cloudflare Account ID or API Token missing.", isKeyIssue = true)
        }
        if (!isValidCloudflareAccountId(cleanId)) {
            Log.w(TAG, "Skipping Cloudflare chat: invalid account ID format")
            return@withContext AiResult.Error("Wrong Cloudflare Account ID format.", isKeyIssue = true)
        }
        val cleanPrompt = userMessage.trim()
        if (cleanPrompt.isEmpty()) {
            return@withContext AiResult.Error("Please write a message first.")
        }
        if (!hasInternetConnection(context)) {
            Log.w(TAG, "Skipping Cloudflare chat: no internet")
            return@withContext AiResult.Error("No internet connection. Check Wi-Fi or mobile data.")
        }

        val effectiveSystem = systemInstruction?.trim()?.takeIf { it.isNotEmpty() } ?: CHAT_SYSTEM_INSTRUCTION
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
                    put("content", cleanPrompt)
                }
            )
        }

        var lastError: AiResult.Error? = null
        for (model in CLOUDFLARE_CHAT_MODELS) {
            val endpoint = "$CF_BASE/$cleanId/ai/run/$model"
            val payload = JSONObject().put("messages", messages)
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = CONNECT_TIMEOUT_MS
                    readTimeout = READ_TIMEOUT_GEMINI_MS
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                    setRequestProperty("Authorization", "Bearer $cleanToken")
                }
                conn.outputStream.bufferedWriter(Charsets.UTF_8).use { writer ->
                    writer.write(payload.toString())
                }
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                if (code !in 200..299) {
                    Log.e(TAG, "Cloudflare chat HTTP $code on $model: ${body.take(300)}")
                    lastError = mapHttpError("Cloudflare", code, body)
                    continue
                }
                val reply = parseCloudflareChatReply(body)
                if (!reply.isNullOrBlank()) {
                    return@withContext AiResult.Success(reply)
                }
                Log.w(TAG, "Cloudflare chat returned empty reply on $model")
                lastError = AiResult.Error("Cloudflare returned an empty reply.")
            } catch (t: Throwable) {
                Log.e(TAG, "Cloudflare chat error on $model: ${t.message}", t)
                lastError = mapNetworkException("Cloudflare", t)
            } finally {
                conn?.disconnect()
            }
        }
        lastError ?: AiResult.Error("Cloudflare chat failed on all models.")
    }

    internal fun parseCloudflareChatReply(body: String): String? = runCatching {
        val obj = JSONObject(body)
        if (!obj.optBoolean("success", true)) return@runCatching null
        val result = obj.optJSONObject("result")
        result?.optString("response", "")?.trim()?.takeIf { it.isNotEmpty() }
            ?: result?.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")
                ?.optString("content", "")?.trim()?.takeIf { it.isNotEmpty() }
    }.getOrNull()

    suspend fun editImageWithCloudflare(
        context: Context,
        accountId: String,
        apiToken: String,
        userPrompt: String,
        style: AiImageStyle,
        size: AiImageSize?,
        imageBytes: ByteArray
    ): AiResult<GeneratedImagePayload> = withContext(Dispatchers.IO) {
        val cleanId = accountId.trim()
        val cleanToken = apiToken.trim()
        if (cleanId.isEmpty() || cleanToken.isEmpty()) {
            Log.w(TAG, "Skipping Cloudflare img2img: missing keys")
            return@withContext AiResult.Error("Cloudflare Account ID or API Token missing.", isKeyIssue = true)
        }
        if (!isValidCloudflareAccountId(cleanId)) {
            Log.w(TAG, "Skipping Cloudflare img2img: invalid account ID format")
            return@withContext AiResult.Error("Wrong Cloudflare Account ID format.", isKeyIssue = true)
        }
        if (imageBytes.isEmpty()) {
            return@withContext AiResult.Error("Selected image could not be read.")
        }
        if (!hasInternetConnection(context)) {
            return@withContext AiResult.Error("No internet connection. Check Wi-Fi or mobile data.")
        }

        val combinedPrompt = "${userPrompt.trim()}, ${style.promptHint}"
        val endpoint = "$CF_BASE/$cleanId/ai/run/$CLOUDFLARE_IMG2IMG_MODEL"
        val payload = JSONObject().apply {
            put("prompt", combinedPrompt)
            put("image_b64", Base64.encodeToString(imageBytes, Base64.NO_WRAP))
            put("strength", 0.7)
            put("num_steps", 20)
        }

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
                Log.e(TAG, "Cloudflare img2img HTTP $code: ${errBody.take(300)}")
                return@withContext mapHttpError("Cloudflare", code, errBody)
            }
            val rawBytes = if (contentType.startsWith("image/")) {
                readAllBytes(conn)
            } else {
                val body = conn.inputStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                val obj = JSONObject(body)
                if (!obj.optBoolean("success", true)) {
                    return@withContext mapHttpError("Cloudflare", code, body)
                }
                val base64Img = obj.optJSONObject("result")?.optString("image").orEmpty()
                val cleanBase64 = base64Img.substringAfter("base64,", base64Img)
                Base64.decode(cleanBase64, Base64.DEFAULT)
            }
            if (rawBytes.isEmpty()) {
                return@withContext AiResult.Error("Cloudflare did not return edited image data.")
            }
            val isPng = contentType.contains("png") || isPngMagicBytes(rawBytes)
            val finalBytes = if (size != null) cropImageToAspectRatio(rawBytes, size, isPng) else rawBytes
            AiResult.Success(
                GeneratedImagePayload(
                    bytes = finalBytes,
                    extension = if (isPng) "png" else "jpg",
                    mimeType = if (isPng) "image/png" else "image/jpeg"
                )
            )
        } catch (t: Throwable) {
            Log.e(TAG, "Cloudflare img2img error: ${t.message}", t)
            mapNetworkException("Cloudflare", t)
        } finally {
            conn?.disconnect()
        }
    }

    internal fun buildPollinationsImageUrl(englishPrompt: String, size: AiImageSize): String {
        val encoded = URLEncoder.encode(englishPrompt.trim(), Charsets.UTF_8.name())
            .replace("+", "%20")
        return "$POLLINATIONS_IMAGE_BASE/$encoded?width=${size.width}&height=${size.height}"
    }

    suspend fun generatePollinationsImage(
        context: Context,
        englishPrompt: String,
        size: AiImageSize
    ): AiResult<GeneratedImagePayload> = withContext(Dispatchers.IO) {
        val cleanPrompt = englishPrompt.trim()
        if (cleanPrompt.isEmpty()) {
            return@withContext AiResult.Error("Please describe the image you want to create.")
        }
        if (!hasInternetConnection(context)) {
            return@withContext AiResult.Error("No internet connection. Check Wi-Fi or mobile data.")
        }

        val urlStr = buildPollinationsImageUrl(cleanPrompt, size)
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_POLLINATIONS_MS
                instanceFollowRedirects = true
            }
            val code = conn.responseCode
            val contentType = conn.contentType.orEmpty().lowercase()
            if (code !in 200..299) {
                val errBody = conn.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                Log.e(TAG, "Pollinations HTTP $code: ${errBody.take(300)}")
                return@withContext mapHttpError("Pollinations", code, errBody)
            }
            val rawBytes = readAllBytes(conn)
            if (rawBytes.isEmpty()) {
                return@withContext AiResult.Error("Pollinations returned an empty image.")
            }
            if (contentType.isNotEmpty() && !contentType.startsWith("image/") && !isPngMagicBytes(rawBytes)) {
                Log.e(TAG, "Pollinations returned non-image content-type: $contentType")
                return@withContext AiResult.Error("Pollinations did not return a valid image.")
            }
            val isPng = contentType.contains("png") || isPngMagicBytes(rawBytes)
            val finalBytes = cropImageToAspectRatio(rawBytes, size, isPng)
            AiResult.Success(
                GeneratedImagePayload(
                    bytes = finalBytes,
                    extension = if (isPng) "png" else "jpg",
                    mimeType = if (isPng) "image/png" else "image/jpeg"
                )
            )
        } catch (t: Throwable) {
            Log.e(TAG, "Pollinations error: ${t.message}", t)
            mapNetworkException("Pollinations", t)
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
            AiImageSize.SHORT_9_16, AiImageSize.PORTRAIT_4_5, AiImageSize.PORTRAIT_3_4 -> "vertical portrait composition"
            AiImageSize.LONG_16_9, AiImageSize.LANDSCAPE_4_3, AiImageSize.LANDSCAPE_3_2 -> "wide landscape composition"
            AiImageSize.SQUARE_1_1, AiImageSize.ORIGINAL -> ""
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
