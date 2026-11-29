package dev.ivo.droiddrop

import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.Toast
import dev.ivo.droiddrop.core.clipboard.ClipRules
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Pure rules for classifying and reading clipboard items (JVM-testable). */
object OutgoingClipRules {
    /** Returns an image MIME hint when a URI clip represents an image, or null otherwise. */
    fun imageMimeHint(resolvedMime: String?, descriptionMimes: List<String>): String? {
        val candidates = buildList {
            if (!resolvedMime.isNullOrBlank()) add(resolvedMime)
            addAll(descriptionMimes)
        }.map { normalizeMime(it) }.filter { it.startsWith("image/") }
        return candidates.firstOrNull { it != "image/*" } ?: candidates.firstOrNull()
    }

    /** Reads up to [maxBytes] from [input]; returns null if the stream exceeds [maxBytes]. */
    fun readBounded(input: InputStream, maxBytes: Int): ByteArray? {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val read = input.read(buf)
            if (read < 0) break
            total += read
            if (total > maxBytes) return null
            out.write(buf, 0, read)
        }
        return out.toByteArray()
    }

    private fun normalizeMime(raw: String): String {
        val base = raw.substringBefore(';').trim().lowercase()
        return if (base == "image/jpg") "image/jpeg" else base
    }
}

sealed interface ClipboardContent {
    data class Text(val text: String) : ClipboardContent
    data class ImageUri(val uri: Uri, val mimeHint: String) : ClipboardContent
    data object Empty : ClipboardContent
}

data class ClipboardSnapshot(val content: ClipboardContent, val sensitive: Boolean)

/** Activity-side clip sending: reads the clipboard (the caller must have window focus), sends, toasts. */
object OutgoingClip {
    /**
     * Outlives the calling activity, so a translucent send window can finish at once: a clip write can wait behind
     * a file chunk on a stalled socket for up to the 90 s read timeout, and that window would swallow every touch.
     */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private sealed interface PreparedImage {
        class Ready(val mime: String, val data: ByteArray) : PreparedImage
        data object TooLarge : PreparedImage
        data object Unreadable : PreparedImage
    }

    /**
     * Reads the primary clip's text or image URI and whether a password manager marked it sensitive.
     * Must be called while the activity has window focus.
     */
    fun read(context: Context): ClipboardSnapshot {
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        val clip = clipboard.primaryClip ?: return ClipboardSnapshot(ClipboardContent.Empty, false)
        val sensitive = clip.description.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE) == true
        if (clip.itemCount <= 0) return ClipboardSnapshot(ClipboardContent.Empty, sensitive)
        val item = clip.getItemAt(0)
        val uri = item.uri
        if (uri != null) {
            val resolvedMime = runCatching { context.contentResolver.getType(uri) }.getOrNull()
            val descriptionMimes = (0 until clip.description.mimeTypeCount).map { clip.description.getMimeType(it) }
            val imageMime = OutgoingClipRules.imageMimeHint(resolvedMime, descriptionMimes)
            if (imageMime != null) {
                return ClipboardSnapshot(ClipboardContent.ImageUri(uri, imageMime), sensitive)
            }
        }
        // Not coerceToText: it reads a URI's whole file on this thread, and returns the exception text on failure.
        val text = item.text?.toString()
        if (!text.isNullOrEmpty()) return ClipboardSnapshot(ClipboardContent.Text(text), sensitive)
        return ClipboardSnapshot(ClipboardContent.Empty, sensitive)
    }

    /** Sends plain text in the background through the live session and toasts the result. Null text sends as empty. */
    fun send(context: Context, text: String?, automatic: Boolean, sensitive: Boolean = false) {
        val content = if (text.isNullOrEmpty()) ClipboardContent.Empty else ClipboardContent.Text(text)
        send(context, ClipboardSnapshot(content, sensitive), automatic = automatic)
    }

    /**
     * Sends a clipboard snapshot in the background and toasts the result.
     * [onReadDone] runs on the main thread as soon as the caller's URI read grant is no longer needed (immediately for
     * text/empty; right after reading the content URI for an image, before the network send).
     */
    fun send(
        context: Context,
        snapshot: ClipboardSnapshot,
        automatic: Boolean,
        onReadDone: () -> Unit = {},
    ) {
        val app = context.applicationContext
        when (val content = snapshot.content) {
            is ClipboardContent.Text -> {
                onReadDone()
                scope.launch {
                    val result = Clips.link.send(content.text, automatic, snapshot.sensitive)
                    showToast(app, result, automatic)
                }
            }
            ClipboardContent.Empty -> {
                onReadDone()
                scope.launch {
                    val result = Clips.link.send("", automatic, snapshot.sensitive)
                    showToast(app, result, automatic)
                }
            }
            is ClipboardContent.ImageUri -> {
                scope.launch {
                    val prepared = try {
                        readAndPrepareImage(context, content.uri)
                    } finally {
                        withContext(Dispatchers.Main) { onReadDone() }
                    }
                    val result = when (prepared) {
                        is PreparedImage.Ready ->
                            Clips.link.sendImage(prepared.mime, prepared.data, automatic, snapshot.sensitive)
                        PreparedImage.TooLarge -> ClipLink.Result.ImageTooLarge
                        PreparedImage.Unreadable -> ClipLink.Result.Empty
                    }
                    showToast(app, result, automatic)
                }
            }
        }
    }

    private fun readAndPrepareImage(context: Context, uri: Uri): PreparedImage {
        val bytes = try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                OutgoingClipRules.readBounded(input, ClipRules.MAX_IMAGE_BYTES) ?: return PreparedImage.TooLarge
            } ?: return PreparedImage.Unreadable
        } catch (_: SecurityException) {
            return PreparedImage.Unreadable
        } catch (_: IOException) {
            return PreparedImage.Unreadable
        } catch (_: RuntimeException) {
            return PreparedImage.Unreadable
        }
        if (bytes.isEmpty()) return PreparedImage.Unreadable
        val sniffed = ClipRules.sniffImageMime(bytes)
        if (sniffed != null) return PreparedImage.Ready(sniffed, bytes)

        // Transcode other image formats (e.g. HEIC, BMP, GIF) to PNG so the Mac receives a wire-supported format.
        val bitmap = try {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        } catch (_: OutOfMemoryError) {
            return PreparedImage.TooLarge
        } ?: return PreparedImage.Unreadable
        return try {
            val out = ByteArrayOutputStream()
            if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) return PreparedImage.Unreadable
            val png = out.toByteArray()
            if (png.isEmpty()) PreparedImage.Unreadable
            else if (png.size > ClipRules.MAX_IMAGE_BYTES) PreparedImage.TooLarge
            else PreparedImage.Ready("image/png", png)
        } finally {
            bitmap.recycle()
        }
    }

    private suspend fun showToast(app: Context, result: ClipLink.Result, automatic: Boolean) {
        val message = ClipLink.toast(result, PairingStore(app).load()?.name, automatic) ?: return
        withContext(Dispatchers.Main) { Toast.makeText(app, message, Toast.LENGTH_SHORT).show() }
    }
}
