package com.example.ai

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import com.example.audio.AudioTools
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt

data class PreparedVideoAttachment(
    val videoFile: File,
    val thumbnailFile: File,
    val durationSec: Int,
    val durationMs: Long,
    val sizeBytes: Long
)

sealed interface VideoPrepareResult {
    data class Success(val video: PreparedVideoAttachment) : VideoPrepareResult
    data class Error(val message: String) : VideoPrepareResult
}

data class ExtractedVideoPayload(
    val framesJpeg: List<ByteArray>,
    val durationSec: Int,
    val transcript: String,
    val transcriptSucceeded: Boolean
)

/**
 * Prepares picked gallery videos on-device for AI understanding:
 * - Enforces <= 3 minutes (180s) and <= 100MB limits with friendly messages.
 * - Copies video via ContentResolver.openInputStream (zero storage permission).
 * - Extracts 1 frame every 2s (max 8 frames spread evenly across the whole clip),
 *   resized to longest side <= 512px, JPEG quality 70.
 * - Extracts audio track via AudioTools and transcribes using SharedAiService (Whisper).
 *   If audio/transcription fails, continues seamlessly with frames only.
 */
object VideoUnderstandingHelper {

    private const val TAG = "VideoUnderstanding"
    const val MAX_DURATION_MS = 180_000L // 3 minutes
    const val MAX_FILE_SIZE_BYTES = 100L * 1024L * 1024L // 100 MB
    const val MAX_FRAMES = 8
    const val FRAME_INTERVAL_MS = 2_000L
    const val FRAME_MAX_SIDE = 512
    const val FRAME_JPEG_QUALITY = 70

    const val TOO_LONG_MESSAGE =
        "Ye video bahut lambi hai. Meharbani kar ke 3 minute aur 100MB se chhota clip chunein."

    fun formatDurationMmSs(durationSec: Int): String {
        val safe = durationSec.coerceAtLeast(0)
        val mins = safe / 60
        val secs = safe % 60
        return "%d:%02d".format(mins, secs)
    }

    internal fun calculateFrameTimestampsMs(durationMs: Long): List<Long> {
        if (durationMs <= 0L) return listOf(0L)
        val count = (durationMs / FRAME_INTERVAL_MS).toInt().coerceIn(1, MAX_FRAMES)
        if (count == 1) return listOf(durationMs / 2L)
        return List(count) { i ->
            (((i + 0.5) * durationMs.toDouble()) / count.toDouble())
                .toLong()
                .coerceIn(0L, durationMs)
        }
    }

    const val DEFAULT_VIDEO_QUESTION = "Is video mein kya ho raha hai?"

    private val NOISE_TAG_REGEX = Regex("\\[[^\\]]*]|\\([^)]*\\)|♪[^♪]*♪|♫[^♫]*♫|\\d{1,2}:\\d{2}(?::\\d{2})?")
    private val NON_WORD_REGEX = Regex("[^\\p{L}\\p{N}]+")
    private val HALLUCINATED_TRANSCRIPTS = setOf(
        "thank you",
        "thanks",
        "thank you for watching",
        "thanks for watching",
        "subscribe",
        "like and subscribe",
        "please subscribe",
        "bye",
        "okay",
        "you",
        "music",
        "applause",
        "laughter",
        "subtitles by",
        "amara org",
        "shukriya"
    )
    private val REFUSAL_OR_ERROR_MARKERS = listOf(
        "i can't",
        "i cannot",
        "i'm sorry",
        "i am sorry",
        "sorry, i",
        "as an ai",
        "cannot fulfill",
        "cannot assist",
        "unable to assist",
        "unable to process",
        "unable to view",
        "unable to analyze",
        "cannot analyze",
        "cannot view",
        "can't view",
        "cannot see the image",
        "can't see the image",
        "unable to see",
        "against my",
        "safety policy",
        "content policy",
        "violates",
        "not appropriate",
        "inappropriate content",
        "explicit content",
        "graphic content",
        "nsfw",
        "no image provided",
        "no image attached",
        "server busy",
        "rate limit",
        "error:",
        "failed to",
        "maaf kijiye",
        "madad nahi kar sakta",
        "nahi dekh sakta",
        "معذرت",
        "مدد نہیں کر سکتا",
        "نہیں دیکھ سکتا"
    )
    private val DETAIL_REQUEST_MARKERS = listOf(
        "detail",
        "tafsil",
        "tafseel",
        "step by step",
        "breakdown",
        "har ek",
        "poori",
        "puri",
        "in depth",
        "thorough",
        "تفصیل"
    )

    internal fun userAskedForDetail(question: String): Boolean {
        val lower = question.trim().lowercase()
        return DETAIL_REQUEST_MARKERS.any { lower.contains(it) }
    }

    /**
     * Cleans raw Whisper transcripts and enforces honesty:
     * If empty, noise/tags only, fewer than 3 real words, a single repeated word,
     * or a common silent-video hallucination, returns "" (treated as no speech).
     */
    internal fun cleanTranscript(raw: String): String {
        val stripped = raw
            .replace(NOISE_TAG_REGEX, " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (stripped.isBlank()) return ""
        val lowerPlain = stripped.lowercase().replace(NON_WORD_REGEX, " ").trim()
        if (lowerPlain.isBlank()) return ""
        if (lowerPlain in HALLUCINATED_TRANSCRIPTS || lowerPlain.startsWith("subtitles by") || lowerPlain.contains("amara org") || lowerPlain.contains("www ")) {
            return ""
        }
        val words = lowerPlain.split(" ").filter { it.length >= 2 || it.any(Char::isDigit) }
        if (words.size < 3) return ""
        if (words.toSet().size <= 1) return ""
        return stripped
    }

    /**
     * Returns true if a vision reply is empty, too short to be real, a safety refusal,
     * or an API/system error string so it can be silently discarded.
     */
    internal fun isRefusalOrErrorText(raw: String): Boolean {
        val trimmed = raw.trim()
        if (trimmed.length < 4) return true
        val lower = trimmed.lowercase()
        return REFUSAL_OR_ERROR_MARKERS.any { lower.contains(it) }
    }

    internal fun buildSingleMomentPrompt(): String =
        "Describe what is clearly visible in this moment in 1 to 2 concise factual sentences. " +
            "Mention actions, people, clothing flags or badges, vehicle logos, sign/board text, and number plates if clearly visible. " +
            "Name famous car models accurately when obvious (for example, call a Mercedes G-Wagon a Mercedes G-Wagon, not a van). " +
            "Do not guess unreadable text. Do not mention frames or photos."

    internal fun buildVideoUnderstandingPrompt(
        durationSec: Int,
        transcript: String,
        question: String
    ): String {
        val cleanedSpeech = cleanTranscript(transcript)
        val safeQuestion = question.trim().ifBlank { DEFAULT_VIDEO_QUESTION }
        val wantsDetail = userAskedForDetail(safeQuestion)

        val audioLine = if (cleanedSpeech.isEmpty()) {
            "Audio info: Is video mein koi saaf guftagu ya speech nahi hai (sirf background music ya halka sound ho sakta hai). " +
                "Apni taraf se koi dialogue ya baat bilkul na banao. Agar audio ka zikr karo to sirf itna kaho ke background music ya sound hai, koi guftagu nahi."
        } else {
            "Video mein boli gayi baat: \"$cleanedSpeech\"."
        }

        val lengthRule = if (wantsDetail) {
            "User ne detail maangi hai, is liye achi detail mein likho magar phir bhi ek hi saaf flow rakho."
        } else {
            "Jawab sirf 5 se 8 lines ka do, aasan aur saaf zuban mein, ek hi summary mein. " +
                "Koi headings, bullet tables, ya bar bar dohraye hue sections bilkul mat banao."
        }

        return buildString {
            append("Tum ek natural video assistant ho. Neeche di gayi visual jhalak ek hi musalsal video ($durationSec seconds) ki tartibwar kahani hai. ")
            append(audioLine).append("\n")
            append("Zaroori hidayat:\n")
            append("1. Kabhi bhi 'frame', 'frames', 'frame number', 'tasveer', 'screenshot', 'timestamp list', ya 'missing/skipped frame' ka lafz mat likho. Aisa lagay ke tum ne poori video khud dekhi hai. Waqt ki tartib mein ek flow mein bayan karo (maslan: pehle ye hua, phir ye, aakhir mein ye).\n")
            append("2. Chhoti wazeh cheezon par nazar rakho: kapron par flags ya badges, gariyon ke logos, boards ya sign ka text, aur number plates — sirf tab likho jab saaf nazar aayein. Mashhoor gariyon ka sahi naam lo (maslan Mercedes G-Wagon ko G-Wagon hi kaho, van nahi).\n")
            append("3. ").append(lengthRule).append("\n")
            append("4. Jawab usi zuban mein do jis mein sawal hai (Urdu script mein ho to Urdu script, Roman Urdu mein ho to Roman Urdu, English mein ho to English). Har Urdu ya Roman Urdu lafz ke baad bracket mein English tarjuma bilkul mat likho.\n")
            append("5. Kisi bhi qism ki apology, refusal, ya technical error line mat likho.\n")
            append("User ka sawal: ").append(safeQuestion)
        }
    }

    suspend fun prepareVideoFromUri(
        context: Context,
        uri: Uri,
        folderName: String = "ai_chat_uploads"
    ): VideoPrepareResult = withContext(Dispatchers.IO) {
        val cr = context.contentResolver
        var reportedSize = -1L
        runCatching {
            cr.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (idx >= 0 && !cursor.isNull(idx)) {
                        reportedSize = cursor.getLong(idx)
                    }
                }
            }
        }
        if (reportedSize > MAX_FILE_SIZE_BYTES) {
            return@withContext VideoPrepareResult.Error(TOO_LONG_MESSAGE)
        }

        val targetDir = File(context.filesDir, folderName).apply { mkdirs() }
        val id = UUID.randomUUID().toString()
        val videoFile = File(targetDir, "vid_$id.mp4")

        val copiedSize = try {
            var total = 0L
            cr.openInputStream(uri)?.use { input ->
                videoFile.outputStream().buffered().use { output ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        total += read
                        if (total > MAX_FILE_SIZE_BYTES) {
                            videoFile.delete()
                            return@withContext VideoPrepareResult.Error(TOO_LONG_MESSAGE)
                        }
                        output.write(buf, 0, read)
                    }
                }
            } ?: return@withContext VideoPrepareResult.Error("Could not open selected video. Please try another clip.")
            total
        } catch (t: Throwable) {
            runCatching { videoFile.delete() }
            Log.e(TAG, "Failed copying video: ${t.message}", t)
            return@withContext VideoPrepareResult.Error("Could not load that video. Please try another clip.")
        }

        if (copiedSize <= 0L) {
            runCatching { videoFile.delete() }
            return@withContext VideoPrepareResult.Error("Selected video file is empty.")
        }

        val retriever = MediaMetadataRetriever()
        var durationMs = 0L
        val thumbFile = File(targetDir, "vthumb_$id.jpg")
        try {
            retriever.setDataSource(videoFile.absolutePath)
            durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            if (durationMs > MAX_DURATION_MS) {
                videoFile.delete()
                return@withContext VideoPrepareResult.Error(TOO_LONG_MESSAGE)
            }
            val thumbBmp = retriever.getFrameAtTime(
                (durationMs / 4L).coerceAtLeast(0L) * 1000L,
                MediaMetadataRetriever.OPTION_CLOSEST_SYNC
            ) ?: retriever.getFrameAtTime(0L)
            if (thumbBmp != null) {
                val resized = scaleBitmapToMaxSide(thumbBmp, 640)
                thumbFile.outputStream().buffered().use { out ->
                    resized.compress(Bitmap.CompressFormat.JPEG, 78, out)
                }
                if (resized !== thumbBmp) resized.recycle()
                thumbBmp.recycle()
            }
        } catch (t: Throwable) {
            videoFile.delete()
            runCatching { thumbFile.delete() }
            Log.e(TAG, "Failed inspecting video: ${t.message}", t)
            return@withContext VideoPrepareResult.Error("Could not read that video. Please try another clip.")
        } finally {
            runCatching { retriever.release() }
        }

        VideoPrepareResult.Success(
            PreparedVideoAttachment(
                videoFile = videoFile,
                thumbnailFile = thumbFile,
                durationSec = (durationMs / 1000L).toInt().coerceAtLeast(1),
                durationMs = durationMs,
                sizeBytes = copiedSize
            )
        )
    }

    suspend fun extractFramesAndTranscript(
        context: Context,
        videoFile: File,
        keys: SavedAiKeys
    ): ExtractedVideoPayload = withContext(Dispatchers.IO) {
        val retriever = MediaMetadataRetriever()
        var durationMs = 0L
        val frames = mutableListOf<ByteArray>()
        try {
            retriever.setDataSource(videoFile.absolutePath)
            durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            val timestampsMs = calculateFrameTimestampsMs(durationMs)
            timestampsMs.forEach { tsMs ->
                val bmp = runCatching {
                    retriever.getFrameAtTime(tsMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                        ?: retriever.getFrameAtTime(tsMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST)
                }.getOrNull()
                if (bmp != null) {
                    val scaled = scaleBitmapToMaxSide(bmp, FRAME_MAX_SIDE)
                    val out = ByteArrayOutputStream()
                    val ok = scaled.compress(Bitmap.CompressFormat.JPEG, FRAME_JPEG_QUALITY, out)
                    if (ok && out.size() > 0) {
                        frames += out.toByteArray()
                    }
                    if (scaled !== bmp) scaled.recycle()
                    bmp.recycle()
                }
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Frame extraction error: ${t.message}", t)
        } finally {
            runCatching { retriever.release() }
        }

        // Extract audio & transcribe; if audio extraction or transcription fails, continue with frames only.
        var transcript = ""
        var transcriptOk = false
        var extractedAudioFile: File? = null
        try {
            val audioRes = AudioTools.extractAudioFromVideo(context, Uri.fromFile(videoFile))
            val audio = audioRes.getOrNull()
            if (audio != null && audio.file.exists() && audio.file.length() > 0L) {
                extractedAudioFile = audio.file
                val txRes = SharedAiService.runTranscribe(context, keys, audio.file)
                if (txRes is AiResult.Success && txRes.data.isNotBlank()) {
                    val cleaned = cleanTranscript(txRes.data)
                    if (cleaned.isNotEmpty()) {
                        transcript = cleaned
                        transcriptOk = true
                    }
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Audio transcription skipped, continuing with frames only: ${t.message}")
        } finally {
            runCatching { extractedAudioFile?.delete() }
        }

        ExtractedVideoPayload(
            framesJpeg = frames,
            durationSec = (durationMs / 1000L).toInt().coerceAtLeast(1),
            transcript = transcript,
            transcriptSucceeded = transcriptOk
        )
    }

    private fun scaleBitmapToMaxSide(src: Bitmap, maxSide: Int): Bitmap {
        val longest = max(src.width, src.height)
        if (longest <= maxSide) return src
        val ratio = maxSide.toFloat() / longest.toFloat()
        val newW = (src.width * ratio).roundToInt().coerceIn(1, maxSide)
        val newH = (src.height * ratio).roundToInt().coerceIn(1, maxSide)
        return Bitmap.createScaledBitmap(src, newW, newH, true)
    }
}
