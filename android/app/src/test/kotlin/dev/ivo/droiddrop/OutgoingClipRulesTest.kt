package dev.ivo.droiddrop

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream

class OutgoingClipRulesTest {
    @Test
    fun classifiesImageMimeHints() {
        assertEquals("image/png", OutgoingClipRules.imageMimeHint("image/png", listOf("text/plain")))
        assertEquals("image/jpeg", OutgoingClipRules.imageMimeHint("image/jpg", emptyList()))
        assertEquals("image/webp", OutgoingClipRules.imageMimeHint(null, listOf("image/*", "image/webp")))
        assertEquals("image/*", OutgoingClipRules.imageMimeHint("image/*", emptyList()))
        assertEquals("image/png", OutgoingClipRules.imageMimeHint("IMAGE/PNG; charset=utf-8", emptyList()))
        assertNull(OutgoingClipRules.imageMimeHint("text/plain", listOf("application/pdf")))
        assertNull(OutgoingClipRules.imageMimeHint(null, emptyList()))
    }

    @Test
    fun readsBoundedInputWithoutOverflow() {
        val exact = byteArrayOf(1, 2, 3, 4)
        assertArrayEquals(exact, OutgoingClipRules.readBounded(ByteArrayInputStream(exact), 4))
        assertNull(OutgoingClipRules.readBounded(ByteArrayInputStream(exact), 3))
        assertArrayEquals(byteArrayOf(), OutgoingClipRules.readBounded(ByteArrayInputStream(byteArrayOf()), 4))
    }
}
