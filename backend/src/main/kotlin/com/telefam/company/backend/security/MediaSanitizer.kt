package com.telefam.company.backend.security

import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.security.MessageDigest
import java.time.Instant
import java.util.UUID
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam
import javax.imageio.stream.MemoryCacheImageOutputStream

enum class MediaKind(
    val maxInputBytes: Int,
    val targetWidth: Int,
    val targetHeight: Int,
    val quality: Float
) {
    AVATAR(maxInputBytes = 1_048_576, targetWidth = 512, targetHeight = 512, quality = 0.84f),
    BACKGROUND(maxInputBytes = 2_097_152, targetWidth = 1440, targetHeight = 720, quality = 0.84f)
}

sealed interface MediaSanitizeOutcome {
    data class Sanitized(val fileId: String, val storedPath: Path, val sizeBytes: Int) : MediaSanitizeOutcome
    data class Rejected(val reason: String) : MediaSanitizeOutcome
}

class MediaUrlSigner(
    hmacRequestKey: ByteArray,
    val defaultTtlSeconds: Long = 900L // 15 minutes
) {
    private val signingKey: ByteArray = MessageDigest.getInstance("SHA-256")
        .digest("telefam-media-url-v1|".toByteArray(Charsets.UTF_8) + hmacRequestKey)
    private val hexSigRegex = Regex("^[a-f0-9]{64}$")

    fun signLocalUrlIfNeeded(
        rawUrl: String?,
        nowEpochSeconds: Long = Instant.now().epochSecond
    ): String? {
        val trimmed = rawUrl?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val cleanPath = trimmed.substringBefore("?")
        if (!cleanPath.startsWith("/api/v1/media/")) {
            return trimmed
        }
        val fileId = cleanPath.removePrefix("/api/v1/media/")
        if (fileId.isBlank() || fileId.contains("/")) return null
        val exp = nowEpochSeconds + defaultTtlSeconds
        val sig = CryptoPrimitives.hmacSha256Hex(signingKey, "$fileId|$exp".toByteArray(Charsets.UTF_8))
        return "/api/v1/media/$fileId?exp=$exp&sig=$sig"
    }

    fun verify(
        fileId: String,
        expParam: String?,
        sigParam: String?,
        nowEpochSeconds: Long = Instant.now().epochSecond
    ): Boolean {
        val exp = expParam?.toLongOrNull() ?: return false
        if (exp < nowEpochSeconds || exp > nowEpochSeconds + 3600L) return false
        val sig = sigParam?.trim().orEmpty()
        if (!hexSigRegex.matches(sig)) return false
        val expected = CryptoPrimitives.hmacSha256Hex(signingKey, "$fileId|$exp".toByteArray(Charsets.UTF_8))
        return CryptoPrimitives.constantTimeEquals(sig, expected)
    }
}

class MediaSanitizer(storageDirPath: String) {
    private val mediaRoot: Path = Paths.get(storageDirPath).toAbsolutePath().normalize()
    private val safeFileIdRegex = Regex("^srv_[a-f0-9]{32}\\.jpg$")

    init {
        Files.createDirectories(mediaRoot)
    }

    fun sanitizeAndStore(rawBytes: ByteArray, kind: MediaKind): MediaSanitizeOutcome {
        if (rawBytes.isEmpty() || rawBytes.size > kind.maxInputBytes) {
            return MediaSanitizeOutcome.Rejected("size_out_of_bounds")
        }
        val detectedMime = sniffAllowedImageMagicBytes(rawBytes)
            ?: return MediaSanitizeOutcome.Rejected("disallowed_magic_bytes")

        val decoded = decodeBoundsCheckedImage(rawBytes, detectedMime)
            ?: return MediaSanitizeOutcome.Rejected("corrupt_or_oversized_image")

        val reencoded = reencodeCleanJpeg(
            source = decoded,
            targetWidth = kind.targetWidth,
            targetHeight = kind.targetHeight,
            quality = kind.quality
        ) ?: return MediaSanitizeOutcome.Rejected("reencode_failed")

        val fileId = "srv_${UUID.randomUUID().toString().replace("-", "").lowercase()}.jpg"
        val resolved = mediaRoot.resolve(fileId).normalize()
        if (!resolved.startsWith(mediaRoot)) {
            return MediaSanitizeOutcome.Rejected("path_traversal_blocked")
        }
        Files.write(resolved, reencoded)
        return MediaSanitizeOutcome.Sanitized(fileId = fileId, storedPath = resolved, sizeBytes = reencoded.size)
    }

    fun resolveSafeMediaFile(fileId: String): Path? {
        if (!safeFileIdRegex.matches(fileId)) return null
        val resolved = mediaRoot.resolve(fileId).normalize()
        if (!resolved.startsWith(mediaRoot)) return null
        return if (Files.isRegularFile(resolved)) resolved else null
    }

    fun deleteMediaByUrlIfLocal(mediaUrl: String?) {
        val fileName = mediaUrl?.substringBefore("?")?.substringAfterLast("/") ?: return
        val safePath = resolveSafeMediaFile(fileName) ?: return
        runCatching { Files.deleteIfExists(safePath) }
    }

    private fun sniffAllowedImageMagicBytes(bytes: ByteArray): String? {
        if (bytes.size < 12) return null
        // JPEG: FF D8 FF
        if (bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()) {
            return "image/jpeg"
        }
        // PNG: 89 50 4E 47 0D 0A 1A 0A
        if (bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte() &&
            bytes[4] == 0x0D.toByte() && bytes[5] == 0x0A.toByte() &&
            bytes[6] == 0x1A.toByte() && bytes[7] == 0x0A.toByte()
        ) {
            return "image/png"
        }
        return null
    }

    private fun decodeBoundsCheckedImage(rawBytes: ByteArray, mimeType: String): BufferedImage? {
        return runCatching {
            val readers = ImageIO.getImageReadersByMIMEType(mimeType)
            if (!readers.hasNext()) return@runCatching null
            val reader = readers.next()
            try {
                ImageIO.createImageInputStream(ByteArrayInputStream(rawBytes)).use { iis ->
                    reader.input = iis
                    val width = reader.getWidth(0)
                    val height = reader.getHeight(0)
                    // Block pixel bombs (> 4096px) or invalid tiny images (< 64px)
                    if (width !in 64..4096 || height !in 64..4096) {
                        return@runCatching null
                    }
                    reader.read(0)
                }
            } finally {
                reader.dispose()
            }
        }.getOrNull()
    }

    private fun reencodeCleanJpeg(
        source: BufferedImage,
        targetWidth: Int,
        targetHeight: Int,
        quality: Float
    ): ByteArray? {
        return runCatching {
            val scale = minOf(
                targetWidth.toDouble() / source.width.toDouble(),
                targetHeight.toDouble() / source.height.toDouble(),
                1.0
            )
            val outW = (source.width * scale).toInt().coerceIn(64, targetWidth)
            val outH = (source.height * scale).toInt().coerceIn(64, targetHeight)

            // Copy into fresh TYPE_INT_RGB canvas — strips all EXIF/XMP/ICC/polyglot metadata
            val clean = BufferedImage(outW, outH, BufferedImage.TYPE_INT_RGB)
            val g = clean.createGraphics()
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            g.drawImage(source, 0, 0, outW, outH, java.awt.Color.WHITE, null)
            g.dispose()

            val out = ByteArrayOutputStream()
            val writer = ImageIO.getImageWritersByFormatName("jpeg").next()
            try {
                val param = writer.defaultWriteParam.apply {
                    compressionMode = ImageWriteParam.MODE_EXPLICIT
                    compressionQuality = quality
                }
                MemoryCacheImageOutputStream(out).use { ios ->
                    writer.output = ios
                    writer.write(null, IIOImage(clean, null, null), param)
                }
            } finally {
                writer.dispose()
            }
            out.toByteArray()
        }.getOrNull()
    }
}
