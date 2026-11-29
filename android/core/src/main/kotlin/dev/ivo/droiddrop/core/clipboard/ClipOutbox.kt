package dev.ivo.droiddrop.core.clipboard

import dev.ivo.droiddrop.core.protocol.FrameLimits
import dev.ivo.droiddrop.core.protocol.Message
import dev.ivo.droiddrop.core.protocol.MessageCodec
import java.util.UUID

/**
 * Which local clipboard text or image becomes a clip (SPEC §4.2, §8). Thread-safe, no I/O.
 *
 * Echo and sensitivity checks apply to automatic sends only: an explicit tap always sends.
 */
class ClipOutbox(private val makeId: () -> String = { UUID.randomUUID().toString() }) {
    sealed interface Decision {
        data class Send(val clip: Message.Clip) : Decision
        class SendImage(val header: Message.ClipImage, val data: ByteArray) : Decision {
            override fun equals(other: Any?): Boolean =
                this === other || (other is SendImage && header == other.header && data.contentEquals(other.data))

            override fun hashCode(): Int = 31 * header.hashCode() + data.contentHashCode()
        }
        data object Empty : Decision
        data object TooLarge : Decision
        data object Unsupported : Decision
        /** The clip last applied from the Mac (automatic sends only). */
        data object FromMac : Decision
        /** Marked sensitive by a password manager (automatic sends only). */
        data object Sensitive : Decision
    }

    private var lastRemoteHash: ByteArray? = null

    /** Records the text of a clip applied from the Mac. */
    @Synchronized
    fun noteRemote(text: String) {
        lastRemoteHash = ClipRules.sha256Bytes(text.encodeToByteArray())
    }

    /** Records the raw bytes of an image clip applied from the Mac. */
    @Synchronized
    fun noteRemoteImage(bytes: ByteArray) {
        lastRemoteHash = ClipRules.sha256Bytes(bytes)
    }

    /** Records the raw 32-byte SHA-256 digest of a clip applied from the Mac. */
    @Synchronized
    fun noteRemoteHash(sha256: ByteArray) {
        lastRemoteHash = sha256.copyOf()
    }

    @Synchronized
    fun decide(text: String, automatic: Boolean, sensitive: Boolean = false): Decision {
        if (text.isEmpty()) return Decision.Empty
        if (text.encodeToByteArray().size > ClipRules.MAX_TEXT_BYTES) return Decision.TooLarge
        val clip = Message.Clip(makeId(), ClipRules.MIME_TEXT, text)
        // JSON escaping can more than double the text (U+0001 becomes six bytes), so check the frame too.
        if (MessageCodec.encode(clip).size > FrameLimits.MAX_CONTROL_PAYLOAD) return Decision.TooLarge
        if (automatic && sensitive) return Decision.Sensitive
        if (automatic && ClipRules.sha256Bytes(text.encodeToByteArray()).contentEquals(lastRemoteHash)) return Decision.FromMac
        return Decision.Send(clip)
    }

    @Synchronized
    fun decideImage(mime: String, data: ByteArray, automatic: Boolean, sensitive: Boolean = false): Decision {
        if (data.isEmpty()) return Decision.Empty
        if (!ClipRules.isSupportedImageMime(mime)) return Decision.Unsupported
        if (data.size > ClipRules.MAX_IMAGE_BYTES) return Decision.TooLarge
        if (automatic && sensitive) return Decision.Sensitive
        val digest = ClipRules.sha256Bytes(data)
        if (automatic && digest.contentEquals(lastRemoteHash)) return Decision.FromMac
        val header = Message.ClipImage(makeId(), mime, data.size.toLong(), ClipRules.toHex(digest))
        return Decision.SendImage(header, data)
    }
}
