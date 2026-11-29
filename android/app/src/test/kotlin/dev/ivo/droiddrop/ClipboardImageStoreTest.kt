package dev.ivo.droiddrop

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class ClipboardImageStoreTest {
    @TempDir
    lateinit var tempDir: File

    @Test
    fun savesWithExpectedExtensionAndRejectsInvalid() {
        val store = ClipboardImageStore(File(tempDir, "clipboard"))
        val png = store.save("id-1", "image/png", byteArrayOf(1, 2, 3))
        assertNotNull(png)
        assertEquals("clip-id-1.png", png!!.name)
        assertArrayEquals(byteArrayOf(1, 2, 3), png.readBytes())

        val jpg = store.save("id-2", "image/jpeg", byteArrayOf(4, 5))
        assertEquals("clip-id-2.jpg", jpg!!.name)

        assertNull(store.save("id-3", "image/gif", byteArrayOf(1)))
        assertNull(store.save("id-4", "image/png", byteArrayOf()))
    }

    @Test
    fun prunesOldAndExcessFiles() {
        var clock = 1_000_000L
        val dir = File(tempDir, "clipboard")
        val store = ClipboardImageStore(dir, maxFiles = 2, maxAgeMillis = 10_000L, now = { clock })

        val f1 = store.save("1", "image/png", byteArrayOf(1))!!
        clock += 2_000L
        val f2 = store.save("2", "image/png", byteArrayOf(2))!!
        clock += 2_000L
        val f3 = store.save("3", "image/png", byteArrayOf(3))!!

        assertFalse(f1.exists())
        assertTrue(f2.exists())
        assertTrue(f3.exists())

        val strayTmp = File(dir, "leftover.tmp").apply { writeBytes(byteArrayOf(9)) }
        clock += 20_000L
        store.prune()
        assertFalse(strayTmp.exists())
        assertFalse(f2.exists())
        assertFalse(f3.exists())
    }
}
