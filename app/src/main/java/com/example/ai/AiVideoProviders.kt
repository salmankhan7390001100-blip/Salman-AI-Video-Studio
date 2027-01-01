package com.example.ai

import android.content.Context
import android.util.Base64
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLEncoder

enum class VideoGenerationMode(val label: String) {
    TEXT_TO_VIDEO("Text to Video"),
    IMAGE_TO_VIDEO("Image to Video")
}

enum class VideoAspectRatio(
    val label: String,
    val widthHd: Int,
    val heightHd: Int,
    val widthFhd: Int,
    val heightFhd: Int,
    val imageSize: AiImageSize
) {
    PORTRAIT_9_16("9:16", 720, 1280, 1080, 1920, AiImageSize.SHORT_9_16),
    LANDSCAPE_16_9("16:9", 1280, 720, 1920, 1080, AiImageSize.LONG_16_9),
    SQUARE_1_1("1:1", 720, 720, 1080, 1080, AiImageSize.SQUARE_1_1),
    PORTRAIT_4_5("4:5", 720, 900, 864, 1080, AiImageSize.PORTRAIT_4_5),
    PORTRAIT_3_4("3:4", 720, 960, 810, 1080, AiImageSize.PORTRAIT_3_4);

    companion object {
        val ALL_RATIOS: List<VideoAspectRatio> = entries.toList()
        val DEFAULT = PORTRAIT_9_16
    }
}

/** Provider IDs in exact fallback order: Agnes -> BigModel -> CLoD -> Magic Hour. */
internal enum class VideoProviderId(val internalName: String, val displayName: String, val modelLabel: String) {
    AGNES("Agnes", "Agnes", "agnes-video-2.5-flash"),
    BIGMODEL("BigModel", "BigModel", "cogvideox-flash"),
    CLOD("CLoD", "CLoD", "free-video"),
    MAGIC_HOUR("MagicHour", "Magic Hour", "ltx-2.5")
}

internal data class VideoProviderCapability(
    val minRequestSec: Int,
    val maxRequestSec: Int,
    val supportsTrimBelowMin: Boolean,
    val supportsImageToVideo: Boolean,
    val supports1080p: Boolean,
    val supportedRatios: Set<VideoAspectRatio>
) {
    fun canServe(durationSec: Int, ratio: VideoAspectRatio, isImageToVideo: Boolean): Boolean {
        if (ratio !in supportedRatios) return false
        if (isImageToVideo && !supportsImageToVideo) return false
        if (durationSec > maxRequestSec) return false
        if (durationSec < minRequestSec && !supportsTrimBelowMin) return false
        return true
    }

    fun requestDurationFor(pickedSec: Int): Int =
        pickedSec.coerceIn(minRequestSec, maxRequestSec)
}

internal object AiVideoProviders {

    private const val TAG = "AiVideoProviders"
    private const val CONNECT_TIMEOUT_MS = 20_000
    private const val READ_TIMEOUT_MS = 45_000
    private const val POLL_INTERVAL_MS = 5_000L
    const val FAST_POLL_INTERVAL_MS = 3_000L
    private const val BIGMODEL_POLL_INTERVAL_MS = 10_000L
    const val PROVIDER_TIMEOUT_MS = 10 * 60 * 1000L // 10 minutes
    const val MAGIC_HOUR_TIMEOUT_MS = 3 * 60 * 1000L // 3 minutes

    const val AGNES_BASE = "https://apihub.agnes-ai.com/v1"
    const val AGNES_MODEL = "agnes-video-2.5-flash"

    const val BIGMODEL_BASE = "https://open.bigmodel.cn/api/paas/v4"
    const val BIGMODEL_MODEL = "cogvideox-flash"

    const val CLOD_BASE = "https://api.clod.io/v1"

    const val MAGIC_HOUR_BASE = "https://api.magichour.ai/v1"
    const val MAGIC_HOUR_FREE_MODEL = "ltx-2.5"

    private val IMAGE_PAYLOAD_KEYS = setOf(
        "first_frame",
        "first_frame_image",
        "image_url",
        "image"
    )
    private val IMAGE_ARRAY_KEYS = setOf(
        "images",
        "reference_images"
    )

    private val VIDEO_MODEL_KEYWORDS = listOf(
        "video",
        "minimax-h3",
        "wan-3",
        "wan/3",
        "veo-3",
        "veo",
        "seedance",
        "kling",
        "hailuo",
        "cogvideo",
        "ltx"
    )

    val CAPABILITIES: Map<VideoProviderId, VideoProviderCapability> = mapOf(
        // Agnes 2.5 Flash: 720P, 4-12s (if user picks 3s, request 4s then trim to EXACT 3.0s)
        VideoProviderId.AGNES to VideoProviderCapability(
            minRequestSec = 4,
            maxRequestSec = 12,
            supportsTrimBelowMin = true,
            supportsImageToVideo = true,
            supports1080p = false,
            supportedRatios = VideoAspectRatio.entries.toSet()
        ),
        // BigModel CogVideoX-Flash: free high-quality 1080p/30fps (~5-6s output, trimmed to exact picked sec)
        VideoProviderId.BIGMODEL to VideoProviderCapability(
            minRequestSec = 5,
            maxRequestSec = 10,
            supportsTrimBelowMin = true,
            supportsImageToVideo = true,
            supports1080p = true,
            supportedRatios = VideoAspectRatio.entries.toSet()
        ),
        // CLoD free video models only
        VideoProviderId.CLOD to VideoProviderCapability(
            minRequestSec = 3,
            maxRequestSec = 10,
            supportsTrimBelowMin = true,
            supportsImageToVideo = true,
            supports1080p = true,
            supportedRatios = VideoAspectRatio.entries.toSet()
        ),
        // Magic Hour free tier fallback (ltx-2.5 only; never retries paid kling-3.0)
        VideoProviderId.MAGIC_HOUR to VideoProviderCapability(
            minRequestSec = 3,
            maxRequestSec = 10,
            supportsTrimBelowMin = true,
            supportsImageToVideo = true,
            supports1080p = false,
            supportedRatios = VideoAspectRatio.entries.toSet()
        )
    )

    /**
     * Replaces all base64 / data URI image fields with "[image]" so Debug Mode logs
     * record the exact JSON structure sent without massive blobs or API keys.
     */
    internal fun sanitizeJsonForDebugLog(payload: JSONObject): String =
        sanitizeJsonObject(payload).toString()

    private fun sanitizeJsonObject(obj: JSONObject): JSONObject {
        val out = JSONObject()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val value = obj.opt(key)
            val lowerKey = key.lowercase()
            when {
                lowerKey in IMAGE_PAYLOAD_KEYS && value is String && value.isNotBlank() -> {
                    out.put(key, "[image]")
                }
                lowerKey in IMAGE_ARRAY_KEYS && value is JSONArray -> {
                    val sanitizedArr = JSONArray()
                    for (i in 0 until value.length()) {
                        val el = value.opt(i)
                        if (el is String && el.isNotBlank()) sanitizedArr.put("[image]")
                        else sanitizedArr.put(el)
                    }
                    out.put(key, sanitizedArr)
                }
                value is String && (value.startsWith("data:", ignoreCase = true) || value.length > 500 && !value.contains(' ')) -> {
                    out.put(key, "[image]")
                }
                value is JSONObject -> {
                    out.put(key, sanitizeJsonObject(value))
                }
                value is JSONArray -> {
                    val sanitizedArr = JSONArray()
                    for (i in 0 until value.length()) {
                        val el = value.opt(i)
                        when {
                            el is JSONObject -> sanitizedArr.put(sanitizeJsonObject(el))
                            el is String && el.startsWith("data:", ignoreCase = true) -> sanitizedArr.put("[image]")
                            else -> sanitizedArr.put(el)
                        }
                    }
                    out.put(key, sanitizedArr)
                }
                else -> out.put(key, value)
            }
        }
        return out
    }

    /**
     * Agnes Video 2.5 Flash payload builder.
     * Valid mode values ONLY: "text", "keyframe", "reference".
     * - Text to Video: mode="text", aspect_ratio set, NO media fields.
     * - Image to Video: mode="keyframe", "first_frame" data URI, NO "images", "width", "height", "reference_images", or "aspect_ratio".
     * - Reference images only: mode="reference", "images" array (max 5), aspect_ratio set.
     */
    internal fun buildAgnesCreatePayload(
        prompt: String,
        requestSec: Int,
        ratio: VideoAspectRatio,
        firstFrameDataUri: String? = null,
        referenceImageDataUris: List<String> = emptyList()
    ): JSONObject {
        val cleanFirstFrame = firstFrameDataUri?.trim().orEmpty()
        val cleanRefs = referenceImageDataUris.map { it.trim() }.filter { it.isNotEmpty() }.take(5)
        return JSONObject().apply {
            put("model", AGNES_MODEL)
            put("prompt", prompt)
            put("seconds", requestSec.toString())
            put("size", "720P")
            when {
                cleanFirstFrame.isNotEmpty() -> {
                    put("mode", "keyframe")
                    put("first_frame", cleanFirstFrame)
                }
                cleanRefs.isNotEmpty() -> {
                    put("mode", "reference")
                    put("aspect_ratio", ratio.label)
                    put("images", JSONArray().apply { cleanRefs.forEach { put(it) } })
                }
                else -> {
                    put("mode", "text")
                    put("aspect_ratio", ratio.label)
                }
            }
        }
    }

    internal fun bigModelSizeForRatio(ratio: VideoAspectRatio): String = when (ratio) {
        VideoAspectRatio.LANDSCAPE_16_9 -> "1920x1080"
        VideoAspectRatio.PORTRAIT_9_16 -> "1080x1920"
        VideoAspectRatio.SQUARE_1_1 -> "1024x1024"
        VideoAspectRatio.PORTRAIT_4_5 -> "1080x1920"
        VideoAspectRatio.PORTRAIT_3_4 -> "1080x1920"
    }

    /**
     * BigModel (CogVideoX-Flash) payload builder.
     * Base URL: https://open.bigmodel.cn/api/paas/v4/videos/generations
     */
    internal fun buildBigModelCreatePayload(
        prompt: String,
        ratio: VideoAspectRatio,
        firstFrameDataUri: String? = null
    ): JSONObject = JSONObject().apply {
        put("model", BIGMODEL_MODEL)
        put("prompt", prompt)
        put("quality", "quality")
        put("with_audio", false)
        put("size", bigModelSizeForRatio(ratio))
        put("fps", 30)
        if (!firstFrameDataUri.isNullOrBlank()) {
            put("image_url", firstFrameDataUri)
        }
    }

    /**
     * CLoD video payload using a verified FREE video model ID discovered from GET /v1/models.
     */
    internal fun buildClodCreatePayload(
        prompt: String,
        requestSec: Int,
        ratio: VideoAspectRatio,
        firstFrameDataUri: String?,
        modelId: String
    ): JSONObject = JSONObject().apply {
        put("model", modelId)
        put("prompt", prompt)
        put("duration", requestSec)
        put("aspect_ratio", ratio.label)
        put("resolution", "720p")
        if (!firstFrameDataUri.isNullOrBlank()) {
            put("image", firstFrameDataUri)
        }
    }

    /**
     * Returns true ONLY if the model JSON explicitly reports zero cost / free tier.
     * Never assumes unknown pricing is free, and rejects any non-zero price field.
     */
    internal fun isClodModelExplicitlyFree(obj: JSONObject): Boolean {
        val id = obj.optString("id").trim().lowercase()
        var foundExplicitPrice = false
        var hasPositivePrice = false

        fun inspectNumberLike(raw: Any?) {
            val numeric = when (raw) {
                is Number -> raw.toDouble()
                is String -> raw.trim().removePrefix("$").toDoubleOrNull()
                else -> null
            } ?: return
            foundExplicitPrice = true
            if (numeric > 0.0) hasPositivePrice = true
        }

        val pricing = obj.optJSONObject("pricing")
        if (pricing != null) {
            val keys = pricing.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                inspectNumberLike(pricing.opt(k))
            }
        }
        if (obj.has("price")) inspectNumberLike(obj.opt("price"))
        if (obj.has("cost")) inspectNumberLike(obj.opt("cost"))
        if (obj.has("price_per_second")) inspectNumberLike(obj.opt("price_per_second"))

        if (hasPositivePrice) return false
        if (foundExplicitPrice) return true

        if (obj.optBoolean("is_free", false) || obj.optBoolean("free", false)) return true
        if (id.endsWith(":free") || id.contains("-free")) return true
        return false
    }

    /**
     * Picks ONLY a FREE (price == 0) video model from GET /v1/models JSON on the user's CLoD account.
     * Never auto-picks paid models like minimax-h3 or shut-down wan-2.1.
     * Returns null if no free video model exists.
     */
    internal fun pickClodVideoModel(modelsJsonBody: String): String? {
        val json = runCatching { JSONObject(modelsJsonBody) }.getOrNull() ?: return null
        val data = json.optJSONArray("data") ?: return null
        for (i in 0 until data.length()) {
            val obj = data.optJSONObject(i) ?: continue
            val id = obj.optString("id").trim()
            if (id.isEmpty()) continue
            val lower = id.lowercase()
            if (lower.contains("wan-2.1")) continue
            val isVideo = VIDEO_MODEL_KEYWORDS.any { lower.contains(it) } ||
                obj.optString("type").equals("video", ignoreCase = true) ||
                obj.optString("modality").lowercase().contains("video")
            if (isVideo && isClodModelExplicitlyFree(obj)) {
                return id
            }
        }
        return null
    }

    /**
     * Magic Hour payload builder (free-tier ltx-2.5 only; never retries paid models like kling-3.0).
     * For image-to-video, [uploadedImageFilePath] MUST be a real asset file_path or public URL
     * (never a data:image/...;base64 data URI, which Magic Hour rejects with HTTP 422).
     */
    internal fun buildMagicHourCreatePayload(
        prompt: String,
        requestSec: Int,
        ratio: VideoAspectRatio,
        uploadedImageFilePath: String?,
        resolution: String = "480p",
        model: String = MAGIC_HOUR_FREE_MODEL
    ): JSONObject {
        val cleanPath = uploadedImageFilePath?.trim().orEmpty()
        val isI2v = cleanPath.isNotEmpty()
        if (isI2v && cleanPath.startsWith("data:", ignoreCase = true)) {
            throw IllegalArgumentException("Magic Hour does not accept base64 data URIs for image_file_path")
        }
        return JSONObject().apply {
            put("name", "Salman Studio Clip")
            put("model", model)
            put("end_seconds", requestSec)
            put("resolution", resolution)
            put("style", JSONObject().put("prompt", prompt))
            if (isI2v) {
                put("assets", JSONObject().put("image_file_path", cleanPath))
            } else {
                put("aspect_ratio", ratio.label)
            }
        }
    }

    internal fun buildMagicHourUploadUrlRequest(extension: String = "jpg"): JSONObject =
        JSONObject().put(
            "items",
            JSONArray().put(
                JSONObject()
                    .put("type", "image")
                    .put("extension", extension.lowercase().trimStart('.'))
            )
        )

    internal fun parseMagicHourUploadUrlResponse(body: String): Pair<String, String>? {
        val json = runCatching { JSONObject(body) }.getOrNull() ?: return null
        val items = json.optJSONArray("items") ?: return null
        if (items.length() == 0) return null
        val first = items.optJSONObject(0) ?: return null
        val uploadUrl = first.optString("upload_url").trim()
        val filePath = first.optString("file_path").trim()
        return if (uploadUrl.startsWith("http") && filePath.isNotEmpty()) {
            uploadUrl to filePath
        } else null
    }

    // --- Settings Test Connection methods (only called from Settings) ---

    suspend fun testAgnes(context: Context, apiKey: String): TestConnectionResult = withContext(Dispatchers.IO) {
        val key = apiKey.trim()
        if (key.isEmpty()) return@withContext TestConnectionResult(ProviderTestLabel.KEY_MISSING)
        if (!PersonalAiClient.hasInternetConnection(context)) {
            return@withContext TestConnectionResult(ProviderTestLabel.SERVER_BUSY, null, "No internet")
        }
        val res = httpGet("$AGNES_BASE/models", key)
        classifyHttpTest(res.first, res.second)
    }

    suspend fun testBigModel(context: Context, apiKey: String): TestConnectionResult = withContext(Dispatchers.IO) {
        val key = apiKey.trim()
        if (key.isEmpty()) return@withContext TestConnectionResult(ProviderTestLabel.KEY_MISSING)
        if (!PersonalAiClient.hasInternetConnection(context)) {
            return@withContext TestConnectionResult(ProviderTestLabel.SERVER_BUSY, null, "No internet")
        }
        val res = httpGet("$BIGMODEL_BASE/models", key)
        classifyHttpTest(res.first, res.second)
    }

    suspend fun testClod(context: Context, apiKey: String): TestConnectionResult = withContext(Dispatchers.IO) {
        val key = apiKey.trim()
        if (key.isEmpty()) return@withContext TestConnectionResult(ProviderTestLabel.KEY_MISSING)
        if (!PersonalAiClient.hasInternetConnection(context)) {
            return@withContext TestConnectionResult(ProviderTestLabel.SERVER_BUSY, null, "No internet")
        }
        val res = httpGet("$CLOD_BASE/models", key)
        if (res.first in 200..299) {
            val freeVideoModel = pickClodVideoModel(res.second)
            if (freeVideoModel != null) {
                TestConnectionResult(ProviderTestLabel.WORKING, res.first, "Free video model: $freeVideoModel")
            } else {
                TestConnectionResult(ProviderTestLabel.WORKING, res.first, "Key valid — no free CLoD video model")
            }
        } else {
            classifyHttpTest(res.first, res.second)
        }
    }

    suspend fun testMagicHour(context: Context, apiKey: String): TestConnectionResult = withContext(Dispatchers.IO) {
        val key = apiKey.trim()
        if (key.isEmpty()) return@withContext TestConnectionResult(ProviderTestLabel.KEY_MISSING)
        if (!PersonalAiClient.hasInternetConnection(context)) {
            return@withContext TestConnectionResult(ProviderTestLabel.SERVER_BUSY, null, "No internet")
        }
        val res = httpGet(
            "$MAGIC_HOUR_BASE/estimate/video?tool=text-to-video&model=$MAGIC_HOUR_FREE_MODEL&resolution=480p&end_seconds=5",
            key
        )
        if (res.first == 402 || res.second.contains("plan_upgrade_required", ignoreCase = true)) {
            TestConnectionResult(ProviderTestLabel.SERVER_BUSY, 402, "Paid plan / credits required")
        } else {
            classifyHttpTest(res.first, res.second)
        }
    }

    private fun classifyHttpTest(statusCode: Int?, body: String): TestConnectionResult = when {
        statusCode in 200..299 -> TestConnectionResult(ProviderTestLabel.WORKING, statusCode)
        statusCode == 401 || statusCode == 403 -> TestConnectionResult(ProviderTestLabel.KEY_WRONG, statusCode, body.take(180))
        statusCode == 400 || statusCode == 404 || statusCode == 422 ->
            TestConnectionResult(ProviderTestLabel.WORKING, statusCode, body.take(120))
        else -> TestConnectionResult(ProviderTestLabel.SERVER_BUSY, statusCode, body.take(180))
    }

    // --- Real Async Video Generation (Submit -> Poll -> Download MP4) ---

    suspend fun generateWithAgnes(
        apiKey: String,
        prompt: String,
        requestSec: Int,
        ratio: VideoAspectRatio,
        firstFrameBytes: ByteArray?,
        outputFile: File,
        referenceImageBytes: List<ByteArray> = emptyList(),
        pollIntervalMs: Long = POLL_INTERVAL_MS,
        onProgress: ((String) -> Unit)? = null,
        onAttempt: (AiAttemptLog) -> Unit
    ): AiResult<File> = withContext(Dispatchers.IO) {
        val dataUri = firstFrameBytes?.takeIf { it.isNotEmpty() }?.let { encodeImageDataUri(it) }
        val refUris = if (dataUri == null) {
            referenceImageBytes.filter { it.isNotEmpty() }.take(5).map { encodeImageDataUri(it) }
        } else emptyList()
        val payload = buildAgnesCreatePayload(prompt, requestSec, ratio, dataUri, refUris)
        val modeName = payload.optString("mode", "text")
        val sanitizedBody = sanitizeJsonForDebugLog(payload)

        onProgress?.invoke("Sending request to Agnes ($modeName)...")
        val createRes = httpPostJsonWithNetworkRetry("$AGNES_BASE/videos", apiKey, payload)
        val code = createRes.first
        val body = createRes.second
        if (code !in 200..299) {
            onAttempt(
                AiAttemptLog(
                    task = "VIDEO_GEN",
                    provider = "Agnes",
                    model = AGNES_MODEL,
                    status = code?.toString() ?: "ERR",
                    errorSnippet = body,
                    mode = modeName,
                    requestBody = sanitizedBody
                )
            )
            return@withContext AiResult.Error(
                message = "Agnes ($AGNES_MODEL, mode=$modeName) HTTP ${code ?: "ERR"}: $body",
                statusCode = code,
                rawErrorBody = body,
                providerName = "Agnes",
                modelName = AGNES_MODEL
            )
        }
        val json = runCatching { JSONObject(body) }.getOrNull()
        val videoId = json?.optString("id").orEmpty().ifBlank { json?.optString("video_id").orEmpty() }
        if (videoId.isBlank()) {
            onAttempt(
                AiAttemptLog(
                    task = "VIDEO_GEN",
                    provider = "Agnes",
                    model = AGNES_MODEL,
                    status = "NO_ID",
                    errorSnippet = body,
                    mode = modeName,
                    requestBody = sanitizedBody
                )
            )
            return@withContext AiResult.Error(
                message = "Agnes ($AGNES_MODEL, mode=$modeName) missing task id: $body",
                statusCode = code,
                rawErrorBody = body,
                providerName = "Agnes",
                modelName = AGNES_MODEL
            )
        }

        val startMs = System.currentTimeMillis()
        val deadline = startMs + PROVIDER_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            val elapsedSec = ((System.currentTimeMillis() - startMs) / 1000L).toInt()
            onProgress?.invoke("Agnes generating video... ${elapsedSec}s")
            delay(pollIntervalMs)
            val pollUrl = "$AGNES_BASE/agnesapi?video_id=${URLEncoder.encode(videoId, "UTF-8")}&model_name=$AGNES_MODEL"
            val pollRes = httpGet(pollUrl, apiKey)
            val pollBody = pollRes.second
            val pollJson = runCatching { JSONObject(pollBody) }.getOrNull()
            val status = pollJson?.optString("status").orEmpty().lowercase()
            val directUrl = extractVideoUrl(pollJson)
            if (directUrl.isNotBlank() || status == "completed" || status == "succeeded" || status == "done") {
                onProgress?.invoke("Downloading MP4 from Agnes... 0%")
                val urlToDownload = directUrl.ifBlank { "$AGNES_BASE/videos/$videoId/content" }
                val ok = downloadFile(
                    url = urlToDownload,
                    bearerKey = if (urlToDownload.contains("/videos/")) apiKey else null,
                    dest = outputFile,
                    providerName = "Agnes",
                    modelName = AGNES_MODEL,
                    onProgress = onProgress
                )
                if (ok) {
                    onAttempt(
                        AiAttemptLog(
                            task = "VIDEO_GEN",
                            provider = "Agnes",
                            model = AGNES_MODEL,
                            status = "200",
                            extraInfo = "sec=$requestSec",
                            mode = modeName,
                            requestBody = sanitizedBody
                        )
                    )
                    return@withContext AiResult.Success(outputFile)
                }
                onAttempt(
                    AiAttemptLog(
                        task = "VIDEO_GEN",
                        provider = "Agnes",
                        model = AGNES_MODEL,
                        status = "DL_ERR",
                        errorSnippet = "Download failed from $urlToDownload | poll=$pollBody",
                        mode = modeName,
                        requestBody = sanitizedBody
                    )
                )
                return@withContext AiResult.Error(
                    message = "Agnes ($AGNES_MODEL) video download failed",
                    providerName = "Agnes",
                    modelName = AGNES_MODEL
                )
            }
            if (status == "failed" || status == "error" || status == "cancelled") {
                onAttempt(
                    AiAttemptLog(
                        task = "VIDEO_GEN",
                        provider = "Agnes",
                        model = AGNES_MODEL,
                        status = "FAIL",
                        errorSnippet = pollBody,
                        mode = modeName,
                        requestBody = sanitizedBody
                    )
                )
                return@withContext AiResult.Error(
                    message = "Agnes ($AGNES_MODEL, mode=$modeName) failed: $pollBody",
                    rawErrorBody = pollBody,
                    providerName = "Agnes",
                    modelName = AGNES_MODEL
                )
            }
        }
        onAttempt(
            AiAttemptLog(
                task = "VIDEO_GEN",
                provider = "Agnes",
                model = AGNES_MODEL,
                status = "TIMEOUT",
                errorSnippet = "Timed out after 10 minutes",
                mode = modeName,
                requestBody = sanitizedBody
            )
        )
        AiResult.Error("Agnes ($AGNES_MODEL) timed out after 10 minutes", providerName = "Agnes", modelName = AGNES_MODEL)
    }

    suspend fun generateWithBigModel(
        apiKey: String,
        prompt: String,
        ratio: VideoAspectRatio,
        firstFrameBytes: ByteArray?,
        outputFile: File,
        pollIntervalMs: Long = BIGMODEL_POLL_INTERVAL_MS,
        onProgress: ((String) -> Unit)? = null,
        onAttempt: (AiAttemptLog) -> Unit
    ): AiResult<File> = withContext(Dispatchers.IO) {
        val dataUri = firstFrameBytes?.takeIf { it.isNotEmpty() }?.let { encodeImageDataUri(it) }
        val modeName = if (dataUri != null) "image-to-video" else "text-to-video"
        val payload = buildBigModelCreatePayload(prompt, ratio, dataUri)
        val sanitizedBody = sanitizeJsonForDebugLog(payload)

        onProgress?.invoke("Sending request to BigModel...")
        val createRes = httpPostJsonWithNetworkRetry("$BIGMODEL_BASE/videos/generations", apiKey, payload)
        val code = createRes.first
        val body = createRes.second
        if (code !in 200..299) {
            onAttempt(
                AiAttemptLog(
                    task = "VIDEO_GEN",
                    provider = "BigModel",
                    model = BIGMODEL_MODEL,
                    status = code?.toString() ?: "ERR",
                    errorSnippet = body,
                    mode = modeName,
                    requestBody = sanitizedBody
                )
            )
            return@withContext AiResult.Error(
                message = "BigModel ($BIGMODEL_MODEL) HTTP ${code ?: "ERR"}: $body",
                statusCode = code,
                rawErrorBody = body,
                providerName = "BigModel",
                modelName = BIGMODEL_MODEL
            )
        }

        val json = runCatching { JSONObject(body) }.getOrNull()
        val taskId = json?.optString("id").orEmpty()
        if (taskId.isBlank()) {
            onAttempt(
                AiAttemptLog(
                    task = "VIDEO_GEN",
                    provider = "BigModel",
                    model = BIGMODEL_MODEL,
                    status = "NO_ID",
                    errorSnippet = body,
                    mode = modeName,
                    requestBody = sanitizedBody
                )
            )
            return@withContext AiResult.Error(
                message = "BigModel ($BIGMODEL_MODEL) missing task id: $body",
                statusCode = code,
                rawErrorBody = body,
                providerName = "BigModel",
                modelName = BIGMODEL_MODEL
            )
        }

        val startMs = System.currentTimeMillis()
        val deadline = startMs + PROVIDER_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            val elapsedSec = ((System.currentTimeMillis() - startMs) / 1000L).toInt()
            onProgress?.invoke("BigModel generating video... ${elapsedSec}s")
            delay(pollIntervalMs)
            val pollRes = httpGet("$BIGMODEL_BASE/async-result/${URLEncoder.encode(taskId, "UTF-8")}", apiKey)
            val pollBody = pollRes.second
            val pollJson = runCatching { JSONObject(pollBody) }.getOrNull()
            val status = pollJson?.optString("task_status").orEmpty().uppercase()
            if (status == "SUCCESS") {
                val videoUrl = extractBigModelVideoUrl(pollJson)
                if (videoUrl.isNotBlank()) {
                    onProgress?.invoke("Downloading MP4 from BigModel... 0%")
                    if (
                        downloadFile(
                            url = videoUrl,
                            bearerKey = null,
                            dest = outputFile,
                            providerName = "BigModel",
                            modelName = BIGMODEL_MODEL,
                            onProgress = onProgress
                        )
                    ) {
                        onAttempt(
                            AiAttemptLog(
                                task = "VIDEO_GEN",
                                provider = "BigModel",
                                model = BIGMODEL_MODEL,
                                status = "200",
                                extraInfo = "size=${bigModelSizeForRatio(ratio)}, fps=30",
                                mode = modeName,
                                requestBody = sanitizedBody
                            )
                        )
                        return@withContext AiResult.Success(outputFile)
                    }
                }
                onAttempt(
                    AiAttemptLog(
                        task = "VIDEO_GEN",
                        provider = "BigModel",
                        model = BIGMODEL_MODEL,
                        status = "DL_ERR",
                        errorSnippet = pollBody,
                        mode = modeName,
                        requestBody = sanitizedBody
                    )
                )
                return@withContext AiResult.Error(
                    message = "BigModel ($BIGMODEL_MODEL) download failed: $pollBody",
                    rawErrorBody = pollBody,
                    providerName = "BigModel",
                    modelName = BIGMODEL_MODEL
                )
            }
            if (status == "FAIL" || status == "FAILED") {
                onAttempt(
                    AiAttemptLog(
                        task = "VIDEO_GEN",
                        provider = "BigModel",
                        model = BIGMODEL_MODEL,
                        status = "FAIL",
                        errorSnippet = pollBody,
                        mode = modeName,
                        requestBody = sanitizedBody
                    )
                )
                return@withContext AiResult.Error(
                    message = "BigModel ($BIGMODEL_MODEL) failed: $pollBody",
                    rawErrorBody = pollBody,
                    providerName = "BigModel",
                    modelName = BIGMODEL_MODEL
                )
            }
        }
        onAttempt(
            AiAttemptLog(
                task = "VIDEO_GEN",
                provider = "BigModel",
                model = BIGMODEL_MODEL,
                status = "TIMEOUT",
                errorSnippet = "Timed out after 10 minutes",
                mode = modeName,
                requestBody = sanitizedBody
            )
        )
        AiResult.Error("BigModel ($BIGMODEL_MODEL) timed out after 10 minutes", providerName = "BigModel", modelName = BIGMODEL_MODEL)
    }

    suspend fun generateWithClod(
        apiKey: String,
        prompt: String,
        requestSec: Int,
        ratio: VideoAspectRatio,
        firstFrameBytes: ByteArray?,
        outputFile: File,
        pollIntervalMs: Long = POLL_INTERVAL_MS,
        onProgress: ((String) -> Unit)? = null,
        onAttempt: (AiAttemptLog) -> Unit
    ): AiResult<File> = withContext(Dispatchers.IO) {
        val modeName = if (firstFrameBytes != null && firstFrameBytes.isNotEmpty()) "image-to-video" else "text-to-video"
        // Discover ONLY a verified FREE (price == 0) video model on the user's CLoD account
        val modelsRes = httpGet("$CLOD_BASE/models", apiKey)
        if (modelsRes.first !in 200..299) {
            onAttempt(
                AiAttemptLog(
                    task = "VIDEO_GEN",
                    provider = "CLoD",
                    model = "models-lookup",
                    status = modelsRes.first?.toString() ?: "ERR",
                    errorSnippet = modelsRes.second,
                    mode = modeName
                )
            )
            return@withContext AiResult.Error(
                message = "CLoD models lookup HTTP ${modelsRes.first ?: "ERR"}: ${modelsRes.second}",
                statusCode = modelsRes.first,
                rawErrorBody = modelsRes.second,
                providerName = "CLoD",
                modelName = "models-lookup"
            )
        }
        val selectedModel = pickClodVideoModel(modelsRes.second)
        if (selectedModel.isNullOrBlank()) {
            val msg = "no free CLoD video model"
            onAttempt(
                AiAttemptLog(
                    task = "VIDEO_GEN",
                    provider = "CLoD",
                    model = "none",
                    status = "SKIP",
                    errorSnippet = msg,
                    mode = modeName
                )
            )
            return@withContext AiResult.Error(
                message = "CLoD: $msg",
                rawErrorBody = msg,
                providerName = "CLoD",
                modelName = "none"
            )
        }

        val dataUri = firstFrameBytes?.takeIf { it.isNotEmpty() }?.let { encodeImageDataUri(it) }
        val payload = buildClodCreatePayload(prompt, requestSec, ratio, dataUri, selectedModel)
        val sanitizedBody = sanitizeJsonForDebugLog(payload)

        onProgress?.invoke("Sending request to CLoD ($selectedModel)...")
        val createRes = httpPostJsonWithNetworkRetry("$CLOD_BASE/videos", apiKey, payload)
        val code = createRes.first
        val body = createRes.second
        if (code !in 200..299) {
            onAttempt(
                AiAttemptLog(
                    task = "VIDEO_GEN",
                    provider = "CLoD",
                    model = selectedModel,
                    status = code?.toString() ?: "ERR",
                    errorSnippet = body,
                    mode = modeName,
                    requestBody = sanitizedBody
                )
            )
            return@withContext AiResult.Error(
                message = "CLoD ($selectedModel) HTTP ${code ?: "ERR"}: $body",
                statusCode = code,
                rawErrorBody = body,
                providerName = "CLoD",
                modelName = selectedModel
            )
        }
        val json = runCatching { JSONObject(body) }.getOrNull()
        val jobId = json?.optString("id").orEmpty()
        if (jobId.isBlank()) {
            onAttempt(
                AiAttemptLog(
                    task = "VIDEO_GEN",
                    provider = "CLoD",
                    model = selectedModel,
                    status = "NO_ID",
                    errorSnippet = body,
                    mode = modeName,
                    requestBody = sanitizedBody
                )
            )
            return@withContext AiResult.Error(
                message = "CLoD ($selectedModel) missing job id: $body",
                statusCode = code,
                rawErrorBody = body,
                providerName = "CLoD",
                modelName = selectedModel
            )
        }
        val startMs = System.currentTimeMillis()
        val deadline = startMs + PROVIDER_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            val elapsedSec = ((System.currentTimeMillis() - startMs) / 1000L).toInt()
            onProgress?.invoke("CLoD generating video... ${elapsedSec}s")
            delay(pollIntervalMs)
            val pollRes = httpGet("$CLOD_BASE/videos/$jobId", apiKey)
            val pollJson = runCatching { JSONObject(pollRes.second) }.getOrNull()
            val status = pollJson?.optString("status").orEmpty().lowercase()
            if (status == "completed" || status == "succeeded") {
                onProgress?.invoke("Downloading MP4 from CLoD... 0%")
                val dlUrl = pollJson?.optString("download_url").orEmpty()
                    .ifBlank { extractVideoUrl(pollJson) }
                    .ifBlank { "$CLOD_BASE/videos/$jobId/content" }
                val auth = if (dlUrl.endsWith("/content")) apiKey else null
                if (
                    downloadFile(
                        url = dlUrl,
                        bearerKey = auth,
                        dest = outputFile,
                        providerName = "CLoD",
                        modelName = selectedModel,
                        onProgress = onProgress
                    )
                ) {
                    onAttempt(
                        AiAttemptLog(
                            task = "VIDEO_GEN",
                            provider = "CLoD",
                            model = selectedModel,
                            status = "200",
                            extraInfo = "sec=$requestSec",
                            mode = modeName,
                            requestBody = sanitizedBody
                        )
                    )
                    return@withContext AiResult.Success(outputFile)
                }
                onAttempt(
                    AiAttemptLog(
                        task = "VIDEO_GEN",
                        provider = "CLoD",
                        model = selectedModel,
                        status = "DL_ERR",
                        errorSnippet = "Download failed: ${pollRes.second}",
                        mode = modeName,
                        requestBody = sanitizedBody
                    )
                )
                return@withContext AiResult.Error(
                    message = "CLoD ($selectedModel) video download failed",
                    providerName = "CLoD",
                    modelName = selectedModel
                )
            }
            if (status == "failed" || status == "cancelled" || status == "error") {
                onAttempt(
                    AiAttemptLog(
                        task = "VIDEO_GEN",
                        provider = "CLoD",
                        model = selectedModel,
                        status = "FAIL",
                        errorSnippet = pollRes.second,
                        mode = modeName,
                        requestBody = sanitizedBody
                    )
                )
                return@withContext AiResult.Error(
                    message = "CLoD ($selectedModel) failed: ${pollRes.second}",
                    rawErrorBody = pollRes.second,
                    providerName = "CLoD",
                    modelName = selectedModel
                )
            }
        }
        onAttempt(
            AiAttemptLog(
                task = "VIDEO_GEN",
                provider = "CLoD",
                model = selectedModel,
                status = "TIMEOUT",
                errorSnippet = "Timed out after 10 minutes",
                mode = modeName,
                requestBody = sanitizedBody
            )
        )
        AiResult.Error("CLoD ($selectedModel) timed out after 10 minutes", providerName = "CLoD", modelName = selectedModel)
    }

    suspend fun generateWithMagicHour(
        apiKey: String,
        prompt: String,
        requestSec: Int,
        ratio: VideoAspectRatio,
        firstFrameBytes: ByteArray?,
        outputFile: File,
        onProgress: ((String) -> Unit)? = null,
        onAttempt: (AiAttemptLog) -> Unit
    ): AiResult<File> = withContext(Dispatchers.IO) {
        val imageBytes = firstFrameBytes?.takeIf { it.isNotEmpty() }
        val isI2v = imageBytes != null
        val modeName = if (isI2v) "image-to-video" else "text-to-video"
        // Use free-tier ltx-2.5 only — never call or retry paid kling-3.0 (402 plan_upgrade_required)
        val modelName = MAGIC_HOUR_FREE_MODEL
        val resolution = "480p"

        // Pre-flight check on free tier; skip immediately on 402 plan_upgrade_required
        val estimateTool = if (isI2v) "image-to-video" else "text-to-video"
        val estimateRes = httpGet(
            "$MAGIC_HOUR_BASE/estimate/video?tool=$estimateTool&model=$modelName&resolution=$resolution&end_seconds=$requestSec",
            apiKey
        )
        if (estimateRes.first == 402 || estimateRes.second.contains("plan_upgrade_required", ignoreCase = true)) {
            val msg = "MagicHour ($modelName) skipped: requires paid plan or credits (HTTP ${estimateRes.first ?: 402}): ${estimateRes.second}"
            onAttempt(
                AiAttemptLog(
                    task = "VIDEO_GEN",
                    provider = "MagicHour",
                    model = modelName,
                    status = "402",
                    errorSnippet = estimateRes.second.ifBlank { msg },
                    mode = modeName
                )
            )
            return@withContext AiResult.Error(
                message = msg,
                statusCode = 402,
                rawErrorBody = estimateRes.second,
                providerName = "MagicHour",
                modelName = modelName
            )
        }

        // Upload image bytes to get a real file_path (never send base64 data URIs)
        var uploadedFilePath: String? = null
        if (imageBytes != null) {
            onProgress?.invoke("Uploading image to Magic Hour...")
            val resizedJpeg = CloudflareAiClient.resizeImageToMaxSide(imageBytes, maxSide = 1024, quality = 85)
            val uploadReqPayload = buildMagicHourUploadUrlRequest("jpg")
            val uploadUrlRes = httpPostJsonWithNetworkRetry("$MAGIC_HOUR_BASE/files/upload-urls", apiKey, uploadReqPayload)
            if (uploadUrlRes.first !in 200..299) {
                onAttempt(
                    AiAttemptLog(
                        task = "VIDEO_GEN",
                        provider = "MagicHour",
                        model = modelName,
                        status = uploadUrlRes.first?.toString() ?: "ERR",
                        errorSnippet = uploadUrlRes.second,
                        mode = modeName,
                        requestBody = sanitizeJsonForDebugLog(uploadReqPayload)
                    )
                )
                return@withContext AiResult.Error(
                    message = "MagicHour ($modelName) upload-url HTTP ${uploadUrlRes.first ?: "ERR"}: ${uploadUrlRes.second}",
                    statusCode = uploadUrlRes.first,
                    rawErrorBody = uploadUrlRes.second,
                    providerName = "MagicHour",
                    modelName = modelName
                )
            }
            val parsedUpload = parseMagicHourUploadUrlResponse(uploadUrlRes.second)
            if (parsedUpload == null) {
                onAttempt(
                    AiAttemptLog(
                        task = "VIDEO_GEN",
                        provider = "MagicHour",
                        model = modelName,
                        status = "BAD_RESP",
                        errorSnippet = uploadUrlRes.second,
                        mode = modeName
                    )
                )
                return@withContext AiResult.Error(
                    message = "MagicHour ($modelName) invalid upload-url response: ${uploadUrlRes.second}",
                    rawErrorBody = uploadUrlRes.second,
                    providerName = "MagicHour",
                    modelName = modelName
                )
            }
            val (presignedPutUrl, filePath) = parsedUpload
            val putRes = httpPutBinary(presignedPutUrl, resizedJpeg, "image/jpeg")
            if (putRes.first !in 200..299) {
                onAttempt(
                    AiAttemptLog(
                        task = "VIDEO_GEN",
                        provider = "MagicHour",
                        model = modelName,
                        status = putRes.first?.toString() ?: "ERR",
                        errorSnippet = putRes.second,
                        mode = modeName
                    )
                )
                return@withContext AiResult.Error(
                    message = "MagicHour ($modelName) image upload PUT HTTP ${putRes.first ?: "ERR"}: ${putRes.second}",
                    statusCode = putRes.first,
                    rawErrorBody = putRes.second,
                    providerName = "MagicHour",
                    modelName = modelName
                )
            }
            uploadedFilePath = filePath
        }

        val endpoint = if (isI2v) "$MAGIC_HOUR_BASE/image-to-video" else "$MAGIC_HOUR_BASE/text-to-video"
        val payload = buildMagicHourCreatePayload(prompt, requestSec, ratio, uploadedFilePath, resolution, modelName)
        val sanitizedBody = sanitizeJsonForDebugLog(payload)

        onProgress?.invoke("Sending request to Magic Hour...")
        val createRes = httpPostJson(endpoint, apiKey, payload)
        val code = createRes.first
        val body = createRes.second
        if (code == 402 || body.contains("plan_upgrade_required", ignoreCase = true)) {
            onAttempt(
                AiAttemptLog(
                    task = "VIDEO_GEN",
                    provider = "MagicHour",
                    model = modelName,
                    status = code?.toString() ?: "402",
                    errorSnippet = body,
                    mode = modeName,
                    requestBody = sanitizedBody
                )
            )
            return@withContext AiResult.Error(
                message = "MagicHour ($modelName) skipped — paid plan required (HTTP ${code ?: 402}): $body",
                statusCode = code ?: 402,
                rawErrorBody = body,
                providerName = "MagicHour",
                modelName = modelName
            )
        }
        if (code !in 200..299) {
            onAttempt(
                AiAttemptLog(
                    task = "VIDEO_GEN",
                    provider = "MagicHour",
                    model = modelName,
                    status = code?.toString() ?: "ERR",
                    errorSnippet = body,
                    mode = modeName,
                    requestBody = sanitizedBody
                )
            )
            return@withContext AiResult.Error(
                message = "MagicHour ($modelName) HTTP ${code ?: "ERR"}: $body",
                statusCode = code,
                rawErrorBody = body,
                providerName = "MagicHour",
                modelName = modelName
            )
        }
        val json = runCatching { JSONObject(body) }.getOrNull()
        val projectId = json?.optString("id").orEmpty()
        if (projectId.isBlank()) {
            onAttempt(
                AiAttemptLog(
                    task = "VIDEO_GEN",
                    provider = "MagicHour",
                    model = modelName,
                    status = "NO_ID",
                    errorSnippet = body,
                    mode = modeName,
                    requestBody = sanitizedBody
                )
            )
            return@withContext AiResult.Error(
                message = "MagicHour ($modelName) missing project id: $body",
                statusCode = code,
                rawErrorBody = body,
                providerName = "MagicHour",
                modelName = modelName
            )
        }
        val startMs = System.currentTimeMillis()
        val deadline = startMs + MAGIC_HOUR_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            val elapsedSec = ((System.currentTimeMillis() - startMs) / 1000L).toInt()
            onProgress?.invoke("Magic Hour generating video... ${elapsedSec}s")
            delay(POLL_INTERVAL_MS)
            val pollRes = httpGet("$MAGIC_HOUR_BASE/video-projects/$projectId", apiKey)
            val pollJson = runCatching { JSONObject(pollRes.second) }.getOrNull()
            val status = pollJson?.optString("status").orEmpty().lowercase()
            if (status == "complete" || status == "completed") {
                onProgress?.invoke("Downloading MP4 from Magic Hour... 0%")
                val dlUrl = extractMagicHourDownloadUrl(pollJson)
                if (
                    dlUrl.isNotBlank() && downloadFile(
                        url = dlUrl,
                        bearerKey = null,
                        dest = outputFile,
                        providerName = "Magic Hour",
                        modelName = modelName,
                        onProgress = onProgress
                    )
                ) {
                    onAttempt(
                        AiAttemptLog(
                            task = "VIDEO_GEN",
                            provider = "MagicHour",
                            model = modelName,
                            status = "200",
                            extraInfo = "sec=$requestSec, res=$resolution",
                            mode = modeName,
                            requestBody = sanitizedBody
                        )
                    )
                    return@withContext AiResult.Success(outputFile)
                }
                onAttempt(
                    AiAttemptLog(
                        task = "VIDEO_GEN",
                        provider = "MagicHour",
                        model = modelName,
                        status = "DL_ERR",
                        errorSnippet = pollRes.second,
                        mode = modeName,
                        requestBody = sanitizedBody
                    )
                )
                return@withContext AiResult.Error(
                    message = "MagicHour ($modelName) video download failed",
                    providerName = "MagicHour",
                    modelName = modelName
                )
            }
            if (status == "error" || status == "failed" || status == "canceled") {
                onAttempt(
                    AiAttemptLog(
                        task = "VIDEO_GEN",
                        provider = "MagicHour",
                        model = modelName,
                        status = "FAIL",
                        errorSnippet = pollRes.second,
                        mode = modeName,
                        requestBody = sanitizedBody
                    )
                )
                return@withContext AiResult.Error(
                    message = "MagicHour ($modelName) failed: ${pollRes.second}",
                    rawErrorBody = pollRes.second,
                    providerName = "MagicHour",
                    modelName = modelName
                )
            }
        }
        onAttempt(
            AiAttemptLog(
                task = "VIDEO_GEN",
                provider = "MagicHour",
                model = modelName,
                status = "TIMEOUT",
                errorSnippet = "Timed out after 3 minutes",
                mode = modeName,
                requestBody = sanitizedBody
            )
        )
        AiResult.Error("MagicHour ($modelName) timed out after 3 minutes", providerName = "MagicHour", modelName = modelName)
    }

    private fun extractVideoUrl(json: JSONObject?): String {
        if (json == null) return ""
        for (k in listOf("video_url", "download_url", "url", "output_url")) {
            val v = json.optString(k, "")
            if (v.startsWith("http")) return v
        }
        val data = json.optJSONObject("data")
        if (data != null) {
            val nested = extractVideoUrl(data)
            if (nested.isNotBlank()) return nested
        }
        val outputs = json.optJSONArray("outputs")
        if (outputs != null && outputs.length() > 0) {
            val first = outputs.optString(0, "")
            if (first.startsWith("http")) return first
        }
        return ""
    }

    private fun extractBigModelVideoUrl(json: JSONObject?): String {
        if (json == null) return ""
        val results = json.optJSONArray("video_result")
        if (results != null && results.length() > 0) {
            val url = results.optJSONObject(0)?.optString("url").orEmpty()
            if (url.startsWith("http")) return url
        }
        return extractVideoUrl(json)
    }

    private fun extractMagicHourDownloadUrl(json: JSONObject?): String {
        if (json == null) return ""
        val downloads = json.optJSONArray("downloads")
        if (downloads != null && downloads.length() > 0) {
            val first = downloads.optJSONObject(0)
            val url = first?.optString("url").orEmpty()
            if (url.startsWith("http")) return url
        }
        return extractVideoUrl(json)
    }

    private fun encodeImageDataUri(bytes: ByteArray): String {
        val resized = CloudflareAiClient.resizeImageToMaxSide(bytes, maxSide = 1024, quality = 85)
        return "data:image/jpeg;base64,${Base64.encodeToString(resized, Base64.NO_WRAP)}"
    }

    private suspend fun httpPostJsonWithNetworkRetry(
        url: String,
        bearerKey: String,
        payload: JSONObject
    ): Pair<Int?, String> {
        val first = httpPostJson(url, bearerKey, payload)
        val isTempNetwork = first.first == null || first.first == 502 || first.first == 504
        return if (isTempNetwork) {
            delay(1_500L)
            httpPostJson(url, bearerKey, payload)
        } else {
            first
        }
    }

    private fun httpPostJson(url: String, bearerKey: String, payload: JSONObject): Pair<Int?, String> {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                doOutput = true
                setRequestProperty("Authorization", "Bearer $bearerKey")
                setRequestProperty("Content-Type", "application/json")
            }
            conn.outputStream.use { out ->
                out.write(payload.toString().toByteArray(Charsets.UTF_8))
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            code to body
        } catch (e: SocketTimeoutException) {
            null to "timeout: ${e.message}"
        } catch (e: IOException) {
            null to "network: ${e.message}"
        } catch (t: Throwable) {
            null to (t.message ?: "error")
        } finally {
            conn?.disconnect()
        }
    }

    private fun httpPutBinary(url: String, bytes: ByteArray, contentType: String): Pair<Int?, String> {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "PUT"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = 60_000
                doOutput = true
                setFixedLengthStreamingMode(bytes.size)
                setRequestProperty("Content-Type", contentType)
            }
            conn.outputStream.use { out ->
                out.write(bytes)
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            code to body
        } catch (e: SocketTimeoutException) {
            null to "timeout: ${e.message}"
        } catch (e: IOException) {
            null to "network: ${e.message}"
        } catch (t: Throwable) {
            null to (t.message ?: "error")
        } finally {
            conn?.disconnect()
        }
    }

    private fun httpGet(url: String, bearerKey: String): Pair<Int?, String> {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("Authorization", "Bearer $bearerKey")
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            code to body
        } catch (e: SocketTimeoutException) {
            null to "timeout: ${e.message}"
        } catch (e: IOException) {
            null to "network: ${e.message}"
        } catch (t: Throwable) {
            null to (t.message ?: "error")
        } finally {
            conn?.disconnect()
        }
    }

    private const val PREFS_PENDING_DOWNLOAD = "salman_pending_video_downloads"
    private const val KEY_PENDING_JSON = "pending_download_json"
    private const val KEY_URL_HISTORY_JSON = "video_url_history_json"
    private const val MAX_DOWNLOAD_RETRIES = 3

    @Volatile
    private var appContextRef: Context? = null

    fun setHistoryContext(context: Context) {
        appContextRef = context.applicationContext
    }

    fun savePendingDownload(context: Context?, url: String, providerName: String, modelName: String, outputPath: String) {
        val ctx = context ?: appContextRef ?: return
        if (url.isBlank()) return
        runCatching {
            val prefs = ctx.getSharedPreferences(PREFS_PENDING_DOWNLOAD, Context.MODE_PRIVATE)
            val entry = JSONObject().apply {
                put("url", url)
                put("providerName", providerName)
                put("modelName", modelName)
                put("outputPath", outputPath)
                put("createdAt", System.currentTimeMillis())
            }
            // Keep both active pending download and a 15-item URL history so finished URLs are never lost
            val historyArr = runCatching { JSONArray(prefs.getString(KEY_URL_HISTORY_JSON, "[]")) }
                .getOrElse { JSONArray() }
            val next = JSONArray().put(entry)
            for (i in 0 until minOf(historyArr.length(), 14)) {
                val obj = historyArr.optJSONObject(i) ?: continue
                if (obj.optString("url") != url) next.put(obj)
            }
            prefs.edit()
                .putString(KEY_PENDING_JSON, entry.toString())
                .putString(KEY_URL_HISTORY_JSON, next.toString())
                .apply()
        }
    }

    fun getPendingDownload(context: Context? = null): PendingVideoDownload? {
        val ctx = context ?: appContextRef ?: return null
        return runCatching {
            val raw = ctx.getSharedPreferences(PREFS_PENDING_DOWNLOAD, Context.MODE_PRIVATE)
                .getString(KEY_PENDING_JSON, null) ?: return@runCatching null
            val obj = JSONObject(raw)
            val url = obj.optString("url").trim()
            if (url.isEmpty()) return@runCatching null
            PendingVideoDownload(
                url = url,
                providerName = obj.optString("providerName", "Video"),
                modelName = obj.optString("modelName", ""),
                outputPath = obj.optString("outputPath", ""),
                createdAt = obj.optLong("createdAt", 0L)
            )
        }.getOrNull()
    }

    fun clearPendingDownload(context: Context? = null) {
        val ctx = context ?: appContextRef ?: return
        runCatching {
            ctx.getSharedPreferences(PREFS_PENDING_DOWNLOAD, Context.MODE_PRIVATE)
                .edit()
                .remove(KEY_PENDING_JSON)
                .apply()
        }
    }

    suspend fun resumePendingDownload(
        context: Context,
        pending: PendingVideoDownload,
        bearerKey: String? = null,
        onProgress: ((String) -> Unit)? = null
    ): AiResult<File> = withContext(Dispatchers.IO) {
        setHistoryContext(context)
        val outFile = if (pending.outputPath.isNotBlank()) {
            File(pending.outputPath)
        } else {
            File(context.cacheDir, "resumed_${System.currentTimeMillis()}.mp4")
        }
        val ok = downloadFile(
            url = pending.url,
            bearerKey = bearerKey,
            dest = outFile,
            providerName = pending.providerName,
            modelName = pending.modelName,
            onProgress = onProgress
        )
        if (ok && outFile.exists() && outFile.length() > 1024L) {
            AiResult.Success(outFile)
        } else {
            AiResult.Error("Download could not finish after $MAX_DOWNLOAD_RETRIES tries. Tap Resume to retry.")
        }
    }

    internal fun formatDownloadProgress(providerName: String, downloadedBytes: Long, totalBytes: Long): String {
        val dlMb = downloadedBytes / (1024.0 * 1024.0)
        return if (totalBytes > 0L) {
            val totalMb = totalBytes / (1024.0 * 1024.0)
            val pct = ((downloadedBytes * 100.0) / totalBytes).toInt().coerceIn(0, 100)
            "Downloading MP4 from $providerName... $pct% (${String.format(java.util.Locale.US, "%.1f", dlMb)} / ${String.format(java.util.Locale.US, "%.1f", totalMb)} MB)"
        } else {
            "Downloading MP4 from $providerName... ${String.format(java.util.Locale.US, "%.1f", dlMb)} MB"
        }
    }

    private suspend fun downloadFile(
        url: String,
        bearerKey: String?,
        dest: File,
        providerName: String = "Video",
        modelName: String = "",
        onProgress: ((String) -> Unit)? = null
    ): Boolean {
        savePendingDownload(appContextRef, url, providerName, modelName, dest.absolutePath)
        dest.parentFile?.mkdirs()
        val partFile = File(dest.parentFile, "${dest.name}.part")

        for (attempt in 1..MAX_DOWNLOAD_RETRIES) {
            var conn: HttpURLConnection? = null
            try {
                val existingBytes = if (partFile.exists()) partFile.length() else 0L
                conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 15_000
                    readTimeout = 45_000
                    instanceFollowRedirects = true
                    if (!bearerKey.isNullOrBlank()) {
                        setRequestProperty("Authorization", "Bearer $bearerKey")
                    }
                    if (existingBytes > 0L) {
                        setRequestProperty("Range", "bytes=$existingBytes-")
                    }
                }
                val code = conn.responseCode
                if (code !in 200..299 && code != 206) {
                    if (code == 416 && partFile.exists() && partFile.length() > 1024L) {
                        partFile.renameTo(dest)
                        clearPendingDownload(appContextRef)
                        return dest.exists() && dest.length() > 1024L
                    }
                    Log.w(TAG, "MP4 download HTTP $code (attempt $attempt/$MAX_DOWNLOAD_RETRIES) from $providerName")
                    if (attempt < MAX_DOWNLOAD_RETRIES) {
                        onProgress?.invoke("Retrying download ($attempt/$MAX_DOWNLOAD_RETRIES) from $providerName...")
                        delay(2_000L)
                        continue
                    }
                    return false
                }

                val isResumed = (code == 206 && existingBytes > 0L)
                val baseOffset = if (isResumed) existingBytes else 0L
                val contentLength = conn.contentLengthLong.takeIf { it > 0L } ?: -1L
                val totalBytes = if (contentLength > 0L) baseOffset + contentLength else -1L
                var downloaded = baseOffset
                var lastEmitMs = 0L

                conn.inputStream.buffered(16 * 1024).use { input ->
                    java.io.FileOutputStream(partFile, isResumed).buffered(16 * 1024).use { output ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            downloaded += read
                            val now = System.currentTimeMillis()
                            if (now - lastEmitMs >= 250L) {
                                lastEmitMs = now
                                onProgress?.invoke(formatDownloadProgress(providerName, downloaded, totalBytes))
                            }
                        }
                        output.flush()
                    }
                }
                if (partFile.exists() && partFile.length() > 1024L) {
                    if (dest.exists()) dest.delete()
                    val renamed = partFile.renameTo(dest)
                    if (!renamed) {
                        partFile.copyTo(dest, overwrite = true)
                        partFile.delete()
                    }
                    onProgress?.invoke(formatDownloadProgress(providerName, dest.length(), dest.length()))
                    clearPendingDownload(appContextRef)
                    return true
                }
            } catch (t: Throwable) {
                Log.w(TAG, "MP4 download error (attempt $attempt/$MAX_DOWNLOAD_RETRIES) from $providerName: ${t.message}")
                if (attempt < MAX_DOWNLOAD_RETRIES) {
                    onProgress?.invoke("Download interrupted — retrying ($attempt/$MAX_DOWNLOAD_RETRIES)...")
                    delay(2_000L)
                }
            } finally {
                conn?.disconnect()
            }
        }
        return false
    }
}

data class PendingVideoDownload(
    val url: String,
    val providerName: String,
    val modelName: String,
    val outputPath: String,
    val createdAt: Long
)
