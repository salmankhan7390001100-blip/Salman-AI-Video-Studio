package com.example.ai

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import androidx.annotation.OptIn
import androidx.core.content.FileProvider
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import androidx.media3.effect.StaticOverlaySettings
import androidx.media3.effect.TextureOverlay
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import com.example.R
import com.google.common.collect.ImmutableList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.math.abs

/**
 * Handles exact video duration verification, trimming, free scene-image-to-MP4 rendering,
 * gallery saving, and sharing. File names never contain any provider or model name.
 */
object VideoTrimmer {

    private const val TAG = "VideoTrimmer"
    const val DURATION_TOLERANCE_MS = 350L

    fun buildOutputFileName(seconds: Int, nowMs: Long = System.currentTimeMillis()): String {
        val safeSec = seconds.coerceIn(3, 10)
        val date = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(nowMs))
        return "video_${date}_${safeSec}s.mp4"
    }

    fun getVideoDurationMs(file: File): Long {
        if (!file.exists() || file.length() == 0L) return 0L
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (t: Throwable) {
            Log.w(TAG, "Duration read failed: ${t.message}")
            0L
        } finally {
            runCatching { retriever.release() }
        }
    }

    fun getVideoResolution(file: File): Pair<Int, Int>? {
        if (!file.exists() || file.length() == 0L) return null
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val w = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val h = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val rot = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            if (w <= 0 || h <= 0) null
            else if (rot % 180 != 0) h to w else w to h
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    fun isDurationAcceptable(actualMs: Long, targetSec: Int, toleranceMs: Long = DURATION_TOLERANCE_MS): Boolean {
        val targetMs = targetSec.coerceIn(3, 10) * 1000L
        return actualMs > 0L && abs(actualMs - targetMs) <= toleranceMs
    }

    fun isShorterThanTarget(actualMs: Long, targetSec: Int, toleranceMs: Long = DURATION_TOLERANCE_MS): Boolean {
        val targetMs = targetSec.coerceIn(3, 10) * 1000L
        return actualMs <= 0L || actualMs + toleranceMs < targetMs
    }

    /**
     * Ensures the output file matches [targetDurationSec] seconds exactly.
     * - If input is shorter than [targetDurationSec], returns null (caller must switch provider).
     * - If input is already within tolerance, copies to [outputFile].
     * - If input is longer, trims cleanly from 0..targetDurationSec using Media3 Transformer
     *   (with MediaExtractor/MediaMuxer fallback), then re-verifies final duration.
     */
    @OptIn(UnstableApi::class)
    suspend fun ensureExactDuration(
        context: Context,
        inputFile: File,
        targetDurationSec: Int,
        outputFile: File
    ): File? = withContext(Dispatchers.IO) {
        val targetMs = targetDurationSec.coerceIn(3, 10) * 1000L
        val actualMs = getVideoDurationMs(inputFile)
        if (isShorterThanTarget(actualMs, targetDurationSec)) {
            Log.w(TAG, "Video shorter than target (${actualMs}ms < ${targetMs}ms)")
            return@withContext null
        }
        outputFile.parentFile?.mkdirs()
        if (isDurationAcceptable(actualMs, targetDurationSec)) {
            return@withContext runCatching {
                inputFile.copyTo(outputFile, overwrite = true)
                outputFile
            }.getOrNull()
        }

        // Attempt 1: Media3 Transformer exact clip trim on main looper
        val trimmedByMedia3 = trimWithMedia3(context, inputFile, targetMs, outputFile)
        if (trimmedByMedia3) {
            val verifiedMs = getVideoDurationMs(outputFile)
            if (isDurationAcceptable(verifiedMs, targetDurationSec)) {
                return@withContext outputFile
            }
        }

        // Attempt 2: Fast MediaExtractor + MediaMuxer stream copy trim
        val trimmedByMuxer = trimWithMuxer(inputFile, targetMs, outputFile)
        if (trimmedByMuxer) {
            val verifiedMs = getVideoDurationMs(outputFile)
            if (verifiedMs >= targetMs - 650L && verifiedMs <= targetMs + 650L) {
                return@withContext outputFile
            }
        }

        runCatching { if (outputFile.exists()) outputFile.delete() }
        null
    }

    @OptIn(UnstableApi::class)
    private suspend fun trimWithMedia3(
        context: Context,
        inputFile: File,
        endMs: Long,
        outputFile: File
    ): Boolean = withContext(Dispatchers.Main) {
        runCatching { if (outputFile.exists()) outputFile.delete() }
        suspendCancellableCoroutine { cont ->
            val mediaItem = MediaItem.Builder()
                .setUri(Uri.fromFile(inputFile))
                .setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(0L)
                        .setEndPositionMs(endMs)
                        .build()
                )
                .build()
            val edited = EditedMediaItem.Builder(mediaItem).build()
            val transformer = Transformer.Builder(context)
                .setVideoMimeType(MimeTypes.VIDEO_H264)
                .setAudioMimeType(MimeTypes.AUDIO_AAC)
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                        if (cont.isActive) cont.resume(outputFile.exists() && outputFile.length() > 0L)
                    }

                    override fun onError(
                        composition: Composition,
                        exportResult: ExportResult,
                        exportException: ExportException
                    ) {
                        Log.w(TAG, "Media3 trim failed: ${exportException.message}")
                        if (cont.isActive) cont.resume(false)
                    }
                })
                .build()
            cont.invokeOnCancellation { runCatching { transformer.cancel() } }
            try {
                transformer.start(edited, outputFile.absolutePath)
            } catch (t: Throwable) {
                Log.w(TAG, "Media3 trim start error: ${t.message}")
                if (cont.isActive) cont.resume(false)
            }
        }
    }

    private fun trimWithMuxer(inputFile: File, endMs: Long, outputFile: File): Boolean {
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        return try {
            runCatching { if (outputFile.exists()) outputFile.delete() }
            extractor.setDataSource(inputFile.absolutePath)
            val trackCount = extractor.trackCount
            if (trackCount <= 0) return false
            muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val trackMap = HashMap<Int, Int>()
            var maxBufferSize = 256 * 1024
            for (i in 0 until trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("video/") || mime.startsWith("audio/")) {
                    extractor.selectTrack(i)
                    trackMap[i] = muxer.addTrack(fmt)
                    if (fmt.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                        val size = fmt.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE)
                        if (size > maxBufferSize) maxBufferSize = size
                    }
                }
            }
            if (trackMap.isEmpty()) return false
            muxer.start()
            val endUs = endMs * 1000L
            val buffer = ByteBuffer.allocate(maxBufferSize)
            val info = android.media.MediaCodec.BufferInfo()
            while (true) {
                val trackIndex = extractor.sampleTrackIndex
                if (trackIndex < 0) break
                val sampleTimeUs = extractor.sampleTime
                if (sampleTimeUs > endUs) break
                val size = extractor.readSampleData(buffer, 0)
                if (size < 0) break
                val outTrack = trackMap[trackIndex]
                if (outTrack != null) {
                    info.offset = 0
                    info.size = size
                    info.presentationTimeUs = sampleTimeUs.coerceAtLeast(0L)
                    info.flags = extractor.sampleFlags
                    muxer.writeSampleData(outTrack, buffer, info)
                }
                extractor.advance()
            }
            muxer.stop()
            outputFile.exists() && outputFile.length() > 0L
        } catch (t: Throwable) {
            Log.w(TAG, "Muxer trim failed: ${t.message}")
            runCatching { if (outputFile.exists()) outputFile.delete() }
            false
        } finally {
            runCatching { muxer?.release() }
            runCatching { extractor.release() }
        }
    }

    /**
     * Renders a still HD image (either the user's I2V photo or a generated free scene frame)
     * into an exact-duration H.264 MP4 video using Media3 Transformer.
     */
    @OptIn(UnstableApi::class)
    suspend fun renderImageToExactMp4(
        context: Context,
        imageFile: File,
        width: Int,
        height: Int,
        durationSec: Int,
        outputFile: File
    ): File? = withContext(Dispatchers.Main) {
        if (!imageFile.exists() || imageFile.length() == 0L) return@withContext null
        val safeDurMs = durationSec.coerceIn(3, 10) * 1000L
        outputFile.parentFile?.mkdirs()
        runCatching { if (outputFile.exists()) outputFile.delete() }
        suspendCancellableCoroutine { cont ->
            val mediaItem = MediaItem.Builder()
                .setUri(Uri.fromFile(imageFile))
                .setImageDurationMs(safeDurMs)
                .build()
            val presentation = Presentation.createForWidthAndHeight(
                width,
                height,
                Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP
            )
            val edited = EditedMediaItem.Builder(mediaItem)
                .setFrameRate(30)
                .setDurationUs(safeDurMs * 1000L)
                .setEffects(androidx.media3.transformer.Effects(emptyList(), listOf<androidx.media3.common.Effect>(presentation)))
                .build()
            val transformer = Transformer.Builder(context)
                .setVideoMimeType(MimeTypes.VIDEO_H264)
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                        if (cont.isActive) {
                            val ok = outputFile.exists() && outputFile.length() > 0L
                            cont.resume(if (ok) outputFile else null)
                        }
                    }

                    override fun onError(
                        composition: Composition,
                        exportResult: ExportResult,
                        exportException: ExportException
                    ) {
                        Log.w(TAG, "Scene MP4 render failed: ${exportException.message}")
                        if (cont.isActive) cont.resume(null)
                    }
                })
                .build()
            cont.invokeOnCancellation { runCatching { transformer.cancel() } }
            try {
                transformer.start(edited, outputFile.absolutePath)
            } catch (t: Throwable) {
                Log.w(TAG, "Scene MP4 start failed: ${t.message}")
                if (cont.isActive) cont.resume(null)
            }
        }
    }

    /**
     * Verifies via MediaExtractor whether the MP4 actually contains an audio track.
     */
    fun hasAudioTrack(file: File): Boolean {
        if (!file.exists() || file.length() == 0L) return false
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(file.absolutePath)
            for (i in 0 until extractor.trackCount) {
                val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) return true
            }
            false
        } catch (t: Throwable) {
            Log.w(TAG, "hasAudioTrack check failed: ${t.message}")
            false
        } finally {
            runCatching { extractor.release() }
        }
    }

    /**
     * Builds a small rounded-square app logo overlay anchored bottom-right at 70% opacity.
     */
    @OptIn(UnstableApi::class)
    fun createLogoBitmapOverlay(context: Context, sizePx: Int = 84, alpha: Float = 0.7f): BitmapOverlay? {
        return runCatching {
            val raw = BitmapFactory.decodeResource(context.resources, R.drawable.img_salman_logo_1798800463728)
                ?: return null
            val scaled = Bitmap.createScaledBitmap(raw, sizePx, sizePx, true)
            if (scaled != raw) raw.recycle()
            val rounded = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(rounded)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            val rect = Rect(0, 0, sizePx, sizePx)
            val rectF = RectF(rect)
            val radius = sizePx * 0.22f
            canvas.drawRoundRect(rectF, radius, radius, paint)
            paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
            canvas.drawBitmap(scaled, rect, rect, paint)
            scaled.recycle()

            val settings = StaticOverlaySettings.Builder()
                .setAlphaScale(alpha.coerceIn(0.1f, 1f))
                .setBackgroundFrameAnchor(0.84f, -0.86f)
                .setOverlayFrameAnchor(0.5f, -0.5f)
                .build()
            BitmapOverlay.createStaticBitmapOverlay(rounded, settings)
        }.onFailure {
            Log.w(TAG, "Logo watermark overlay creation failed: ${it.message}")
        }.getOrNull()
    }

    /**
     * Single-pass Media3 Transformer merge:
     * - Combines [videoFile] + optional [voiceWavFile] + optional bottom-right 70% app logo watermark.
     * - Trims to [targetDurationSec] exactly.
     * - If [voiceWavFile] is provided, verifies the final MP4 contains an audio track;
     *   retries ONCE on failure, and NEVER silently saves a silent video.
     */
    @OptIn(UnstableApi::class)
    suspend fun mergeVoiceAndLogoSinglePass(
        context: Context,
        videoFile: File,
        voiceWavFile: File?,
        targetDurationSec: Int,
        addLogoWatermark: Boolean,
        outputFile: File,
        onProgress: ((String) -> Unit)? = null
    ): AiResult<File> = withContext(Dispatchers.IO) {
        val expectsAudio = voiceWavFile != null && voiceWavFile.exists() && voiceWavFile.length() > 44L
        if (!expectsAudio && !addLogoWatermark) {
            return@withContext AiResult.Success(videoFile)
        }

        val maxAttempts = if (expectsAudio) 2 else 1
        var lastError = "Merge failed"
        for (attempt in 1..maxAttempts) {
            onProgress?.invoke(
                if (attempt == 1) "Merging voice & watermark..."
                else "Retrying voice merge (attempt 2)..."
            )
            val ok = runSinglePassMergeOnce(
                context = context,
                videoFile = videoFile,
                voiceWavFile = if (expectsAudio) voiceWavFile else null,
                targetDurationSec = targetDurationSec,
                addLogoWatermark = addLogoWatermark,
                outputFile = outputFile
            )
            if (ok && outputFile.exists() && outputFile.length() > 0L) {
                if (!expectsAudio || hasAudioTrack(outputFile)) {
                    return@withContext AiResult.Success(outputFile)
                }
                lastError = "Merged video was missing audio track after attempt $attempt"
                Log.w(TAG, lastError)
            } else {
                lastError = "Media3 single-pass merge failed on attempt $attempt"
            }
        }
        if (expectsAudio) {
            runCatching { if (outputFile.exists()) outputFile.delete() }
            AiResult.Error("Voice merge failed: audio track could not be verified. Video was not saved silently ($lastError).")
        } else {
            // If only logo overlay failed, return original video cleanly
            AiResult.Success(videoFile)
        }
    }

    @OptIn(UnstableApi::class)
    private suspend fun runSinglePassMergeOnce(
        context: Context,
        videoFile: File,
        voiceWavFile: File?,
        targetDurationSec: Int,
        addLogoWatermark: Boolean,
        outputFile: File
    ): Boolean = withContext(Dispatchers.Main) {
        outputFile.parentFile?.mkdirs()
        runCatching { if (outputFile.exists()) outputFile.delete() }
        val targetMs = targetDurationSec.coerceIn(3, 10) * 1000L

        suspendCancellableCoroutine { cont ->
            val videoItem = MediaItem.Builder()
                .setUri(Uri.fromFile(videoFile))
                .setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(0L)
                        .setEndPositionMs(targetMs)
                        .build()
                )
                .build()

            val videoEffects = mutableListOf<Effect>()
            if (addLogoWatermark) {
                createLogoBitmapOverlay(context, sizePx = 84, alpha = 0.7f)?.let { overlay ->
                    val overlays: List<TextureOverlay> = listOf(overlay)
                    videoEffects.add(OverlayEffect(ImmutableList.copyOf(overlays)))
                }
            }

            val editedVideo = EditedMediaItem.Builder(videoItem)
                .setRemoveAudio(voiceWavFile != null)
                .setEffects(Effects(emptyList(), videoEffects))
                .build()
            val videoSequence = if (voiceWavFile != null) {
                EditedMediaItemSequence.withVideoFrom(listOf(editedVideo))
            } else {
                EditedMediaItemSequence.withAudioAndVideoFrom(listOf(editedVideo))
            }

            val sequences = mutableListOf(videoSequence)
            if (voiceWavFile != null && voiceWavFile.exists()) {
                val audioItem = MediaItem.Builder()
                    .setUri(Uri.fromFile(voiceWavFile))
                    .setClippingConfiguration(
                        MediaItem.ClippingConfiguration.Builder()
                            .setStartPositionMs(0L)
                            .setEndPositionMs(targetMs)
                            .build()
                    )
                    .build()
                val editedAudio = EditedMediaItem.Builder(audioItem)
                    .setRemoveVideo(true)
                    .build()
                sequences.add(EditedMediaItemSequence.withAudioFrom(listOf(editedAudio)))
            }

            val composition = Composition.Builder(sequences).build()
            val transformer = Transformer.Builder(context)
                .setVideoMimeType(MimeTypes.VIDEO_H264)
                .setAudioMimeType(MimeTypes.AUDIO_AAC)
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                        if (cont.isActive) cont.resume(outputFile.exists() && outputFile.length() > 0L)
                    }

                    override fun onError(
                        composition: Composition,
                        exportResult: ExportResult,
                        exportException: ExportException
                    ) {
                        Log.w(TAG, "Single-pass merge error: ${exportException.message}")
                        if (cont.isActive) cont.resume(false)
                    }
                })
                .build()
            cont.invokeOnCancellation { runCatching { transformer.cancel() } }
            try {
                transformer.start(composition, outputFile.absolutePath)
            } catch (t: Throwable) {
                Log.w(TAG, "Single-pass merge start failed: ${t.message}")
                if (cont.isActive) cont.resume(false)
            }
        }
    }

    fun saveVideoToGallery(context: Context, file: File, displayName: String = file.name): Uri? {
        if (!file.exists() || file.length() == 0L) return null
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
                    put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                    put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/SalmanAI")
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: return null
                resolver.openOutputStream(uri)?.use { out ->
                    file.inputStream().buffered().use { input -> input.copyTo(out) }
                }
                values.clear()
                values.put(MediaStore.Video.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                uri
            } else {
                val dir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES),
                    "SalmanAI"
                ).apply { mkdirs() }
                val dest = File(dir, displayName)
                file.copyTo(dest, overwrite = true)
                MediaScannerConnection.scanFile(context, arrayOf(dest.absolutePath), arrayOf("video/mp4"), null)
                Uri.fromFile(dest)
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Gallery save failed: ${t.message}")
            null
        }
    }

    fun shareVideo(context: Context, file: File): Boolean {
        if (!file.exists()) return false
        return runCatching {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "video/mp4"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(intent, "Share Video").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
            true
        }.getOrDefault(false)
    }
}
