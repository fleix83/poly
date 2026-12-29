package ch.weissheimer.poly

import android.graphics.Color
import android.net.Uri
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import ch.weissheimer.poly.annotation.AnnotationColor
import ch.weissheimer.poly.annotation.AnnotationType
import ch.weissheimer.poly.core.DocumentFormat
import ch.weissheimer.poly.export.Exporter
import ch.weissheimer.poly.export.PdfEmbeddedMarkings
import ch.weissheimer.poly.ui.viewer.ViewerState
import ch.weissheimer.poly.ui.viewer.renderers.PdfViewRenderer
import ch.weissheimer.poly.viewer.pdf.PdfPageStore
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationText
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Markings saved into a PDF and opened again: visible, editable, never doubled. */
class PdfMarkerRoundTripTest {

    @get:Rule
    val compose = createComposeRule()

    private val line = listOf(0.1f, 0.5f, 0.3f, 0.5f, 0.6f, 0.5f)

    private fun ViewerState.mark(points: List<Float> = line, page: Int = 0) {
        annotations.activeColor = AnnotationColor.GREEN
        annotations.annotations += annotations.newShape(AnnotationType.FREEHAND, points, page)
    }

    private fun annotationCount(file: File, password: String = "") =
        PDDocument.load(file, password).use { document -> document.pages.sumOf { it.annotations.size } }

    private fun embeddedIn(file: File, password: String? = null) = runBlocking {
        val store = PdfPageStore(targetContext, Uri.fromFile(file), UUID.randomUUID().toString())
        store.open(password)
        store.embeddedMarkings.also { store.close() }
    }

    private fun protect(file: File) {
        PDFBoxResourceLoader.init(targetContext)
        val plain = testFile("plain-${file.name}").apply { writeBytes(file.readBytes()) }
        PDDocument.load(plain).use {
            it.protect(StandardProtectionPolicy("owner", "right", AccessPermission()).apply { encryptionKeyLength = 256 })
            it.save(file)
        }
    }

    @Test
    fun overwritingTwiceDoesNotDoubleMarkings() = runBlocking<Unit> {
        val file = createPdf("twice.pdf")
        val state = viewerState(file, DocumentFormat.PDF)
        state.mark()
        Exporter.overwritePdf(targetContext, state)
        state.mark(listOf(0.1f, 0.7f, 0.6f, 0.7f), page = 1)
        Exporter.overwritePdf(targetContext, state)
        assertEquals(2, annotationCount(file))
    }

    @Test
    fun savedMarkingsAreShownAndEditableAfterReopening() {
        val file = createPdf("reopen.pdf")
        runBlocking { Exporter.overwritePdf(targetContext, viewerState(file, DocumentFormat.PDF).apply { mark() }) }

        val reopened = viewerState(file, DocumentFormat.PDF)
        compose.setContent { PdfViewRenderer().Content(reopened, Modifier.fillMaxSize()) }
        compose.waitUntil(15_000) { reopened.annotations.loaded }
        val marking = reopened.annotations.annotations.single()
        assertEquals(AnnotationType.FREEHAND, marking.type)
        assertEquals(AnnotationColor.GREEN, marking.color)
        line.zip(marking.points).forEach { (expected, actual) -> assertEquals(expected, actual, 0.001f) }

        compose.waitUntil(15_000) {
            compose.waitForIdle()
            val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
            var green = 0
            for (y in 0 until bitmap.height step 3) for (x in 0 until bitmap.width step 3) {
                val color = bitmap.getPixel(x, y)
                if (Color.green(color) - Color.red(color) > 40 && Color.green(color) > 180) green++
            }
            (green > 500).also { if (it) bitmap.saveScreenshot("reopened_marker") }
        }

        // Saving the reopened file replaces the marking instead of adding to it.
        runBlocking { Exporter.overwritePdf(targetContext, reopened) }
        assertEquals(1, annotationCount(file))

        // Deleting it removes it from the file as well.
        compose.runOnIdle { reopened.annotations.remove(marking) }
        runBlocking { Exporter.overwritePdf(targetContext, reopened) }
        assertEquals(0, annotationCount(file))
    }

    @Test
    fun protectedFileRoundTrip() = runBlocking<Unit> {
        val file = createPdf("protected-round.pdf").also(::protect)
        val state = viewerState(file, DocumentFormat.PDF).apply { pdfPassword = "right"; mark() }
        Exporter.overwritePdf(targetContext, state)
        Exporter.overwritePdf(targetContext, state)
        assertEquals(1, annotationCount(file, "right"))
        assertEquals(AnnotationColor.GREEN, embeddedIn(file, "right").single().color)
    }

    @Test
    fun filesFromEarlierVersionsAreRecognized() {
        val file = createPdf("legacy.pdf")
        runBlocking { Exporter.overwritePdf(targetContext, viewerState(file, DocumentFormat.PDF).apply { mark() }) }
        val legacy = testFile("legacy-untagged.pdf")
        PDDocument.load(file).use { document ->
            document.getPage(0).annotations.single().cosObject.removeItem(COSName.getPDFName("PolyMarker"))
            document.save(legacy)
        }
        assertEquals(1, embeddedIn(legacy).size)
    }

    @Test
    fun annotationsOfOtherAppsStayUntouched() {
        PDFBoxResourceLoader.init(targetContext)
        val file = createPdf("foreign.pdf")
        assertFalse(PdfEmbeddedMarkings.mayContain(file))
        val withNote = testFile("foreign-note.pdf")
        PDDocument.load(file).use { document ->
            val note = PDAnnotationText().apply { contents = "Notiz"; rectangle = PDRectangle(50f, 50f, 20f, 20f) }
            document.getPage(0).annotations = listOf(note)
            document.save(withNote)
        }
        runBlocking { Exporter.overwritePdf(targetContext, viewerState(withNote, DocumentFormat.PDF).apply { mark() }) }

        assertEquals(1, embeddedIn(withNote).size)
        val state = viewerState(withNote, DocumentFormat.PDF).apply { pdfHasEmbeddedMarkings = true }
        compose.runOnIdle { state.annotations.load(null) }
        compose.waitUntil(5_000) { state.annotations.loaded }
        runBlocking { Exporter.overwritePdf(targetContext, state) }
        PDDocument.load(withNote).use { document ->
            assertEquals("Notiz", document.getPage(0).annotations.single().contents)
        }
        assertTrue(embeddedIn(withNote).isEmpty())
    }
}
