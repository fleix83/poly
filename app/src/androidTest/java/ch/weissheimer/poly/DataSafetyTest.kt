package ch.weissheimer.poly

import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.ExifInterface
import android.net.Uri
import ch.weissheimer.poly.annotation.AnnotationType
import ch.weissheimer.poly.core.DocumentFormat
import ch.weissheimer.poly.data.db.AnnotationEntity
import ch.weissheimer.poly.export.Exporter
import ch.weissheimer.poly.export.ImageExporter
import ch.weissheimer.poly.viewer.pdf.PdfPageStore
import ch.weissheimer.poly.viewer.pdf.PdfPasswordRequiredException
import ch.weissheimer.poly.viewer.pdf.PdfWrongPasswordException
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Things that would cost users their documents, privacy or markings. */
class DataSafetyTest {

    private fun protectedPdf(name: String, userPassword: String, keyLength: Int = 256): File {
        PDFBoxResourceLoader.init(targetContext)
        val file = testFile(name)
        PDDocument.load(createPdf("plain-$name", pages = 2)).use { document ->
            val permissions = AccessPermission().apply { setCanPrint(false) }
            document.protect(
                StandardProtectionPolicy("owner", userPassword, permissions).apply { encryptionKeyLength = keyLength }
            )
            document.save(file)
        }
        return file
    }

    private fun decryptedLeftovers() = File(targetContext.cacheDir, "pdf")
        .listFiles { file -> file.name.endsWith(PdfPageStore.DECRYPTED_SUFFIX) }.orEmpty().toList()

    @Test
    fun wrongPasswordIsRejectedEvenAfterTheRightOne() = runBlocking<Unit> {
        val file = protectedPdf("enc.pdf", "right")
        val hash = UUID.randomUUID().toString()
        suspend fun open(password: String?): Throwable? {
            val store = PdfPageStore(targetContext, Uri.fromFile(file), hash)
            return runCatching {
                store.open(password)
                assertEquals(2, store.pageCount)
                store.renderPage(1, 200)
            }.exceptionOrNull().also { store.close() }
        }
        assertTrue(open(null) is PdfPasswordRequiredException)
        assertTrue(open("wrong") is PdfWrongPasswordException)
        assertEquals(null, open("right"))
        assertTrue(open("wrong") is PdfWrongPasswordException)
        assertEquals(emptyList<File>(), decryptedLeftovers())
    }

    @Test
    fun overwritingKeepsPasswordPermissionsAndMarkings() = runBlocking<Unit> {
        for (keyLength in listOf(128, 256)) {
            val file = protectedPdf("enc-$keyLength.pdf", "right", keyLength)
            val state = viewerState(file, DocumentFormat.PDF)
            state.pdfPassword = "right"
            val points = listOf(0.1f, 0.2f, 0.3f, 0.2f, 0.5f, 0.2f)
            state.annotations.annotations += state.annotations.newShape(AnnotationType.FREEHAND, points, 0)
            state.annotations.annotations += state.annotations.newShape(AnnotationType.FREEHAND, points, 1)

            Exporter.overwritePdf(targetContext, state)

            assertThrows(InvalidPasswordException::class.java) { PDDocument.load(file).close() }
            PDDocument.load(file, "right").use { document ->
                assertTrue(document.isEncrypted)
                assertFalse(document.currentAccessPermission.canPrint())
                for (index in 0..1) {
                    val saved = document.getPage(index).annotations.single()
                    assertEquals("Ink", saved.subtype)
                    val drawing = saved.normalAppearanceStream.contents.use { it.readBytes().decodeToString() }
                    assertTrue("appearance unreadable: $drawing", drawing.trimEnd().endsWith("S"))
                }
            }
        }
    }

    @Test
    fun failedOverwriteLeavesOriginalUntouched() = runBlocking<Unit> {
        val file = protectedPdf("enc-fail.pdf", "right")
        val before = file.readBytes()
        val state = viewerState(file, DocumentFormat.PDF)
        state.pdfPassword = "wrong"
        assertTrue(runCatching { Exporter.overwritePdf(targetContext, state) }.isFailure)
        assertArrayEquals(before, file.readBytes())
    }

    @Test
    fun rotatedPhotoIsExportedUprightForEveryOrientation() = runBlocking<Unit> {
        // Where a dot stored at (300, 50) of 400x200 is displayed, per EXIF tag.
        val expected = mapOf(
            1 to (300 to 50), 2 to (100 to 50), 3 to (100 to 150), 4 to (300 to 150),
            5 to (50 to 300), 6 to (150 to 300), 7 to (150 to 100), 8 to (50 to 100),
        )
        for ((orientation, dot) in expected) {
            val source = testFile("photo.jpg")
            Bitmap.createBitmap(400, 200, Bitmap.Config.ARGB_8888).let { bitmap ->
                Canvas(bitmap).apply {
                    drawColor(Color.WHITE)
                    drawCircle(300f, 50f, 15f, Paint().apply { color = Color.RED })
                }
                source.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) }
            }
            ExifInterface(source.path).apply {
                setAttribute(ExifInterface.TAG_ORIENTATION, orientation.toString())
                saveAttributes()
            }
            val target = testFile("photo-out.jpg")
            target.outputStream().use {
                ImageExporter.flatten(targetContext, Uri.fromFile(source), emptyList(), it, asPng = false)
            }
            val result = BitmapFactory.decodeFile(target.path)
            val (width, height) = if (orientation >= 5) 200 to 400 else 400 to 200
            assertEquals("orientation $orientation", width to height, result.width to result.height)
            val center = result.findRed()!!.center
            assertEquals("orientation $orientation x", dot.first.toFloat(), center.x, 3f)
            assertEquals("orientation $orientation y", dot.second.toFloat(), center.y, 3f)
        }
    }

    private fun annotationRow() = AnnotationEntity(
        id = "a", fileHash = "h", fileUri = "u", format = "PDF", type = "FREEHAND", color = "YELLOW",
        startOffset = null, endOffset = null, quotedText = null, prefix = null, suffix = null,
        pageIndex = 0, points = "0.1,0.1,0.2,0.2", orphaned = false, createdAt = 0, updatedAt = 0,
    )

    @Test
    fun unknownSchemaVersionNeverWipesMarkings() {
        val name = "safety-test.db"
        targetContext.deleteDatabase(name)
        buildDatabase(targetContext, name).run {
            runBlocking { annotationDao().upsert(annotationRow()) }
            close()
        }
        val path = targetContext.getDatabasePath(name).path
        // Pretend the file comes from a version there is no migration for.
        SQLiteDatabase.openDatabase(path, null, SQLiteDatabase.OPEN_READWRITE).use { it.version = 99 }

        val database = buildDatabase(targetContext, name)
        assertThrows(IllegalStateException::class.java) {
            runBlocking { database.annotationDao().byHash("h") }
        }
        database.close()

        SQLiteDatabase.openDatabase(path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            db.rawQuery("SELECT COUNT(*) FROM annotations", null).use {
                it.moveToFirst()
                assertEquals(1, it.getInt(0))
            }
        }
        targetContext.deleteDatabase(name)
    }
}
