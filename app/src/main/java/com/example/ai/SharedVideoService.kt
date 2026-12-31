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
    val mode: VideoGenerationMode
)

/**
 * Hidden multi-provider video generation router:
 * - Order: Agnes (agnes-video-2.5-flash) -> CLoD (account video model) -> Magic Hour (kling-3.0 / ltx-2.5).
 * - One provider completes one full video (never mixes providers inside one video).
 * - Capability check skips providers that cannot serve the picked duration or ratio.
 * - Rejects any output shorter than picked duration; trims longer output to exact picked seconds.
 * - Applies Face Lock instructions on every Image-to-Video request.
 * - Converts skit/story prompts internally while preserving character consistency across the same script.
 * - If all real video providers fail, returns the real error details instead of a static image fallback.
 * - Logs provider, model, HTTP status, and error body for every attempt in Debug Mode history.
 */
object SharedVideoService {

    private const val TAG = "SharedVideoService"
    const val URDU_STATUS_GENERATING = "ویڈیو بن رہی ہے، تھوڑا انتظار کریں"
    const val URDU_ERROR_FAILED = "ویڈیو نہیں بن سکی، دوبارہ کوشش کریں"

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
        VideoProviderId.CLOD,
        VideoProviderId.MAGIC_HOUR
    )

    internal fun buildEffectiveVideoPrompt(
        basePrompt: String,
        isImageToVideo: Boolean,
        strongerFaceLock: Boolean = false
    ): String {
        val clean = basePrompt.trim()
        return if (isImageToVideo) {
            val lock = if (strongerFaceLock) FACE_LOCK_STRONGER_INSTRUCTION else FACE_LOCK_INSTRUCTION
            "$clean. $lock"
        } else {
            clean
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
        inputImageFile: File? = null
    ): AiResult<GeneratedVideoResult> = withContext(Dispatchers.IO) {
        val safeSec = durationSec.coerceIn(3, 10)
        val isI2v = mode == VideoGenerationMode.IMAGE_TO_VIDEO &&
            (inputImageBytes != null && inputImageBytes.isNotEmpty() || inputImageFile?.exists() == true)
        val keys = keyStore.loadKeys()
        val effectiveImageBytes = inputImageBytes?.takeIf { it.isNotEmpty() }
            ?: inputImageFile?.takeIf { it.exists() }?.let { runCatching { it.readBytes() }.getOrNull() }

        val enhancedBase = enhancePromptForVideo(context, keys, userPrompt, isI2v)
        val outDir = File(context.filesDir, "generated_videos").apply { mkdirs() }
        val finalFileName = VideoTrimmer.buildOutputFileName(safeSec)
        val finalFile = File(outDir, finalFileName)
        var usedFaceLockRetry = false

        val logHidden: (AiAttemptLog) -> Unit = { entry ->
            Log.i(TAG, "[HIDDEN] ${entry.formatDebugLine()}")
            SharedAiService.attemptHistory.add(entry)
            SharedAiService.onAttemptRecorded?.invoke(SharedAiService.attemptHistory.snapshot())
        }

        val failures = mutableListOf<String>()
        var attemptedAnyProvider = false

        for (provider in providerOrder()) {
            val capability = AiVideoProviders.CAPABILITIES[provider] ?: continue
            if (!capability.canServe(safeSec, ratio, isI2v)) {
                logHidden(AiAttemptLog("VIDEO_GEN", provider.internalName, provider.modelLabel, "SKIP", "capability mismatch sec=$safeSec ratio=${ratio.label}"))
                failures.add("${provider.internalName} (${provider.modelLabel}): does not support ${safeSec}s ${ratio.label}")
                continue
            }

            // Skip providers with missing key or CLoD daily free limit hit
            when (provider) {
                VideoProviderId.AGNES -> if (!keys.hasAgnesKey) continue
                VideoProviderId.CLOD -> if (!keys.hasClodKey || !keyStore.canUseClodToday()) {
                    if (keys.hasClodKey) {
                        val msg = "CLoD: daily limit reached"
                        logHidden(AiAttemptLog("VIDEO_GEN", provider.internalName, provider.modelLabel, "LIMIT", msg))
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
                        onAttempt = logHidden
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
                        onAttempt = logHidden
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
                        onAttempt = logHidden
                    )
                }
            }

            val resultFile: File? = when (providerResult) {
                is AiResult.Success -> providerResult.data
                is AiResult.Error -> {
                    failures.add(providerResult.message.ifBlank { "${provider.internalName} failed" })
                    null
                }
            }

            if (resultFile != null && resultFile.exists() && resultFile.length() > 0L) {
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
                            mode = mode
                        )
                    )
                } else {
                    val durMsg = "${provider.internalName} (${provider.modelLabel}): could not trim to exact ${safeSec}s"
                    logHidden(AiAttemptLog("VIDEO_GEN", provider.internalName, provider.modelLabel, "DUR_MISMATCH", durMsg))
                    failures.add(durMsg)
                    if (isI2v && !usedFaceLockRetry) usedFaceLockRetry = true
                }
            } else {
                runCatching { if (tempRawFile.exists()) tempRawFile.delete() }
                if (isI2v && !usedFaceLockRetry) usedFaceLockRetry = true
            }
        }

        val combinedError = when {
            failures.isNotEmpty() -> failures.joinToString("\n")
            !attemptedAnyProvider -> "No video API key configured in Settings (Agnes, CLoD, or Magic Hour)."
            else -> URDU_ERROR_FAILED
        }
        AiResult.Error(message = combinedError, rawErrorBody = combinedError)
    }
}
