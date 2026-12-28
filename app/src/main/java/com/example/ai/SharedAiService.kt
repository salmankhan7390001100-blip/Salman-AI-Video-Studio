package com.example.ai

import android.content.Context
import android.graphics.BitmapFactory
import android.util.Log
import com.example.model.AiEditDecision
import com.example.model.AiEditPlan
import com.example.model.AiEditStyle
import com.example.model.CaptionCue
import com.example.model.EffectPreset
import com.example.model.MediaAsset
import com.example.model.ScriptScenePlan
import com.example.model.TransitionType
import com.example.utils.containsUrduOrArabic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Central AI router used by every screen in Salman AI Studio:
 * Chat, Vision, Image Generate, Image Edit, Script, Voice Transcription, and Auto Video Editing.
 *
 * Core guarantees:
 * - Tries providers strictly in task order, silently skipping missing keys or cooling-down providers.
 * - Marks a provider cooling down for 2 minutes on HTTP 429 or 503.
 * - Never exposes raw status codes, API errors, or provider names during normal task execution.
 * - Returns one friendly message ("Abhi server busy hai, thodi der baad phir try karein.") only if ALL providers fail.
 * - Logs real failures and winning provider to Logcat only (never logs API keys).
 */
object SharedAiService {

    private const val TAG = "SharedAiService"
    const val FRIENDLY_BUSY_MESSAGE = "Abhi server busy hai, thodi der baad phir try karein."

    val healthTracker = ProviderHealthTracker()

    fun providerOrderFor(taskType: AiTaskType): List<AiProvider> = when (taskType) {
        AiTaskType.CHAT,
        AiTaskType.SCRIPT,
        AiTaskType.VIDEO_HELP -> listOf(AiProvider.GROQ, AiProvider.CLOUDFLARE, AiProvider.GEMINI)
        AiTaskType.VISION -> listOf(AiProvider.GROQ, AiProvider.GEMINI, AiProvider.CLOUDFLARE)
        AiTaskType.IMAGE_EDIT -> listOf(AiProvider.CLOUDFLARE, AiProvider.GEMINI)
        AiTaskType.IMAGE_GENERATE -> listOf(AiProvider.CLOUDFLARE, AiProvider.POLLINATIONS)
        AiTaskType.TRANSCRIBE -> listOf(AiProvider.GROQ, AiProvider.CLOUDFLARE)
    }

    fun resetCooldown(provider: AiProvider) {
        healthTracker.reset(provider)
    }

    suspend fun runTextTask(
        context: Context,
        taskType: AiTaskType,
        keys: SavedAiKeys,
        history: List<ChatTurn> = emptyList(),
        prompt: String
    ): AiResult<String> = withContext(Dispatchers.IO) {
        val cleanPrompt = prompt.trim()
        if (cleanPrompt.isEmpty()) {
            return@withContext AiResult.Error(FRIENDLY_BUSY_MESSAGE)
        }
        val order = providerOrderFor(taskType)
        for (provider in order) {
            if (!hasCredentials(provider, keys)) {
                Log.i(TAG, "[$taskType] Skipping ${provider.displayName}: no key saved")
                continue
            }
            if (healthTracker.isCoolingDown(provider)) {
                Log.i(TAG, "[$taskType] Skipping ${provider.displayName}: cooling down")
                continue
            }
            val result = when (provider) {
                AiProvider.GROQ -> GroqClient.sendChat(
                    context = context,
                    apiKey = keys.groqApiKey,
                    history = history,
                    userMessage = cleanPrompt
                )
                AiProvider.CLOUDFLARE -> PersonalAiClient.sendCloudflareChat(
                    context = context,
                    accountId = keys.cloudflareAccountId,
                    apiToken = keys.cloudflareApiToken,
                    history = history,
                    userMessage = cleanPrompt
                )
                AiProvider.GEMINI -> PersonalAiClient.sendGeminiChat(
                    context = context,
                    apiKey = keys.geminiApiKey,
                    history = history,
                    userMessage = cleanPrompt
                )
                AiProvider.POLLINATIONS -> continue
            }
            when (result) {
                is AiResult.Success -> {
                    healthTracker.recordSuccess(provider)
                    Log.i(TAG, "[$taskType] Succeeded via ${provider.displayName}")
                    return@withContext result
                }
                is AiResult.Error -> {
                    healthTracker.recordHttpFailure(provider, result.statusCode)
                    Log.w(TAG, "[$taskType] ${provider.displayName} failed (code=${result.statusCode}): ${result.message}")
                }
            }
        }
        AiResult.Error(FRIENDLY_BUSY_MESSAGE)
    }

    suspend fun runVision(
        context: Context,
        keys: SavedAiKeys,
        history: List<ChatTurn> = emptyList(),
        question: String,
        imageBytes: ByteArray,
        mimeType: String = "image/jpeg"
    ): AiResult<String> = withContext(Dispatchers.IO) {
        if (imageBytes.isEmpty()) {
            return@withContext AiResult.Error(FRIENDLY_BUSY_MESSAGE)
        }
        val cleanQuestion = question.trim().ifBlank { "Describe this image in detail." }
        for (provider in providerOrderFor(AiTaskType.VISION)) {
            if (!hasCredentials(provider, keys)) {
                Log.i(TAG, "[VISION] Skipping ${provider.displayName}: no key saved")
                continue
            }
            if (healthTracker.isCoolingDown(provider)) {
                Log.i(TAG, "[VISION] Skipping ${provider.displayName}: cooling down")
                continue
            }
            val result = when (provider) {
                AiProvider.GROQ -> GroqClient.sendVisionChat(
                    context = context,
                    apiKey = keys.groqApiKey,
                    history = history,
                    userMessage = cleanQuestion,
                    imageBytes = imageBytes,
                    imageMimeType = mimeType
                )
                AiProvider.GEMINI -> PersonalAiClient.sendGeminiChatWithImage(
                    context = context,
                    apiKey = keys.geminiApiKey,
                    history = history,
                    userMessage = cleanQuestion,
                    imageBytes = imageBytes,
                    imageMimeType = mimeType
                )
                AiProvider.CLOUDFLARE -> CloudflareAiClient.sendVision(
                    context = context,
                    accountId = keys.cloudflareAccountId,
                    apiToken = keys.cloudflareApiToken,
                    history = history,
                    question = cleanQuestion,
                    imageBytes = imageBytes
                )
                AiProvider.POLLINATIONS -> continue
            }
            when (result) {
                is AiResult.Success -> {
                    healthTracker.recordSuccess(provider)
                    Log.i(TAG, "[VISION] Succeeded via ${provider.displayName}")
                    return@withContext result
                }
                is AiResult.Error -> {
                    healthTracker.recordHttpFailure(provider, result.statusCode)
                    Log.w(TAG, "[VISION] ${provider.displayName} failed (code=${result.statusCode}): ${result.message}")
                }
            }
        }
        AiResult.Error(FRIENDLY_BUSY_MESSAGE)
    }

    suspend fun runImageGenerate(
        context: Context,
        keys: SavedAiKeys,
        prompt: String,
        style: AiImageStyle = AiImageStyle.REAL_PHOTO,
        size: AiImageSize = AiImageSize.SHORT_9_16
    ): AiResult<Pair<GeneratedImagePayload, String>> = withContext(Dispatchers.IO) {
        val cleanPrompt = prompt.trim()
        if (cleanPrompt.isEmpty()) {
            return@withContext AiResult.Error(FRIENDLY_BUSY_MESSAGE)
        }
        val effectiveSize = if (size == AiImageSize.ORIGINAL) AiImageSize.SHORT_9_16 else size
        val styledPrompt = if (style == AiImageStyle.REAL_PHOTO && cleanPrompt.length > 60) {
            cleanPrompt
        } else {
            "$cleanPrompt, ${style.promptHint}"
        }

        // Order: Cloudflare FLUX.2 klein-4b -> Cloudflare FLUX.1 schnell -> Pollinations classic
        if (hasCredentials(AiProvider.CLOUDFLARE, keys) && !healthTracker.isCoolingDown(AiProvider.CLOUDFLARE)) {
            val klein4b = CloudflareAiClient.generateOrEditFlux2(
                context = context,
                accountId = keys.cloudflareAccountId,
                apiToken = keys.cloudflareApiToken,
                model = CloudflareAiClient.MODEL_FLUX_2_KLEIN_4B,
                prompt = styledPrompt,
                width = effectiveSize.width,
                height = effectiveSize.height,
                inputImageBytes = null
            )
            when (klein4b) {
                is AiResult.Success -> {
                    healthTracker.recordSuccess(AiProvider.CLOUDFLARE)
                    Log.i(TAG, "[IMAGE_GENERATE] Succeeded via Cloudflare FLUX.2 klein-4b")
                    return@withContext AiResult.Success(klein4b.data to styledPrompt)
                }
                is AiResult.Error -> {
                    healthTracker.recordHttpFailure(AiProvider.CLOUDFLARE, klein4b.statusCode)
                    Log.w(TAG, "[IMAGE_GENERATE] Cloudflare FLUX.2 klein-4b failed (code=${klein4b.statusCode}): ${klein4b.message}")
                }
            }

            if (!healthTracker.isCoolingDown(AiProvider.CLOUDFLARE)) {
                val schnell = PersonalAiClient.generateCloudflareImage(
                    context = context,
                    accountId = keys.cloudflareAccountId,
                    apiToken = keys.cloudflareApiToken,
                    englishPrompt = styledPrompt,
                    size = effectiveSize
                )
                when (schnell) {
                    is AiResult.Success -> {
                        healthTracker.recordSuccess(AiProvider.CLOUDFLARE)
                        Log.i(TAG, "[IMAGE_GENERATE] Succeeded via Cloudflare FLUX.1 schnell")
                        return@withContext AiResult.Success(schnell.data to styledPrompt)
                    }
                    is AiResult.Error -> {
                        healthTracker.recordHttpFailure(AiProvider.CLOUDFLARE, schnell.statusCode)
                        Log.w(TAG, "[IMAGE_GENERATE] Cloudflare FLUX.1 schnell failed (code=${schnell.statusCode}): ${schnell.message}")
                    }
                }
            }
        } else {
            Log.i(TAG, "[IMAGE_GENERATE] Skipping Cloudflare (missing key or cooling down)")
        }

        // Last fallback: Pollinations classic (no API key required)
        if (!healthTracker.isCoolingDown(AiProvider.POLLINATIONS)) {
            val poll = PersonalAiClient.generatePollinationsImage(
                context = context,
                englishPrompt = styledPrompt,
                size = effectiveSize
            )
            when (poll) {
                is AiResult.Success -> {
                    healthTracker.recordSuccess(AiProvider.POLLINATIONS)
                    Log.i(TAG, "[IMAGE_GENERATE] Succeeded via Pollinations")
                    return@withContext AiResult.Success(poll.data to styledPrompt)
                }
                is AiResult.Error -> {
                    healthTracker.recordHttpFailure(AiProvider.POLLINATIONS, poll.statusCode)
                    Log.w(TAG, "[IMAGE_GENERATE] Pollinations failed (code=${poll.statusCode}): ${poll.message}")
                }
            }
        } else {
            Log.i(TAG, "[IMAGE_GENERATE] Skipping Pollinations: cooling down")
        }

        AiResult.Error(FRIENDLY_BUSY_MESSAGE)
    }

    suspend fun runImageEdit(
        context: Context,
        keys: SavedAiKeys,
        prompt: String,
        style: AiImageStyle = AiImageStyle.REAL_PHOTO,
        size: AiImageSize = AiImageSize.ORIGINAL,
        inputImageBytes: ByteArray,
        mimeType: String = "image/jpeg",
        inChat: Boolean = false
    ): AiResult<Pair<GeneratedImagePayload, Pair<Int, Int>>> = withContext(Dispatchers.IO) {
        val cleanPrompt = prompt.trim()
        if (cleanPrompt.isEmpty() || inputImageBytes.isEmpty()) {
            return@withContext AiResult.Error(FRIENDLY_BUSY_MESSAGE)
        }

        val (outW, outH) = resolveOutputDimensions(size, inputImageBytes)
        val editInstruction = if (style == AiImageStyle.REAL_PHOTO) {
            cleanPrompt
        } else {
            "$cleanPrompt, ${style.promptHint}"
        }

        // Order: Cloudflare FLUX.2 klein-4b -> Cloudflare FLUX.2 klein-9b -> Gemini (NEVER Groq)
        if (hasCredentials(AiProvider.CLOUDFLARE, keys) && !healthTracker.isCoolingDown(AiProvider.CLOUDFLARE)) {
            val klein4b = CloudflareAiClient.generateOrEditFlux2(
                context = context,
                accountId = keys.cloudflareAccountId,
                apiToken = keys.cloudflareApiToken,
                model = CloudflareAiClient.MODEL_FLUX_2_KLEIN_4B,
                prompt = editInstruction,
                width = outW,
                height = outH,
                inputImageBytes = inputImageBytes
            )
            when (klein4b) {
                is AiResult.Success -> {
                    healthTracker.recordSuccess(AiProvider.CLOUDFLARE)
                    Log.i(TAG, "[IMAGE_EDIT] Succeeded via Cloudflare FLUX.2 klein-4b")
                    return@withContext AiResult.Success(klein4b.data to (outW to outH))
                }
                is AiResult.Error -> {
                    healthTracker.recordHttpFailure(AiProvider.CLOUDFLARE, klein4b.statusCode)
                    Log.w(TAG, "[IMAGE_EDIT] Cloudflare FLUX.2 klein-4b failed (code=${klein4b.statusCode}): ${klein4b.message}")
                }
            }

            if (!healthTracker.isCoolingDown(AiProvider.CLOUDFLARE)) {
                val klein9b = CloudflareAiClient.generateOrEditFlux2(
                    context = context,
                    accountId = keys.cloudflareAccountId,
                    apiToken = keys.cloudflareApiToken,
                    model = CloudflareAiClient.MODEL_FLUX_2_KLEIN_9B,
                    prompt = editInstruction,
                    width = outW,
                    height = outH,
                    inputImageBytes = inputImageBytes
                )
                when (klein9b) {
                    is AiResult.Success -> {
                        healthTracker.recordSuccess(AiProvider.CLOUDFLARE)
                        Log.i(TAG, "[IMAGE_EDIT] Succeeded via Cloudflare FLUX.2 klein-9b")
                        return@withContext AiResult.Success(klein9b.data to (outW to outH))
                    }
                    is AiResult.Error -> {
                        healthTracker.recordHttpFailure(AiProvider.CLOUDFLARE, klein9b.statusCode)
                        Log.w(TAG, "[IMAGE_EDIT] Cloudflare FLUX.2 klein-9b failed (code=${klein9b.statusCode}): ${klein9b.message}")
                    }
                }
            }
        } else {
            Log.i(TAG, "[IMAGE_EDIT] Skipping Cloudflare (missing key or cooling down)")
        }

        // Last fallback: Gemini image edit
        if (hasCredentials(AiProvider.GEMINI, keys) && !healthTracker.isCoolingDown(AiProvider.GEMINI)) {
            val geminiRes = if (inChat || size == AiImageSize.ORIGINAL) {
                PersonalAiClient.generateOrEditImageInChat(
                    context = context,
                    apiKey = keys.geminiApiKey,
                    userPrompt = editInstruction,
                    imageBytes = inputImageBytes,
                    imageMimeType = mimeType
                )
            } else {
                PersonalAiClient.editImageWithGemini(
                    context = context,
                    apiKey = keys.geminiApiKey,
                    userPrompt = cleanPrompt,
                    style = style,
                    size = size,
                    imageBytes = inputImageBytes,
                    imageMimeType = mimeType
                )
            }
            when (geminiRes) {
                is AiResult.Success -> {
                    healthTracker.recordSuccess(AiProvider.GEMINI)
                    Log.i(TAG, "[IMAGE_EDIT] Succeeded via Gemini")
                    val decodedDims = decodeImageDimensions(geminiRes.data.bytes) ?: (outW to outH)
                    return@withContext AiResult.Success(geminiRes.data to decodedDims)
                }
                is AiResult.Error -> {
                    healthTracker.recordHttpFailure(AiProvider.GEMINI, geminiRes.statusCode)
                    Log.w(TAG, "[IMAGE_EDIT] Gemini failed (code=${geminiRes.statusCode}): ${geminiRes.message}")
                }
            }
        } else {
            Log.i(TAG, "[IMAGE_EDIT] Skipping Gemini (missing key or cooling down)")
        }

        AiResult.Error(FRIENDLY_BUSY_MESSAGE)
    }

    suspend fun runTranscribe(
        context: Context,
        keys: SavedAiKeys,
        audioFile: File
    ): AiResult<String> = withContext(Dispatchers.IO) {
        if (!audioFile.exists() || audioFile.length() == 0L) {
            return@withContext AiResult.Error(FRIENDLY_BUSY_MESSAGE)
        }
        val audioBytes by lazy { runCatching { audioFile.readBytes() }.getOrDefault(ByteArray(0)) }

        for (provider in providerOrderFor(AiTaskType.TRANSCRIBE)) {
            if (!hasCredentials(provider, keys)) {
                Log.i(TAG, "[TRANSCRIBE] Skipping ${provider.displayName}: no key saved")
                continue
            }
            if (healthTracker.isCoolingDown(provider)) {
                Log.i(TAG, "[TRANSCRIBE] Skipping ${provider.displayName}: cooling down")
                continue
            }
            val result = when (provider) {
                AiProvider.GROQ -> GroqClient.transcribeAudio(
                    context = context,
                    apiKey = keys.groqApiKey,
                    audioFile = audioFile
                )
                AiProvider.CLOUDFLARE -> CloudflareAiClient.transcribeAudio(
                    context = context,
                    accountId = keys.cloudflareAccountId,
                    apiToken = keys.cloudflareApiToken,
                    audioBytes = audioBytes
                )
                else -> continue
            }
            when (result) {
                is AiResult.Success -> {
                    healthTracker.recordSuccess(provider)
                    Log.i(TAG, "[TRANSCRIBE] Succeeded via ${provider.displayName}")
                    return@withContext result
                }
                is AiResult.Error -> {
                    healthTracker.recordHttpFailure(provider, result.statusCode)
                    Log.w(TAG, "[TRANSCRIBE] ${provider.displayName} failed (code=${result.statusCode}): ${result.message}")
                }
            }
        }
        AiResult.Error(FRIENDLY_BUSY_MESSAGE)
    }

    // --- Structured helpers for Script & Auto Video Editing ---

    suspend fun generateAutoEditPlan(
        context: Context,
        keys: SavedAiKeys,
        projectName: String,
        style: AiEditStyle,
        assets: List<MediaAsset>,
        targetDurationSec: Int,
        captionLanguage: String
    ): AiResult<AiEditPlan> {
        val assetSummary = if (assets.isEmpty()) {
            "No custom clips uploaded yet. Create 3 virtual storyboard decisions using assetId='demo_city' (Cyber Skyline Intro) and assetId='demo_studio' (Creator Studio Shot)."
        } else {
            assets.joinToString("\n") {
                "- assetId='${it.id}', name='${it.name}', kind=${it.kind.name}, duration=${"%.1f".format(it.durationSec)}s"
            }
        }
        val prompt = """
            You are a senior video editor at Salman AI Video Studio.
            Return ONLY valid JSON (no markdown fences, no commentary) matching this schema:
            {
              "summary": "one-sentence summary",
              "decisions": [
                {
                  "assetId": "exact assetId from list",
                  "assetName": "display name",
                  "sourceStart": 0.0,
                  "duration": 4.0,
                  "reason": "short editing reason",
                  "suggestedEffect": "NONE|ZOOM_IN|CINEMATIC|NEON_GLOW|VINTAGE|BLUR_BG",
                  "suggestedTransition": "NONE|CROSSFADE|SLIDE_LEFT|ZOOM|FADE_BLACK",
                  "caption": "short overlay caption"
                }
              ]
            }
            Project: "$projectName"
            Editing style: ${style.label} (${style.description})
            Target total duration: ~${targetDurationSec}s
            Caption language: $captionLanguage (if Urdu requested, use Urdu script)
            Available assets:
            $assetSummary
        """.trimIndent()

        val textRes = runTextTask(
            context = context,
            taskType = AiTaskType.VIDEO_HELP,
            keys = keys,
            prompt = prompt
        )
        return when (textRes) {
            is AiResult.Error -> textRes
            is AiResult.Success -> {
                val parsed = parseAutoEditPlan(textRes.data, style, assets)
                if (parsed != null) AiResult.Success(parsed)
                else {
                    Log.w(TAG, "AutoEdit JSON parse failed")
                    AiResult.Error(FRIENDLY_BUSY_MESSAGE)
                }
            }
        }
    }

    suspend fun generateScriptScenes(
        context: Context,
        keys: SavedAiKeys,
        topic: String,
        language: String,
        targetDurationSec: Int
    ): AiResult<List<ScriptScenePlan>> {
        val prompt = """
            You are a scriptwriter and director for Salman AI Video Studio.
            Return ONLY valid JSON (no markdown fences, no commentary) with 3 to 6 scenes totaling ~${targetDurationSec}s:
            {
              "scenes": [
                {
                  "sceneNumber": 1,
                  "narration": "voiceover narration line",
                  "visualPrompt": "concise English cinematic shot prompt",
                  "duration": 4.5,
                  "suggestedTransition": "NONE|CROSSFADE|SLIDE_LEFT|ZOOM|FADE_BLACK",
                  "musicMood": "Ambient"
                }
              ]
            }
            Concept/script: "$topic"
            Language for narration: $language (if Urdu, write natural Urdu script).
        """.trimIndent()

        val textRes = runTextTask(
            context = context,
            taskType = AiTaskType.SCRIPT,
            keys = keys,
            prompt = prompt
        )
        return when (textRes) {
            is AiResult.Error -> textRes
            is AiResult.Success -> {
                val parsed = parseScriptScenes(textRes.data)
                if (parsed.isNotEmpty()) AiResult.Success(parsed)
                else {
                    Log.w(TAG, "Script scenes JSON parse failed")
                    AiResult.Error(FRIENDLY_BUSY_MESSAGE)
                }
            }
        }
    }

    suspend fun generateCaptions(
        context: Context,
        keys: SavedAiKeys,
        sourceText: String,
        languageMode: String,
        totalDurationSec: Float,
        frameBytes: ByteArray? = null
    ): AiResult<List<CaptionCue>> {
        val prompt = """
            You are a subtitle specialist for Salman AI Video Studio.
            Return ONLY valid JSON (no markdown fences, no commentary) fitting within ${"%.1f".format(totalDurationSec.coerceAtLeast(4f))} seconds:
            {
              "cues": [
                { "startTime": 0.0, "duration": 2.5, "text": "short subtitle cue (3 to 9 words)" }
              ]
            }
            Output language mode: $languageMode (if Urdu requested, use clean Urdu script).
            Source dialogue / notes: "$sourceText"
        """.trimIndent()

        // If frame attached, try VISION silently; if it fails, continue with VIDEO_HELP so captions never abort.
        val textRes = if (frameBytes != null && frameBytes.isNotEmpty()) {
            val visionRes = runVision(
                context = context,
                keys = keys,
                question = "$prompt\nAlso take inspiration from what is visually happening in the attached frame.",
                imageBytes = frameBytes,
                mimeType = "image/jpeg"
            )
            if (visionRes is AiResult.Success) visionRes
            else runTextTask(context = context, taskType = AiTaskType.VIDEO_HELP, keys = keys, prompt = prompt)
        } else {
            runTextTask(context = context, taskType = AiTaskType.VIDEO_HELP, keys = keys, prompt = prompt)
        }

        return when (textRes) {
            is AiResult.Error -> textRes
            is AiResult.Success -> {
                val cues = parseCaptionCues(textRes.data)
                if (cues.isNotEmpty()) AiResult.Success(cues)
                else {
                    Log.w(TAG, "Captions JSON parse failed")
                    AiResult.Error(FRIENDLY_BUSY_MESSAGE)
                }
            }
        }
    }

    // --- Separate Test Connection methods returning explicit ProviderTestLabel ---

    suspend fun testGroq(context: Context, apiKey: String): ProviderTestLabel {
        if (apiKey.isBlank()) return ProviderTestLabel.KEY_MISSING
        resetCooldown(AiProvider.GROQ)
        return when (val res = GroqClient.testConnection(context, apiKey)) {
            is AiResult.Success -> {
                healthTracker.recordSuccess(AiProvider.GROQ)
                ProviderTestLabel.WORKING
            }
            is AiResult.Error -> {
                healthTracker.recordHttpFailure(AiProvider.GROQ, res.statusCode)
                classifyProviderTestError(res, hasKey = true)
            }
        }
    }

    suspend fun testCloudflare(context: Context, accountId: String, apiToken: String): ProviderTestLabel {
        if (accountId.isBlank() || apiToken.isBlank()) return ProviderTestLabel.KEY_MISSING
        resetCooldown(AiProvider.CLOUDFLARE)
        return when (val res = PersonalAiClient.testCloudflareConnection(context, accountId, apiToken)) {
            is AiResult.Success -> {
                healthTracker.recordSuccess(AiProvider.CLOUDFLARE)
                ProviderTestLabel.WORKING
            }
            is AiResult.Error -> {
                healthTracker.recordHttpFailure(AiProvider.CLOUDFLARE, res.statusCode)
                classifyProviderTestError(res, hasKey = true)
            }
        }
    }

    suspend fun testGemini(context: Context, apiKey: String): ProviderTestLabel {
        if (apiKey.isBlank()) return ProviderTestLabel.KEY_MISSING
        resetCooldown(AiProvider.GEMINI)
        return when (val res = PersonalAiClient.testGeminiConnection(context, apiKey)) {
            is AiResult.Success -> {
                healthTracker.recordSuccess(AiProvider.GEMINI)
                ProviderTestLabel.WORKING
            }
            is AiResult.Error -> {
                healthTracker.recordHttpFailure(AiProvider.GEMINI, res.statusCode)
                classifyProviderTestError(res, hasKey = true)
            }
        }
    }

    // --- Helpers ---

    private fun hasCredentials(provider: AiProvider, keys: SavedAiKeys): Boolean = when (provider) {
        AiProvider.GROQ -> keys.hasGroqKey
        AiProvider.CLOUDFLARE -> keys.hasCloudflareKeys
        AiProvider.GEMINI -> keys.hasGeminiKey
        AiProvider.POLLINATIONS -> true
    }

    internal fun resolveOutputDimensions(size: AiImageSize, inputImageBytes: ByteArray): Pair<Int, Int> {
        if (size != AiImageSize.ORIGINAL) return size.width to size.height
        val dims = decodeImageDimensions(inputImageBytes) ?: return 1024 to 1024
        val (srcW, srcH) = dims
        if (srcW <= 0 || srcH <= 0) return 1024 to 1024
        val longest = max(srcW, srcH)
        val scale = if (longest > 1024) 1024f / longest.toFloat() else 1f
        val w = (((srcW * scale) / 16f).roundToInt() * 16).coerceIn(256, 1280)
        val h = (((srcH * scale) / 16f).roundToInt() * 16).coerceIn(256, 1280)
        return w to h
    }

    private fun decodeImageDimensions(bytes: ByteArray): Pair<Int, Int>? = runCatching {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        if (opts.outWidth > 0 && opts.outHeight > 0) opts.outWidth to opts.outHeight else null
    }.getOrNull()

    internal fun extractJsonObject(raw: String): String {
        val trimmed = raw.trim()
            .removePrefix("```json")
            .removePrefix("```JSON")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val start = trimmed.indexOf('{')
        val end = trimmed.lastIndexOf('}')
        return if (start >= 0 && end > start) trimmed.substring(start, end + 1) else trimmed
    }

    internal fun parseAutoEditPlan(raw: String, style: AiEditStyle, assets: List<MediaAsset>): AiEditPlan? =
        runCatching {
            val obj = JSONObject(extractJsonObject(raw))
            val summary = obj.optString("summary", "AI Auto Edit plan ready.")
            val arr = obj.getJSONArray("decisions")
            val decisions = (0 until arr.length()).map { i ->
                val d = arr.getJSONObject(i)
                AiEditDecision(
                    assetId = d.optString("assetId", assets.firstOrNull()?.id ?: "demo_city"),
                    assetName = d.optString("assetName", "Clip ${i + 1}"),
                    sourceStart = d.optDouble("sourceStart", 0.0).toFloat().coerceAtLeast(0f),
                    duration = d.optDouble("duration", 4.0).toFloat().coerceIn(1.5f, 10f),
                    reason = d.optString("reason", "Dynamic pacing"),
                    suggestedEffect = safeEnum(d.optString("suggestedEffect"), EffectPreset.ZOOM_IN),
                    suggestedTransition = safeEnum(d.optString("suggestedTransition"), TransitionType.CROSSFADE),
                    caption = d.optString("caption", ""),
                    accepted = true
                )
            }
            if (decisions.isEmpty()) null else AiEditPlan(style = style.label, summary = summary, decisions = decisions)
        }.getOrNull()

    internal fun parseScriptScenes(raw: String): List<ScriptScenePlan> = runCatching {
        val arr = JSONObject(extractJsonObject(raw)).getJSONArray("scenes")
        (0 until arr.length()).map { i ->
            val s = arr.getJSONObject(i)
            val narration = s.optString("narration", "")
            ScriptScenePlan(
                sceneNumber = s.optInt("sceneNumber", i + 1),
                narration = narration,
                visualPrompt = s.optString("visualPrompt", "Cinematic wide shot"),
                duration = s.optDouble("duration", 4.5).toFloat().coerceIn(2f, 10f),
                suggestedTransition = safeEnum(s.optString("suggestedTransition"), TransitionType.CROSSFADE),
                musicMood = s.optString("musicMood", "Ambient"),
                rtl = containsUrduOrArabic(narration)
            )
        }
    }.getOrDefault(emptyList())

    internal fun parseCaptionCues(raw: String): List<CaptionCue> = runCatching {
        val arr = JSONObject(extractJsonObject(raw)).getJSONArray("cues")
        (0 until arr.length()).map { i ->
            val c = arr.getJSONObject(i)
            val txt = c.optString("text", "").trim()
            CaptionCue(
                startTime = c.optDouble("startTime", i * 2.5).toFloat().coerceAtLeast(0f),
                duration = c.optDouble("duration", 2.5).toFloat().coerceIn(1f, 8f),
                text = txt,
                rtl = containsUrduOrArabic(txt)
            )
        }.filter { it.text.isNotBlank() }
    }.getOrDefault(emptyList())

    private inline fun <reified T : Enum<T>> safeEnum(name: String, fallback: T): T =
        runCatching { enumValueOf<T>(name) }.getOrDefault(fallback)
}
