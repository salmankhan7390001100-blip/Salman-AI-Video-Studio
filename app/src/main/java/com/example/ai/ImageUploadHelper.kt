package com.example.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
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

sealed interface ImageLoadResult {
    data class Success(val image: PreparedImageUpload) : ImageLoadResult
    data class Error(val message: String) : ImageLoadResult
}

/**
 * Shared image loader for both AI Chat and AI Image.
 * - Reads strictly via contentResolver.openInputStream(uri) ONCE into an app temp file
 *   (avoids multi-open failures on Photo Picker / cloud / OEM gallery URIs).
 * - Decodes bounds first, then downsamples with inSampleSize (max 1024px) and applies EXIF rotation.
 * - Supports JPG, PNG, WebP (plus HEIC/HEIF on Android 9+ via ImageDecoder fallback).
 * - Saves a clean JPEG inside app storage for both preview and base64 upload.
 * - Never swallows errors silently.
 */
object ImageUploadHelper {

    private const val MAX_DIMENSION_PX = 1024
    private const val MAX_TARGET_BYTES = 1_500_000
    private const val INITIAL_JPEG_QUALITY = 85
    private const val MIN_JPEG_QUALITY = 52

    suspend fun loadAndPrepareImage(
        context: Context,
        uri: Uri,
        folderName: String = "ai_uploads",
        useCacheDir: Boolean = true
    ): ImageLoadResult = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        val resolver = appContext.contentResolver
        val tempFile = File(appContext.cacheDir, "picked_raw_${UUID.randomUUID()}.tmp")

        try {
            // Step 1: Copy URI stream ONCE into a local temp file (never use MediaStore DATA paths)
            val copiedBytes = try {
                resolver.openInputStream(uri)?.use { input ->
                    tempFile.outputStream().buffered().use { output ->
                        input.copyTo(output)
                    }
                } ?: return@withContext ImageLoadResult.Error(
                    "Could not open selected image stream. Try selecting a local gallery photo."
                )
            } catch (sec: SecurityException) {
                return@withContext ImageLoadResult.Error(
                    "Permission to read that photo expired. Please pick the photo again."
                )
            } catch (e: Exception) {
                return@withContext ImageLoadResult.Error(
                    "Could not read photo (${e.javaClass.simpleName}: ${e.localizedMessage ?: "unknown error"})."
                )
            }

            if (copiedBytes <= 0L || !tempFile.exists() || tempFile.length() == 0L) {
                return@withContext ImageLoadResult.Error(
                    "Selected image appears to be empty (0 bytes). Please choose another photo."
                )
            }

            // Step 2: Decode with bounds first + inSampleSize + EXIF rotation from the local temp file
            val decodedBitmap = decodeBitmapSafely(tempFile)
                ?: return@withContext ImageLoadResult.Error(
                    "Image format could not be decoded (${tempFile.length() / 1024} KB). Please try a JPG, PNG, or WebP photo."
                )

            // Step 3: Scale down to max 1024px so large camera photos stay fast and safe
            val scaled = scaleDownIfNeeded(decodedBitmap, MAX_DIMENSION_PX)
            if (scaled !== decodedBitmap) decodedBitmap.recycle()

            // Step 4: Flatten alpha (for transparent PNG/WebP) onto white background and compress to JPEG
            val jpegSource = flattenAlphaIfNeeded(scaled)
            val finalW = jpegSource.width
            val finalH = jpegSource.height
            val jpegBytes = compressToJpegBytes(jpegSource)

            if (jpegSource !== scaled) jpegSource.recycle()
            scaled.recycle()

            if (jpegBytes.isEmpty()) {
                return@withContext ImageLoadResult.Error(
                    "Failed to convert the selected image to JPG. Please try another photo."
                )
            }

            val baseDir = if (useCacheDir) appContext.cacheDir else appContext.filesDir
            val outDir = File(baseDir, folderName).apply { mkdirs() }
            val outFile = File(outDir, "img_${UUID.randomUUID()}.jpg")
            outFile.outputStream().buffered().use { it.write(jpegBytes) }

            ImageLoadResult.Success(
                PreparedImageUpload(
                    file = outFile,
                    mimeType = "image/jpeg",
                    width = finalW,
                    height = finalH,
                    sizeBytes = jpegBytes.size.toLong()
                )
            )
        } catch (oom: OutOfMemoryError) {
            ImageLoadResult.Error("Photo is too large for memory. Please choose a smaller image.")
        } catch (e: Exception) {
            ImageLoadResult.Error(
                "Could not load image: ${e.localizedMessage ?: e.javaClass.simpleName}"
            )
        } finally {
            runCatching { if (tempFile.exists()) tempFile.delete() }
        }
    }

    /** Backward-compatible wrapper returning null on failure. */
    suspend fun prepareAndCacheImage(
        context: Context,
        uri: Uri,
        folderName: String = "ai_uploads"
    ): PreparedImageUpload? = when (val res = loadAndPrepareImage(context, uri, folderName)) {
        is ImageLoadResult.Success -> res.image
        is ImageLoadResult.Error -> null
    }

    private fun decodeBitmapSafely(tempFile: File): Bitmap? {
        // Primary path: BitmapFactory (bounds first -> inSampleSize -> EXIF rotation)
        val fromFactory = runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(tempFile.absolutePath, bounds)
            if (bounds.outWidth > 0 && bounds.outHeight > 0) {
                val sampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, MAX_DIMENSION_PX)
                val decodeOpts = BitmapFactory.Options().apply {
                    inSampleSize = sampleSize
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                val raw = BitmapFactory.decodeFile(tempFile.absolutePath, decodeOpts) ?: return@runCatching null
                val rotation = readExifRotationDegrees(tempFile)
                val rotated = applyRotation(raw, rotation)
                if (rotated !== raw) raw.recycle()
                rotated
            } else {
                null
            }
        }.getOrNull()

        if (fromFactory != null) return fromFactory

        // Fallback path on Android 9+ (API 28+): ImageDecoder handles HEIC/HEIF, modern WebP, and EXIF automatically
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            return runCatching {
                val source = ImageDecoder.createSource(tempFile)
                ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val sample = calculateInSampleSize(info.size.width, info.size.height, MAX_DIMENSION_PX)
                    if (sample > 1) {
                        decoder.setTargetSampleSize(sample)
                    }
                }
            }.getOrNull()
        }

        return null
    }

    internal fun calculateInSampleSize(width: Int, height: Int, maxDim: Int): Int {
        var sample = 1
        val largest = max(width, height)
        while ((largest / sample) > maxDim * 2) {
            sample *= 2
        }
        return sample.coerceAtLeast(1)
    }

    private fun readExifRotationDegrees(file: File): Int = runCatching {
        val exif = ExifInterface(file.absolutePath)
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

    private fun flattenAlphaIfNeeded(src: Bitmap): Bitmap {
        if (!src.hasAlpha()) return src
        return runCatching {
            val flattened = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(flattened)
            canvas.drawColor(Color.WHITE)
            canvas.drawBitmap(src, 0f, 0f, null)
            flattened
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
