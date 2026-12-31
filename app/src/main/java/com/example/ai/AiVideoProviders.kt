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

/** Internal provider IDs — logged in Debug Mode / Logcat. */
internal enum class VideoProviderId(val internalName: String, val modelLabel: String) {
    AGNES("Agnes", "agnes-video-2.5-flash"),
    CLOD("CLoD", "auto-video"),
    MAGIC_HOUR("MagicHour", "kling-3.0")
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
    private const val POLL_INTERVAL_MS = 4_000L
    const val PROVIDER_TIMEOUT_MS = 180_000L // 3 minutes

    const val AGNES_BASE = "https://apihub.agnes-ai.com/v1"
    const val AGNES_MODEL = "agnes-video-2.5-flash"
    const val CLOD_BASE = "https://api.clod.io/v1"
    const val MAGIC_HOUR_BASE = "https://api.magichour.ai/v1"

    private val CLOD_PREFERRED_MODELS = listOf(
        "clod/minimax-h3",
        "minimax-h3",
        "wan/3.0",
        "clod/wan-3.0",
        "veo-3.1",
        "seedance-2.5",
        "kling-4.0"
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
        VideoProviderId.CLOD to VideoProviderCapability(
            minRequestSec = 3,
            maxRequestSec = 10,
            supportsTrimBelowMin = true,
            supportsImageToVideo = true,
            supports1080p = true,
            supportedRatios = VideoAspectRatio.entries.toSet()
        ),
        VideoProviderId.MAGIC_HOUR to VideoProviderCapability(
            minRequestSec = 3,
            maxRequestSec = 10,
            supportsTrimBelowMin = true,
            supportsImageToVideo = true,
            supports1080p = true,
            supportedRatios = VideoAspectRatio.entries.toSet()
        )
    )

    /**
     * Agnes Video 2.5 Flash payload.
     * Does NOT include forbidden "width", "height", or "reference_images" fields.
     * Uses "size": "720P", "aspect_ratio", "mode", string "seconds", and "images" array for I2V.
     */
    internal fun buildAgnesCreatePayload(
        prompt: String,
        requestSec: Int,
        ratio: VideoAspectRatio,
        firstFrameDataUri: String?
    ): JSONObject = JSONObject().apply {
        put("model", AGNES_MODEL)
        put("prompt", prompt)
        put("mode", if (!firstFrameDataUri.isNullOrBlank()) "image" else "text")
        put("seconds", requestSec.toString())
        put("size", "720P")
        put("aspect_ratio", ratio.label)
        if (!firstFrameDataUri.isNullOrBlank()) {
            put("images", JSONArray().put(firstFrameDataUri))
        }
    }

    /**
     * CLoD video payload using a validated video model ID discovered from the user's CLoD account.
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
     * Picks an existing video model ID from GET /v1/models JSON returned by the user's CLoD account.
     * Returns null if no supported video model exists (never falls back to shut-down "wan-2.1").
     */
    internal fun pickClodVideoModel(modelsJsonBody: String): String? {
        val json = runCatching { JSONObject(modelsJsonBody) }.getOrNull() ?: return null
        val data = json.optJSONArray("data") ?: return null
        val availableIds = mutableListOf<String>()
        for (i in 0 until data.length()) {
            val obj = data.optJSONObject(i) ?: continue
            val id = obj.optString("id").trim()
            if (id.isNotEmpty()) {
                availableIds.add(id)
            }
        }
        if (availableIds.isEmpty()) return null

        // 1. Prefer verified CLoD video model IDs in order
        for (preferred in CLOD_PREFERRED_MODELS) {
            availableIds.firstOrNull { it.equals(preferred, ignoreCase = true) }?.let { return it }
        }
        // 2. Otherwise pick any model whose id clearly indicates video generation
        val videoKeywords = listOf("video", "minimax-h3", "wan-3", "wan/3", "veo-3", "seedance", "kling", "hailuo")
        return availableIds.firstOrNull { id ->
            val lower = id.lowercase()
            !lower.contains("wan-2.1") && videoKeywords.any { lower.contains(it) }
        }
    }

    /**
     * Magic Hour payload.
     * For image-to-video, [uploadedImageFilePath] MUST be a real asset file_path or public URL
     * (never a data:image/...;base64 data URI, which Magic Hour rejects with HTTP 422).
     */
    internal fun buildMagicHourCreatePayload(
        prompt: String,
        requestSec: Int,
        ratio: VideoAspectRatio,
        uploadedImageFilePath: String?,
        resolution: String = "720p"
    ): JSONObject {
        val isI2v = !uploadedImageFilePath.isNullOrBlank()
        if (isI2v && uploadedImageFilePath!!.startsWith("data:", ignoreCase = true)) {
            throw IllegalArgumentException("Magic Hour does not accept base64 data URIs for image_file_path")
        }
        return JSONObject().apply {
            put("name", "Salman Studio Clip")
            put("end_seconds", requestSec)
            put("resolution", resolution)
            put("style", JSONObject().put("prompt", prompt))
            if (isI2v) {
                put("model", "kling-3.0")
                put("assets", JSONObject().put("image_file_path", uploadedImageFilePath))
            } else {
                put("model", "ltx-2.5")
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

    suspend fun testClod(context: Context, apiKey: String): TestConnectionResult = withContext(Dispatchers.IO) {
        val key = apiKey.trim()
        if (key.isEmpty()) return@withContext TestConnectionResult(ProviderTestLabel.KEY_MISSING)
        if (!PersonalAiClient.hasInternetConnection(context)) {
            return@withContext TestConnectionResult(ProviderTestLabel.SERVER_BUSY, null, "No internet")
        }
        val res = httpGet("$CLOD_BASE/models", key)
        if (res.first in 200..299) {
            val videoModel = pickClodVideoModel(res.second)
            if (videoModel != null) {
                TestConnectionResult(ProviderTestLabel.WORKING, res.first, "Video model: $videoModel")
            } else {
                TestConnectionResult(ProviderTestLabel.SERVER_BUSY, res.first, "No video model found on CLoD account")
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
        val res = httpGet("$MAGIC_HOUR_BASE/estimate/video?tool=text-to-video&model=ltx-2.5&resolution=720p&end_seconds=5", key)
        classifyHttpTest(res.first, res.second)
    }

    private fun classifyHttpTest(statusCode: Int?, body: String): TestConnectionResult = when {
        statusCode in 200..299 -> TestConnectionResult(ProviderTestLabel.WORKING, statusCode)
        statusCode == 401 || statusCode == 403 -> TestConnectionResult(ProviderTestLabel.KEY_WRONG, statusCode, body.take(180))
        statusCode == 400 || statusCode == 404 || statusCode == 422 ->
            TestConnectionResult(ProviderTestLabel.WORKING, statusCode, body.take(120))
        else -> TestConnectionResult(ProviderTestLabel.SERVER_BUSY, statusCode, body.take(180))
    }

    // --- Real Async Video Generation (Submit -> Poll up to 3m -> Download MP4) ---

    suspend fun generateWithAgnes(
        apiKey: String,
        prompt: String,
        requestSec: Int,
        ratio: VideoAspectRatio,
        firstFrameBytes: ByteArray?,
        outputFile: File,
        onAttempt: (AiAttemptLog) -> Unit
    ): AiResult<File> = withContext(Dispatchers.IO) {
        val dataUri = firstFrameBytes?.takeIf { it.isNotEmpty() }?.let { encodeImageDataUri(it) }
        val payload = buildAgnesCreatePayload(prompt, requestSec, ratio, dataUri)
        val createRes = httpPostJsonWithNetworkRetry("$AGNES_BASE/videos", apiKey, payload)
        val code = createRes.first
        val body = createRes.second
        if (code !in 200..299) {
            val snippet = body.take(300)
            onAttempt(AiAttemptLog("VIDEO_GEN", "Agnes", AGNES_MODEL, code?.toString() ?: "ERR", snippet))
            return@withContext AiResult.Error(
                message = "Agnes ($AGNES_MODEL) HTTP ${code ?: "ERR"}: $snippet",
                statusCode = code,
                rawErrorBody = snippet,
                providerName = "Agnes",
                modelName = AGNES_MODEL
            )
        }
        val json = runCatching { JSONObject(body) }.getOrNull()
        val videoId = json?.optString("id").orEmpty().ifBlank { json?.optString("video_id").orEmpty() }
        if (videoId.isBlank()) {
            val snippet = body.take(300)
            onAttempt(AiAttemptLog("VIDEO_GEN", "Agnes", AGNES_MODEL, "NO_ID", snippet))
            return@withContext AiResult.Error(
                message = "Agnes ($AGNES_MODEL) missing task id: $snippet",
                statusCode = code,
                rawErrorBody = snippet,
                providerName = "Agnes",
                modelName = AGNES_MODEL
            )
        }
        val deadline = System.currentTimeMillis() + PROVIDER_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            delay(POLL_INTERVAL_MS)
            val pollUrl = "$AGNES_BASE/agnesapi?video_id=${java.net.URLEncoder.encode(videoId, "UTF-8")}&model_name=$AGNES_MODEL"
            val pollRes = httpGet(pollUrl, apiKey)
            val pollBody = pollRes.second
            val pollJson = runCatching { JSONObject(pollBody) }.getOrNull()
            val status = pollJson?.optString("status").orEmpty().lowercase()
            val directUrl = extractVideoUrl(pollJson)
            if (directUrl.isNotBlank() || status == "completed" || status == "succeeded" || status == "done") {
                val urlToDownload = directUrl.ifBlank { "$AGNES_BASE/videos/$videoId/content" }
                val ok = downloadFile(urlToDownload, if (urlToDownload.contains("/videos/")) apiKey else null, outputFile)
                if (ok) {
                    onAttempt(AiAttemptLog("VIDEO_GEN", "Agnes", AGNES_MODEL, "200", extraInfo = "sec=$requestSec"))
                    return@withContext AiResult.Success(outputFile)
                }
                onAttempt(AiAttemptLog("VIDEO_GEN", "Agnes", AGNES_MODEL, "DL_ERR", "Download failed from $urlToDownload"))
                return@withContext AiResult.Error(
                    message = "Agnes ($AGNES_MODEL) video download failed",
                    providerName = "Agnes",
                    modelName = AGNES_MODEL
                )
            }
            if (status == "failed" || status == "error" || status == "cancelled") {
                val snippet = pollBody.take(300)
                onAttempt(AiAttemptLog("VIDEO_GEN", "Agnes", AGNES_MODEL, "FAIL", snippet))
                return@withContext AiResult.Error(
                    message = "Agnes ($AGNES_MODEL) failed: $snippet",
                    rawErrorBody = snippet,
                    providerName = "Agnes",
                    modelName = AGNES_MODEL
                )
            }
        }
        onAttempt(AiAttemptLog("VIDEO_GEN", "Agnes", AGNES_MODEL, "TIMEOUT", "3m timeout"))
        AiResult.Error("Agnes ($AGNES_MODEL) timed out after 3 minutes", providerName = "Agnes", modelName = AGNES_MODEL)
    }

    suspend fun generateWithClod(
        apiKey: String,
        prompt: String,
        requestSec: Int,
        ratio: VideoAspectRatio,
        firstFrameBytes: ByteArray?,
        outputFile: File,
        onAttempt: (AiAttemptLog) -> Unit
    ): AiResult<File> = withContext(Dispatchers.IO) {
        // Discover an actually available video model on the user's CLoD account first
        val modelsRes = httpGet("$CLOD_BASE/models", apiKey)
        if (modelsRes.first !in 200..299) {
            val snippet = modelsRes.second.take(300)
            onAttempt(AiAttemptLog("VIDEO_GEN", "CLoD", "models-lookup", modelsRes.first?.toString() ?: "ERR", snippet))
            return@withContext AiResult.Error(
                message = "CLoD models lookup HTTP ${modelsRes.first ?: "ERR"}: $snippet",
                statusCode = modelsRes.first,
                rawErrorBody = snippet,
                providerName = "CLoD",
                modelName = "models-lookup"
            )
        }
        val selectedModel = pickClodVideoModel(modelsRes.second)
        if (selectedModel.isNullOrBlank()) {
            val msg = "No supported video model found on your CLoD account"
            onAttempt(AiAttemptLog("VIDEO_GEN", "CLoD", "none", "NO_MODEL", msg))
            return@withContext AiResult.Error(
                message = "CLoD: $msg",
                rawErrorBody = msg,
                providerName = "CLoD",
                modelName = "none"
            )
        }

        val dataUri = firstFrameBytes?.takeIf { it.isNotEmpty() }?.let { encodeImageDataUri(it) }
        val payload = buildClodCreatePayload(prompt, requestSec, ratio, dataUri, selectedModel)
        val createRes = httpPostJsonWithNetworkRetry("$CLOD_BASE/videos", apiKey, payload)
        val code = createRes.first
        val body = createRes.second
        if (code !in 200..299) {
            val snippet = body.take(300)
            onAttempt(AiAttemptLog("VIDEO_GEN", "CLoD", selectedModel, code?.toString() ?: "ERR", snippet))
            return@withContext AiResult.Error(
                message = "CLoD ($selectedModel) HTTP ${code ?: "ERR"}: $snippet",
                statusCode = code,
                rawErrorBody = snippet,
                providerName = "CLoD",
                modelName = selectedModel
            )
        }
        val json = runCatching { JSONObject(body) }.getOrNull()
        val jobId = json?.optString("id").orEmpty()
        if (jobId.isBlank()) {
            val snippet = body.take(300)
            onAttempt(AiAttemptLog("VIDEO_GEN", "CLoD", selectedModel, "NO_ID", snippet))
            return@withContext AiResult.Error(
                message = "CLoD ($selectedModel) missing job id: $snippet",
                statusCode = code,
                rawErrorBody = snippet,
                providerName = "CLoD",
                modelName = selectedModel
            )
        }
        val deadline = System.currentTimeMillis() + PROVIDER_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            delay(POLL_INTERVAL_MS)
            val pollRes = httpGet("$CLOD_BASE/videos/$jobId", apiKey)
            val pollJson = runCatching { JSONObject(pollRes.second) }.getOrNull()
            val status = pollJson?.optString("status").orEmpty().lowercase()
            if (status == "completed" || status == "succeeded") {
                val dlUrl = pollJson?.optString("download_url").orEmpty()
                    .ifBlank { extractVideoUrl(pollJson) }
                    .ifBlank { "$CLOD_BASE/videos/$jobId/content" }
                val auth = if (dlUrl.endsWith("/content")) apiKey else null
                if (downloadFile(dlUrl, auth, outputFile)) {
                    onAttempt(AiAttemptLog("VIDEO_GEN", "CLoD", selectedModel, "200", extraInfo = "sec=$requestSec"))
                    return@withContext AiResult.Success(outputFile)
                }
                onAttempt(AiAttemptLog("VIDEO_GEN", "CLoD", selectedModel, "DL_ERR", "Download failed"))
                return@withContext AiResult.Error(
                    message = "CLoD ($selectedModel) video download failed",
                    providerName = "CLoD",
                    modelName = selectedModel
                )
            }
            if (status == "failed" || status == "cancelled" || status == "error") {
                val snippet = pollRes.second.take(300)
                onAttempt(AiAttemptLog("VIDEO_GEN", "CLoD", selectedModel, "FAIL", snippet))
                return@withContext AiResult.Error(
                    message = "CLoD ($selectedModel) failed: $snippet",
                    rawErrorBody = snippet,
                    providerName = "CLoD",
                    modelName = selectedModel
                )
            }
        }
        onAttempt(AiAttemptLog("VIDEO_GEN", "CLoD", selectedModel, "TIMEOUT", "3m timeout"))
        AiResult.Error("CLoD ($selectedModel) timed out after 3 minutes", providerName = "CLoD", modelName = selectedModel)
    }

    suspend fun generateWithMagicHour(
        apiKey: String,
        prompt: String,
        requestSec: Int,
        ratio: VideoAspectRatio,
        firstFrameBytes: ByteArray?,
        outputFile: File,
        onAttempt: (AiAttemptLog) -> Unit
    ): AiResult<File> = withContext(Dispatchers.IO) {
        val isI2v = firstFrameBytes != null && firstFrameBytes.isNotEmpty()
        val modelName = if (isI2v) "kling-3.0" else "ltx-2.5"

        // Step 1 & 2 for Image-to-Video: upload raw JPEG via /v1/files/upload-urls to get real file_path
        // (NEVER pass base64 data URIs to Magic Hour — it rejects them with HTTP 422).
        var uploadedFilePath: String? = null
        if (isI2v) {
            val resizedJpeg = CloudflareAiClient.resizeImageToMaxSide(firstFrameBytes!!, maxSide = 1024, quality = 85)
            val uploadReqPayload = buildMagicHourUploadUrlRequest("jpg")
            val uploadUrlRes = httpPostJsonWithNetworkRetry("$MAGIC_HOUR_BASE/files/upload-urls", apiKey, uploadReqPayload)
            if (uploadUrlRes.first !in 200..299) {
                val snippet = uploadUrlRes.second.take(300)
                onAttempt(AiAttemptLog("VIDEO_GEN", "MagicHour", "$modelName-upload", uploadUrlRes.first?.toString() ?: "ERR", snippet))
                return@withContext AiResult.Error(
                    message = "MagicHour ($modelName) upload-url HTTP ${uploadUrlRes.first ?: "ERR"}: $snippet",
                    statusCode = uploadUrlRes.first,
                    rawErrorBody = snippet,
                    providerName = "MagicHour",
                    modelName = modelName
                )
            }
            val parsedUpload = parseMagicHourUploadUrlResponse(uploadUrlRes.second)
            if (parsedUpload == null) {
                val snippet = uploadUrlRes.second.take(300)
                onAttempt(AiAttemptLog("VIDEO_GEN", "MagicHour", "$modelName-upload", "BAD_RESP", snippet))
                return@withContext AiResult.Error(
                    message = "MagicHour ($modelName) invalid upload-url response: $snippet",
                    rawErrorBody = snippet,
                    providerName = "MagicHour",
                    modelName = modelName
                )
            }
            val (presignedPutUrl, filePath) = parsedUpload
            val putRes = httpPutBinary(presignedPutUrl, resizedJpeg, "image/jpeg")
            if (putRes.first !in 200..299) {
                val snippet = putRes.second.take(300)
                onAttempt(AiAttemptLog("VIDEO_GEN", "MagicHour", "$modelName-put", putRes.first?.toString() ?: "ERR", snippet))
                return@withContext AiResult.Error(
                    message = "MagicHour ($modelName) image upload PUT HTTP ${putRes.first ?: "ERR"}: $snippet",
                    statusCode = putRes.first,
                    rawErrorBody = snippet,
                    providerName = "MagicHour",
                    modelName = modelName
                )
            }
            uploadedFilePath = filePath
        }

        val endpoint = if (isI2v) "$MAGIC_HOUR_BASE/image-to-video" else "$MAGIC_HOUR_BASE/text-to-video"
        val payload = buildMagicHourCreatePayload(prompt, requestSec, ratio, uploadedFilePath, "720p")
        val createRes = httpPostJsonWithNetworkRetry(endpoint, apiKey, payload)
        val code = createRes.first
        val body = createRes.second
        if (code !in 200..299) {
            val snippet = body.take(300)
            onAttempt(AiAttemptLog("VIDEO_GEN", "MagicHour", modelName, code?.toString() ?: "ERR", snippet))
            return@withContext AiResult.Error(
                message = "MagicHour ($modelName) HTTP ${code ?: "ERR"}: $snippet",
                statusCode = code,
                rawErrorBody = snippet,
                providerName = "MagicHour",
                modelName = modelName
            )
        }
        val json = runCatching { JSONObject(body) }.getOrNull()
        val projectId = json?.optString("id").orEmpty()
        if (projectId.isBlank()) {
            val snippet = body.take(300)
            onAttempt(AiAttemptLog("VIDEO_GEN", "MagicHour", modelName, "NO_ID", snippet))
            return@withContext AiResult.Error(
                message = "MagicHour ($modelName) missing project id: $snippet",
                statusCode = code,
                rawErrorBody = snippet,
                providerName = "MagicHour",
                modelName = modelName
            )
        }
        val deadline = System.currentTimeMillis() + PROVIDER_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            delay(POLL_INTERVAL_MS)
            val pollRes = httpGet("$MAGIC_HOUR_BASE/video-projects/$projectId", apiKey)
            val pollJson = runCatching { JSONObject(pollRes.second) }.getOrNull()
            val status = pollJson?.optString("status").orEmpty().lowercase()
            if (status == "complete" || status == "completed") {
                val dlUrl = extractMagicHourDownloadUrl(pollJson)
                if (dlUrl.isNotBlank() && downloadFile(dlUrl, null, outputFile)) {
                    onAttempt(AiAttemptLog("VIDEO_GEN", "MagicHour", modelName, "200", extraInfo = "sec=$requestSec"))
                    return@withContext AiResult.Success(outputFile)
                }
                onAttempt(AiAttemptLog("VIDEO_GEN", "MagicHour", modelName, "DL_ERR", "Download failed"))
                return@withContext AiResult.Error(
                    message = "MagicHour ($modelName) video download failed",
                    providerName = "MagicHour",
                    modelName = modelName
                )
            }
            if (status == "error" || status == "failed" || status == "canceled") {
                val snippet = pollRes.second.take(300)
                onAttempt(AiAttemptLog("VIDEO_GEN", "MagicHour", modelName, "FAIL", snippet))
                return@withContext AiResult.Error(
                    message = "MagicHour ($modelName) failed: $snippet",
                    rawErrorBody = snippet,
                    providerName = "MagicHour",
                    modelName = modelName
                )
            }
        }
        onAttempt(AiAttemptLog("VIDEO_GEN", "MagicHour", modelName, "TIMEOUT", "3m timeout"))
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

    private fun downloadFile(url: String, bearerKey: String?, dest: File): Boolean {
        var conn: HttpURLConnection? = null
        return try {
            dest.parentFile?.mkdirs()
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = 60_000
                instanceFollowRedirects = true
                if (!bearerKey.isNullOrBlank()) {
                    setRequestProperty("Authorization", "Bearer $bearerKey")
                }
            }
            if (conn.responseCode !in 200..299) return false
            conn.inputStream.buffered().use { input ->
                dest.outputStream().buffered().use { output -> input.copyTo(output) }
            }
            dest.exists() && dest.length() > 1024L
        } catch (t: Throwable) {
            Log.w(TAG, "MP4 download failed: ${t.message}")
            runCatching { if (dest.exists()) dest.delete() }
            false
        } finally {
            conn?.disconnect()
        }
    }
}
