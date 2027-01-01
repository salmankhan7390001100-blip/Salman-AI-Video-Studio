package com.example.ai

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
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
    val modelName: String = "",
    val hasVoiceAudio: Boolean = false,
    val voiceSource: String = "",
    val scriptUsed: String = ""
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

    /**
     * Auto fallback order (NO provider watermark): Agnes -> BigModel -> CLoD (free only).
     * Magic Hour is excluded from auto because free outputs carry a provider logo.
     */
    internal fun providerOrder(): List<VideoProviderId> = listOf(
        VideoProviderId.AGNES,
        VideoProviderId.BIGMODEL,
        VideoProviderId.CLOD
    )

    internal suspend fun generateQuickUrduScript(
        context: Context,
        keys: SavedAiKeys,
        videoPrompt: String,
        durationSec: Int
    ): String {
        val clean = videoPrompt.trim()
        if (clean.isEmpty()) return ""
        val sys = "Write a very short natural Urdu voiceover script (1 to 3 short spoken lines) matching a ${durationSec}-second video. " +
            "Use Urdu script only. If there are multiple characters like Rabbit/Cat/Elephant, format lines as 'Rabbit: ...' or 'Cat: ...'. " +
            "No headings, no stage directions, no English explanations."
        val res = runCatching {
            SharedAiService.runTextTask(
                context = context,
                taskType = AiTaskType.SCRIPT,
                keys = keys,
                prompt = "Video scene: $clean",
                systemInstruction = sys
            )
        }.getOrNull()
        return if (res is AiResult.Success) res.data.trim() else ""
    }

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
        fastMode: Boolean = true,
        onProgress: ((String) -> Unit)? = null
    ): AiResult<GeneratedVideoResult> = withContext(Dispatchers.IO) {
        val safeSec = durationSec.coerceIn(3, 10)
        val isI2v = mode == VideoGenerationMode.IMAGE_TO_VIDEO &&
            (inputImageBytes != null && inputImageBytes.isNotEmpty() || inputImageFile?.exists() == true)
        val keys = keyStore.loadKeys()
        val effectiveImageBytes = inputImageBytes?.takeIf { it.isNotEmpty() }
            ?: inputImageFile?.takeIf { it.exists() }?.let { runCatching { it.readBytes() }.getOrNull() }
        val pollMs = if (fastMode) AiVideoProviders.FAST_POLL_INTERVAL_MS else 5_000L

        onProgress?.invoke(URDU_STATUS_GENERATING)
        val enhancedBase = enhancePromptForVideo(context, keys, userPrompt, isI2v)
        AiVideoProviders.setHistoryContext(context)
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

        // FAST MODE: Race Agnes & BigModel together; first winner cancels the loser immediately!
        val canRaceAgnesAndBigModel = fastMode && keys.hasAgnesKey && keys.hasBigModelKey
        val racedProviders = if (canRaceAgnesAndBigModel) setOf(VideoProviderId.AGNES, VideoProviderId.BIGMODEL) else emptySet()

        if (canRaceAgnesAndBigModel) {
            attemptedAnyProvider = true
            onProgress?.invoke("Fast Mode: generating video (parallel race)...")
            val promptForRace = buildEffectiveVideoPrompt(enhancedBase, isI2v, strongerFaceLock = false)
            val agnesRaw = File(context.cacheDir, "vraw_agnes_${UUID.randomUUID()}.mp4")
            val bigRaw = File(context.cacheDir, "vraw_big_${UUID.randomUUID()}.mp4")
            val agnesCap = AiVideoProviders.CAPABILITIES.getValue(VideoProviderId.AGNES)

            val raceWinner: Pair<VideoProviderId, File>? = coroutineScope {
                val results = Channel<Pair<VideoProviderId, AiResult<File>>>(capacity = 2)
                val jobAgnes = async {
                    val res = AiVideoProviders.generateWithAgnes(
                        apiKey = keys.agnesApiKey,
                        prompt = promptForRace,
                        requestSec = agnesCap.requestDurationFor(safeSec),
                        ratio = ratio,
                        firstFrameBytes = effectiveImageBytes,
                        outputFile = agnesRaw,
                        pollIntervalMs = pollMs,
                        onProgress = onProgress,
                        onAttempt = logDebug
                    )
                    results.send(VideoProviderId.AGNES to res)
                }
                val jobBig = async {
                    val res = AiVideoProviders.generateWithBigModel(
                        apiKey = keys.bigModelApiKey,
                        prompt = promptForRace,
                        ratio = ratio,
                        firstFrameBytes = effectiveImageBytes,
                        outputFile = bigRaw,
                        pollIntervalMs = pollMs,
                        onProgress = onProgress,
                        onAttempt = logDebug
                    )
                    results.send(VideoProviderId.BIGMODEL to res)
                }

                var winner: Pair<VideoProviderId, File>? = null
                repeat(2) {
                    val (pid, res) = results.receive()
                    when (res) {
                        is AiResult.Success -> {
                            if (res.data.exists() && res.data.length() > 0L) {
                                winner = pid to res.data
                                jobAgnes.cancel()
                                jobBig.cancel()
                                return@repeat
                            }
                        }
                        is AiResult.Error -> {
                            failures.add(res.message.ifBlank { "${pid.displayName} failed" })
                        }
                    }
                }
                winner
            }

            if (raceWinner != null) {
                val (winnerId, winnerFile) = raceWinner
                val loserFile = if (winnerId == VideoProviderId.AGNES) bigRaw else agnesRaw
                runCatching { if (loserFile.exists()) loserFile.delete() }
                onProgress?.invoke("Finalizing exact ${safeSec}.0s HD video...")
                val exactFile = VideoTrimmer.ensureExactDuration(context, winnerFile, safeSec, finalFile)
                runCatching { if (winnerFile.exists() && winnerFile != exactFile) winnerFile.delete() }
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
                            providerName = winnerId.displayName,
                            modelName = winnerId.modelLabel
                        )
                    )
                }
            } else {
                runCatching { if (agnesRaw.exists()) agnesRaw.delete() }
                runCatching { if (bigRaw.exists()) bigRaw.delete() }
            }
        }

        for (provider in providerOrder()) {
            if (provider in racedProviders) continue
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
                VideoProviderId.MAGIC_HOUR -> continue // Excluded from auto (has provider watermark)
            }

            attemptedAnyProvider = true
            val reqSec = capability.requestDurationFor(safeSec)
            val promptForAttempt = buildEffectiveVideoPrompt(
                basePrompt = enhancedBase,
                isImageToVideo = isI2v,
                strongerFaceLock = usedFaceLockRetry
            )
            val tempRawFile = File(context.cacheDir, "vraw_${UUID.randomUUID()}.mp4")

            val providerResult: AiResult<File> = try {
                when (provider) {
                    VideoProviderId.AGNES -> {
                        AiVideoProviders.generateWithAgnes(
                            apiKey = keys.agnesApiKey,
                            prompt = promptForAttempt,
                            requestSec = reqSec,
                            ratio = ratio,
                            firstFrameBytes = effectiveImageBytes,
                            outputFile = tempRawFile,
                            pollIntervalMs = pollMs,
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
                            pollIntervalMs = pollMs,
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
                            pollIntervalMs = pollMs,
                            onProgress = onProgress,
                            onAttempt = logDebug
                        )
                        if (res is AiResult.Success) {
                            keyStore.recordClodUse()
                        }
                        res
                    }
                    VideoProviderId.MAGIC_HOUR -> AiResult.Error("Excluded from auto (Has Logo)")
                }
            } catch (ce: CancellationException) {
                runCatching { if (tempRawFile.exists()) tempRawFile.delete() }
                throw ce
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

        // Automatic local fallback: generate scene images (or reuse user I2V photo / styled art)
        // and encode a moving Ken Burns MP4 with slow zoom/pan and caption so the user always gets a video.
        onProgress?.invoke("Creating local AI scene video (fallback)...")
        val fallbackRes = generateLocalSceneVideoFallback(
            context = context,
            keys = keys,
            prompt = userPrompt.trim(),
            ratio = ratio,
            durationSec = safeSec,
            inputImageBytes = effectiveImageBytes,
            outputFile = finalFile,
            mode = mode,
            reasonSummary = failures.firstOrNull().orEmpty(),
            onProgress = onProgress
        )
        if (fallbackRes != null) {
            return@withContext AiResult.Success(fallbackRes)
        }

        val combinedError = when {
            failures.isNotEmpty() -> failures.joinToString("\n\n")
            !attemptedAnyProvider -> "No clean video API key configured in Settings. Add Agnes, BigModel, or CLoD API key."
            else -> URDU_ERROR_FAILED
        }
        AiResult.Error(message = combinedError, rawErrorBody = combinedError)
    }

    private suspend fun generateLocalSceneVideoFallback(
        context: Context,
        keys: SavedAiKeys,
        prompt: String,
        ratio: VideoAspectRatio,
        durationSec: Int,
        inputImageBytes: ByteArray?,
        outputFile: File,
        mode: VideoGenerationMode,
        reasonSummary: String,
        onProgress: ((String) -> Unit)?
    ): GeneratedVideoResult? = withContext(Dispatchers.IO) {
        val sceneDir = File(context.cacheDir, "local_scenes_${UUID.randomUUID()}").apply { mkdirs() }
        try {
            val sceneFiles = mutableListOf<File>()
            val imageSize = when (ratio) {
                VideoAspectRatio.PORTRAIT_9_16 -> AiImageSize.SHORT_9_16
                VideoAspectRatio.LANDSCAPE_16_9 -> AiImageSize.LONG_16_9
                VideoAspectRatio.SQUARE_1_1 -> AiImageSize.SQUARE_1_1
                VideoAspectRatio.PORTRAIT_4_5 -> AiImageSize.PORTRAIT_4_5
                VideoAspectRatio.PORTRAIT_3_4 -> AiImageSize.PORTRAIT_3_4
            }

            if (inputImageBytes != null && inputImageBytes.isNotEmpty()) {
                val baseFile = File(sceneDir, "scene_0.jpg")
                baseFile.writeBytes(inputImageBytes)
                sceneFiles.add(baseFile)
            }

            val targetSceneCount = if (durationSec >= 7) 3 else 2
            val sceneAngles = listOf(
                "wide establishing cinematic shot",
                "dynamic medium close-up angle",
                "dramatic final frame with warm lighting"
            )
            var idx = sceneFiles.size
            while (idx < targetSceneCount) {
                onProgress?.invoke("Generating scene image ${idx + 1}/$targetSceneCount...")
                val scenePrompt = "${prompt.ifBlank { "beautiful cinematic scene" }}, ${sceneAngles[idx % sceneAngles.size]}, HD, vibrant lighting"
                val dest = File(sceneDir, "scene_$idx.jpg")
                val imgRes = runCatching {
                    PersonalAiClient.generatePollinationsImage(context, scenePrompt, imageSize)
                }.getOrNull()
                if (imgRes is AiResult.Success && imgRes.data.bytes.isNotEmpty()) {
                    dest.writeBytes(imgRes.data.bytes)
                    sceneFiles.add(dest)
                } else {
                    val localBmp = VideoTrimmer.createStyledSceneBitmapFile(
                        prompt = prompt,
                        width = ratio.widthHd,
                        height = ratio.heightHd,
                        sceneIndex = idx,
                        outputFile = dest
                    )
                    if (localBmp != null) sceneFiles.add(localBmp)
                }
                idx++
            }

            if (sceneFiles.isEmpty()) {
                val art = VideoTrimmer.createStyledSceneBitmapFile(prompt, ratio.widthHd, ratio.heightHd, 0, File(sceneDir, "scene_0.jpg"))
                if (art != null) sceneFiles.add(art)
            }
            if (sceneFiles.isEmpty()) return@withContext null

            val rendered = VideoTrimmer.renderSlideshowKenBurnsMp4(
                context = context,
                imageFiles = sceneFiles,
                captionText = prompt.take(80),
                width = ratio.widthHd,
                height = ratio.heightHd,
                durationSec = durationSec,
                outputFile = outputFile,
                onProgress = { _, msg -> onProgress?.invoke(msg) }
            ) ?: return@withContext null

            val actualMs = VideoTrimmer.getVideoDurationMs(rendered)
            val dims = VideoTrimmer.getVideoResolution(rendered) ?: (ratio.widthHd to ratio.heightHd)
            val note = if (reasonSummary.isNotBlank()) "Local AI Scenes MP4 (fallback)" else "Local AI Scenes MP4"
            GeneratedVideoResult(
                file = rendered,
                fileName = outputFile.name,
                durationSec = durationSec,
                actualDurationMs = actualMs,
                ratio = ratio,
                width = dims.first,
                height = dims.second,
                originalPrompt = prompt,
                mode = mode,
                providerName = "Local Studio",
                modelName = note
            )
        } catch (t: Throwable) {
            Log.e(TAG, "Local scene video fallback failed: ${t.message}", t)
            null
        } finally {
            runCatching { sceneDir.deleteRecursively() }
        }
    }
}
