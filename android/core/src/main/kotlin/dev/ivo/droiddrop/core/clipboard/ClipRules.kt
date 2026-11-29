package dev.ivo.droiddrop.core.clipboard

import dev.ivo.droiddrop.core.protocol.Message
import java.security.MessageDigest

/** Which received clips to apply and image format helpers (SPEC §4.2, §8). */
object ClipRules {
    const val MIME_TEXT = "text/plain"
    const val MAX_TEXT_BYTES = 262_144
    const val MAX_IMAGE_BYTES = 16 * 1024 * 1024
    const val IMAGE_CHUNK_SIZE = 262_144
    val SUPPORTED_IMAGE_MIMES = setOf("image/png", "image/jpeg", "image/webp")

    /** The text to apply, or null when the clip must be ignored: another mime, or more than [MAX_TEXT_BYTES] UTF-8 bytes. */
    fun acceptIncoming(clip: Message.Clip): String? {
        if (clip.mime != MIME_TEXT) return null
        if (clip.text.encodeToByteArray().size > MAX_TEXT_BYTES) return null
        return clip.text
    }

    fun isSupportedImageMime(mime: String): Boolean = mime in SUPPORTED_IMAGE_MIMES

    fun acceptIncomingImage(clip: Message.ClipImage): Boolean =
        clip.mime in SUPPORTED_IMAGE_MIMES && clip.size in 1..MAX_IMAGE_BYTES

    fun extensionForImageMime(mime: String): String? = when (mime) {
        "image/png" -> "png"
        "image/jpeg" -> "jpg"
        "image/webp" -> "webp"
        else -> null
    }

    /** Identifies PNG, JPEG, or WebP from magic bytes, or null for any other data. */
    fun sniffImageMime(bytes: ByteArray): String? {
        if (bytes.size >= 8 &&
            bytes[0] == 0x89.toByte() &&
            bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() &&
            bytes[3] == 0x47.toByte() &&
            bytes[4] == 0x0D.toByte() &&
            bytes[5] == 0x0A.toByte() &&
            bytes[6] == 0x1A.toByte() &&
            bytes[7] == 0x0A.toByte()
        ) {
            return "image/png"
        }
        if (bytes.size >= 3 &&
            bytes[0] == 0xFF.toByte() &&
            bytes[1] == 0xD8.toByte() &&
            bytes[2] == 0xFF.toByte()
        ) {
            return "image/jpeg"
        }
        if (bytes.size >= 12 &&
            bytes[0] == 'R'.code.toByte() &&
            bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() &&
            bytes[3] == 'F'.code.toByte() &&
            bytes[8] == 'W'.code.toByte() &&
            bytes[9] == 'E'.code.toByte() &&
            bytes[10] == 'B'.code.toByte() &&
            bytes[11] == 'P'.code.toByte()
        ) {
            return "image/webp"
        }
        return null
    }

    fun sha256Bytes(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)

    fun sha256Hex(data: ByteArray): String = toHex(sha256Bytes(data))

    fun toHex(bytes: ByteArray): String = buildString(bytes.size * 2) {
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            append(HEX[v ushr 4])
            append(HEX[v and 0x0F])
        }
    }

    private const val HEX = "0123456789abcdef"
}
