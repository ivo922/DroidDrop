package dev.ivo.droiddrop.core.clipboard

import dev.ivo.droiddrop.core.protocol.Frame
import dev.ivo.droiddrop.core.protocol.Message
import java.io.ByteArrayOutputStream

/** A verified clipboard image received from the peer. */
class ReceivedClipImage(
    val id: String,
    val mime: String,
    val data: ByteArray,
    val sha256: String,
) {
    override fun equals(other: Any?): Boolean =
        this === other || (other is ReceivedClipImage &&
            id == other.id && mime == other.mime && sha256 == other.sha256 && data.contentEquals(other.data))

    override fun hashCode(): Int {
        var result = id.hashCode()
        result = 31 * result + mime.hashCode()
        result = 31 * result + sha256.hashCode()
        result = 31 * result + data.contentHashCode()
        return result
    }
}

/**
 * Reassembles incoming `clip_image` chunks on one session (SPEC §4.2, §8). Not thread-safe; call from the session
 * reader thread.
 */
class ClipImageReceiver {
    data class ChunkResult(val consumed: Boolean, val completed: ReceivedClipImage?)

    private class Active(
        val id: String,
        val mime: String,
        val size: Int,
        val sha256: String,
        val buffer: ByteArrayOutputStream = ByteArrayOutputStream(),
    )

    private var active: Active? = null

    /** Starts receiving a new image, superseding any in-progress one. Unsupported or oversized images are ignored. */
    fun start(message: Message.ClipImage) {
        active = null
        if (!ClipRules.acceptIncomingImage(message)) return
        active = Active(message.id, message.mime, message.size.toInt(), message.sha256)
    }

    /** Feeds a chunk frame. `consumed` is true when `chunk.transferId` belonged to the active clipboard image. */
    fun chunk(chunk: Frame.Chunk): ChunkResult {
        val current = active?.takeIf { it.id == chunk.transferId } ?: return ChunkResult(consumed = false, completed = null)
        val received = current.buffer.size()
        if (chunk.offset != received.toLong() || chunk.data.size > current.size - received) {
            active = null
            return ChunkResult(consumed = true, completed = null)
        }
        current.buffer.write(chunk.data)
        if (current.buffer.size() < current.size) {
            return ChunkResult(consumed = true, completed = null)
        }
        active = null
        val bytes = current.buffer.toByteArray()
        if (ClipRules.sha256Hex(bytes) != current.sha256) {
            return ChunkResult(consumed = true, completed = null)
        }
        return ChunkResult(consumed = true, completed = ReceivedClipImage(current.id, current.mime, bytes, current.sha256))
    }

    fun reset() {
        active = null
    }
}
