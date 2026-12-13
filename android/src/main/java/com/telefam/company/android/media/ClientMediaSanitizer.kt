package com.telefam.company.android.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.Rect
import android.media.ExifInterface
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class MediaKindSpec(
    val prefix: String,
    val outWidth: Int,
    val outHeight: Int,
    val maxOutBytes: Int
) {
    AVATAR(prefix = "avatar", outWidth = 512, outHeight = 512, maxOutBytes = 800 * 1024),
    BACKGROUND(prefix = "bg", outWidth = 1440, outHeight = 720, maxOutBytes = 1600 * 1024)
}

data class NormalizedCropRect(
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 1f,
    val bottom: Float = 1f
) {
    fun clamped(): NormalizedCropRect {
        val l = left.coerceIn(0f, 0.92f)
        val t = top.coerceIn(0f, 0.92f)
        val r = right.coerceIn(l + 0.08f, 1f)
        val b = bottom.coerceIn(t + 0.08f, 1f)
        return NormalizedCropRect(l, t, r, b)
    }
}

object ClientMediaSanitizer {
    private const val MAX_INPUT_STREAM_BYTES = 15L * 1024L * 1024L
    private val allowedMimeTypes = setOf("image/jpeg", "image/jpg", "image/png", "image/webp")
    private val allowedExtensions = setOf("jpg", "jpeg", "png", "webp")

    fun stagingDirectory(context: Context): File =
        File(context.noBackupFilesDir, "media_staging").apply { mkdirs() }

    /**
     * Reads URI in isolation, verifies MIME + extension + magic bytes + dimensions,
     * crops & scales into a clean ARGB_8888 bitmap, strips EXIF/GPS/XMP, compresses JPEG,
     * and writes an opaque UUID-renamed file in app-private noBackupFilesDir.
     */
    suspend fun sanitizeCropAndCompress(
        context: Context,
        uri: Uri,
        kind: MediaKindSpec,
        cropRect: NormalizedCropRect = NormalizedCropRect()
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val scheme = uri.scheme?.lowercase()
            require(scheme == "content" || scheme == "file") { "Unsupported URI scheme" }

            val resolver = context.contentResolver
            if (scheme == "content") {
                val reportedMime = resolver.getType(uri)?.lowercase()
                if (reportedMime != null) {
                    require(reportedMime in allowedMimeTypes) { "Unsupported image MIME" }
                }
                val displayName = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { cursor ->
                        if (cursor.moveToFirst()) cursor.getString(0) else null
                    }
                val ext = displayName?.substringAfterLast('.', "")?.lowercase()?.takeIf { it.isNotEmpty() }
                if (ext != null) {
                    require(ext in allowedExtensions) { "Unsupported image extension" }
                }
            }

            val quarantineFile = File(stagingDirectory(context), "quarantine_${UUID.randomUUID()}.tmp")
            try {
                resolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(quarantineFile).use { output ->
                        val buffer = ByteArray(16 * 1024)
                        var total = 0L
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            total += read
                            require(total <= MAX_INPUT_STREAM_BYTES) { "Image exceeds 15 MiB limit" }
                            output.write(buffer, 0, read)
                        }
                    }
                } ?: error("Cannot open image stream")

                val header = ByteArray(16)
                val headerLen = quarantineFile.inputStream().use { it.read(header) }
                require(hasAllowedMagicBytes(header, headerLen)) { "Invalid image signature" }

                val orientationDegrees = runCatching {
                    when (ExifInterface(quarantineFile.absolutePath).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION,
                        ExifInterface.ORIENTATION_NORMAL
                    )) {
                        ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                        ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                        ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                        else -> 0f
                    }
                }.getOrDefault(0f)

                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(quarantineFile.absolutePath, bounds)
                require(bounds.outWidth in 64..8192 && bounds.outHeight in 64..8192) {
                    "Image bounds out of safe range"
                }

                val sampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, 2048, 2048)
                val decodeOpts = BitmapFactory.Options().apply {
                    inSampleSize = sampleSize
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                val rawBitmap = BitmapFactory.decodeFile(quarantineFile.absolutePath, decodeOpts)
                    ?: error("Failed to decode image")

                val oriented = try {
                    if (orientationDegrees != 0f) {
                        val m = Matrix().apply { postRotate(orientationDegrees) }
                        Bitmap.createBitmap(rawBitmap, 0, 0, rawBitmap.width, rawBitmap.height, m, true).also {
                            if (it !== rawBitmap) rawBitmap.recycle()
                        }
                    } else {
                        rawBitmap
                    }
                } catch (t: Throwable) {
                    rawBitmap.recycle()
                    throw t
                }

                val clean = cropAndScaleToCleanRgb(oriented, kind, cropRect.clamped())
                oriented.recycle()

                val jpegBytes = compressWithinLimit(clean, kind.maxOutBytes)
                clean.recycle()

                val outName = "tf_${kind.prefix}_${UUID.randomUUID().toString().replace("-", "").lowercase()}.jpg"
                val outFile = File(stagingDirectory(context), outName)
                FileOutputStream(outFile).use { it.write(jpegBytes) }
                outFile
            } finally {
                quarantineFile.delete()
            }
        }
    }

    /**
     * Loads a safe orientation-corrected downsampled preview bitmap for the interactive cropper UI.
     */
    suspend fun decodePreviewBitmap(context: Context, uri: Uri): Bitmap? = withContext(Dispatchers.IO) {
        runCatching {
            val resolver = context.contentResolver
            val reportedMime = resolver.getType(uri)?.lowercase()
            if (reportedMime != null && reportedMime !in allowedMimeTypes) return@runCatching null

            val bytes = resolver.openInputStream(uri)?.use { input ->
                val baos = ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                var total = 0L
                while (true) {
                    val r = input.read(buf)
                    if (r <= 0) break
                    total += r
                    if (total > MAX_INPUT_STREAM_BYTES) return@runCatching null
                    baos.write(buf, 0, r)
                }
                baos.toByteArray()
            } ?: return@runCatching null

            if (bytes.size < 12 || !hasAllowedMagicBytes(bytes, 16)) return@runCatching null

            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth !in 64..8192 || bounds.outHeight !in 64..8192) return@runCatching null

            val opts = BitmapFactory.Options().apply {
                inSampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, 1080, 1080)
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return@runCatching null
            val deg = runCatching {
                when (ExifInterface(bytes.inputStream()).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
            }.getOrDefault(0f)

            if (deg == 0f) bmp else {
                val m = Matrix().apply { postRotate(deg) }
                Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true).also {
                    if (it !== bmp) bmp.recycle()
                }
            }
        }.getOrNull()
    }

    private fun cropAndScaleToCleanRgb(
        src: Bitmap,
        kind: MediaKindSpec,
        rect: NormalizedCropRect
    ): Bitmap {
        val left = (rect.left * src.width).roundToInt().coerceIn(0, max(0, src.width - 2))
        val top = (rect.top * src.height).roundToInt().coerceIn(0, max(0, src.height - 2))
        val right = (rect.right * src.width).roundToInt().coerceIn(left + 1, src.width)
        val bottom = (rect.bottom * src.height).roundToInt().coerceIn(top + 1, src.height)

        val cropRect = Rect(left, top, right, bottom)
        val out = Bitmap.createBitmap(kind.outWidth, kind.outHeight, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(out)
        canvas.drawColor(android.graphics.Color.WHITE)
        val destRect = Rect(0, 0, kind.outWidth, kind.outHeight)
        val paint = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG or android.graphics.Paint.ANTI_ALIAS_FLAG)
        canvas.drawBitmap(src, cropRect, destRect, paint)
        return out
    }

    private fun compressWithinLimit(bitmap: Bitmap, maxBytes: Int): ByteArray {
        var quality = 88
        var best = ByteArray(0)
        while (quality >= 56) {
            val out = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
            best = out.toByteArray()
            if (best.size <= maxBytes) break
            quality -= 8
        }
        return best
    }

    private fun calculateInSampleSize(width: Int, height: Int, reqW: Int, reqH: Int): Int {
        var inSampleSize = 1
        if (height > reqH || width > reqW) {
            val halfH = height / 2
            val halfW = width / 2
            while ((halfH / inSampleSize) >= reqH && (halfW / inSampleSize) >= reqW) {
                inSampleSize *= 2
            }
        }
        return max(1, inSampleSize)
    }

    private fun hasAllowedMagicBytes(bytes: ByteArray, len: Int): Boolean {
        if (len < 12) return false
        // JPEG: FF D8 FF
        if (bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()) {
            return true
        }
        // PNG: 89 50 4E 47 0D 0A 1A 0A
        if (bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte() &&
            bytes[4] == 0x0D.toByte() && bytes[5] == 0x0A.toByte() &&
            bytes[6] == 0x1A.toByte() && bytes[7] == 0x0A.toByte()
        ) {
            return true
        }
        // WEBP: RIFF....WEBP
        if (bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() && bytes[3] == 'F'.code.toByte() &&
            bytes[8] == 'W'.code.toByte() && bytes[9] == 'E'.code.toByte() &&
            bytes[10] == 'B'.code.toByte() && bytes[11] == 'P'.code.toByte()
        ) {
            return true
        }
        return false
    }
}
