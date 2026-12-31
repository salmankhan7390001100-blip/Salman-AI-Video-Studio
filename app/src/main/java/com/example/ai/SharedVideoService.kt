package com.example.ai

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

data class GeneratedVideoResult(
    val file: File,
    val fileName: String,
    val durationSec: Int,
    val actualDurationMs: Long,
    val ratio: VideoAspectRatio,
    val width: Int,
    val height: Int,
    val originalPrompt: String,
    val mode: VideoGenerationMode,
    val providerName: String = "",
    val modelName: String = ""
)

/**
 * Multi-provider real AI video generation router.
 * - Exact provider order: Agnes -> BigModel -> CLoD (free only) -> Magic Hour (free tier only).
 * - If a provider succeeds, stops immediately and reports which provider made the video.
 * - Never silently returns a static-image FreeScene video.
 * - If all fail, returns the real errors from each attempted provider.
 * - Expands short prompts internally with realistic motion/identity instructions without editing the UI prompt box.
 * - Logs provider, model, mode, sanitized JSON body ([image] placeholders, never API keys), HTTP status, and full error body.
 */
object SharedVideoService {

    private const val TAG = "SharedVideoService"
    const val URDU_STATUS_GENERATING = "ویڈیو بن رہی ہے، تھوڑا انتظار کریں"
    const val URDU_ERROR_FAILED = "ویڈیو نہیں بن سکی، دوبارہ کوشش کریں"

    const val SHORT_PROMPT_EXPANSION =
        "natural realistic motion, blinking, slight head and hand movement, smooth camera movement, keep the exact same face, hair, clothes and background, photorealistic, sharp details"

    const val FACE_LOCK_INSTRUCTION =
        "Keep the exact same person, same face identity, same age, same skin color, same hair, and same clothes unless clothing change is explicitly asked. " +
            "Only animate natural movement and expression. Photorealistic, no face morphing, no new person."

    const val FACE_LOCK_STRONGER_INSTRUCTION =
        "STRICT FACE LOCK: The provided image is the exact first frame and exact identity. Do not alter facial structure, eyes, nose, age, skin tone, hair, or outfit in any frame. " +
            "Photorealistic subtle natural motion and lip/expression animation only. Zero face morphing, zero identity drift."

    internal const val VIDEO_PROMPT_ENHANCER_SYSTEM =
        "You convert a user's video idea, skit, or story (in Urdu, Roman Urdu, or English) into ONE clear English video generation prompt. " +
            "Include: who (consistent character appearance: age, clothing, face), where (setting), action, smooth camera movement, lighting, and any dialogue written in Roman Urdu inside double quotes with matching natural lip movement. " +
            "If this is image-to-video, preserve the exact same person, face, age, skin color, hair, and clothes from the input image unless the user explicitly asks to change clothing. " +
            "Output ONLY the final video prompt text (max 90 words), no headings, no markdown, no provider names."

    @Volatile
    private var lastScriptKey: String = ""

    @Volatile
    private var lastCharacterDescription: String = ""

    internal fun providerOrder(): List<VideoProviderId> = listOf(
        VideoProviderId.AGNES,
        VideoProviderId.BIGMODEL,
        VideoProviderId.CLOD,
        VideoProviderId.MAGIC_HOUR
    )

    internal fun isShortPrompt(prompt: String): Boolean {
        val clean = prompt.trim()
        if (clean.isEmpty()) return true
        val words = clean.split(Regex("\\s+")).filter { it.isNotBlank() }
        return words.size <= 14 || clean.length < 90
    }

    internal fun expandShortPromptIfNeeded(prompt: String): String {
        val clean = prompt.trim()
        if (clean.isEmpty()) return SHORT_PROMPT_EXPANSION
        return if (isShortPrompt(clean)) {
            "$clean, $SHORT_PROMPT_EXPANSION"
        } else {
            clean
        }
    }

    internal fun buildEffectiveVideoPrompt(
        basePrompt: String,
        isImageToVideo: Boolean,
        strongerFaceLock: Boolean = false
    ): String {
        val expanded = expandShortPromptIfNeeded(basePrompt)
        return if (isImageToVideo) {
            val lock = if (strongerFaceLock) FACE_LOCK_STRONGER_INSTRUCTION else FACE_LOCK_INSTRUCTION
            "$expanded. $lock"
        } else {
            expanded
        }
    }

    internal suspend fun enhancePromptForVideo(
        context: Context,
        keys: SavedAiKeys,
        userPrompt: String,
        isImageToVideo: Boolean
    ): String {
        val original = userPrompt.trim()
        if (original.isEmpty()) return original
        val scriptKey = original.take(40).lowercase()
        val consistencyHint = if (lastCharacterDescription.isNotBlank() && lastScriptKey == scriptKey) {
            "\nMaintain this exact same character description: $lastCharacterDescription"
        } else ""
        val input = buildString {
            append(if (isImageToVideo) "Image-to-video request: " else "Text-to-video request: ")
            append(original)
            append(consistencyHint)
        }
        return try {
            val res = SharedAiService.runTextTask(
                context = context,
                taskType = AiTaskType.CHAT,
                keys = keys,
                prompt = input,
                systemInstruction = VIDEO_PROMPT_ENHANCER_SYSTEM
            )
            if (res is AiResult.Success) {
                val cleaned = res.data
                    .replace(Regex("```[a-zA-Z]*"), "")
                    .replace("```", "")
                    .replace(Regex("\\s+"), " ")
                    .trim()
                if (cleaned.isNotEmpty() && !VideoUnderstandingHelper.isRefusalOrErrorText(cleaned)) {
                    if (lastScriptKey != scriptKey || lastCharacterDescription.isBlank()) {
                        lastScriptKey = scriptKey
                        lastCharacterDescription = cleaned.take(180)
                    }
                    cleaned
                } else {
                    original
                }
            } else {
                original
            }
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (_: Throwable) {
            original
        }
    }

    suspend fun generateVideo(
        context: Context,
        keyStore: AiKeyStore,
        mode: VideoGenerationMode,
        userPrompt: String,
        ratio: VideoAspectRatio,
        durationSec: Int,
        inputImageBytes: ByteArray? = null,
        inputImageFile: File? = null,
        onProgress: ((String) -> Unit)? = null
    ): AiResult<GeneratedVideoResult> = withContext(Dispatchers.IO) {
        val safeSec = durationSec.coerceIn(3, 10)
        val isI2v = mode == VideoGenerationMode.IMAGE_TO_VIDEO &&
            (inputImageBytes != null && inputImageBytes.isNotEmpty() || inputImageFile?.exists() == true)
        val keys = keyStore.loadKeys()
        val effectiveImageBytes = inputImageBytes?.takeIf { it.isNotEmpty() }
            ?: inputImageFile?.takeIf { it.exists() }?.let { runCatching { it.readBytes() }.getOrNull() }

        onProgress?.invoke(URDU_STATUS_GENERATING)
        val enhancedBase = enhancePromptForVideo(context, keys, userPrompt, isI2v)
        val outDir = File(context.filesDir, "generated_videos").apply { mkdirs() }
        val finalFileName = VideoTrimmer.buildOutputFileName(safeSec)
        val finalFile = File(outDir, finalFileName)
        var usedFaceLockRetry = false

        val logDebug: (AiAttemptLog) -> Unit = { entry ->
            Log.i(TAG, "[DEBUG] ${entry.formatDebugLine()}")
            SharedAiService.attemptHistory.add(entry)
            SharedAiService.onAttemptRecorded?.invoke(SharedAiService.attemptHistory.snapshot())
        }

        val failures = mutableListOf<String>()
        var attemptedAnyProvider = false

        for (provider in providerOrder()) {
            val capability = AiVideoProviders.CAPABILITIES[provider] ?: continue
            if (!capability.canServe(safeSec, ratio, isI2v)) {
                val msg = "${provider.displayName} (${provider.modelLabel}): does not support ${safeSec}s ${ratio.label}"
                logDebug(
                    AiAttemptLog(
                        task = "VIDEO_GEN",
                        provider = provider.internalName,
                        model = provider.modelLabel,
                        status = "SKIP",
                        errorSnippet = msg,
                        mode = if (isI2v) "image-to-video" else "text-to-video"
                    )
                )
                failures.add(msg)
                continue
            }

            // Skip providers with missing key silently (or log CLoD daily limit)
            when (provider) {
                VideoProviderId.AGNES -> if (!keys.hasAgnesKey) continue
                VideoProviderId.BIGMODEL -> if (!keys.hasBigModelKey) continue
                VideoProviderId.CLOD -> if (!keys.hasClodKey || !keyStore.canUseClodToday()) {
                    if (keys.hasClodKey) {
                        val msg = "CLoD: daily free limit reached"
                        logDebug(
                            AiAttemptLog(
                                task = "VIDEO_GEN",
                                provider = provider.internalName,
                                model = provider.modelLabel,
                                status = "LIMIT",
                                errorSnippet = msg,
                                mode = if (isI2v) "image-to-video" else "text-to-video"
                            )
                        )
                        failures.add(msg)
                    }
                    continue
                }
                VideoProviderId.MAGIC_HOUR -> if (!keys.hasMagicHourKey) continue
            }

            attemptedAnyProvider = true
            val reqSec = capability.requestDurationFor(safeSec)
            val promptForAttempt = buildEffectiveVideoPrompt(
                basePrompt = enhancedBase,
                isImageToVideo = isI2v,
                strongerFaceLock = usedFaceLockRetry
            )
            val tempRawFile = File(context.cacheDir, "vraw_${UUID.randomUUID()}.mp4")

            val providerResult: AiResult<File> = when (provider) {
                VideoProviderId.AGNES -> {
                    AiVideoProviders.generateWithAgnes(
                        apiKey = keys.agnesApiKey,
                        prompt = promptForAttempt,
                        requestSec = reqSec,
                        ratio = ratio,
                        firstFrameBytes = effectiveImageBytes,
                        outputFile = tempRawFile,
                        onProgress = onProgress,
                        onAttempt = logDebug
                    )
                }
                VideoProviderId.BIGMODEL -> {
                    AiVideoProviders.generateWithBigModel(
                        apiKey = keys.bigModelApiKey,
                        prompt = promptForAttempt,
                        ratio = ratio,
                        firstFrameBytes = effectiveImageBytes,
                        outputFile = tempRawFile,
                        onProgress = onProgress,
                        onAttempt = logDebug
                    )
                }
                VideoProviderId.CLOD -> {
                    val res = AiVideoProviders.generateWithClod(
                        apiKey = keys.clodApiKey,
                        prompt = promptForAttempt,
                        requestSec = reqSec,
                        ratio = ratio,
                        firstFrameBytes = effectiveImageBytes,
                        outputFile = tempRawFile,
                        onProgress = onProgress,
                        onAttempt = logDebug
                    )
                    if (res is AiResult.Success) {
                        keyStore.recordClodUse()
                    }
                    res
                }
                VideoProviderId.MAGIC_HOUR -> {
                    AiVideoProviders.generateWithMagicHour(
                        apiKey = keys.magicHourApiKey,
                        prompt = promptForAttempt,
                        requestSec = reqSec,
                        ratio = ratio,
                        firstFrameBytes = effectiveImageBytes,
                        outputFile = tempRawFile,
                        onProgress = onProgress,
                        onAttempt = logDebug
                    )
                }
            }

            val resultFile: File? = when (providerResult) {
                is AiResult.Success -> providerResult.data
                is AiResult.Error -> {
                    failures.add(providerResult.message.ifBlank { "${provider.displayName} failed" })
                    null
                }
            }

            if (resultFile != null && resultFile.exists() && resultFile.length() > 0L) {
                onProgress?.invoke("Finalizing exact ${safeSec}.0s HD video...")
                val exactFile = VideoTrimmer.ensureExactDuration(
                    context = context,
                    inputFile = resultFile,
                    targetDurationSec = safeSec,
                    outputFile = finalFile
                )
                runCatching { if (tempRawFile.exists() && tempRawFile != exactFile) tempRawFile.delete() }
                if (exactFile != null) {
                    val actualMs = VideoTrimmer.getVideoDurationMs(exactFile)
                    val dims = VideoTrimmer.getVideoResolution(exactFile) ?: (ratio.widthHd to ratio.heightHd)
                    return@withContext AiResult.Success(
                        GeneratedVideoResult(
                            file = exactFile,
                            fileName = finalFileName,
                            durationSec = safeSec,
                            actualDurationMs = actualMs,
                            ratio = ratio,
                            width = dims.first,
                            height = dims.second,
                            originalPrompt = userPrompt.trim(),
                            mode = mode,
                            providerName = provider.displayName,
                            modelName = provider.modelLabel
                        )
                    )
                } else {
                    val durMsg = "${provider.displayName} (${provider.modelLabel}): could not trim to exact ${safeSec}s"
                    logDebug(
                        AiAttemptLog(
                            task = "VIDEO_GEN",
                            provider = provider.internalName,
                            model = provider.modelLabel,
                            status = "DUR_MISMATCH",
                            errorSnippet = durMsg,
                            mode = if (isI2v) "image-to-video" else "text-to-video"
                        )
                    )
                    failures.add(durMsg)
                    if (isI2v && !usedFaceLockRetry) usedFaceLockRetry = true
                }
            } else {
                runCatching { if (tempRawFile.exists()) tempRawFile.delete() }
                if (isI2v && !usedFaceLockRetry) usedFaceLockRetry = true
            }
        }

        val combinedError = when {
            failures.isNotEmpty() -> failures.joinToString("\n\n")
            !attemptedAnyProvider -> "No video API key configured in Settings. Add Agnes, BigModel, CLoD, or Magic Hour API key."
            else -> URDU_ERROR_FAILED
        }
        AiResult.Error(message = combinedError, rawErrorBody = combinedError)
    }
}
