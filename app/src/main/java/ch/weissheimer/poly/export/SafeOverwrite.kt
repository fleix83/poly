package ch.weissheimer.poly.export

import java.io.File
import java.io.IOException
import java.io.OutputStream

/**
 * Replaces a document's content with the finished file [prepared]. Opening the
 * target truncates it, so everything that can fail beforehand (building the
 * new version) must already have happened. If the copy itself breaks off, the
 * content is put back from [backup], a copy of the current document.
 */
fun overwriteSafely(prepared: File, backup: File, openTarget: () -> OutputStream?) {
    if (prepared.length() == 0L) throw IOException("refusing to write an empty document")
    if (backup.length() == 0L) throw IOException("no backup of the original")

    // A failure to open (e.g. no write permission) leaves the target untouched.
    val target = openTarget() ?: throw IOException("no write stream")
    try {
        target.use { out -> prepared.inputStream().use { it.copyTo(out) } }
    } catch (e: Exception) {
        try {
            val restore = openTarget() ?: throw IOException("no write stream")
            restore.use { out -> backup.inputStream().use { it.copyTo(out) } }
        } catch (restoreFailure: Exception) {
            e.addSuppressed(restoreFailure)
        }
        throw e
    }
}
