package dev.ivo.droiddrop

import dev.ivo.droiddrop.core.clipboard.ClipRules
import java.io.File
import java.io.IOException

/**
 * Stores received clipboard images under `cacheDir/clipboard/` so Android's FileProvider can expose them to
 * ClipboardManager. Keeps the latest [maxFiles] images within [maxAgeMillis] so keyboard clipboard history stays valid.
 */
class ClipboardImageStore(
    private val directory: File,
    private val maxFiles: Int = DEFAULT_MAX_FILES,
    private val maxAgeMillis: Long = DEFAULT_MAX_AGE_MILLIS,
    private val now: () -> Long = System::currentTimeMillis,
) {
    /** Writes [data] atomically to `clip-<id>.<ext>` and prunes older files. Returns null on unsupported mime or I/O error. */
    fun save(id: String, mime: String, data: ByteArray): File? {
        val ext = ClipRules.extensionForImageMime(mime) ?: return null
        if (data.isEmpty()) return null
        if (!directory.exists() && !directory.mkdirs() && !directory.isDirectory) return null
        val target = File(directory, "clip-$id.$ext")
        val temp = File(directory, "clip-$id.$ext.tmp")
        return try {
            temp.writeBytes(data)
            if (target.exists()) target.delete()
            if (!temp.renameTo(target)) {
                temp.delete()
                return null
            }
            target.setLastModified(now())
            prune(keep = target)
            target
        } catch (_: IOException) {
            temp.delete()
            null
        } catch (_: SecurityException) {
            temp.delete()
            null
        }
    }

    /** Deletes expired images, stray `.tmp` files, and any images beyond the newest [maxFiles]. */
    fun prune(keep: File? = null) {
        val files = directory.listFiles() ?: return
        val cutoff = now() - maxAgeMillis
        val kept = mutableListOf<File>()
        for (file in files) {
            if (keep != null && file.name == keep.name) continue
            if (!file.isFile || file.name.endsWith(".tmp") || file.lastModified() < cutoff) {
                file.delete()
            } else {
                kept += file
            }
        }
        val remainingLimit = (maxFiles - if (keep != null) 1 else 0).coerceAtLeast(0)
        if (kept.size <= remainingLimit) return
        kept.sortByDescending { it.lastModified() }
        for (i in remainingLimit until kept.size) {
            kept[i].delete()
        }
    }

    companion object {
        const val DEFAULT_MAX_FILES = 10
        const val DEFAULT_MAX_AGE_MILLIS = 7L * 24 * 60 * 60 * 1_000L
    }
}
