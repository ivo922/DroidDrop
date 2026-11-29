package dev.ivo.droiddrop.core

import dev.ivo.droiddrop.core.clipboard.ClipRules
import dev.ivo.droiddrop.core.protocol.Message
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ClipRulesTest {
    private fun clip(mime: String, text: String) = Message.Clip("6f1c0d2e-8a4b-4c3d-9e5f-0a1b2c3d4e5f", mime, text)

    @Test
    fun acceptsPlainText() {
        assertEquals("hi", ClipRules.acceptIncoming(clip("text/plain", "hi")))
    }

    @Test
    fun ignoresOtherMime() {
        assertNull(ClipRules.acceptIncoming(clip("text/html", "<b>hi</b>")))
        assertNull(ClipRules.acceptIncoming(clip("text/plain; charset=utf-8", "hi")))
    }

    @Test
    fun limitCountsUtf8Bytes() {
        assertNotNull(ClipRules.acceptIncoming(clip("text/plain", "a".repeat(262_144))))
        assertNull(ClipRules.acceptIncoming(clip("text/plain", "a".repeat(262_145))))
        assertNull(ClipRules.acceptIncoming(clip("text/plain", "€".repeat(87_382)))) // 262 146 bytes
    }

    @Test
    fun acceptsSupportedImagesWithinLimit() {
        val sha = "a".repeat(64)
        val id = "6f1c0d2e-8a4b-4c3d-9e5f-0a1b2c3d4e5f"
        assertTrue(ClipRules.acceptIncomingImage(Message.ClipImage(id, "image/png", 1, sha)))
        assertTrue(ClipRules.acceptIncomingImage(Message.ClipImage(id, "image/jpeg", ClipRules.MAX_IMAGE_BYTES.toLong(), sha)))
        assertTrue(ClipRules.acceptIncomingImage(Message.ClipImage(id, "image/webp", 100, sha)))
        assertFalse(ClipRules.acceptIncomingImage(Message.ClipImage(id, "image/gif", 100, sha)))
        assertFalse(ClipRules.acceptIncomingImage(Message.ClipImage(id, "image/png", ClipRules.MAX_IMAGE_BYTES + 1L, sha)))
    }

    @Test
    fun sniffsPngJpegAndWebpMagicBytes() {
        assertEquals("image/png", ClipRules.sniffImageMime(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)))
        assertEquals("image/jpeg", ClipRules.sniffImageMime(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())))
        assertEquals("image/webp", ClipRules.sniffImageMime("RIFF1234WEBP".toByteArray()))
        assertNull(ClipRules.sniffImageMime("GIF89a".toByteArray()))
        assertNull(ClipRules.sniffImageMime(byteArrayOf(1, 2)))
    }
}
