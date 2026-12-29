package com.example.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Cloudflare Workers AI specialized client for:
 * - FLUX.2 klein-4b / klein-9b multipart/form-data image generation & editing (with <=512px input resize)
 * - @cf/meta/llama-3.2-11b-vision-instruct vision Q&A (data URI in top-level "image" field + auto-agree 5016)
 * - @cf/openai/whisper-large-v3-turbo audio transcription
 *
 * API tokens are sent exclusively in the Authorization header and never logged.
 */
object CloudflareAiClient {

    private const val TAG = "CloudflareAiClient"
    private const val CF_BASE = "https://api.cloudflare.com/client/v4/accounts"

    const val MODEL_FLUX_2_KLEIN_4B = "@cf/black-forest-labs/flux-2-klein-4b"
    const val MODEL_FLUX_2_KLEIN_9B = "@cf/black-forest-labs/flux-2-klein-9b"
    const val MODEL_TEXT = "@cf/meta/llama-3.3-70b-instruct-fp8-fast"
    const val MODEL_VISION = "@cf/meta/llama-3.2-11b-vision-instruct"
    const val MODEL_WHISPER = "@cf/openai/whisper-large-v3-turbo"
    const val MAX_FLUX2_INPUT_SIDE = 512
    const val MAX_VISION_INPUT_SIDE = 1024
    const val VISION_JPEG_QUALITY = 80

    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val READ_TIMEOUT_MS = 60_000

    internal fun rewriteFluxEditPrompt(userInstruction: String): String {
        val clean = userInstruction.trim()
        return "Edit image 0: $clean. Keep the same person, same face, same pose and same composition. Change only what was asked."
    }

    internal fun isLicenseAgreementError(statusCode: Int, errorBody: String): Boolean {
        if (statusCode != 403) return false
        val lower = errorBody.lowercase()
        return lower.contains("agreement") || lower.contains("5016")
    }

    internal fun buildVisionPayload(question: String, imageBase64: String, history: List<ChatTurn> = emptyList()): JSONObject {
        val messages = JSONArray().apply {
            history.takeLast(6).forEach { turn ->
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
                    put("content", question.trim().ifBlank { "Is tasveer mein kya hai? Detail se batao." })
                }
            )
        }
        return JSONObject().apply {
            put("messages", messages)
            put("image", "data:image/jpeg;base64,$imageBase64")
        }
    }

    internal fun resizeImageToMaxSide(
        bytes: ByteArray,
        maxSide: Int = MAX_VISION_INPUT_SIDE,
        quality: Int = VISION_JPEG_QUALITY
    ): ByteArray {
        if (bytes.isEmpty()) return bytes
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val origW = bounds.outWidth
        val origH = bounds.outHeight
        if (origW <= 0 || origH <= 0) return bytes

        var sample = 1
        var halfW = origW
        var halfH = origH
        while (max(halfW, halfH) / 2 >= maxSide) {
            halfW /= 2
            halfH /= 2
            sample *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts) ?: return bytes
        var scaled: Bitmap? = null
        return try {
            val w = decoded.width
            val h = decoded.height
            val longest = max(w, h)
            val target = if (longest > maxSide) {
                val ratio = maxSide.toFloat() / longest.toFloat()
                val newW = (w * ratio).roundToInt().coerceIn(1, maxSide)
                val newH = (h * ratio).roundToInt().coerceIn(1, maxSide)
                scaled = Bitmap.createScaledBitmap(decoded, newW, newH, true)
                scaled!!
            } else {
                decoded
            }
            val out = ByteArrayOutputStream()
            val ok = target.compress(Bitmap.CompressFormat.JPEG, quality.coerceIn(40, 100), out)
            if (ok && out.size() > 0) out.toByteArray() else bytes
        } finally {
            if (scaled != null && scaled !== decoded) scaled?.recycle()
            decoded.recycle()
        }
    }

    suspend fun generateOrEditFlux2(
        context: Context,
        accountId: String,
        apiToken: String,
        model: String,
        prompt: String,
        width: Int,
        height: Int,
        inputImageBytes: ByteArray? = null,
        taskLabel: String = "IMAGE",
        onAttempt: ((AiAttemptLog) -> Unit)? = null
    ): AiResult<GeneratedImagePayload> = withContext(Dispatchers.IO) {
        val cleanId = accountId.trim()
        val cleanToken = apiToken.trim()
        if (cleanId.isEmpty() || cleanToken.isEmpty()) {
            return@withContext AiResult.Error("Cloudflare keys missing.", isKeyIssue = true, providerName = "Cloudflare", modelName = model)
        }
        if (!PersonalAiClient.isValidCloudflareAccountId(cleanId)) {
            return@withContext AiResult.Error("Wrong Cloudflare Account ID.", isKeyIssue = true, statusCode = 400, providerName = "Cloudflare", modelName = model)
        }
        if (!PersonalAiClient.hasInternetConnection(context)) {
            return@withContext AiResult.Error("No internet connection.", providerName = "Cloudflare", modelName = model)
        }

        val isEdit = inputImageBytes != null && inputImageBytes.isNotEmpty()
        val finalPrompt = if (isEdit) rewriteFluxEditPrompt(prompt) else prompt.trim()
        val preparedImage = if (isEdit) resizeImageToMaxSide(inputImageBytes!!, MAX_FLUX2_INPUT_SIDE, 90) else null

        val endpoint = "$CF_BASE/$cleanId/ai/run/$model"
        val boundary = "----SalmanAIFlux2${UUID.randomUUID().toString().replace("-", "")}"
        val crlf = "\r\n"
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                doOutput = true
                useCaches = false
                setRequestProperty("Authorization", "Bearer $cleanToken")
                setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            }

            DataOutputStream(conn.outputStream).use { out ->
                fun writeTextField(name: String, value: String) {
                    out.writeBytes("--$boundary$crlf")
                    out.writeBytes("Content-Disposition: form-data; name=\"$name\"$crlf$crlf")
                    out.write(value.toByteArray(Charsets.UTF_8))
                    out.writeBytes(crlf)
                }

                writeTextField("prompt", finalPrompt)
                writeTextField("width", width.coerceIn(256, 1536).toString())
                writeTextField("height", height.coerceIn(256, 1536).toString())

                if (preparedImage != null) {
                    out.writeBytes("--$boundary$crlf")
                    out.writeBytes(
                        "Content-Disposition: form-data; name=\"input_image_0\"; filename=\"input.jpg\"$crlf"
                    )
                    out.writeBytes("Content-Type: image/jpeg$crlf$crlf")
                    out.write(preparedImage)
                    out.writeBytes(crlf)
                }

                out.writeBytes("--$boundary--$crlf")
                out.flush()
            }

            val code = conn.responseCode
            val contentType = conn.contentType.orEmpty().lowercase()
            if (code !in 200..299) {
                val errBody = conn.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                val snippet = errBody.take(200)
                Log.e(TAG, "Cloudflare FLUX.2 ($model) HTTP $code: $snippet")
                onAttempt?.invoke(AiAttemptLog(taskLabel, "Cloudflare", model, code.toString(), snippet))
                return@withContext PersonalAiClient.mapHttpError("Cloudflare", code, errBody).copy(
                    providerName = "Cloudflare",
                    modelName = model,
                    rawErrorBody = snippet
                )
            }

            val rawBytes = if (contentType.startsWith("image/")) {
                readAllBytes(conn)
            } else {
                val body = conn.inputStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                val obj = JSONObject(body)
                if (!obj.optBoolean("success", true)) {
                    val snippet = body.take(200)
                    Log.e(TAG, "Cloudflare FLUX.2 ($model) returned success=false: $snippet")
                    onAttempt?.invoke(AiAttemptLog(taskLabel, "Cloudflare", model, code.toString(), snippet))
                    return@withContext PersonalAiClient.mapHttpError("Cloudflare", code, body).copy(
                        providerName = "Cloudflare",
                        modelName = model,
                        rawErrorBody = snippet
                    )
                }
                val base64Img = obj.optJSONObject("result")?.optString("image").orEmpty()
                    .ifBlank { obj.optString("image", "") }
                if (base64Img.isBlank()) {
                    Log.e(TAG, "Cloudflare FLUX.2 ($model) missing result.image")
                    onAttempt?.invoke(AiAttemptLog(taskLabel, "Cloudflare", model, "EMPTY", "Missing result.image"))
                    return@withContext AiResult.Error("Cloudflare did not return image data.", providerName = "Cloudflare", modelName = model)
                }
                val cleanBase64 = base64Img.substringAfter("base64,", base64Img)
                Base64.decode(cleanBase64, Base64.DEFAULT)
            }

            if (rawBytes.isEmpty()) {
                onAttempt?.invoke(AiAttemptLog(taskLabel, "Cloudflare", model, "EMPTY", "Empty image bytes"))
                return@withContext AiResult.Error("Cloudflare returned empty image bytes.", providerName = "Cloudflare", modelName = model)
            }

            onAttempt?.invoke(AiAttemptLog(taskLabel, "Cloudflare", model, code.toString()))
            val isPng = contentType.contains("png") || isPngMagicBytes(rawBytes)
            AiResult.Success(
                GeneratedImagePayload(
                    bytes = rawBytes,
                    extension = if (isPng) "png" else "jpg",
                    mimeType = if (isPng) "image/png" else "image/jpeg"
                )
            )
        } catch (t: Throwable) {
            val snippet = (t.message ?: t::class.java.simpleName).take(200)
            Log.e(TAG, "Cloudflare FLUX.2 ($model) failed: $snippet", t)
            onAttempt?.invoke(AiAttemptLog(taskLabel, "Cloudflare", model, "NET_ERR", snippet))
            PersonalAiClient.mapNetworkException("Cloudflare", t).copy(
                providerName = "Cloudflare",
                modelName = model,
                rawErrorBody = snippet
            )
        } finally {
            conn?.disconnect()
        }
    }

    suspend fun sendVision(
        context: Context,
        accountId: String,
        apiToken: String,
        history: List<ChatTurn>,
        question: String,
        imageBytes: ByteArray,
        taskLabel: String = "VISION",
        extraInfo: String = "",
        onAttempt: ((AiAttemptLog) -> Unit)? = null
    ): AiResult<String> = withContext(Dispatchers.IO) {
        val cleanId = accountId.trim()
        val cleanToken = apiToken.trim()
        if (cleanId.isEmpty() || cleanToken.isEmpty()) {
            return@withContext AiResult.Error("Cloudflare keys missing.", isKeyIssue = true, providerName = "Cloudflare", modelName = MODEL_VISION)
        }
        if (!PersonalAiClient.isValidCloudflareAccountId(cleanId)) {
            return@withContext AiResult.Error("Wrong Cloudflare Account ID.", isKeyIssue = true, statusCode = 400, providerName = "Cloudflare", modelName = MODEL_VISION)
        }
        if (imageBytes.isEmpty()) {
            return@withContext AiResult.Error("Selected image could not be read.", providerName = "Cloudflare", modelName = MODEL_VISION)
        }
        if (!PersonalAiClient.hasInternetConnection(context)) {
            return@withContext AiResult.Error("No internet connection.", providerName = "Cloudflare", modelName = MODEL_VISION)
        }

        val resized = resizeImageToMaxSide(imageBytes, MAX_VISION_INPUT_SIDE, VISION_JPEG_QUALITY)
        val base64 = Base64.encodeToString(resized, Base64.NO_WRAP)
        val payload = buildVisionPayload(question = question, imageBase64 = base64, history = history)
        val endpoint = "$CF_BASE/$cleanId/ai/run/$MODEL_VISION"

        val firstAttempt = executeVisionPost(endpoint, cleanToken, payload, taskLabel, extraInfo, onAttempt)
        if (firstAttempt is AiResult.Success) return@withContext firstAttempt

        val err = firstAttempt as AiResult.Error
        if (err.statusCode != null && isLicenseAgreementError(err.statusCode, err.rawErrorBody)) {
            Log.i(TAG, "Cloudflare Vision license agreement required (5016); sending automatic agree request.")
            val agreed = sendLicenseAgreeRequest(endpoint, cleanToken, taskLabel, onAttempt)
            if (agreed) {
                return@withContext executeVisionPost(endpoint, cleanToken, payload, taskLabel, "retry_after_agree", onAttempt)
            }
        }
        firstAttempt
    }

    private fun sendLicenseAgreeRequest(
        endpoint: String,
        apiToken: String,
        taskLabel: String,
        onAttempt: ((AiAttemptLog) -> Unit)?
    ): Boolean {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                setRequestProperty("Authorization", "Bearer $apiToken")
            }
            val agreeBody = JSONObject().put("prompt", "agree").toString()
            conn.outputStream.bufferedWriter(Charsets.UTF_8).use { it.write(agreeBody) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            Log.i(TAG, "Cloudflare Vision license agree HTTP $code")
            onAttempt?.invoke(
                AiAttemptLog(taskLabel, "Cloudflare", MODEL_VISION, code.toString(), if (code in 200..299) "" else body.take(200), extraInfo = "license_agree")
            )
            code in 200..299
        } catch (t: Throwable) {
            Log.w(TAG, "Cloudflare Vision license agree failed: ${t.message}")
            onAttempt?.invoke(
                AiAttemptLog(taskLabel, "Cloudflare", MODEL_VISION, "NET_ERR", (t.message ?: "").take(200), extraInfo = "license_agree")
            )
            false
        } finally {
            conn?.disconnect()
        }
    }

    private fun executeVisionPost(
        endpoint: String,
        apiToken: String,
        payload: JSONObject,
        taskLabel: String,
        extraInfo: String,
        onAttempt: ((AiAttemptLog) -> Unit)?
    ): AiResult<String> {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                setRequestProperty("Authorization", "Bearer $apiToken")
            }
            conn.outputStream.bufferedWriter(Charsets.UTF_8).use { it.write(payload.toString()) }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                val snippet = body.take(200)
                Log.e(TAG, "Cloudflare Vision HTTP $code: $snippet")
                onAttempt?.invoke(AiAttemptLog(taskLabel, "Cloudflare", MODEL_VISION, code.toString(), snippet, extraInfo = extraInfo))
                return PersonalAiClient.mapHttpError("Cloudflare", code, body).copy(
                    providerName = "Cloudflare",
                    modelName = MODEL_VISION,
                    rawErrorBody = snippet
                )
            }
            val reply = PersonalAiClient.parseCloudflareChatReply(body)
            if (reply.isNullOrBlank()) {
                Log.w(TAG, "Cloudflare Vision returned empty reply")
                onAttempt?.invoke(AiAttemptLog(taskLabel, "Cloudflare", MODEL_VISION, "EMPTY", "Empty reply", extraInfo = extraInfo))
                AiResult.Error("Cloudflare Vision returned empty reply.", statusCode = code, providerName = "Cloudflare", modelName = MODEL_VISION)
            } else {
                onAttempt?.invoke(AiAttemptLog(taskLabel, "Cloudflare", MODEL_VISION, code.toString(), extraInfo = extraInfo))
                AiResult.Success(reply)
            }
        } catch (t: Throwable) {
            val snippet = (t.message ?: t::class.java.simpleName).take(200)
            Log.e(TAG, "Cloudflare Vision failed: $snippet", t)
            onAttempt?.invoke(AiAttemptLog(taskLabel, "Cloudflare", MODEL_VISION, "NET_ERR", snippet, extraInfo = extraInfo))
            PersonalAiClient.mapNetworkException("Cloudflare", t).copy(
                providerName = "Cloudflare",
                modelName = MODEL_VISION,
                rawErrorBody = snippet
            )
        } finally {
            conn?.disconnect()
        }
    }

    suspend fun testTextConnection(
        context: Context,
        accountId: String,
        apiToken: String,
        onAttempt: ((AiAttemptLog) -> Unit)? = null
    ): AiResult<Int> = withContext(Dispatchers.IO) {
        val cleanId = accountId.trim()
        val cleanToken = apiToken.trim()
        if (cleanId.isEmpty() || cleanToken.isEmpty()) {
            return@withContext AiResult.Error("Cloudflare keys missing.", isKeyIssue = true, providerName = "Cloudflare", modelName = MODEL_TEXT)
        }
        if (!PersonalAiClient.isValidCloudflareAccountId(cleanId)) {
            return@withContext AiResult.Error("Wrong Cloudflare Account ID.", isKeyIssue = true, statusCode = 400, providerName = "Cloudflare", modelName = MODEL_TEXT)
        }
        if (!PersonalAiClient.hasInternetConnection(context)) {
            return@withContext AiResult.Error("No internet connection.", providerName = "Cloudflare", modelName = MODEL_TEXT)
        }
        val endpoint = "$CF_BASE/$cleanId/ai/run/$MODEL_TEXT"
        val payload = JSONObject().apply {
            put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", "Reply OK")))
            put("max_tokens", 8)
        }
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = 25_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                setRequestProperty("Authorization", "Bearer $cleanToken")
            }
            conn.outputStream.bufferedWriter(Charsets.UTF_8).use { it.write(payload.toString()) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                val snippet = body.take(200)
                onAttempt?.invoke(AiAttemptLog("TEST", "Cloudflare", MODEL_TEXT, code.toString(), snippet))
                return@withContext PersonalAiClient.mapHttpError("Cloudflare", code, body).copy(
                    providerName = "Cloudflare",
                    modelName = MODEL_TEXT,
                    rawErrorBody = snippet
                )
            }
            onAttempt?.invoke(AiAttemptLog("TEST", "Cloudflare", MODEL_TEXT, code.toString()))
            AiResult.Success(code)
        } catch (t: Throwable) {
            val snippet = (t.message ?: t::class.java.simpleName).take(200)
            onAttempt?.invoke(AiAttemptLog("TEST", "Cloudflare", MODEL_TEXT, "NET_ERR", snippet))
            PersonalAiClient.mapNetworkException("Cloudflare", t).copy(
                providerName = "Cloudflare",
                modelName = MODEL_TEXT,
                rawErrorBody = snippet
            )
        } finally {
            conn?.disconnect()
        }
    }

    suspend fun transcribeAudio(
        context: Context,
        accountId: String,
        apiToken: String,
        audioBytes: ByteArray,
        onAttempt: ((AiAttemptLog) -> Unit)? = null
    ): AiResult<String> = withContext(Dispatchers.IO) {
        val cleanId = accountId.trim()
        val cleanToken = apiToken.trim()
        if (cleanId.isEmpty() || cleanToken.isEmpty()) {
            return@withContext AiResult.Error("Cloudflare keys missing.", isKeyIssue = true, providerName = "Cloudflare", modelName = MODEL_WHISPER)
        }
        if (!PersonalAiClient.isValidCloudflareAccountId(cleanId)) {
            return@withContext AiResult.Error("Wrong Cloudflare Account ID.", isKeyIssue = true, statusCode = 400, providerName = "Cloudflare", modelName = MODEL_WHISPER)
        }
        if (audioBytes.isEmpty()) {
            return@withContext AiResult.Error("No audio recorded.", providerName = "Cloudflare", modelName = MODEL_WHISPER)
        }
        if (!PersonalAiClient.hasInternetConnection(context)) {
            return@withContext AiResult.Error("No internet connection.", providerName = "Cloudflare", modelName = MODEL_WHISPER)
        }

        val audioArray = JSONArray()
        for (b in audioBytes) {
            audioArray.put(b.toInt() and 0xFF)
        }
        val payload = JSONObject().put("audio", audioArray)
        val endpoint = "$CF_BASE/$cleanId/ai/run/$MODEL_WHISPER"
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                setRequestProperty("Authorization", "Bearer $cleanToken")
            }
            conn.outputStream.bufferedWriter(Charsets.UTF_8).use { it.write(payload.toString()) }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                val snippet = body.take(200)
                Log.e(TAG, "Cloudflare Whisper HTTP $code: $snippet")
                onAttempt?.invoke(AiAttemptLog("TRANSCRIBE", "Cloudflare", MODEL_WHISPER, code.toString(), snippet))
                return@withContext PersonalAiClient.mapHttpError("Cloudflare", code, body).copy(
                    providerName = "Cloudflare",
                    modelName = MODEL_WHISPER,
                    rawErrorBody = snippet
                )
            }
            val text = runCatching {
                val obj = JSONObject(body)
                if (!obj.optBoolean("success", true)) ""
                else obj.optJSONObject("result")?.optString("text", "")?.trim().orEmpty()
            }.getOrDefault("")
            if (text.isEmpty()) {
                onAttempt?.invoke(AiAttemptLog("TRANSCRIBE", "Cloudflare", MODEL_WHISPER, "EMPTY", "Empty transcript"))
                AiResult.Error("Cloudflare Whisper returned empty transcript.", statusCode = code, providerName = "Cloudflare", modelName = MODEL_WHISPER)
            } else {
                onAttempt?.invoke(AiAttemptLog("TRANSCRIBE", "Cloudflare", MODEL_WHISPER, code.toString()))
                AiResult.Success(text)
            }
        } catch (t: Throwable) {
            val snippet = (t.message ?: t::class.java.simpleName).take(200)
            Log.e(TAG, "Cloudflare Whisper failed: $snippet", t)
            onAttempt?.invoke(AiAttemptLog("TRANSCRIBE", "Cloudflare", MODEL_WHISPER, "NET_ERR", snippet))
            PersonalAiClient.mapNetworkException("Cloudflare", t).copy(
                providerName = "Cloudflare",
                modelName = MODEL_WHISPER,
                rawErrorBody = snippet
            )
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

    private fun isPngMagicBytes(bytes: ByteArray): Boolean =
        bytes.size >= 8 &&
            bytes[0] == 0x89.toByte() &&
            bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() &&
            bytes[3] == 0x47.toByte()
}
