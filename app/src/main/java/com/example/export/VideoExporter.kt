package com.example.export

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
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.content.FileProvider
import androidx.core.content.res.ResourcesCompat
import com.example.R
import com.example.model.EffectPreset
import com.example.model.ExportResolution
import com.example.model.MediaAsset
import com.example.model.MediaKind
import com.example.model.TextFontOption
import com.example.model.TimelineClip
import com.example.model.TrackKind
import com.example.model.VideoProject
import com.example.utils.buildAndroidColorFilter
import com.example.utils.evaluateKeyframes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.coroutines.coroutineContext
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

object VideoExporter {

    private fun getExportDir(context: Context): File =
        File(context.cacheDir, "exports").apply { mkdirs() }

    private fun resolveDrawableBitmap(context: Context, resName: String?): Bitmap? {
        if (resName.isNullOrBlank()) return null
        val id = context.resources.getIdentifier(resName, "drawable", context.packageName)
        if (id == 0) return null
        return BitmapFactory.decodeResource(context.resources, id)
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
            // Subtle studio gradient canvas when no clip at playhead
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

                val transAlpha = if (localT < clip.transitionDuration && clip.transitionDuration > 0.05f) {
                    (localT / clip.transitionDuration).coerceIn(0f, 1f)
                } else 1f
                val fadeAlpha = if (clip.effect == EffectPreset.FADE) {
                    val fi = min(1f, localT / 0.6f)
                    val fo = min(1f, (clip.duration - localT) / 0.6f)
                    min(fi, fo).coerceIn(0f, 1f)
                } else 1f

                canvas.save()
                canvas.translate(width / 2f + kfX * width * 0.5f + shakeOffset, height / 2f + kfY * height * 0.5f)
                canvas.rotate(kfRot)
                val sx = (if (clip.transform.flipH) -1f else 1f) * kfScale * effectScale
                val sy = (if (clip.transform.flipV) -1f else 1f) * kfScale * effectScale
                canvas.scale(sx, sy)

                paint.alpha = (kfOpacity * transAlpha * fadeAlpha * 255f).roundToInt().coerceIn(0, 255)
                paint.colorFilter = ColorMatrixColorFilter(buildAndroidColorFilter(clip.colorFilter, clip.adjustments))

                if (bmp != null) {
                    val scale = maxOf(width.toFloat() / bmp.width, height.toFloat() / bmp.height)
                    val drawW = bmp.width * scale
                    val drawH = bmp.height * scale
                    val dst = RectF(-drawW / 2f, -drawH / 2f, drawW / 2f, drawH / 2f)
                    canvas.drawBitmap(bmp, null, dst, paint)
                } else {
                    // Rich colored scene card fallback for script-to-video scenes without media
                    paint.colorFilter = null
                    val grad = LinearGradient(
                        -width / 2f, -height / 2f, width / 2f, height / 2f,
                        intArrayOf(Color.parseColor("#0B1930"), clip.accentHex.toInt(), Color.parseColor("#060913")),
                        null, Shader.TileMode.CLAMP
                    )
                    paint.shader = grad
                    canvas.drawRect(-width / 2f, -height / 2f, width / 2f, height / 2f, paint)
                    paint.shader = null
                }
                canvas.restore()

                if (clip.effect == EffectPreset.CINEMATIC) {
                    val barPaint = Paint().apply { color = Color.BLACK }
                    val barH = height * 0.10f
                    canvas.drawRect(0f, 0f, width.toFloat(), barH, barPaint)
                    canvas.drawRect(0f, height - barH, width.toFloat(), height.toFloat(), barPaint)
                }
            }
        }

        // Draw active text & Urdu RTL caption clips
        val textTracks = project.tracks.filter { it.kind == TrackKind.TEXT && !it.hidden }.map { it.id }.toSet()
        val activeTextClips = project.clips
            .filter { it.trackId in textTracks && it.text != null && timeSec >= it.startTime && timeSec < it.endTime }

        activeTextClips.forEach { clip ->
            val style = clip.text ?: return@forEach
            val displayText = style.content.trim()
            if (displayText.isEmpty()) return@forEach

            val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = style.colorHex.toInt()
                textSize = (style.fontSizeSp / 360f) * height * 1.15f
                typeface = resolveTypeface(context, style.font, style.bold)
            }
            val maxTextWidth = (width * 0.84f).roundToInt().coerceAtLeast(100)
            val alignment = when (style.align) {
                "left" -> Layout.Alignment.ALIGN_NORMAL
                "right" -> Layout.Alignment.ALIGN_OPPOSITE
                else -> Layout.Alignment.ALIGN_CENTER
            }
            val layout = StaticLayout.Builder.obtain(displayText, 0, displayText.length, textPaint, maxTextWidth)
                .setAlignment(alignment)
                .setIncludePad(true)
                .build()

            val cx = width / 2f
            val cy = height / 2f + style.yOffset * height
            val top = cy - layout.height / 2f
            val left = cx - maxTextWidth / 2f

            if (style.showBackground) {
                var widest = 0f
                for (line in 0 until layout.lineCount) {
                    widest = maxOf(widest, layout.getLineWidth(line))
                }
                val padX = width * 0.028f
                val padY = height * 0.016f
                val bgRect = RectF(
                    cx - widest / 2f - padX,
                    top - padY,
                    cx + widest / 2f + padX,
                    top + layout.height + padY
                )
                val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = style.backgroundColorHex.toInt() }
                canvas.drawRoundRect(bgRect, padY * 1.2f, padY * 1.2f, pillPaint)
            }

            canvas.save()
            canvas.translate(left, top)
            layout.draw(canvas)
            canvas.restore()
        }

        // Draw STV Brand Watermark
        if (includeWatermark && project.branding.enabled) {
            val b = project.branding
            val cx = width / 2f + b.x * width
            val cy = height / 2f + b.y * height
            val pad = (height * 0.014f * b.scale).coerceAtLeast(8f)
            val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = (height * 0.030f * b.scale).coerceAtLeast(16f)
                typeface = resolveTypeface(context, TextFontOption.SPACE_GROTESK, true)
                alpha = (b.opacity * 255f).roundToInt().coerceIn(0, 255)
            }
            val bounds = Rect()
            labelPaint.getTextBounds(b.label, 0, b.label.length, bounds)
            val boxW = bounds.width() + pad * 2.2f
            val boxH = bounds.height() + pad * 1.5f
            val badgeRect = RectF(cx - boxW / 2f, cy - boxH / 2f, cx + boxW / 2f, cy + boxH / 2f)

            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = b.primaryColorHex.toInt()
                alpha = (b.opacity * 46f).roundToInt().coerceIn(0, 255)
            }
            val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 3f
                color = b.primaryColorHex.toInt()
                alpha = (b.opacity * 230f).roundToInt().coerceIn(0, 255)
            }
            canvas.drawRoundRect(badgeRect, pad, pad, bgPaint)
            canvas.drawRoundRect(badgeRect, pad, pad, strokePaint)
            canvas.drawText(
                b.label,
                cx - bounds.width() / 2f - bounds.left,
                cy + bounds.height() / 2f - bounds.bottom,
                labelPaint
            )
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
     * Encodes the full visual timeline into a real H.264 MP4 file using Android's MediaCodec + MediaMuxer.
     */
    suspend fun exportMp4Video(
        context: Context,
        project: VideoProject,
        resolution: ExportResolution,
        fps: Int,
        includeWatermark: Boolean,
        onProgress: (Float) -> Unit
    ): File = withContext(Dispatchers.Default) {
        val ratio = project.settings.aspectRatio.ratio
        val outH = (resolution.heightPx.coerceAtMost(1080) / 16) * 16
        val outW = (((outH * ratio).roundToInt() / 16) * 16).coerceAtLeast(320)
        val safeFps = fps.coerceIn(15, 30)
        val durationSec = project.totalDurationSec.coerceIn(1f, 60f)
        val totalFrames = (durationSec * safeFps).roundToInt().coerceAtLeast(1)

        val safeName = project.name.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(28).ifBlank { "salman_video" }
        val outFile = File(getExportDir(context), "${safeName}.mp4")
        if (outFile.exists()) outFile.delete()

        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, outW, outH).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, outW * outH * 4)
            setInteger(MediaFormat.KEY_FRAME_RATE, safeFps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }

        val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        val muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var muxerStarted = false
        var trackIndex = -1
        val imageCache = mutableMapOf<String, Bitmap?>()

        try {
            encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val inputSurface = encoder.createInputSurface()
            encoder.start()
            val bufferInfo = MediaCodec.BufferInfo()
            var writtenFrames = 0L
            val frameDurationUs = 1_000_000L / safeFps

            fun drainEncoder(endOfStream: Boolean) {
                if (endOfStream) encoder.signalEndOfInputStream()
                var loops = 0
                while (loops < 300) {
                    loops++
                    val status = encoder.dequeueOutputBuffer(bufferInfo, 10_000L)
                    when {
                        status == MediaCodec.INFO_TRY_AGAIN_LATER -> if (!endOfStream) return
                        status == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            check(!muxerStarted) { "Output format changed twice" }
                            trackIndex = muxer.addTrack(encoder.outputFormat)
                            muxer.start()
                            muxerStarted = true
                        }
                        status >= 0 -> {
                            val encoded = encoder.getOutputBuffer(status)
                            if (encoded != null && (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && bufferInfo.size > 0 && muxerStarted) {
                                encoded.position(bufferInfo.offset)
                                encoded.limit(bufferInfo.offset + bufferInfo.size)
                                bufferInfo.presentationTimeUs = writtenFrames * frameDurationUs
                                writtenFrames++
                                muxer.writeSampleData(trackIndex, encoded, bufferInfo)
                            }
                            encoder.releaseOutputBuffer(status, false)
                            if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) return
                        }
                    }
                }
            }

            for (frame in 0 until totalFrames) {
                coroutineContext.ensureActive()
                val timeSec = frame.toFloat() / safeFps
                val canvas = inputSurface.lockCanvas(null)
                try {
                    drawCompositeFrame(context, canvas, outW, outH, project, timeSec, includeWatermark, imageCache)
                } finally {
                    inputSurface.unlockCanvasAndPost(canvas)
                }
                drainEncoder(endOfStream = false)
                onProgress((frame + 1).toFloat() / totalFrames)
            }
            drainEncoder(endOfStream = true)
            inputSurface.release()
        } finally {
            imageCache.values.forEach { it?.recycle() }
            runCatching { encoder.stop() }
            runCatching { encoder.release() }
            if (muxerStarted) runCatching { muxer.stop() }
            runCatching { muxer.release() }
        }
        outFile
    }

    fun saveToGallery(context: Context, file: File, mimeType: String, displayName: String): Boolean {
        return runCatching {
            val resolver = context.contentResolver
            val isVideo = mimeType.startsWith("video/")
            val isImage = mimeType.startsWith("image/")
            if (!isVideo && !isImage) return false

            val collection = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                if (isVideo) {
                    android.provider.MediaStore.Video.Media.getContentUri(android.provider.MediaStore.VOLUME_EXTERNAL_PRIMARY)
                } else {
                    android.provider.MediaStore.Images.Media.getContentUri(android.provider.MediaStore.VOLUME_EXTERNAL_PRIMARY)
                }
            } else {
                if (isVideo) android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                else android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            }

            val values = android.content.ContentValues().apply {
                put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                put(android.provider.MediaStore.MediaColumns.MIME_TYPE, mimeType)
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                    put(
                        android.provider.MediaStore.MediaColumns.RELATIVE_PATH,
                        if (isVideo) "Movies/SalmanAIStudio" else "Pictures/SalmanAIStudio"
                    )
                    put(android.provider.MediaStore.MediaColumns.IS_PENDING, 1)
                }
            }

            val uri = resolver.insert(collection, values) ?: return false
            resolver.openOutputStream(uri)?.use { out ->
                file.inputStream().use { input -> input.copyTo(out) }
            } ?: run {
                resolver.delete(uri, null, null)
                return false
            }

            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                val doneValues = android.content.ContentValues().apply {
                    put(android.provider.MediaStore.MediaColumns.IS_PENDING, 0)
                }
                resolver.update(uri, doneValues, null, null)
            }
            true
        }.getOrDefault(false)
    }

    fun shareFile(context: Context, file: File, mimeType: String, chooserTitle: String) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(shareIntent, chooserTitle))
    }
}
