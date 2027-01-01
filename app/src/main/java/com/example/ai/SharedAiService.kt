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
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Central AI router used by every screen in Salman AI Studio:
 * Chat, Vision, Video Understanding, Image Generate, Image Edit, Script,
 * Voice Transcription, and Auto Video Editing.
 *
 * Core guarantees:
 * - Tries providers strictly in task order, silently skipping missing keys or cooling-down providers.
 * - Marks a provider cooling down for 2 minutes ONLY on HTTP 429 or 503 (never 400/401/403/404).
 * - Never exposes raw status codes, API errors, or provider names during normal mode.
 * - Records the last 20 AI attempts for Settings -> "Last AI Attempts" and Debug Mode diagnostics.
 * - Logs real failures and winning provider to Logcat only (never logs API keys).
 */
object SharedAiService {

    private const val TAG = "SharedAiService"
    const val FRIENDLY_BUSY_MESSAGE = "Abhi server busy hai, thodi der baad phir try karein."
    const val DEFAULT_IMAGE_QUESTION = "Is tasveer mein kya hai?"
    internal const val IMAGE_PROMPT_TRANSLATOR_SYSTEM =
        "You convert image instructions into one clear English image prompt. " +
            "The user may write in Urdu, Roman Urdu or English. " +
            "Rules: output ONLY the English prompt, nothing else. Keep every detail the user asked for. " +
            "If user says same face, same person, do not make cartoon, realistic, write: photorealistic, keep the exact same face and identity. " +
            "If user asks animated or cartoon style, write that style clearly. Never include both realistic and cartoon. " +
            "Describe background, lighting, clothing, pose and camera angle. Maximum 60 words."

    internal fun cleanTranslatedImagePrompt(raw: String): String {
        val cleaned = raw
            .replace(Regex("```[a-zA-Z]*"), "")
            .replace("```", "")
            .replace(Regex("\\s+"), " ")
            .trim()
            .trim('"', '\'', '“', '”', '‘', '’')
            .removePrefix("Prompt:")
            .removePrefix("English prompt:")
            .removePrefix("Image prompt:")
            .trim()
        if (cleaned.isBlank()) return ""
        val words = cleaned.split(" ").filter { it.isNotBlank() }
        return if (words.size > 65) words.take(60).joinToString(" ") else cleaned
    }

    internal suspend fun translateImagePrompt(
        context: Context,
        keys: SavedAiKeys,
        userPrompt: String,
        style: AiImageStyle,
        isEdit: Boolean,
        onTaskAttempts: ((List<AiAttemptLog>) -> Unit)? = null
    ): String {
        val original = userPrompt.trim()
        if (original.isEmpty()) return original
        val taskInput = buildString {
            append(if (isEdit) "Image edit instruction: " else "Image generation instruction: ")
            append(original)
            if (style != AiImageStyle.REAL_PHOTO) {
                append(" (Preferred style: ").append(style.label).append(")")
            }
        }
        return try {
            val res = runTextTask(
                context = context,
                taskType = AiTaskType.CHAT,
                keys = keys,
                history = emptyList(),
                prompt = taskInput,
                systemInstruction = IMAGE_PROMPT_TRANSLATOR_SYSTEM,
                onTaskAttempts = onTaskAttempts
            )
            if (res is AiResult.Success) {
                val cleaned = cleanTranslatedImagePrompt(res.data)
                if (cleaned.isNotEmpty() && !VideoUnderstandingHelper.isRefusalOrErrorText(cleaned)) {
                    Log.i(TAG, "[PROMPT_TRANSLATE] Translated image prompt (${original.length} -> ${cleaned.length} chars)")
                    cleaned
                } else {
                    Log.w(TAG, "[PROMPT_TRANSLATE] Empty/refusal output; using original prompt")
                    original
                }
            } else {
                Log.w(TAG, "[PROMPT_TRANSLATE] Failed; falling back to original prompt")
                original
            }
        } catch (t: Throwable) {
            Log.w(TAG, "[PROMPT_TRANSLATE] Exception; falling back to original prompt: ${t.message}")
            original
        }
    }

    internal fun buildPolishedImagePrompt(rawQuestion: String): String {
        val safeQuestion = rawQuestion.trim().ifBlank { DEFAULT_IMAGE_QUESTION }
        val wantsDetail = VideoUnderstandingHelper.userAskedForDetail(safeQuestion)
        val styleRule = if (wantsDetail) {
            "User ne detail maangi hai, is liye wazeh aur saaf detail do, magar repeat mat karo."
        } else {
            "Seedha, aasan aur saaf zuban mein ek hi summary do. Koi headings ya bar bar dohraye hue sections mat banao."
        }
        return buildString {
            append(safeQuestion).append("\n\n")
            append("Hidayat: ")
            append(styleRule).append(" ")
            append("Chhoti wazeh cheezon par nazar rakho: kapron par flags ya badges, gariyon ke logos, boards ya sign ka text, aur number plates agar saaf nazar aayein. Mashhoor gariyon ka sahi naam lo (maslan Mercedes G-Wagon ko G-Wagon hi kaho, van nahi). ")
            append("Usi zuban mein jawab do jis mein sawal hai. Har Urdu ya Roman Urdu lafz ke baad bracket mein English lafz bilkul mat likho.")
        }
    }

    val healthTracker = ProviderHealthTracker()
    val attemptHistory = AiAttemptHistoryBuffer()

    @Volatile
    var onAttemptRecorded: ((List<AiAttemptLog>) -> Unit)? = null

    private fun recordAttempt(entry: AiAttemptLog) {
        attemptHistory.add(entry)
        onAttemptRecorded?.invoke(attemptHistory.snapshot())
    }

    fun formatDebugReport(attempts: List<AiAttemptLog>): String =
        attempts.joinToString("\n") { it.formatDebugLine() }

    fun providerOrderFor(taskType: AiTaskType): List<AiProvider> = when (taskType) {
        AiTaskType.CHAT,
        AiTaskType.SCRIPT,
        AiTaskType.VIDEO_HELP -> listOf(AiProvider.GROQ, AiProvider.GEMINI, AiProvider.CLOUDFLARE)
        // Part B #3: Groq vision -> Cloudflare vision -> Gemini
        AiTaskType.VISION -> listOf(AiProvider.GROQ, AiProvider.CLOUDFLARE, AiProvider.GEMINI)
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
        prompt: String,
        systemInstruction: String? = null,
        onTaskAttempts: ((List<AiAttemptLog>) -> Unit)? = null
    ): AiResult<String> = withContext(Dispatchers.IO) {
        val cleanPrompt = prompt.trim()
        if (cleanPrompt.isEmpty()) {
            return@withContext AiResult.Error(FRIENDLY_BUSY_MESSAGE)
        }
        val taskLogs = mutableListOf<AiAttemptLog>()
        val collect: (AiAttemptLog) -> Unit = { log ->
            taskLogs.add(log)
            recordAttempt(log)
        }
        val order = providerOrderFor(taskType)
        for (provider in order) {
            if (!hasCredentials(provider, keys)) {
                Log.i(TAG, "[$taskType] Skipping ${provider.displayName}: no key saved")
                continue
            }
            if (healthTracker.isCoolingDown(provider)) {
                Log.i(TAG, "[$taskType] Skipping ${provider.displayName}: cooling down")
                collect(AiAttemptLog(taskType.name, provider.displayName, "-", "COOLDOWN", "Skipped (2m cooldown)"))
                continue
            }
            val perProviderTimeoutMs = if (provider == AiProvider.GEMINI) 25_000L else 20_000L
            val result = try {
                withTimeoutOrNull(perProviderTimeoutMs) {
                    when (provider) {
                        AiProvider.GROQ -> GroqClient.sendChat(
                            context = context,
                            apiKey = keys.groqApiKey,
                            history = history,
                            userMessage = cleanPrompt,
                            taskLabel = taskType.name,
                            systemInstruction = systemInstruction,
                            onAttempt = collect
                        )
                        AiProvider.CLOUDFLARE -> {
                            val res = PersonalAiClient.sendCloudflareChat(
                                context = context,
                                accountId = keys.cloudflareAccountId,
                                apiToken = keys.cloudflareApiToken,
                                history = history,
                                userMessage = cleanPrompt,
                                systemInstruction = systemInstruction
                            )
                            collect(
                                when (res) {
                                    is AiResult.Success -> AiAttemptLog(taskType.name, "Cloudflare", CloudflareAiClient.MODEL_TEXT, "200")
                                    is AiResult.Error -> AiAttemptLog(taskType.name, "Cloudflare", CloudflareAiClient.MODEL_TEXT, res.statusCode?.toString() ?: "ERR", res.rawErrorBody.ifBlank { res.message }.take(200))
                                }
                            )
                            res
                        }
                        AiProvider.GEMINI -> PersonalAiClient.sendGeminiChat(
                            context = context,
                            apiKey = keys.geminiApiKey,
                            history = history,
                            userMessage = cleanPrompt,
                            taskLabel = taskType.name,
                            systemInstruction = systemInstruction,
                            onAttempt = collect
                        )
                        AiProvider.POLLINATIONS -> AiResult.Error("Skipped", providerName = "Pollinations")
                    }
                } ?: AiResult.Error(
                    message = "${provider.displayName} timed out after 20s",
                    providerName = provider.displayName
                )
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                AiResult.Error(
                    message = t.message ?: "${provider.displayName} error",
                    providerName = provider.displayName
                )
            }
            if (provider == AiProvider.POLLINATIONS) continue
            when (result) {
                is AiResult.Success -> {
                    healthTracker.recordSuccess(provider)
                    Log.i(TAG, "[$taskType] Succeeded via ${provider.displayName}")
                    onTaskAttempts?.invoke(taskLogs.toList())
                    return@withContext result
                }
                is AiResult.Error -> {
                    healthTracker.recordHttpFailure(provider, result.statusCode)
                    Log.w(TAG, "[$taskType] ${provider.displayName} failed (code=${result.statusCode}): ${result.message}")
                }
            }
        }
        onTaskAttempts?.invoke(taskLogs.toList())
        AiResult.Error(FRIENDLY_BUSY_MESSAGE, rawErrorBody = formatDebugReport(taskLogs))
    }

    suspend fun runVision(
        context: Context,
        keys: SavedAiKeys,
        history: List<ChatTurn> = emptyList(),
        question: String,
        imageBytes: ByteArray,
        mimeType: String = "image/jpeg",
        taskLabel: String = AiTaskType.VISION.name,
        extraInfo: String = "",
        skipResize: Boolean = false,
        applyAnswerPolish: Boolean = false,
        onTaskAttempts: ((List<AiAttemptLog>) -> Unit)? = null
    ): AiResult<String> = withContext(Dispatchers.IO) {
        if (imageBytes.isEmpty()) {
            return@withContext AiResult.Error(FRIENDLY_BUSY_MESSAGE)
        }
        // Part A #6: Before sending any image for analysis, resize so longest side <= 1024px, JPEG quality 80.
        val preparedBytes = if (skipResize) {
            imageBytes
        } else {
            CloudflareAiClient.resizeImageToMaxSide(
                bytes = imageBytes,
                maxSide = CloudflareAiClient.MAX_VISION_INPUT_SIDE,
                quality = CloudflareAiClient.VISION_JPEG_QUALITY
            )
        }
        val cleanQuestion = if (applyAnswerPolish) {
            buildPolishedImagePrompt(question)
        } else {
            question.trim().ifBlank { DEFAULT_IMAGE_QUESTION }
        }
        val taskLogs = mutableListOf<AiAttemptLog>()
        val collect: (AiAttemptLog) -> Unit = { log ->
            taskLogs.add(log)
            recordAttempt(log)
        }

        for (provider in providerOrderFor(AiTaskType.VISION)) {
            if (!hasCredentials(provider, keys)) {
                Log.i(TAG, "[VISION] Skipping ${provider.displayName}: no key saved")
                continue
            }
            if (healthTracker.isCoolingDown(provider)) {
                Log.i(TAG, "[VISION] Skipping ${provider.displayName}: cooling down")
                collect(AiAttemptLog(taskLabel, provider.displayName, "-", "COOLDOWN", "Skipped (2m cooldown)", extraInfo = extraInfo))
                continue
            }
            val result = when (provider) {
                AiProvider.GROQ -> GroqClient.sendVisionChat(
                    context = context,
                    apiKey = keys.groqApiKey,
                    history = history,
                    userMessage = cleanQuestion,
                    imageBytes = preparedBytes,
                    imageMimeType = mimeType,
                    taskLabel = taskLabel,
                    onAttempt = collect
                )
                AiProvider.CLOUDFLARE -> CloudflareAiClient.sendVision(
                    context = context,
                    accountId = keys.cloudflareAccountId,
                    apiToken = keys.cloudflareApiToken,
                    history = history,
                    question = cleanQuestion,
                    imageBytes = preparedBytes,
                    taskLabel = taskLabel,
                    extraInfo = extraInfo,
                    onAttempt = collect
                )
                AiProvider.GEMINI -> PersonalAiClient.sendGeminiChatWithImage(
                    context = context,
                    apiKey = keys.geminiApiKey,
                    history = history,
                    userMessage = cleanQuestion,
                    imageBytes = preparedBytes,
                    imageMimeType = mimeType,
                    taskLabel = taskLabel,
                    onAttempt = collect
                )
                AiProvider.POLLINATIONS -> continue
            }
            when (result) {
                is AiResult.Success -> {
                    healthTracker.recordSuccess(provider)
                    Log.i(TAG, "[VISION] Succeeded via ${provider.displayName}")
                    onTaskAttempts?.invoke(taskLogs.toList())
                    return@withContext result
                }
                is AiResult.Error -> {
                    healthTracker.recordHttpFailure(provider, result.statusCode)
                    Log.w(TAG, "[VISION] ${provider.displayName} failed (code=${result.statusCode}): ${result.message}")
                }
            }
        }
        onTaskAttempts?.invoke(taskLogs.toList())
        AiResult.Error(FRIENDLY_BUSY_MESSAGE, rawErrorBody = formatDebugReport(taskLogs))
    }

    /**
     * Part C video understanding:
     * 1. Sends all extracted frames in ONE multi-image vision request (Groq -> Gemini).
     * 2. If multi-image fails, sends frames one-by-one (including Cloudflare vision!) to collect
     *    one-line descriptions, then feeds descriptions + transcript to the chat task for final answer.
     */
    suspend fun runVideoUnderstanding(
        context: Context,
        keys: SavedAiKeys,
        history: List<ChatTurn> = emptyList(),
        payload: ExtractedVideoPayload,
        userQuestion: String,
        onTaskAttempts: ((List<AiAttemptLog>) -> Unit)? = null
    ): AiResult<String> = withContext(Dispatchers.IO) {
        val frames = payload.framesJpeg
        val extraMeta = "frames=${frames.size}, tx=${if (payload.transcriptSucceeded) "OK" else "FAIL"}"
        if (frames.isEmpty()) {
            val failLog = AiAttemptLog("VIDEO_QA", "Device", "MediaMetadataRetriever", "NO_FRAMES", "No frames extracted", extraInfo = extraMeta)
            recordAttempt(failLog)
            onTaskAttempts?.invoke(listOf(failLog))
            return@withContext AiResult.Error(FRIENDLY_BUSY_MESSAGE, rawErrorBody = failLog.formatDebugLine())
        }

        val fullPrompt = VideoUnderstandingHelper.buildVideoUnderstandingPrompt(
            durationSec = payload.durationSec,
            transcript = payload.transcript,
            question = userQuestion
        )
        val taskLogs = mutableListOf<AiAttemptLog>()
        val collect: (AiAttemptLog) -> Unit = { log ->
            val withMeta = if (log.extraInfo.isBlank()) log.copy(extraInfo = extraMeta) else log.copy(extraInfo = "$extraMeta; ${log.extraInfo}")
            taskLogs.add(withMeta)
            recordAttempt(withMeta)
        }

        // Pass 1: All frames together in ONE vision request (Groq -> Gemini)
        if (hasCredentials(AiProvider.GROQ, keys) && !healthTracker.isCoolingDown(AiProvider.GROQ)) {
            val groqMulti = GroqClient.sendMultiImageVisionChat(
                context = context,
                apiKey = keys.groqApiKey,
                history = history,
                userMessage = fullPrompt,
                imagesBytes = frames,
                imageMimeType = "image/jpeg",
                taskLabel = "VIDEO_QA",
                extraInfo = extraMeta,
                onAttempt = collect
            )
            when (groqMulti) {
                is AiResult.Success -> {
                    if (!VideoUnderstandingHelper.isRefusalOrErrorText(groqMulti.data)) {
                        healthTracker.recordSuccess(AiProvider.GROQ)
                        onTaskAttempts?.invoke(taskLogs.toList())
                        return@withContext groqMulti
                    }
                    Log.w(TAG, "[VIDEO_QA] Discarding refusal/empty response from Groq multi-image")
                }
                is AiResult.Error -> healthTracker.recordHttpFailure(AiProvider.GROQ, groqMulti.statusCode)
            }
        }

        if (hasCredentials(AiProvider.GEMINI, keys) && !healthTracker.isCoolingDown(AiProvider.GEMINI)) {
            val geminiMulti = PersonalAiClient.sendGeminiChatWithImages(
                context = context,
                apiKey = keys.geminiApiKey,
                history = history,
                userMessage = fullPrompt,
                imagesBytes = frames,
                imageMimeType = "image/jpeg",
                taskLabel = "VIDEO_QA",
                extraInfo = extraMeta,
                onAttempt = collect
            )
            when (geminiMulti) {
                is AiResult.Success -> {
                    if (!VideoUnderstandingHelper.isRefusalOrErrorText(geminiMulti.data)) {
                        healthTracker.recordSuccess(AiProvider.GEMINI)
                        onTaskAttempts?.invoke(taskLogs.toList())
                        return@withContext geminiMulti
                    }
                    Log.w(TAG, "[VIDEO_QA] Discarding refusal/empty response from Gemini multi-image")
                }
                is AiResult.Error -> healthTracker.recordHttpFailure(AiProvider.GEMINI, geminiMulti.statusCode)
            }
        }

        // Pass 2: Fallback — inspect moments one by one, silently discarding any refusal/error/empty output.
        val descriptions = mutableListOf<String>()
        val momentPrompt = VideoUnderstandingHelper.buildSingleMomentPrompt()
        frames.forEachIndexed { idx, frameBytes ->
            val descRes = runVision(
                context = context,
                keys = keys,
                history = emptyList(),
                question = momentPrompt,
                imageBytes = frameBytes,
                mimeType = "image/jpeg",
                taskLabel = "VIDEO_FRAME",
                extraInfo = "step=${idx + 1}/${frames.size}, $extraMeta",
                skipResize = true,
                onTaskAttempts = { logs -> taskLogs.addAll(logs) }
            )
            if (descRes is AiResult.Success) {
                val cleaned = descRes.data.trim().replace('\n', ' ')
                if (!VideoUnderstandingHelper.isRefusalOrErrorText(cleaned)) {
                    descriptions += cleaned
                } else {
                    Log.i(TAG, "[VIDEO_QA] Silently discarded unusable moment description (${idx + 1}/${frames.size})")
                }
            }
        }

        if (descriptions.isNotEmpty()) {
            val orderedStory = when (descriptions.size) {
                1 -> "Video mein ye nazar aata hai: ${descriptions.first()}"
                else -> descriptions.mapIndexed { idx, line ->
                    when (idx) {
                        0 -> "Shuru mein: $line"
                        descriptions.lastIndex -> "Aakhir mein: $line"
                        else -> "Phir: $line"
                    }
                }.joinToString("\n")
            }
            val combinedPrompt = buildString {
                append("Video ke manazir waqt ki tartib mein ye hain:\n")
                append(orderedStory)
                append("\n\n")
                append(fullPrompt)
            }
            val finalRes = runTextTask(
                context = context,
                taskType = AiTaskType.CHAT,
                keys = keys,
                history = history,
                prompt = combinedPrompt,
                onTaskAttempts = { logs -> taskLogs.addAll(logs) }
            )
            onTaskAttempts?.invoke(taskLogs.toList())
            if (finalRes is AiResult.Success && !VideoUnderstandingHelper.isRefusalOrErrorText(finalRes.data)) {
                return@withContext finalRes
            }
        }

        onTaskAttempts?.invoke(taskLogs.toList())
        AiResult.Error(FRIENDLY_BUSY_MESSAGE, rawErrorBody = formatDebugReport(taskLogs))
    }

    suspend fun runImageGenerate(
        context: Context,
        keys: SavedAiKeys,
        prompt: String,
        style: AiImageStyle = AiImageStyle.REAL_PHOTO,
        size: AiImageSize = AiImageSize.SHORT_9_16,
        onTaskAttempts: ((List<AiAttemptLog>) -> Unit)? = null
    ): AiResult<Pair<GeneratedImagePayload, String>> = withContext(Dispatchers.IO) {
        val cleanPrompt = prompt.trim()
        if (cleanPrompt.isEmpty()) {
            return@withContext AiResult.Error(FRIENDLY_BUSY_MESSAGE)
        }
        val effectiveSize = if (size == AiImageSize.ORIGINAL) AiImageSize.SHORT_9_16 else size
        val taskLogs = mutableListOf<AiAttemptLog>()
        val collect: (AiAttemptLog) -> Unit = { log ->
            taskLogs.add(log)
            recordAttempt(log)
        }
        val translatedPrompt = translateImagePrompt(
            context = context,
            keys = keys,
            userPrompt = cleanPrompt,
            style = style,
            isEdit = false,
            onTaskAttempts = { logs -> taskLogs.addAll(logs) }
        )
        val wasTranslated = translatedPrompt != cleanPrompt
        // Avoid mixing realistic + cartoon style hints when translator already built a complete English prompt.
        val styledPrompt = if (wasTranslated) {
            translatedPrompt
        } else if (style == AiImageStyle.REAL_PHOTO && cleanPrompt.length > 60) {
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
                inputImageBytes = null,
                taskLabel = AiTaskType.IMAGE_GENERATE.name,
                onAttempt = collect
            )
            when (klein4b) {
                is AiResult.Success -> {
                    healthTracker.recordSuccess(AiProvider.CLOUDFLARE)
                    Log.i(TAG, "[IMAGE_GENERATE] Succeeded via Cloudflare FLUX.2 klein-4b")
                    onTaskAttempts?.invoke(taskLogs.toList())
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
                collect(
                    when (schnell) {
                        is AiResult.Success -> AiAttemptLog(AiTaskType.IMAGE_GENERATE.name, "Cloudflare", PersonalAiClient.CLOUDFLARE_IMAGE_MODEL, "200")
                        is AiResult.Error -> AiAttemptLog(AiTaskType.IMAGE_GENERATE.name, "Cloudflare", PersonalAiClient.CLOUDFLARE_IMAGE_MODEL, schnell.statusCode?.toString() ?: "ERR", schnell.rawErrorBody.ifBlank { schnell.message }.take(200))
                    }
                )
                when (schnell) {
                    is AiResult.Success -> {
                        healthTracker.recordSuccess(AiProvider.CLOUDFLARE)
                        Log.i(TAG, "[IMAGE_GENERATE] Succeeded via Cloudflare FLUX.1 schnell")
                        onTaskAttempts?.invoke(taskLogs.toList())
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
            collect(
                when (poll) {
                    is AiResult.Success -> AiAttemptLog(AiTaskType.IMAGE_GENERATE.name, "Pollinations", "classic", "200")
                    is AiResult.Error -> AiAttemptLog(AiTaskType.IMAGE_GENERATE.name, "Pollinations", "classic", poll.statusCode?.toString() ?: "ERR", poll.rawErrorBody.ifBlank { poll.message }.take(200))
                }
            )
            when (poll) {
                is AiResult.Success -> {
                    healthTracker.recordSuccess(AiProvider.POLLINATIONS)
                    Log.i(TAG, "[IMAGE_GENERATE] Succeeded via Pollinations")
                    onTaskAttempts?.invoke(taskLogs.toList())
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

        onTaskAttempts?.invoke(taskLogs.toList())
        AiResult.Error(FRIENDLY_BUSY_MESSAGE, rawErrorBody = formatDebugReport(taskLogs))
    }

    suspend fun runImageEdit(
        context: Context,
        keys: SavedAiKeys,
        prompt: String,
        style: AiImageStyle = AiImageStyle.REAL_PHOTO,
        size: AiImageSize = AiImageSize.ORIGINAL,
        inputImageBytes: ByteArray,
        mimeType: String = "image/jpeg",
        inChat: Boolean = false,
        onTranslatedPrompt: ((String) -> Unit)? = null,
        onTaskAttempts: ((List<AiAttemptLog>) -> Unit)? = null
    ): AiResult<Pair<GeneratedImagePayload, Pair<Int, Int>>> = withContext(Dispatchers.IO) {
        val cleanPrompt = prompt.trim()
        if (cleanPrompt.isEmpty() || inputImageBytes.isEmpty()) {
            return@withContext AiResult.Error(FRIENDLY_BUSY_MESSAGE)
        }

        val (outW, outH) = resolveOutputDimensions(size, inputImageBytes)
        val taskLogs = mutableListOf<AiAttemptLog>()
        val collect: (AiAttemptLog) -> Unit = { log ->
            taskLogs.add(log)
            recordAttempt(log)
        }
        val translatedPrompt = translateImagePrompt(
            context = context,
            keys = keys,
            userPrompt = cleanPrompt,
            style = style,
            isEdit = true,
            onTaskAttempts = { logs -> taskLogs.addAll(logs) }
        )
        onTranslatedPrompt?.invoke(translatedPrompt)
        val wasTranslated = translatedPrompt != cleanPrompt
        val editInstruction = if (wasTranslated || style == AiImageStyle.REAL_PHOTO) {
            translatedPrompt
        } else {
            "$translatedPrompt, ${style.promptHint}"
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
                inputImageBytes = inputImageBytes,
                taskLabel = AiTaskType.IMAGE_EDIT.name,
                onAttempt = collect
            )
            when (klein4b) {
                is AiResult.Success -> {
                    healthTracker.recordSuccess(AiProvider.CLOUDFLARE)
                    Log.i(TAG, "[IMAGE_EDIT] Succeeded via Cloudflare FLUX.2 klein-4b")
                    onTaskAttempts?.invoke(taskLogs.toList())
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
                    inputImageBytes = inputImageBytes,
                    taskLabel = AiTaskType.IMAGE_EDIT.name,
                    onAttempt = collect
                )
                when (klein9b) {
                    is AiResult.Success -> {
                        healthTracker.recordSuccess(AiProvider.CLOUDFLARE)
                        Log.i(TAG, "[IMAGE_EDIT] Succeeded via Cloudflare FLUX.2 klein-9b")
                        onTaskAttempts?.invoke(taskLogs.toList())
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
            collect(
                when (geminiRes) {
                    is AiResult.Success -> AiAttemptLog(AiTaskType.IMAGE_EDIT.name, "Gemini", "image-edit", "200")
                    is AiResult.Error -> AiAttemptLog(AiTaskType.IMAGE_EDIT.name, "Gemini", "image-edit", geminiRes.statusCode?.toString() ?: "ERR", geminiRes.rawErrorBody.ifBlank { geminiRes.message }.take(200))
                }
            )
            when (geminiRes) {
                is AiResult.Success -> {
                    healthTracker.recordSuccess(AiProvider.GEMINI)
                    Log.i(TAG, "[IMAGE_EDIT] Succeeded via Gemini")
                    val decodedDims = decodeImageDimensions(geminiRes.data.bytes) ?: (outW to outH)
                    onTaskAttempts?.invoke(taskLogs.toList())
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

        onTaskAttempts?.invoke(taskLogs.toList())
        AiResult.Error(FRIENDLY_BUSY_MESSAGE, rawErrorBody = formatDebugReport(taskLogs))
    }

    suspend fun runTranscribe(
        context: Context,
        keys: SavedAiKeys,
        audioFile: File,
        onTaskAttempts: ((List<AiAttemptLog>) -> Unit)? = null
    ): AiResult<String> = withContext(Dispatchers.IO) {
        if (!audioFile.exists() || audioFile.length() == 0L) {
            return@withContext AiResult.Error(FRIENDLY_BUSY_MESSAGE)
        }
        val audioBytes by lazy { runCatching { audioFile.readBytes() }.getOrDefault(ByteArray(0)) }
        val taskLogs = mutableListOf<AiAttemptLog>()
        val collect: (AiAttemptLog) -> Unit = { log ->
            taskLogs.add(log)
            recordAttempt(log)
        }

        for (provider in providerOrderFor(AiTaskType.TRANSCRIBE)) {
            if (!hasCredentials(provider, keys)) {
                Log.i(TAG, "[TRANSCRIBE] Skipping ${provider.displayName}: no key saved")
                continue
            }
            if (healthTracker.isCoolingDown(provider)) {
                Log.i(TAG, "[TRANSCRIBE] Skipping ${provider.displayName}: cooling down")
                collect(AiAttemptLog(AiTaskType.TRANSCRIBE.name, provider.displayName, "-", "COOLDOWN", "Skipped (2m cooldown)"))
                continue
            }
            val result = when (provider) {
                AiProvider.GROQ -> GroqClient.transcribeAudio(
                    context = context,
                    apiKey = keys.groqApiKey,
                    audioFile = audioFile,
                    onAttempt = collect
                )
                AiProvider.CLOUDFLARE -> CloudflareAiClient.transcribeAudio(
                    context = context,
                    accountId = keys.cloudflareAccountId,
                    apiToken = keys.cloudflareApiToken,
                    audioBytes = audioBytes,
                    onAttempt = collect
                )
                else -> continue
            }
            when (result) {
                is AiResult.Success -> {
                    healthTracker.recordSuccess(provider)
                    Log.i(TAG, "[TRANSCRIBE] Succeeded via ${provider.displayName}")
                    onTaskAttempts?.invoke(taskLogs.toList())
                    return@withContext result
                }
                is AiResult.Error -> {
                    healthTracker.recordHttpFailure(provider, result.statusCode)
                    Log.w(TAG, "[TRANSCRIBE] ${provider.displayName} failed (code=${result.statusCode}): ${result.message}")
                }
            }
        }
        onTaskAttempts?.invoke(taskLogs.toList())
        AiResult.Error(FRIENDLY_BUSY_MESSAGE, rawErrorBody = formatDebugReport(taskLogs))
    }

    // --- Structured helpers for Script & Auto Video Editing (now with optional reference video summary!) ---

    suspend fun generateAutoEditPlan(
        context: Context,
        keys: SavedAiKeys,
        projectName: String,
        style: AiEditStyle,
        assets: List<MediaAsset>,
        targetDurationSec: Int,
        captionLanguage: String,
        referenceVideoSummary: String = "",
        onTaskAttempts: ((List<AiAttemptLog>) -> Unit)? = null
    ): AiResult<AiEditPlan> {
        val assetSummary = if (assets.isEmpty()) {
            "No custom clips uploaded yet. Create 3 virtual storyboard decisions using assetId='demo_city' (Cyber Skyline Intro) and assetId='demo_studio' (Creator Studio Shot)."
        } else {
            assets.joinToString("\n") {
                "- assetId='${it.id}', name='${it.name}', kind=${it.kind.name}, duration=${"%.1f".format(it.durationSec)}s"
            }
        }
        val videoBlock = if (referenceVideoSummary.isNotBlank()) {
            "\nReference video understanding (match captions, pacing & effects to what is actually in the video):\n$referenceVideoSummary\n"
        } else ""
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
            Caption language: $captionLanguage (if Urdu requested, use Urdu script)$videoBlock
            Available assets:
            $assetSummary
        """.trimIndent()

        val textRes = runTextTask(
            context = context,
            taskType = AiTaskType.VIDEO_HELP,
            keys = keys,
            prompt = prompt,
            onTaskAttempts = onTaskAttempts
        )
        return when (textRes) {
            is AiResult.Error -> textRes
            is AiResult.Success -> {
                val parsed = parseAutoEditPlan(textRes.data, style, assets)
                if (parsed != null) AiResult.Success(parsed)
                else {
                    Log.w(TAG, "AutoEdit JSON parse failed")
                    AiResult.Error(FRIENDLY_BUSY_MESSAGE, rawErrorBody = "JSON parse failed")
                }
            }
        }
    }

    suspend fun generateScriptScenes(
        context: Context,
        keys: SavedAiKeys,
        topic: String,
        language: String,
        targetDurationSec: Int,
        referenceVideoSummary: String = "",
        onTaskAttempts: ((List<AiAttemptLog>) -> Unit)? = null
    ): AiResult<List<ScriptScenePlan>> {
        val videoBlock = if (referenceVideoSummary.isNotBlank()) {
            "\nReference video understanding (match narration, visual shots & flow to what is actually in the video):\n$referenceVideoSummary\n"
        } else ""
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
            Language for narration: $language (if Urdu, write natural Urdu script).$videoBlock
        """.trimIndent()

        val textRes = runTextTask(
            context = context,
            taskType = AiTaskType.SCRIPT,
            keys = keys,
            prompt = prompt,
            onTaskAttempts = onTaskAttempts
        )
        return when (textRes) {
            is AiResult.Error -> textRes
            is AiResult.Success -> {
                val parsed = parseScriptScenes(textRes.data)
                if (parsed.isNotEmpty()) AiResult.Success(parsed)
                else {
                    Log.w(TAG, "Script scenes JSON parse failed")
                    AiResult.Error(FRIENDLY_BUSY_MESSAGE, rawErrorBody = "JSON parse failed")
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
        frameBytes: ByteArray? = null,
        onTaskAttempts: ((List<AiAttemptLog>) -> Unit)? = null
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

        val textRes = if (frameBytes != null && frameBytes.isNotEmpty()) {
            val visionRes = runVision(
                context = context,
                keys = keys,
                question = "$prompt\nAlso take inspiration from what is visually happening in the attached frame.",
                imageBytes = frameBytes,
                mimeType = "image/jpeg",
                onTaskAttempts = onTaskAttempts
            )
            if (visionRes is AiResult.Success) visionRes
            else runTextTask(context = context, taskType = AiTaskType.VIDEO_HELP, keys = keys, prompt = prompt, onTaskAttempts = onTaskAttempts)
        } else {
            runTextTask(context = context, taskType = AiTaskType.VIDEO_HELP, keys = keys, prompt = prompt, onTaskAttempts = onTaskAttempts)
        }

        return when (textRes) {
            is AiResult.Error -> textRes
            is AiResult.Success -> {
                val cues = parseCaptionCues(textRes.data)
                if (cues.isNotEmpty()) AiResult.Success(cues)
                else {
                    Log.w(TAG, "Captions JSON parse failed")
                    AiResult.Error(FRIENDLY_BUSY_MESSAGE, rawErrorBody = "JSON parse failed")
                }
            }
        }
    }

    // --- Separate Test Connection methods returning explicit label + real status code ---

    suspend fun testGroqDetailed(context: Context, apiKey: String): TestConnectionResult {
        if (apiKey.isBlank()) return TestConnectionResult(ProviderTestLabel.KEY_MISSING)
        resetCooldown(AiProvider.GROQ)
        return when (val res = GroqClient.testConnection(context, apiKey, onAttempt = ::recordAttempt)) {
            is AiResult.Success -> {
                healthTracker.recordSuccess(AiProvider.GROQ)
                TestConnectionResult(ProviderTestLabel.WORKING, statusCode = res.data)
            }
            is AiResult.Error -> {
                healthTracker.recordHttpFailure(AiProvider.GROQ, res.statusCode)
                TestConnectionResult(
                    label = classifyProviderTestError(res, hasKey = true),
                    statusCode = res.statusCode,
                    detail = res.rawErrorBody.take(200)
                )
            }
        }
    }

    suspend fun testCloudflareDetailed(context: Context, accountId: String, apiToken: String): TestConnectionResult {
        if (accountId.isBlank() || apiToken.isBlank()) return TestConnectionResult(ProviderTestLabel.KEY_MISSING)
        resetCooldown(AiProvider.CLOUDFLARE)
        return when (val res = CloudflareAiClient.testTextConnection(context, accountId, apiToken, onAttempt = ::recordAttempt)) {
            is AiResult.Success -> {
                healthTracker.recordSuccess(AiProvider.CLOUDFLARE)
                TestConnectionResult(ProviderTestLabel.WORKING, statusCode = res.data)
            }
            is AiResult.Error -> {
                healthTracker.recordHttpFailure(AiProvider.CLOUDFLARE, res.statusCode)
                TestConnectionResult(
                    label = classifyProviderTestError(res, hasKey = true),
                    statusCode = res.statusCode,
                    detail = res.rawErrorBody.take(200)
                )
            }
        }
    }

    suspend fun testGeminiDetailed(context: Context, apiKey: String): TestConnectionResult {
        if (apiKey.isBlank()) return TestConnectionResult(ProviderTestLabel.KEY_MISSING)
        resetCooldown(AiProvider.GEMINI)
        return when (val res = PersonalAiClient.testGeminiConnection(context, apiKey, onAttempt = ::recordAttempt)) {
            is AiResult.Success -> {
                healthTracker.recordSuccess(AiProvider.GEMINI)
                TestConnectionResult(ProviderTestLabel.WORKING, statusCode = res.data)
            }
            is AiResult.Error -> {
                healthTracker.recordHttpFailure(AiProvider.GEMINI, res.statusCode)
                TestConnectionResult(
                    label = classifyProviderTestError(res, hasKey = true),
                    statusCode = res.statusCode,
                    detail = res.rawErrorBody.take(200)
                )
            }
        }
    }

    suspend fun testGroq(context: Context, apiKey: String): ProviderTestLabel =
        testGroqDetailed(context, apiKey).label

    suspend fun testCloudflare(context: Context, accountId: String, apiToken: String): ProviderTestLabel =
        testCloudflareDetailed(context, accountId, apiToken).label

    suspend fun testGemini(context: Context, apiKey: String): ProviderTestLabel =
        testGeminiDetailed(context, apiKey).label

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
