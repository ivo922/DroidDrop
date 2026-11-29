package dev.ivo.droiddrop

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.core.content.FileProvider
import java.io.File

/** Applies text or image files to the system clipboard. Never throws; call on the main thread. */
class ClipboardWriter(
    private val setClip: (String) -> Unit,
    private val setImageFile: (File) -> Unit,
) {
    constructor(setClip: (String) -> Unit) : this(
        setClip = setClip,
        setImageFile = { throw UnsupportedOperationException("image clipboard not configured") },
    )
    /** False when the system clipboard rejected the text (for example a binder transaction that is too large). */
    fun write(text: String): Boolean = try {
        setClip(text)
        true
    } catch (e: RuntimeException) {
        false
    }

    /** False when exposing or setting the image URI failed. */
    fun writeImage(file: File): Boolean = try {
        setImageFile(file)
        true
    } catch (e: RuntimeException) {
        false
    }

    companion object {
        fun forContext(context: Context): ClipboardWriter {
            val clipboard = context.getSystemService(ClipboardManager::class.java)
            val resolver = context.contentResolver
            val authority = "${context.packageName}.updates"
            return ClipboardWriter(
                setClip = { text -> clipboard.setPrimaryClip(ClipData.newPlainText("DroidDrop", text)) },
                setImageFile = { file ->
                    val uri = FileProvider.getUriForFile(context, authority, file)
                    clipboard.setPrimaryClip(ClipData.newUri(resolver, "DroidDrop", uri))
                },
            )
        }
    }
}
