package ch.weissheimer.poly.export

import java.io.File
import java.io.FilterOutputStream
import java.io.IOException
import java.io.OutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SafeOverwriteTest {

    @get:Rule
    val folder = TemporaryFolder()

    private fun file(name: String, content: String): File = folder.newFile(name).apply { writeText(content) }

    /** Writes a few bytes, then fails like a full disk or a vanished provider. */
    private class BreakingStream(out: OutputStream) : FilterOutputStream(out) {
        override fun write(b: ByteArray, off: Int, len: Int) {
            out.write(b, off, 3)
            throw IOException("disk full")
        }
    }

    @Test
    fun `replaces the content`() {
        val original = file("doc", "original, longer than the new one")
        overwriteSafely(file("new", "new"), file("backup", original.readText())) { original.outputStream() }
        assertEquals("new", original.readText())
    }

    @Test
    fun `restores the original when writing breaks off`() {
        val original = file("doc", "original")
        var opened = 0
        assertThrows(IOException::class.java) {
            overwriteSafely(file("new", "new content"), file("backup", "original")) {
                if (opened++ == 0) BreakingStream(original.outputStream()) else original.outputStream()
            }
        }
        assertEquals("original", original.readText())
    }

    @Test
    fun `never opens the original without a complete new version and a backup`() {
        val original = file("doc", "original")
        assertThrows(IOException::class.java) {
            overwriteSafely(file("empty", ""), file("backup", "original")) { original.outputStream() }
        }
        assertThrows(IOException::class.java) {
            overwriteSafely(file("new", "new"), File(folder.root, "missing")) { original.outputStream() }
        }
        assertEquals("original", original.readText())
    }
}
