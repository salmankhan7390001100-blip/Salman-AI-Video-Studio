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
 * - @cf/meta/llama-3.2-11b-vision-instruct vision Q&A
 * - @cf/openai/whisper-large-v3-turbo audio transcription
 *
 * API tokens are sent exclusively in the Authorization header and never logged.
 */
object CloudflareAiClient {

    private const val TAG = "CloudflareAiClient"
    private const val CF_BASE = "https://api.cloudflare.com/client/v4/accounts"

    const val MODEL_FLUX_2_KLEIN_4B = "@cf/black-forest-labs/flux-2-klein-4b"
    const val MODEL_FLUX_2_KLEIN_9B = "@cf/black-forest-labs/flux-2-klein-9b"
    const val MODEL_VISION = "@cf/meta/llama-3.2-11b-vision-instruct"
    const val MODEL_WHISPER = "@cf/openai/whisper-large-v3-turbo"
    const val MAX_FLUX2_INPUT_SIDE = 512

    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val READ_TIMEOUT_MS = 60_000

    internal fun rewriteFluxEditPrompt(userInstruction: String): String {
        val clean = userInstruction.trim()
        return "Edit image 0: $clean. Keep the same person, same face, same pose and same composition. Change only what was asked."
    }

    internal fun resizeImageToMaxSide(bytes: ByteArray, maxSide: Int = MAX_FLUX2_INPUT_SIDE): ByteArray {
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
            val ok = target.compress(Bitmap.CompressFormat.JPEG, 90, out)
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
        inputImageBytes: ByteArray? = null
    ): AiResult<GeneratedImagePayload> = withContext(Dispatchers.IO) {
        val cleanId = accountId.trim()
        val cleanToken = apiToken.trim()
        if (cleanId.isEmpty() || cleanToken.isEmpty()) {
            return@withContext AiResult.Error("Cloudflare keys missing.", isKeyIssue = true)
        }
        if (!PersonalAiClient.isValidCloudflareAccountId(cleanId)) {
            return@withContext AiResult.Error("Wrong Cloudflare Account ID.", isKeyIssue = true, statusCode = 400)
        }
        if (!PersonalAiClient.hasInternetConnection(context)) {
            return@withContext AiResult.Error("No internet connection.")
        }

        val isEdit = inputImageBytes != null && inputImageBytes.isNotEmpty()
        val finalPrompt = if (isEdit) rewriteFluxEditPrompt(prompt) else prompt.trim()
        val preparedImage = if (isEdit) resizeImageToMaxSide(inputImageBytes!!, MAX_FLUX2_INPUT_SIDE) else null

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
                Log.e(TAG, "Cloudflare FLUX.2 ($model) HTTP $code: ${errBody.take(300)}")
                return@withContext PersonalAiClient.mapHttpError("Cloudflare", code, errBody)
            }

            val rawBytes = if (contentType.startsWith("image/")) {
                readAllBytes(conn)
            } else {
                val body = conn.inputStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                val obj = JSONObject(body)
                if (!obj.optBoolean("success", true)) {
                    Log.e(TAG, "Cloudflare FLUX.2 ($model) returned success=false: ${body.take(300)}")
                    return@withContext PersonalAiClient.mapHttpError("Cloudflare", code, body)
                }
                val base64Img = obj.optJSONObject("result")?.optString("image").orEmpty()
                    .ifBlank { obj.optString("image", "") }
                if (base64Img.isBlank()) {
                    Log.e(TAG, "Cloudflare FLUX.2 ($model) missing result.image")
                    return@withContext AiResult.Error("Cloudflare did not return image data.")
                }
                val cleanBase64 = base64Img.substringAfter("base64,", base64Img)
                Base64.decode(cleanBase64, Base64.DEFAULT)
            }

            if (rawBytes.isEmpty()) {
                return@withContext AiResult.Error("Cloudflare returned empty image bytes.")
            }

            val isPng = contentType.contains("png") || isPngMagicBytes(rawBytes)
            AiResult.Success(
                GeneratedImagePayload(
                    bytes = rawBytes,
                    extension = if (isPng) "png" else "jpg",
                    mimeType = if (isPng) "image/png" else "image/jpeg"
                )
            )
        } catch (t: Throwable) {
            Log.e(TAG, "Cloudflare FLUX.2 ($model) failed: ${t.message}", t)
            PersonalAiClient.mapNetworkException("Cloudflare", t)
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
        imageBytes: ByteArray
    ): AiResult<String> = withContext(Dispatchers.IO) {
        val cleanId = accountId.trim()
        val cleanToken = apiToken.trim()
        if (cleanId.isEmpty() || cleanToken.isEmpty()) {
            return@withContext AiResult.Error("Cloudflare keys missing.", isKeyIssue = true)
        }
        if (!PersonalAiClient.isValidCloudflareAccountId(cleanId)) {
            return@withContext AiResult.Error("Wrong Cloudflare Account ID.", isKeyIssue = true, statusCode = 400)
        }
        if (imageBytes.isEmpty()) {
            return@withContext AiResult.Error("Selected image could not be read.")
        }
        if (!PersonalAiClient.hasInternetConnection(context)) {
            return@withContext AiResult.Error("No internet connection.")
        }

        val resized = resizeImageToMaxSide(imageBytes, MAX_FLUX2_INPUT_SIDE)
        val byteArrayJson = JSONArray()
        for (b in resized) {
            byteArrayJson.put(b.toInt() and 0xFF)
        }

        val messages = JSONArray().apply {
            put(
                JSONObject().apply {
                    put("role", "system")
                    put("content", "You are a helpful AI assistant. Match the user's language (Urdu script, Roman Urdu, or English).")
                }
            )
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
                    put("content", question.trim().ifBlank { "Describe this image." })
                }
            )
        }

        val payload = JSONObject().apply {
            put("messages", messages)
            put("image", byteArrayJson)
        }

        val endpoint = "$CF_BASE/$cleanId/ai/run/$MODEL_VISION"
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
                Log.e(TAG, "Cloudflare Vision HTTP $code: ${body.take(300)}")
                return@withContext PersonalAiClient.mapHttpError("Cloudflare", code, body)
            }
            val reply = PersonalAiClient.parseCloudflareChatReply(body)
            if (reply.isNullOrBlank()) {
                Log.w(TAG, "Cloudflare Vision returned empty reply")
                AiResult.Error("Cloudflare Vision returned empty reply.")
            } else {
                AiResult.Success(reply)
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Cloudflare Vision failed: ${t.message}", t)
            PersonalAiClient.mapNetworkException("Cloudflare", t)
        } finally {
            conn?.disconnect()
        }
    }

    suspend fun transcribeAudio(
        context: Context,
        accountId: String,
        apiToken: String,
        audioBytes: ByteArray
    ): AiResult<String> = withContext(Dispatchers.IO) {
        val cleanId = accountId.trim()
        val cleanToken = apiToken.trim()
        if (cleanId.isEmpty() || cleanToken.isEmpty()) {
            return@withContext AiResult.Error("Cloudflare keys missing.", isKeyIssue = true)
        }
        if (!PersonalAiClient.isValidCloudflareAccountId(cleanId)) {
            return@withContext AiResult.Error("Wrong Cloudflare Account ID.", isKeyIssue = true, statusCode = 400)
        }
        if (audioBytes.isEmpty()) {
            return@withContext AiResult.Error("No audio recorded.")
        }
        if (!PersonalAiClient.hasInternetConnection(context)) {
            return@withContext AiResult.Error("No internet connection.")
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
                Log.e(TAG, "Cloudflare Whisper HTTP $code: ${body.take(300)}")
                return@withContext PersonalAiClient.mapHttpError("Cloudflare", code, body)
            }
            val text = runCatching {
                val obj = JSONObject(body)
                if (!obj.optBoolean("success", true)) ""
                else obj.optJSONObject("result")?.optString("text", "")?.trim().orEmpty()
            }.getOrDefault("")
            if (text.isEmpty()) {
                AiResult.Error("Cloudflare Whisper returned empty transcript.")
            } else {
                AiResult.Success(text)
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Cloudflare Whisper failed: ${t.message}", t)
            PersonalAiClient.mapNetworkException("Cloudflare", t)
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
