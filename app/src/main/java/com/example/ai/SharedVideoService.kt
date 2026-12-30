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
 * - Order: Agnes (agnes-video-2.5-flash) -> CLoD -> Magic Hour -> Free Scene HD MP4.
 * - One provider completes one full video (never mixes providers inside one video).
 * - Capability check skips providers that cannot serve the picked duration or ratio.
 * - Rejects any output shorter than picked duration; trims longer output to exact picked seconds.
 * - Applies Face Lock instructions on every Image-to-Video request.
 * - Converts skit/story prompts internally while preserving character consistency across the same script.
 * - NEVER surfaces provider names, model names, or API errors to the user; only Urdu status/error strings.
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
        VideoProviderId.MAGIC_HOUR,
        VideoProviderId.FREE_SCENE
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

        for (provider in providerOrder()) {
            val capability = AiVideoProviders.CAPABILITIES[provider] ?: continue
            if (!capability.canServe(safeSec, ratio, isI2v)) {
                logHidden(AiAttemptLog("VIDEO_GEN", provider.internalName, provider.modelLabel, "SKIP", "capability mismatch sec=$safeSec ratio=${ratio.label}"))
                continue
            }

            // Skip providers with missing key or CLoD daily free limit hit (silently)
            when (provider) {
                VideoProviderId.AGNES -> if (!keys.hasAgnesKey) continue
                VideoProviderId.CLOD -> if (!keys.hasClodKey || !keyStore.canUseClodToday()) {
                    if (keys.hasClodKey) {
                        logHidden(AiAttemptLog("VIDEO_GEN", provider.internalName, provider.modelLabel, "LIMIT", "daily cap reached"))
                    }
                    continue
                }
                VideoProviderId.MAGIC_HOUR -> if (!keys.hasMagicHourKey) continue
                VideoProviderId.FREE_SCENE -> Unit
            }

            val reqSec = capability.requestDurationFor(safeSec)
            val promptForAttempt = buildEffectiveVideoPrompt(
                basePrompt = enhancedBase,
                isImageToVideo = isI2v,
                strongerFaceLock = usedFaceLockRetry
            )
            val tempRawFile = File(context.cacheDir, "vraw_${UUID.randomUUID()}.mp4")

            val resultFile: File? = when (provider) {
                VideoProviderId.AGNES -> {
                    val res = AiVideoProviders.generateWithAgnes(
                        apiKey = keys.agnesApiKey,
                        prompt = promptForAttempt,
                        requestSec = reqSec,
                        ratio = ratio,
                        firstFrameBytes = effectiveImageBytes,
                        outputFile = tempRawFile,
                        onAttempt = logHidden
                    )
                    if (res is AiResult.Success) res.data else null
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
                        res.data
                    } else null
                }
                VideoProviderId.MAGIC_HOUR -> {
                    val res = AiVideoProviders.generateWithMagicHour(
                        apiKey = keys.magicHourApiKey,
                        prompt = promptForAttempt,
                        requestSec = reqSec,
                        ratio = ratio,
                        firstFrameBytes = effectiveImageBytes,
                        outputFile = tempRawFile,
                        onAttempt = logHidden
                    )
                    if (res is AiResult.Success) res.data else null
                }
                VideoProviderId.FREE_SCENE -> {
                    renderFreeSceneFallback(
                        context = context,
                        keys = keys,
                        prompt = enhancedBase,
                        ratio = ratio,
                        durationSec = safeSec,
                        inputImageFile = inputImageFile,
                        inputImageBytes = effectiveImageBytes,
                        outputFile = tempRawFile,
                        onAttempt = logHidden
                    )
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
                    logHidden(AiAttemptLog("VIDEO_GEN", provider.internalName, provider.modelLabel, "DUR_MISMATCH", "Could not guarantee exact ${safeSec}s"))
                    if (isI2v && !usedFaceLockRetry) usedFaceLockRetry = true
                }
            } else {
                runCatching { if (tempRawFile.exists()) tempRawFile.delete() }
                if (isI2v && !usedFaceLockRetry) usedFaceLockRetry = true
            }
        }

        AiResult.Error(URDU_ERROR_FAILED)
    }

    private suspend fun renderFreeSceneFallback(
        context: Context,
        keys: SavedAiKeys,
        prompt: String,
        ratio: VideoAspectRatio,
        durationSec: Int,
        inputImageFile: File?,
        inputImageBytes: ByteArray?,
        outputFile: File,
        onAttempt: (AiAttemptLog) -> Unit
    ): File? {
        var tempImg: File? = null
        return try {
            val sceneImageFile = when {
                inputImageFile != null && inputImageFile.exists() -> inputImageFile
                inputImageBytes != null && inputImageBytes.isNotEmpty() -> {
                    File(context.cacheDir, "vscene_${UUID.randomUUID()}.jpg").also {
                        it.writeBytes(inputImageBytes)
                        tempImg = it
                    }
                }
                else -> {
                    val gen = SharedAiService.runImageGenerate(
                        context = context,
                        keys = keys,
                        prompt = prompt,
                        style = AiImageStyle.CINEMATIC,
                        size = ratio.imageSize
                    )
                    if (gen is AiResult.Success) {
                        val (payload, _) = gen.data
                        File(context.cacheDir, "vscene_${UUID.randomUUID()}.${payload.extension.ifBlank { "jpg" }}").also {
                            it.writeBytes(payload.bytes)
                            tempImg = it
                        }
                    } else null
                }
            } ?: return null

            val rendered = VideoTrimmer.renderImageToExactMp4(
                context = context,
                imageFile = sceneImageFile,
                width = ratio.widthHd,
                height = ratio.heightHd,
                durationSec = durationSec,
                outputFile = outputFile
            )
            if (rendered != null) {
                onAttempt(AiAttemptLog("VIDEO_GEN", "FreeScene", "scene-hd", "200", extraInfo = "sec=$durationSec"))
            } else {
                onAttempt(AiAttemptLog("VIDEO_GEN", "FreeScene", "scene-hd", "ERR", "MP4 render failed"))
            }
            rendered
        } catch (t: Throwable) {
            onAttempt(AiAttemptLog("VIDEO_GEN", "FreeScene", "scene-hd", "ERR", t.message.orEmpty().take(200)))
            null
        } finally {
            runCatching { tempImg?.delete() }
        }
    }
}
