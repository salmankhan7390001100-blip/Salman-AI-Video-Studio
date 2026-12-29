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

    internal fun buildVideoUnderstandingPrompt(
        durationSec: Int,
        transcript: String,
        question: String
    ): String {
        val safeTranscript = transcript.trim().ifBlank { "(koi audio ya speech nahi mili)" }
        val safeQuestion = question.trim().ifBlank { "Is video mein kya ho raha hai? Detail se batao." }
        return "Ye ek video ke frames hain, tartib se diye gaye hain. " +
            "Video ki kul lambai $durationSec seconds hai. " +
            "Video mein boli gayi baat ye hai: $safeTranscript. " +
            "Ab user ke sawal ka jawab do: $safeQuestion. " +
            "Jawab usi zuban mein do jis mein sawal hai."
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
                    transcript = txRes.data.trim()
                    transcriptOk = true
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
