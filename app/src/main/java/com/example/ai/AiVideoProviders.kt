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

/** Internal provider IDs — NEVER display these on the Video Generator screen or file names. */
internal enum class VideoProviderId(val internalName: String, val modelLabel: String) {
    AGNES("Agnes", "agnes-video-2.5-flash"),
    CLOD("CLoD", "auto-video"),
    MAGIC_HOUR("MagicHour", "ltx-2.5"),
    FREE_SCENE("FreeScene", "scene-hd")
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

    val CAPABILITIES: Map<VideoProviderId, VideoProviderCapability> = mapOf(
        // Agnes 2.5 Flash: 720p, 4-12s (if user picks 3s, request 4s then trim to EXACT 3.0s)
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
        ),
        VideoProviderId.FREE_SCENE to VideoProviderCapability(
            minRequestSec = 3,
            maxRequestSec = 10,
            supportsTrimBelowMin = false,
            supportsImageToVideo = true,
            supports1080p = true,
            supportedRatios = VideoAspectRatio.entries.toSet()
        )
    )

    internal fun buildAgnesCreatePayload(
        prompt: String,
        requestSec: Int,
        ratio: VideoAspectRatio,
        firstFrameDataUri: String?
    ): JSONObject = JSONObject().apply {
        put("model", AGNES_MODEL)
        put("prompt", prompt)
        put("seconds", requestSec)
        put("width", ratio.widthHd)
        put("height", ratio.heightHd)
        if (!firstFrameDataUri.isNullOrBlank()) {
            put("first_frame_image", firstFrameDataUri)
            put("reference_images", JSONArray().put(firstFrameDataUri))
        }
    }

    internal fun buildClodCreatePayload(
        prompt: String,
        requestSec: Int,
        ratio: VideoAspectRatio,
        firstFrameDataUri: String?,
        modelId: String = "wan-2.1"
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

    internal fun buildMagicHourCreatePayload(
        prompt: String,
        requestSec: Int,
        ratio: VideoAspectRatio,
        firstFrameDataUri: String?,
        resolution: String = "720p"
    ): JSONObject = JSONObject().apply {
        put("name", "Salman Studio Clip")
        put("end_seconds", requestSec)
        put("resolution", resolution)
        put("style", JSONObject().put("prompt", prompt))
        if (!firstFrameDataUri.isNullOrBlank()) {
            put("model", "kling-3.0")
            put("assets", JSONObject().put("image_file_path", firstFrameDataUri))
        } else {
            put("model", "ltx-2.5")
            put("aspect_ratio", ratio.label)
        }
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
        classifyHttpTest(res.first, res.second)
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
            // Endpoint exists & key was accepted (not 401/403)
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
            val err = AiResult.Error(body.take(200), statusCode = code, rawErrorBody = body.take(200), providerName = "Agnes", modelName = AGNES_MODEL)
            onAttempt(AiAttemptLog("VIDEO_GEN", "Agnes", AGNES_MODEL, code?.toString() ?: "ERR", body.take(200)))
            return@withContext err
        }
        val json = runCatching { JSONObject(body) }.getOrNull()
        val videoId = json?.optString("id").orEmpty().ifBlank { json?.optString("video_id").orEmpty() }
        if (videoId.isBlank()) {
            onAttempt(AiAttemptLog("VIDEO_GEN", "Agnes", AGNES_MODEL, "NO_ID", body.take(200)))
            return@withContext AiResult.Error("Missing task id", statusCode = code, rawErrorBody = body.take(200), providerName = "Agnes", modelName = AGNES_MODEL)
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
                onAttempt(AiAttemptLog("VIDEO_GEN", "Agnes", AGNES_MODEL, "DL_ERR", "Download failed"))
                return@withContext AiResult.Error("Download failed", providerName = "Agnes", modelName = AGNES_MODEL)
            }
            if (status == "failed" || status == "error" || status == "cancelled") {
                onAttempt(AiAttemptLog("VIDEO_GEN", "Agnes", AGNES_MODEL, "FAIL", pollBody.take(200)))
                return@withContext AiResult.Error(pollBody.take(200), providerName = "Agnes", modelName = AGNES_MODEL)
            }
        }
        onAttempt(AiAttemptLog("VIDEO_GEN", "Agnes", AGNES_MODEL, "TIMEOUT", "3m timeout"))
        AiResult.Error("Timeout", providerName = "Agnes", modelName = AGNES_MODEL)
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
        val dataUri = firstFrameBytes?.takeIf { it.isNotEmpty() }?.let { encodeImageDataUri(it) }
        val payload = buildClodCreatePayload(prompt, requestSec, ratio, dataUri)
        val createRes = httpPostJsonWithNetworkRetry("$CLOD_BASE/videos", apiKey, payload)
        val code = createRes.first
        val body = createRes.second
        if (code !in 200..299) {
            onAttempt(AiAttemptLog("VIDEO_GEN", "CLoD", "auto-video", code?.toString() ?: "ERR", body.take(200)))
            return@withContext AiResult.Error(body.take(200), statusCode = code, rawErrorBody = body.take(200), providerName = "CLoD", modelName = "auto-video")
        }
        val json = runCatching { JSONObject(body) }.getOrNull()
        val jobId = json?.optString("id").orEmpty()
        if (jobId.isBlank()) {
            onAttempt(AiAttemptLog("VIDEO_GEN", "CLoD", "auto-video", "NO_ID", body.take(200)))
            return@withContext AiResult.Error("Missing job id", statusCode = code, rawErrorBody = body.take(200), providerName = "CLoD", modelName = "auto-video")
        }
        val deadline = System.currentTimeMillis() + PROVIDER_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            delay(POLL_INTERVAL_MS)
            val pollRes = httpGet("$CLOD_BASE/videos/$jobId", apiKey)
            val pollJson = runCatching { JSONObject(pollRes.second) }.getOrNull()
            val status = pollJson?.optString("status").orEmpty().lowercase()
            if (status == "completed") {
                val dlUrl = pollJson?.optString("download_url").orEmpty().ifBlank { "$CLOD_BASE/videos/$jobId/content" }
                val auth = if (dlUrl.endsWith("/content")) apiKey else null
                if (downloadFile(dlUrl, auth, outputFile)) {
                    onAttempt(AiAttemptLog("VIDEO_GEN", "CLoD", "auto-video", "200", extraInfo = "sec=$requestSec"))
                    return@withContext AiResult.Success(outputFile)
                }
                onAttempt(AiAttemptLog("VIDEO_GEN", "CLoD", "auto-video", "DL_ERR", "Download failed"))
                return@withContext AiResult.Error("Download failed", providerName = "CLoD", modelName = "auto-video")
            }
            if (status == "failed" || status == "cancelled") {
                onAttempt(AiAttemptLog("VIDEO_GEN", "CLoD", "auto-video", "FAIL", pollRes.second.take(200)))
                return@withContext AiResult.Error(pollRes.second.take(200), providerName = "CLoD", modelName = "auto-video")
            }
        }
        onAttempt(AiAttemptLog("VIDEO_GEN", "CLoD", "auto-video", "TIMEOUT", "3m timeout"))
        AiResult.Error("Timeout", providerName = "CLoD", modelName = "auto-video")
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
        val dataUri = firstFrameBytes?.takeIf { it.isNotEmpty() }?.let { encodeImageDataUri(it) }
        val isI2v = !dataUri.isNullOrBlank()
        val endpoint = if (isI2v) "$MAGIC_HOUR_BASE/image-to-video" else "$MAGIC_HOUR_BASE/text-to-video"
        val payload = buildMagicHourCreatePayload(prompt, requestSec, ratio, dataUri, "720p")
        val createRes = httpPostJsonWithNetworkRetry(endpoint, apiKey, payload)
        val code = createRes.first
        val body = createRes.second
        if (code !in 200..299) {
            onAttempt(AiAttemptLog("VIDEO_GEN", "MagicHour", if (isI2v) "kling-3.0" else "ltx-2.5", code?.toString() ?: "ERR", body.take(200)))
            return@withContext AiResult.Error(body.take(200), statusCode = code, rawErrorBody = body.take(200), providerName = "MagicHour")
        }
        val json = runCatching { JSONObject(body) }.getOrNull()
        val projectId = json?.optString("id").orEmpty()
        if (projectId.isBlank()) {
            onAttempt(AiAttemptLog("VIDEO_GEN", "MagicHour", "v1", "NO_ID", body.take(200)))
            return@withContext AiResult.Error("Missing project id", statusCode = code, rawErrorBody = body.take(200), providerName = "MagicHour")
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
                    onAttempt(AiAttemptLog("VIDEO_GEN", "MagicHour", if (isI2v) "kling-3.0" else "ltx-2.5", "200", extraInfo = "sec=$requestSec"))
                    return@withContext AiResult.Success(outputFile)
                }
                onAttempt(AiAttemptLog("VIDEO_GEN", "MagicHour", "v1", "DL_ERR", "Download failed"))
                return@withContext AiResult.Error("Download failed", providerName = "MagicHour")
            }
            if (status == "error" || status == "failed" || status == "canceled") {
                onAttempt(AiAttemptLog("VIDEO_GEN", "MagicHour", "v1", "FAIL", pollRes.second.take(200)))
                return@withContext AiResult.Error(pollRes.second.take(200), providerName = "MagicHour")
            }
        }
        onAttempt(AiAttemptLog("VIDEO_GEN", "MagicHour", "v1", "TIMEOUT", "3m timeout"))
        AiResult.Error("Timeout", providerName = "MagicHour")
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
