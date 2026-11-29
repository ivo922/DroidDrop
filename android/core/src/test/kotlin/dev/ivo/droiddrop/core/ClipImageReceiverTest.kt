package dev.ivo.droiddrop.core

import dev.ivo.droiddrop.core.clipboard.ClipImageReceiver
import dev.ivo.droiddrop.core.clipboard.ClipRules
import dev.ivo.droiddrop.core.clipboard.ReceivedClipImage
import dev.ivo.droiddrop.core.protocol.Frame
import dev.ivo.droiddrop.core.protocol.Message
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ClipImageReceiverTest {
    private val id1 = "6f1c0d2e-8a4b-4c3d-9e5f-0a1b2c3d4e5f"
    private val id2 = "1a2b3c4d-5e6f-4a1b-8c2d-3e4f5a6b7c8d"

    @Test
    fun reassemblesChunksAndVerifiesSha256() {
        val receiver = ClipImageReceiver()
        val data = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 1, 2, 3, 4)
        val sha = ClipRules.sha256Hex(data)
        receiver.start(Message.ClipImage(id1, "image/png", data.size.toLong(), sha))

        val first = receiver.chunk(Frame.Chunk(id1, 0, data.copyOfRange(0, 4)))
        assertTrue(first.consumed)
        assertNull(first.completed)

        // Chunk for another transfer (e.g. a concurrent file transfer) is untouched.
        val unrelated = receiver.chunk(Frame.Chunk(id2, 0, byteArrayOf(9, 9)))
        assertFalse(unrelated.consumed)
        assertNull(unrelated.completed)

        val second = receiver.chunk(Frame.Chunk(id1, 4, data.copyOfRange(4, 8)))
        assertTrue(second.consumed)
        assertEquals(ReceivedClipImage(id1, "image/png", data, sha), second.completed)

        // Trailing chunk after completion is ignored.
        assertFalse(receiver.chunk(Frame.Chunk(id1, 8, byteArrayOf(0))).consumed)
    }

    @Test
    fun dropsBadHashOutOfOrderAndOverflow() {
        val receiver = ClipImageReceiver()
        val data = byteArrayOf(1, 2, 3, 4)
        val sha = ClipRules.sha256Hex(data)

        receiver.start(Message.ClipImage(id1, "image/png", 4, "0".repeat(64)))
        val badHash = receiver.chunk(Frame.Chunk(id1, 0, data))
        assertTrue(badHash.consumed)
        assertNull(badHash.completed)

        receiver.start(Message.ClipImage(id1, "image/png", 4, sha))
        val badOffset = receiver.chunk(Frame.Chunk(id1, 1, byteArrayOf(2, 3)))
        assertTrue(badOffset.consumed)
        assertNull(badOffset.completed)
        assertFalse(receiver.chunk(Frame.Chunk(id1, 0, data)).consumed)

        receiver.start(Message.ClipImage(id1, "image/png", 4, sha))
        val overflow = receiver.chunk(Frame.Chunk(id1, 0, byteArrayOf(1, 2, 3, 4, 5)))
        assertTrue(overflow.consumed)
        assertNull(overflow.completed)
    }

    @Test
    fun ignoresUnsupportedMimeAndOversize() {
        val receiver = ClipImageReceiver()
        val data = byteArrayOf(1, 2, 3)
        val sha = ClipRules.sha256Hex(data)
        receiver.start(Message.ClipImage(id1, "image/gif", 3, sha))
        assertFalse(receiver.chunk(Frame.Chunk(id1, 0, data)).consumed)

        receiver.start(Message.ClipImage(id1, "image/png", ClipRules.MAX_IMAGE_BYTES + 1L, sha))
        assertFalse(receiver.chunk(Frame.Chunk(id1, 0, data)).consumed)
    }

    @Test
    fun newerClipImageSupersedesOlder() {
        val receiver = ClipImageReceiver()
        val bytes = byteArrayOf(7, 8, 9)
        val sha = ClipRules.sha256Hex(bytes)
        receiver.start(Message.ClipImage(id1, "image/png", 10, "a".repeat(64)))
        receiver.chunk(Frame.Chunk(id1, 0, byteArrayOf(1, 2)))

        receiver.start(Message.ClipImage(id2, "image/webp", 3, sha))
        assertFalse(receiver.chunk(Frame.Chunk(id1, 2, byteArrayOf(3, 4))).consumed)
        val done = receiver.chunk(Frame.Chunk(id2, 0, bytes))
        assertTrue(done.consumed)
        assertEquals(ReceivedClipImage(id2, "image/webp", bytes, sha), done.completed)
    }
}
