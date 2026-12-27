package com.example.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt

data class PreparedImageUpload(
    val file: File,
    val mimeType: String,
    val width: Int,
    val height: Int,
    val sizeBytes: Long
)

/**
 * Safely reads, rotates (EXIF), resizes, and compresses a user-selected image
 * before storing locally or sending as inline base64 to Gemini.
 */
object ImageUploadHelper {

    private const val MAX_DIMENSION_PX = 1024
    private const val MAX_TARGET_BYTES = 1_500_000
    private const val INITIAL_JPEG_QUALITY = 84
    private const val MIN_JPEG_QUALITY = 52

    suspend fun prepareAndCacheImage(
        context: Context,
        uri: Uri,
        folderName: String = "ai_uploads"
    ): PreparedImageUpload? = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        val resolver = appContext.contentResolver
        runCatching {
            // 1. Read bounds first to avoid OOM on large camera photos
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            } ?: return@runCatching null

            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                return@runCatching null
            }

            val sampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, MAX_DIMENSION_PX)

            // 2. Read EXIF rotation
            val rotationDegrees = resolver.openInputStream(uri)?.use { stream ->
                readExifRotationDegrees(stream)
            } ?: 0

            // 3. Decode downsampled bitmap
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val rawBitmap = resolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOpts)
            } ?: return@runCatching null

            // 4. Apply orientation and exact max-dimension scaling
            val rotated = applyRotation(rawBitmap, rotationDegrees)
            if (rotated !== rawBitmap) rawBitmap.recycle()

            val scaled = scaleDownIfNeeded(rotated, MAX_DIMENSION_PX)
            if (scaled !== rotated) rotated.recycle()

            // 5. Compress to JPEG staying comfortably under inline request limits
            val compressedBytes = compressToJpegBytes(scaled)
            val finalW = scaled.width
            val finalH = scaled.height
            scaled.recycle()

            if (compressedBytes.isEmpty()) return@runCatching null

            val outDir = File(appContext.filesDir, folderName).apply { mkdirs() }
            val outFile = File(outDir, "img_${UUID.randomUUID()}.jpg")
            outFile.outputStream().buffered().use { it.write(compressedBytes) }

            PreparedImageUpload(
                file = outFile,
                mimeType = "image/jpeg",
                width = finalW,
                height = finalH,
                sizeBytes = compressedBytes.size.toLong()
            )
        }.getOrNull()
    }

    internal fun calculateInSampleSize(width: Int, height: Int, maxDim: Int): Int {
        var sample = 1
        val largest = max(width, height)
        while ((largest / sample) > maxDim * 2) {
            sample *= 2
        }
        return sample.coerceAtLeast(1)
    }

    private fun readExifRotationDegrees(inputStream: java.io.InputStream): Int = runCatching {
        val exif = ExifInterface(inputStream)
        when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90
            ExifInterface.ORIENTATION_ROTATE_180 -> 180
            ExifInterface.ORIENTATION_ROTATE_270 -> 270
            else -> 0
        }
    }.getOrDefault(0)

    private fun applyRotation(src: Bitmap, degrees: Int): Bitmap {
        if (degrees == 0) return src
        val matrix = Matrix().apply { postRotate(degrees.toFloat()) }
        return runCatching {
            Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, true)
        }.getOrDefault(src)
    }

    private fun scaleDownIfNeeded(src: Bitmap, maxDim: Int): Bitmap {
        val largest = max(src.width, src.height)
        if (largest <= maxDim) return src
        val scale = maxDim.toFloat() / largest.toFloat()
        val targetW = (src.width * scale).roundToInt().coerceAtLeast(1)
        val targetH = (src.height * scale).roundToInt().coerceAtLeast(1)
        return runCatching {
            Bitmap.createScaledBitmap(src, targetW, targetH, true)
        }.getOrDefault(src)
    }

    private fun compressToJpegBytes(bitmap: Bitmap): ByteArray {
        val out = ByteArrayOutputStream()
        var quality = INITIAL_JPEG_QUALITY
        while (quality >= MIN_JPEG_QUALITY) {
            out.reset()
            val ok = bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
            if (!ok) return ByteArray(0)
            if (out.size() <= MAX_TARGET_BYTES || quality == MIN_JPEG_QUALITY) {
                return out.toByteArray()
            }
            quality -= 10
        }
        return out.toByteArray()
    }
}
