package dev.ivo.droiddrop

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

class ClipboardWriterTest {
    @Test
    fun writesThroughToTheClipboard() {
        val written = mutableListOf<String>()
        assertTrue(ClipboardWriter { written += it }.write("from mac"))
        assertEquals(listOf("from mac"), written)
    }

    @Test
    fun reportsFailureInsteadOfThrowing() {
        assertFalse(ClipboardWriter { throw IllegalStateException("binder transaction too large") }.write("x"))
    }

    @Test
    fun writesImageFileAndReportsFailure() {
        val written = mutableListOf<File>()
        val writer = ClipboardWriter(setClip = {}, setImageFile = { written += it })
        val file = File("clip-1.png")
        assertTrue(writer.writeImage(file))
        assertEquals(listOf(file), written)

        val failing = ClipboardWriter(setClip = {}, setImageFile = { throw SecurityException("denied") })
        assertFalse(failing.writeImage(file))
    }
}
