package com.example.export

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.media.MediaMetadataRetriever
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.annotation.OptIn
import androidx.core.content.FileProvider
import androidx.core.content.res.ResourcesCompat
import androidx.media3.common.C
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import androidx.media3.effect.RgbMatrix
import androidx.media3.effect.StaticOverlaySettings
import androidx.media3.effect.TextureOverlay
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import com.example.R
import com.example.ai.AiKeyStore
import com.example.ai.VideoTrimmer
import com.example.model.ClipAdjustments
import com.example.model.ClipFitMode
import com.example.model.ColorFilterPreset
import com.example.model.EffectPreset
import com.example.model.ExportResolution
import com.example.model.MediaAsset
import com.example.model.MediaKind
import com.example.model.TextFontOption
import com.example.model.TextStyleConfig
import com.example.model.TimelineClip
import com.example.model.TrackKind
import com.example.model.VideoProject
import com.example.audio.computeFadeGain
import com.example.utils.buildAndroidColorFilter
import com.example.utils.compactMagneticTrack
import com.example.utils.effectiveAdjustments
import com.example.utils.evaluateKeyframes
import com.google.common.collect.ImmutableList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

object VideoExporter {

    @Volatile
    private var activeTransformer: Transformer? = null

    fun cancelActiveExport() {
        runCatching { activeTransformer?.cancel() }
        activeTransformer = null
    }

    private fun getExportDir(context: Context): File =
        File(context.cacheDir, "exports").apply { mkdirs() }

    private fun getAssetCacheDir(context: Context): File =
        File(getExportDir(context), "assets").apply { mkdirs() }

    private fun resolveDrawableBitmap(context: Context, resName: String?): Bitmap? {
        if (resName.isNullOrBlank()) return null
        val id = context.resources.getIdentifier(resName, "drawable", context.packageName)
        if (id == 0) return null
        return BitmapFactory.decodeResource(context.resources, id)
    }

    private fun ensureDrawableTempFile(context: Context, resName: String): File? {
        val outFile = File(getAssetCacheDir(context), "$resName.png")
        if (outFile.exists() && outFile.length() > 0L) return outFile
        val bmp = resolveDrawableBitmap(context, resName) ?: return null
        return runCatching {
            FileOutputStream(outFile).use { out ->
                bmp.compress(Bitmap.CompressFormat.PNG, 92, out)
            }
            bmp.recycle()
            outFile
        }.getOrNull()
    }

    private fun renderStoryboardCardFile(
        context: Context,
        clip: TimelineClip,
        outW: Int,
        outH: Int
    ): File? {
        val outFile = File(getAssetCacheDir(context), "card_${clip.id}.png")
        return runCatching {
            val bmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            paint.shader = LinearGradient(
                0f, 0f, outW.toFloat(), outH.toFloat(),
                intArrayOf(Color.parseColor("#0B1930"), clip.accentHex.toInt(), Color.parseColor("#060913")),
                null, Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, 0f, outW.toFloat(), outH.toFloat(), paint)
            paint.shader = null
            val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = outH * 0.048f
                typeface = resolveTypeface(context, TextFontOption.SPACE_GROTESK, true)
                textAlign = Paint.Align.CENTER
            }
            canvas.drawText(clip.name.uppercase(), outW / 2f, outH / 2f, tp)
            FileOutputStream(outFile).use { out ->
                bmp.compress(Bitmap.CompressFormat.PNG, 90, out)
            }
            bmp.recycle()
            outFile
        }.getOrNull()
    }

    fun loadFrameBitmap(context: Context, asset: MediaAsset?, localTimeSec: Float): Bitmap? {
        if (asset == null) return null
        if (!asset.drawableResName.isNullOrBlank()) {
            return resolveDrawableBitmap(context, asset.drawableResName)
        }
        if (asset.uriString.isBlank()) return null
        return runCatching {
            val uri = Uri.parse(asset.uriString)
            if (asset.kind == MediaKind.VIDEO) {
                val retriever = MediaMetadataRetriever()
                try {
                    if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
                        retriever.setDataSource(uri.path)
                    } else {
                        retriever.setDataSource(context, uri)
                    }
                    val timeUs = (localTimeSec.coerceAtLeast(0f) * 1_000_000f).toLong()
                    retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                } finally {
                    retriever.release()
                }
            } else {
                if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
                    BitmapFactory.decodeFile(uri.path)
                } else {
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        BitmapFactory.decodeStream(stream)
                    }
                }
            }
        }.getOrNull()
    }

    private fun resolveTypeface(context: Context, option: TextFontOption, bold: Boolean): Typeface {
        val resId = when (option) {
            TextFontOption.SPACE_GROTESK -> R.font.space_grotesk
            TextFontOption.MONTSERRAT -> R.font.montserrat
            TextFontOption.INTER -> R.font.inter
            TextFontOption.JETBRAINS_MONO -> R.font.jetbrains_mono
            TextFontOption.URDU_ARABIC -> R.font.noto_sans_arabic
        }
        val base = runCatching { ResourcesCompat.getFont(context, resId) }.getOrNull() ?: Typeface.DEFAULT
        return if (bold) Typeface.create(base, Typeface.BOLD) else base
    }

    private fun hasCustomColorAdjustment(clip: TimelineClip): Boolean {
        if (clip.hdEnhanced) return true
        if (clip.colorFilter != ColorFilterPreset.NONE) return true
        val a = clip.adjustments
        return abs(a.brightness) > 0.01f ||
            abs(a.contrast - 1f) > 0.01f ||
            abs(a.saturation - 1f) > 0.01f ||
            abs(a.exposure) > 0.01f ||
            abs(a.temperature) > 0.01f
    }

    @OptIn(UnstableApi::class)
    private fun createColorMatrixEffect(filter: ColorFilterPreset, adj: ClipAdjustments): RgbMatrix {
        val cm = buildAndroidColorFilter(filter, adj).array
        // Convert Android 4x5 row-major color matrix to OpenGL 4x4 column-major matrix
        val gl = floatArrayOf(
            cm[0], cm[5], cm[10], 0f,
            cm[1], cm[6], cm[11], 0f,
            cm[2], cm[7], cm[12], 0f,
            cm[4] / 255f, cm[9] / 255f, cm[14] / 255f, 1f
        )
        return object : RgbMatrix {
            override fun getMatrix(presentationTimeUs: Long, useHdr: Boolean): FloatArray = gl
        }
    }

    @OptIn(UnstableApi::class)
    private class VolumeFadeAudioProcessor(
        private val targetVolume: Float,
        private val durationSec: Float,
        private val fadeInSec: Float,
        private val fadeOutSec: Float
    ) : BaseAudioProcessor() {
        private var framesProcessed: Long = 0L

        override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
            return if (inputAudioFormat.encoding == C.ENCODING_PCM_16BIT) {
                inputAudioFormat
            } else {
                AudioProcessor.AudioFormat.NOT_SET
            }
        }

        override fun onFlush() {
            framesProcessed = 0L
        }

        override fun onReset() {
            framesProcessed = 0L
        }

        override fun queueInput(inputBuffer: ByteBuffer) {
            val remaining = inputBuffer.remaining()
            if (remaining == 0) return
            val channels = inputAudioFormat.channelCount.coerceAtLeast(1)
            val sampleRate = inputAudioFormat.sampleRate.coerceAtLeast(1)
            val outBuffer = replaceOutputBuffer(remaining)
            outBuffer.order(ByteOrder.LITTLE_ENDIAN)
            val inOrder = inputBuffer.order()
            inputBuffer.order(ByteOrder.LITTLE_ENDIAN)

            val frameCount = remaining / (2 * channels)
            for (f in 0 until frameCount) {
                val localSec = framesProcessed.toFloat() / sampleRate.toFloat()
                val gain = (targetVolume * computeFadeGain(localSec, durationSec, fadeInSec, fadeOutSec)).coerceIn(0f, 1.5f)
                for (c in 0 until channels) {
                    val sample = inputBuffer.short.toInt()
                    val scaled = (sample * gain).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                    outBuffer.putShort(scaled.toShort())
                }
                framesProcessed++
            }
            inputBuffer.order(inOrder)
            outBuffer.flip()
        }
    }

    private fun renderCaptionBitmap(
        context: Context,
        style: TextStyleConfig,
        videoWidth: Int,
        videoHeight: Int
    ): Bitmap? {
        val text = style.content.trim()
        if (text.isEmpty()) return null

        val maxW = (videoWidth * 0.84f).roundToInt().coerceAtLeast(120)
        val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = style.colorHex.toInt()
            textSize = ((style.fontSizeSp / 360f) * videoHeight * 1.15f).coerceIn(18f, 110f)
            typeface = resolveTypeface(context, style.font, style.bold)
        }
        val alignment = when (style.align) {
            "left" -> Layout.Alignment.ALIGN_NORMAL
            "right" -> Layout.Alignment.ALIGN_OPPOSITE
            else -> Layout.Alignment.ALIGN_CENTER
        }
        val layout = StaticLayout.Builder.obtain(text, 0, text.length, textPaint, maxW)
            .setAlignment(alignment)
            .setIncludePad(true)
            .build()

        var widest = 0f
        for (i in 0 until layout.lineCount) {
            widest = maxOf(widest, layout.getLineWidth(i))
        }
        val padX = (videoWidth * 0.03f).roundToInt().coerceAtLeast(12)
        val padY = (videoHeight * 0.015f).roundToInt().coerceAtLeast(8)
        val bmpW = (widest + padX * 2).roundToInt().coerceIn(32, videoWidth)
        val bmpH = (layout.height + padY * 2).coerceIn(24, videoHeight / 2)

        val bmp = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        if (style.showBackground) {
            val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = style.backgroundColorHex.toInt()
            }
            val rect = RectF(0f, 0f, bmpW.toFloat(), bmpH.toFloat())
            canvas.drawRoundRect(rect, padY * 1.1f, padY * 1.1f, pillPaint)
        }
        canvas.save()
        canvas.translate((bmpW - maxW) / 2f, padY.toFloat())
        layout.draw(canvas)
        canvas.restore()
        return bmp
    }

    private fun renderWatermarkBitmap(
        context: Context,
        project: VideoProject,
        videoHeight: Int
    ): Bitmap {
        val b = project.branding
        val pad = (videoHeight * 0.014f * b.scale).coerceAtLeast(8f)
        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = (videoHeight * 0.030f * b.scale).coerceAtLeast(16f)
            typeface = resolveTypeface(context, TextFontOption.SPACE_GROTESK, true)
            alpha = (b.opacity * 255f).roundToInt().coerceIn(0, 255)
        }
        val bounds = Rect()
        labelPaint.getTextBounds(b.label, 0, b.label.length, bounds)
        val boxW = (bounds.width() + pad * 2.4f).roundToInt().coerceAtLeast(48)
        val boxH = (bounds.height() + pad * 1.6f).roundToInt().coerceAtLeast(28)

        val bmp = Bitmap.createBitmap(boxW + 8, boxH + 8, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val rect = RectF(4f, 4f, boxW + 4f, boxH + 4f)
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = b.primaryColorHex.toInt()
            alpha = (b.opacity * 54f).roundToInt().coerceIn(0, 255)
        }
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3f
            color = b.primaryColorHex.toInt()
            alpha = (b.opacity * 235f).roundToInt().coerceIn(0, 255)
        }
        canvas.drawRoundRect(rect, pad * 0.9f, pad * 0.9f, bgPaint)
        canvas.drawRoundRect(rect, pad * 0.9f, pad * 0.9f, strokePaint)
        canvas.drawText(
            b.label,
            rect.centerX() - bounds.width() / 2f - bounds.left,
            rect.centerY() + bounds.height() / 2f - bounds.bottom,
            labelPaint
        )
        return bmp
    }

    private fun computeOutputDimensions(project: VideoProject, resolution: ExportResolution): Pair<Int, Int> {
        val ratio = project.settings.aspectRatio.ratio
        val shortSide = resolution.shortSidePx
        return when {
            ratio < 0.9f -> {
                // Vertical 9:16 -> 720x1280 or 1080x1920
                val w = (shortSide / 2) * 2
                val h = (((shortSide / ratio).roundToInt()) / 2) * 2
                w to h
            }
            ratio > 1.1f -> {
                // Landscape 16:9 -> 1280x720 or 1920x1080
                val h = (shortSide / 2) * 2
                val w = (((shortSide * ratio).roundToInt()) / 2) * 2
                w to h
            }
            else -> {
                // Square 1:1 -> 720x720 or 1080x1080
                val s = (shortSide / 2) * 2
                s to s
            }
        }
    }

    private fun formatEta(secondsLeft: Long): String = when {
        secondsLeft <= 1L -> "~1s left"
        secondsLeft < 60L -> "~${secondsLeft}s left"
        else -> {
            val m = secondsLeft / 60L
            val s = secondsLeft % 60L
            "~${m}m ${s}s left"
        }
    }

    /**
     * Hardware-accelerated fast MP4 export using Jetpack Media3 Transformer.
     * Must be invoked on a coroutine dispatcher; Transformer runs on the Main Looper while
     * MediaCodec & OpenGL encode frames asynchronously on hardware threads without freezing UI.
     */
    @OptIn(UnstableApi::class)
    suspend fun exportWithMedia3Transformer(
        context: Context,
        project: VideoProject,
        resolution: ExportResolution,
        fps: Int = 30,
        includeWatermark: Boolean,
        bitrateOverrideBps: Int = resolution.bitrateBps,
        onProgress: (progress: Float, etaText: String, status: String) -> Unit
    ): File = withContext(Dispatchers.Main) {
        val compactedClips = compactMagneticTrack(project.clips)
        val videoClips = compactedClips
            .filter { it.kind == TrackKind.VIDEO }
            .sortedBy { it.startTime }
        if (videoClips.isEmpty()) {
            throw IllegalStateException("No video or image clips on the main timeline to export.")
        }

        val (outW, outH) = computeOutputDimensions(project, resolution)
        val safeFps = fps.coerceIn(24, 60)
        val videoTrackMuted = project.tracks.firstOrNull { it.kind == TrackKind.VIDEO }?.muted ?: false
        val textTracksVisible = project.tracks.filter { it.kind == TrackKind.TEXT && !it.hidden }.map { it.id }.toSet()
        val textClips = compactedClips.filter { it.trackId in textTracksVisible && it.text != null }

        // Pre-render watermark overlay once: Salman AI logo (bottom-right, 70% opacity) when enabled in Settings
        val useAppLogoWm = includeWatermark && AiKeyStore(context).isLogoWatermarkEnabled()
        val appLogoOverlay: TextureOverlay? = if (useAppLogoWm) {
            VideoTrimmer.createLogoBitmapOverlay(
                context = context,
                sizePx = (outH * 0.11f).roundToInt().coerceIn(56, 128),
                alpha = 0.7f
            )
        } else null
        val wmBitmap: Bitmap? = if (includeWatermark && appLogoOverlay == null && project.branding.enabled) {
            renderWatermarkBitmap(context, project, outH)
        } else null
        val wmSettings: StaticOverlaySettings? = if (wmBitmap != null) {
            val b = project.branding
            StaticOverlaySettings.Builder()
                .setBackgroundFrameAnchor((b.x * 2f).coerceIn(-0.9f, 0.9f), (-b.y * 2f).coerceIn(-0.9f, 0.9f))
                .build()
        } else null

        val videoItems = mutableListOf<EditedMediaItem>()
        for (clip in videoClips) {
            val asset = project.mediaAssets.firstOrNull { it.id == clip.assetId }
            val mediaUri: Uri?
            val isImage: Boolean

            when {
                asset != null && !asset.drawableResName.isNullOrBlank() -> {
                    val tempFile = withContext(Dispatchers.IO) { ensureDrawableTempFile(context, asset.drawableResName) }
                    mediaUri = tempFile?.let { Uri.fromFile(it) }
                    isImage = true
                }
                asset != null && asset.kind == MediaKind.VIDEO && asset.uriString.isNotBlank() -> {
                    mediaUri = Uri.parse(asset.uriString)
                    isImage = false
                }
                asset != null && asset.kind == MediaKind.IMAGE && asset.uriString.isNotBlank() -> {
                    mediaUri = Uri.parse(asset.uriString)
                    isImage = true
                }
                else -> {
                    val cardFile = withContext(Dispatchers.IO) { renderStoryboardCardFile(context, clip, outW, outH) }
                    mediaUri = cardFile?.let { Uri.fromFile(it) }
                    isImage = true
                }
            }

            if (mediaUri == null) continue

            val mediaItemBuilder = MediaItem.Builder().setUri(mediaUri)
            if (isImage) {
                val durMs = (clip.duration.coerceAtLeast(0.5f) * 1000f).toLong()
                mediaItemBuilder.setImageDurationMs(durMs)
            } else {
                val startMs = (clip.sourceStart.coerceAtLeast(0f) * 1000f).toLong()
                val endMs = ((clip.sourceStart + clip.sourceDuration.coerceAtLeast(0.5f)) * 1000f).toLong()
                if (startMs > 0L || (asset != null && endMs < (asset.durationSec * 1000f).toLong() - 200L)) {
                    mediaItemBuilder.setClippingConfiguration(
                        MediaItem.ClippingConfiguration.Builder()
                            .setStartPositionMs(startMs)
                            .setEndPositionMs(endMs)
                            .build()
                    )
                }
            }

            val videoEffects = mutableListOf<Effect>()
            // Collect overlays only when watermark or overlapping caption exists for this clip
            val overlays = mutableListOf<TextureOverlay>()
            val overlappingTexts = textClips.filter { tc ->
                tc.startTime < clip.endTime - 0.05f && tc.endTime > clip.startTime + 0.05f
            }
            for (tc in overlappingTexts) {
                val style = tc.text ?: continue
                val captionBmp = renderCaptionBitmap(context, style, outW, outH) ?: continue
                val ndcY = (-style.yOffset * 2f).coerceIn(-0.88f, 0.88f)
                val settings = StaticOverlaySettings.Builder()
                    .setBackgroundFrameAnchor(0f, ndcY)
                    .build()
                overlays.add(BitmapOverlay.createStaticBitmapOverlay(captionBmp, settings))
            }
            if (appLogoOverlay != null) {
                overlays.add(appLogoOverlay)
            } else if (wmBitmap != null && wmSettings != null) {
                overlays.add(BitmapOverlay.createStaticBitmapOverlay(wmBitmap, wmSettings))
            }

            // Stream-copy / passthrough fast path: if a real video clip has NO effects, NO text, NO watermark,
            // and NO speed/opacity edit, skip Presentation so Media3 Transformer transmuxes without CPU/GPU re-encode!
            val canPassthroughSingleOrMatched = !isImage &&
                !hasCustomColorAdjustment(clip) &&
                overlays.isEmpty() &&
                !clip.hdEnhanced &&
                abs(clip.speed - 1f) <= 0.03f &&
                clip.adjustments.opacity >= 0.99f &&
                (videoClips.size == 1 || (asset != null && maxOf(asset.width, asset.height) > 0 && minOf(asset.width, asset.height) <= resolution.shortSidePx + 32))

            if (!canPassthroughSingleOrMatched) {
                val layoutMode = if (clip.fitMode == ClipFitMode.FILL) {
                    Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP
                } else {
                    Presentation.LAYOUT_SCALE_TO_FIT
                }
                videoEffects.add(Presentation.createForWidthAndHeight(outW, outH, layoutMode))
                if (hasCustomColorAdjustment(clip)) {
                    videoEffects.add(createColorMatrixEffect(clip.colorFilter, effectiveAdjustments(clip)))
                }
                if (overlays.isNotEmpty()) {
                    videoEffects.add(OverlayEffect(ImmutableList.copyOf(overlays)))
                }
            }

            val audioProcessors = mutableListOf<AudioProcessor>()
            val removeAudio = isImage || videoTrackMuted || clip.muted || clip.volume <= 0.01f
            if (!removeAudio && abs(clip.speed - 1f) > 0.03f) {
                audioProcessors.add(SonicAudioProcessor().apply { setSpeed(clip.speed.coerceIn(0.25f, 3f)) })
            }
            if (!removeAudio && (abs(clip.volume - 1f) > 0.02f || clip.fadeIn > 0.02f || clip.fadeOut > 0.02f)) {
                audioProcessors.add(
                    VolumeFadeAudioProcessor(
                        targetVolume = clip.volume,
                        durationSec = clip.duration,
                        fadeInSec = clip.fadeIn,
                        fadeOutSec = clip.fadeOut
                    )
                )
            }

            val editedBuilder = EditedMediaItem.Builder(mediaItemBuilder.build())
                .setRemoveAudio(removeAudio)
                .setEffects(androidx.media3.transformer.Effects(audioProcessors, videoEffects))
            if (isImage) {
                editedBuilder.setFrameRate(safeFps)
            }
            videoItems.add(editedBuilder.build())
        }

        if (videoItems.isEmpty()) {
            throw IllegalStateException("No readable video or image files found for export.")
        }

        val sequences = mutableListOf<EditedMediaItemSequence>()
        sequences.add(EditedMediaItemSequence.withAudioAndVideoFrom(videoItems))

        // Add separate audio track if unmuted audio clips exist
        val unmutedAudioTracks = project.tracks
            .filter { it.kind == TrackKind.AUDIO && !it.muted }
            .map { it.id }
            .toSet()
        val audioItems = compactedClips
            .filter { it.kind == TrackKind.AUDIO && it.trackId in unmutedAudioTracks && !it.muted && it.volume > 0.01f }
            .sortedBy { it.startTime }
            .mapNotNull { clip ->
                val asset = project.mediaAssets.firstOrNull { it.id == clip.assetId && it.uriString.isNotBlank() }
                    ?: return@mapNotNull null
                val startMs = (clip.sourceStart.coerceAtLeast(0f) * 1000f).toLong()
                val endMs = ((clip.sourceStart + clip.sourceDuration.coerceAtLeast(0.25f)) * 1000f).toLong()
                val item = MediaItem.Builder()
                    .setUri(Uri.parse(asset.uriString))
                    .setClippingConfiguration(
                        MediaItem.ClippingConfiguration.Builder()
                            .setStartPositionMs(startMs)
                            .setEndPositionMs(endMs.coerceAtLeast(startMs + 200L))
                            .build()
                    )
                    .build()
                val aProcs = mutableListOf<AudioProcessor>()
                if (abs(clip.speed - 1f) > 0.03f) {
                    aProcs.add(SonicAudioProcessor().apply { setSpeed(clip.speed.coerceIn(0.25f, 3f)) })
                }
                if (abs(clip.volume - 1f) > 0.02f || clip.fadeIn > 0.02f || clip.fadeOut > 0.02f) {
                    aProcs.add(
                        VolumeFadeAudioProcessor(
                            targetVolume = clip.volume,
                            durationSec = clip.duration,
                            fadeInSec = clip.fadeIn,
                            fadeOutSec = clip.fadeOut
                        )
                    )
                }
                EditedMediaItem.Builder(item)
                    .setRemoveVideo(true)
                    .setEffects(androidx.media3.transformer.Effects(aProcs, emptyList()))
                    .build()
            }
        if (audioItems.isNotEmpty()) {
            sequences.add(EditedMediaItemSequence.withAudioFrom(audioItems))
        }

        val composition = Composition.Builder(sequences).build()
        val safeName = project.name.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(28).ifBlank { "salman_video" }
        val stamp = System.currentTimeMillis()
        val outFile = File(getExportDir(context), "${safeName}_$stamp.mp4")
        if (outFile.exists()) outFile.delete()

        val encoderFactory = DefaultEncoderFactory.Builder(context)
            .setRequestedVideoEncoderSettings(
                VideoEncoderSettings.Builder()
                    .setBitrate(bitrateOverrideBps)
                    .build()
            )
            .setEnableFallback(true)
            .build()

        val transformerScope = this
        var finished = false
        var pollJob: Job? = null
        val startedAtMs = System.currentTimeMillis()
        val progressHolder = ProgressHolder()

        try {
            suspendCancellableCoroutine<File> { cont ->
                val transformer = Transformer.Builder(context)
                    .setVideoMimeType(MimeTypes.VIDEO_H264)
                    .setAudioMimeType(MimeTypes.AUDIO_AAC)
                    .setEncoderFactory(encoderFactory)
                    .addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                            finished = true
                            pollJob?.cancel()
                            activeTransformer = null
                            onProgress(1f, "", "Finalizing video...")
                            if (cont.isActive) cont.resume(outFile)
                        }

                        override fun onError(
                            composition: Composition,
                            exportResult: ExportResult,
                            exportException: ExportException
                        ) {
                            finished = true
                            pollJob?.cancel()
                            activeTransformer = null
                            runCatching { if (outFile.exists()) outFile.delete() }
                            val codeName = ExportException.getErrorCodeName(exportException.errorCode)
                            val msg = "${exportException.localizedMessage ?: "Encoder error"} ($codeName)"
                            if (cont.isActive) cont.resumeWithException(IllegalStateException(msg, exportException))
                        }
                    })
                    .build()

                activeTransformer = transformer

                pollJob = transformerScope.launch {
                    while (!finished && cont.isActive) {
                        val state = transformer.getProgress(progressHolder)
                        if (state == Transformer.PROGRESS_STATE_AVAILABLE) {
                            val pct = progressHolder.progress.coerceIn(0, 99)
                            val prog = pct / 100f
                            val elapsedSec = (System.currentTimeMillis() - startedAtMs) / 1000f
                            val etaText = if (prog >= 0.05f && elapsedSec > 0.4f) {
                                val totalEst = elapsedSec / prog
                                formatEta((totalEst - elapsedSec).toLong().coerceAtLeast(1L))
                            } else ""
                            onProgress(prog, etaText, "Exporting $pct% • ${resolution.label}")
                        } else {
                            onProgress(0f, "", "Preparing hardware encoder...")
                        }
                        delay(150L)
                    }
                }

                cont.invokeOnCancellation {
                    finished = true
                    pollJob?.cancel()
                    runCatching { transformer.cancel() }
                    activeTransformer = null
                    runCatching { if (outFile.exists()) outFile.delete() }
                }

                try {
                    transformer.start(composition, outFile.absolutePath)
                } catch (e: Exception) {
                    finished = true
                    pollJob?.cancel()
                    activeTransformer = null
                    runCatching { if (outFile.exists()) outFile.delete() }
                    if (cont.isActive) cont.resumeWithException(e)
                }
            }
        } finally {
            finished = true
            pollJob?.cancel()
        }
    }

    fun drawCompositeFrame(
        context: Context,
        canvas: Canvas,
        width: Int,
        height: Int,
        project: VideoProject,
        timeSec: Float,
        includeWatermark: Boolean,
        imageCache: MutableMap<String, Bitmap?>
    ) {
        val bgColor = project.settings.backgroundColorHex.toInt()
        canvas.drawColor(bgColor)

        val videoTracks = project.tracks.filter { it.kind == TrackKind.VIDEO || it.kind == TrackKind.OVERLAY }
            .filterNot { it.hidden }
            .map { it.id }
            .toSet()

        val activeVisualClips = project.clips
            .filter { it.trackId in videoTracks && timeSec >= it.startTime && timeSec < it.endTime }
            .sortedBy { c -> project.tracks.firstOrNull { it.id == c.trackId }?.order ?: 0 }

        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        if (activeVisualClips.isEmpty()) {
            val grad = LinearGradient(
                0f, 0f, width.toFloat(), height.toFloat(),
                intArrayOf(Color.parseColor("#060913"), Color.parseColor("#0D1B32"), Color.parseColor("#060913")),
                null, Shader.TileMode.CLAMP
            )
            paint.shader = grad
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
            paint.shader = null
        } else {
            activeVisualClips.forEach { clip ->
                val localT = (timeSec - clip.startTime).coerceAtLeast(0f)
                val progress = (localT / clip.duration.coerceAtLeast(0.1f)).coerceIn(0f, 1f)
                val asset = project.mediaAssets.firstOrNull { it.id == clip.assetId }

                val bmp: Bitmap? = if (asset?.kind == MediaKind.VIDEO) {
                    val key = "${asset.id}_${(localT * 4f).roundToInt()}"
                    imageCache.getOrPut(key) { loadFrameBitmap(context, asset, clip.sourceStart + localT * clip.speed) }
                } else {
                    val key = asset?.id ?: clip.id
                    imageCache.getOrPut(key) { loadFrameBitmap(context, asset, 0f) }
                }

                val kfScale = evaluateKeyframes(clip.keyframes.scale, localT, clip.transform.scale)
                val kfRot = evaluateKeyframes(clip.keyframes.rotation, localT, clip.transform.rotation)
                val kfX = evaluateKeyframes(clip.keyframes.x, localT, clip.transform.x)
                val kfY = evaluateKeyframes(clip.keyframes.y, localT, clip.transform.y)
                val kfOpacity = evaluateKeyframes(clip.keyframes.opacity, localT, clip.adjustments.opacity)

                val effectScale = when (clip.effect) {
                    EffectPreset.ZOOM_IN -> 1f + 0.14f * progress * clip.effectIntensity
                    EffectPreset.ZOOM_OUT -> 1.14f - 0.14f * progress * clip.effectIntensity
                    else -> 1f
                }
                val shakeOffset = if (clip.effect == EffectPreset.SHAKE) {
                    sin(localT * 42f) * width * 0.008f * clip.effectIntensity
                } else 0f

                canvas.save()
                canvas.translate(width / 2f + kfX * width * 0.5f + shakeOffset, height / 2f + kfY * height * 0.5f)
                canvas.rotate(kfRot)
                val sx = (if (clip.transform.flipH) -1f else 1f) * kfScale * effectScale
                val sy = (if (clip.transform.flipV) -1f else 1f) * kfScale * effectScale
                canvas.scale(sx, sy)

                paint.alpha = (kfOpacity * 255f).roundToInt().coerceIn(0, 255)
                paint.colorFilter = ColorMatrixColorFilter(buildAndroidColorFilter(clip.colorFilter, effectiveAdjustments(clip)))

                if (bmp != null) {
                    val scale = if (clip.fitMode == ClipFitMode.FILL) {
                        maxOf(width.toFloat() / bmp.width, height.toFloat() / bmp.height)
                    } else {
                        minOf(width.toFloat() / bmp.width, height.toFloat() / bmp.height)
                    }
                    val drawW = bmp.width * scale
                    val drawH = bmp.height * scale
                    val dst = RectF(-drawW / 2f, -drawH / 2f, drawW / 2f, drawH / 2f)
                    canvas.drawBitmap(bmp, null, dst, paint)
                } else {
                    paint.colorFilter = null
                    paint.shader = LinearGradient(
                        -width / 2f, -height / 2f, width / 2f, height / 2f,
                        intArrayOf(Color.parseColor("#0B1930"), clip.accentHex.toInt(), Color.parseColor("#060913")),
                        null, Shader.TileMode.CLAMP
                    )
                    canvas.drawRect(-width / 2f, -height / 2f, width / 2f, height / 2f, paint)
                    paint.shader = null
                }
                canvas.restore()
            }
        }

        val textTracks = project.tracks.filter { it.kind == TrackKind.TEXT && !it.hidden }.map { it.id }.toSet()
        project.clips
            .filter { it.trackId in textTracks && it.text != null && timeSec >= it.startTime && timeSec < it.endTime }
            .forEach { clip ->
                val style = clip.text ?: return@forEach
                val capBmp = renderCaptionBitmap(context, style, width, height) ?: return@forEach
                val cx = width / 2f
                val cy = height / 2f + style.yOffset * height
                canvas.drawBitmap(capBmp, cx - capBmp.width / 2f, cy - capBmp.height / 2f, null)
                capBmp.recycle()
            }

        if (includeWatermark && project.branding.enabled) {
            val b = project.branding
            val wmBmp = renderWatermarkBitmap(context, project, height)
            val cx = width / 2f + b.x * width
            val cy = height / 2f + b.y * height
            canvas.drawBitmap(wmBmp, cx - wmBmp.width / 2f, cy - wmBmp.height / 2f, null)
            wmBmp.recycle()
        }
    }

    suspend fun renderPreviewPng(
        context: Context,
        project: VideoProject,
        timeSec: Float,
        includeWatermark: Boolean
    ): File = withContext(Dispatchers.IO) {
        val outW = project.settings.aspectRatio.width
        val outH = project.settings.aspectRatio.height
        val targetH = 720
        val targetW = ((outW.toFloat() / outH) * targetH).roundToInt().let { if (it % 2 == 0) it else it + 1 }
        val bmp = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        drawCompositeFrame(context, canvas, targetW, targetH, project, timeSec, includeWatermark, mutableMapOf())
        val safeName = project.name.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(28).ifBlank { "studio" }
        val file = File(getExportDir(context), "${safeName}_frame.png")
        FileOutputStream(file).use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 95, out)
        }
        bmp.recycle()
        file
    }

    suspend fun exportSrtFile(context: Context, projectName: String, srtContent: String): File =
        withContext(Dispatchers.IO) {
            val safeName = projectName.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(28).ifBlank { "subtitles" }
            val file = File(getExportDir(context), "${safeName}.srt")
            file.writeText(srtContent, Charsets.UTF_8)
            file
        }

    suspend fun exportJsonFile(context: Context, projectName: String, jsonContent: String): File =
        withContext(Dispatchers.IO) {
            val safeName = projectName.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(28).ifBlank { "project" }
            val file = File(getExportDir(context), "${safeName}.salmanstudio.json")
            file.writeText(jsonContent, Charsets.UTF_8)
            file
        }

    /**
     * Saves exported MP4/PNG into Gallery folder Movies/SalmanAI (or Pictures/SalmanAI)
     * using MediaStore on Android 10+ and MediaScannerConnection on legacy devices.
     * Returns the resulting content Uri when saved successfully.
     */
    fun saveToGalleryWithUri(context: Context, file: File, mimeType: String, displayName: String): Uri? {
        return runCatching {
            val isVideo = mimeType.startsWith("video/")
            val isImage = mimeType.startsWith("image/")
            if (!isVideo && !isImage) return null

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val resolver = context.contentResolver
                val collection = if (isVideo) {
                    MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                } else {
                    MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                }
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                    put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                    put(
                        MediaStore.MediaColumns.RELATIVE_PATH,
                        if (isVideo) "Movies/SalmanAI" else "Pictures/SalmanAI"
                    )
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val uri = resolver.insert(collection, values) ?: return null
                val copied = resolver.openOutputStream(uri)?.use { out ->
                    file.inputStream().buffered().use { input -> input.copyTo(out) }
                    true
                } ?: false
                if (!copied) {
                    resolver.delete(uri, null, null)
                    return null
                }
                val done = ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }
                resolver.update(uri, done, null, null)
                uri
            } else {
                @Suppress("DEPRECATION")
                val baseDir = Environment.getExternalStoragePublicDirectory(
                    if (isVideo) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES
                )
                val targetDir = File(baseDir, "SalmanAI").apply { mkdirs() }
                val targetFile = File(targetDir, displayName)
                file.inputStream().buffered().use { input ->
                    targetFile.outputStream().buffered().use { out -> input.copyTo(out) }
                }
                MediaScannerConnection.scanFile(
                    context,
                    arrayOf(targetFile.absolutePath),
                    arrayOf(mimeType),
                    null
                )
                FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            }
        }.getOrNull()
    }

    fun openExportedMedia(context: Context, galleryUri: Uri?, file: File, mimeType: String) {
        val uri = galleryUri ?: FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val viewIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mimeType)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(Intent.createChooser(viewIntent, "Open exported media")) }
    }

    fun shareFile(context: Context, file: File, mimeType: String, chooserTitle: String, galleryUri: Uri? = null) {
        val uri = galleryUri ?: FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(shareIntent, chooserTitle))
    }
}
