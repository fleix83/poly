package ch.weissheimer.poly

import android.graphics.Bitmap
import android.graphics.Color
import ch.weissheimer.poly.annotation.Annotation
import ch.weissheimer.poly.annotation.AnnotationColor
import ch.weissheimer.poly.annotation.AnnotationType
import ch.weissheimer.poly.core.DocumentFormat
import ch.weissheimer.poly.export.PdfAnnotationSaver
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.blend.BlendMode
import com.tom_roush.pdfbox.rendering.ImageType
import com.tom_roush.pdfbox.rendering.PDFRenderer
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Saved strokes must appear exactly where they were drawn on the displayed page. */
class PdfAnnotationSaverTest {

    private fun annotation(type: AnnotationType, points: List<Float>) = Annotation(
        id = "a", fileHash = "h", fileUri = "u", format = DocumentFormat.PDF, type = type,
        color = AnnotationColor.YELLOW, anchor = null, pageIndex = 0, points = points,
        createdAt = 0, updatedAt = 0,
    )

    /** Via pdfbox: the framework PdfRenderer does not draw annotations on older API levels. */
    private fun render(file: File): Bitmap =
        PDDocument.load(file).use { PDFRenderer(it).renderImage(0, 2f, ImageType.ARGB) }

    /** Marker tint on white paper as well as on dark text. */
    private fun isYellow(color: Int) =
        Color.red(color) - Color.blue(color) > 60 && Color.green(color) - Color.blue(color) > 60

    private fun save(rotation: Int, type: AnnotationType, points: List<Float>): File {
        PDFBoxResourceLoader.init(targetContext)
        val source = testFile("saver-src.pdf")
        PDDocument.load(createPdf("saver-base.pdf", pages = 1)).use { document ->
            document.getPage(0).cropBox = PDRectangle(60f, 100f, 400f, 600f)
            document.getPage(0).rotation = rotation
            document.save(source)
        }
        val target = testFile("saver-out.pdf")
        target.outputStream().use {
            PdfAnnotationSaver.save(targetContext, source, listOf(annotation(type, points)), it)
        }
        return target
    }

    @Test
    fun strokeLandsWhereDrawnForEveryRotation() {
        for (rotation in listOf(0, 90, 180, 270)) {
            val bitmap = render(
                save(rotation, AnnotationType.FREEHAND, listOf(0.1f, 0.2f, 0.3f, 0.2f, 0.5f, 0.2f))
            )
            bitmap.saveScreenshot("saved_$rotation")
            fun yellowShare(yFraction: Float): Float {
                val y = (bitmap.height * yFraction).toInt()
                val xs = (bitmap.width * 0.11f).toInt()..(bitmap.width * 0.49f).toInt() step 5
                return xs.count { x -> isYellow(bitmap.getPixel(x, y)) } / xs.count().toFloat()
            }
            assertTrue("rotation $rotation: stroke missing", yellowShare(0.2f) > 0.9f)
            assertEquals("rotation $rotation: stray colour", 0f, yellowShare(0.8f), 0f)
        }
    }

    /** Checked in the file: pdfbox's Android renderer ignores blend modes. */
    @Test
    fun strokeIsMultipliedSoTextStaysDark() {
        PDDocument.load(save(0, AnnotationType.FREEHAND, listOf(0.1f, 0.2f, 0.5f, 0.2f))).use { document ->
            val resources = document.getPage(0).annotations.single().normalAppearanceStream.resources
            val state = resources.getExtGState(resources.extGStateNames.single())
            assertEquals(BlendMode.MULTIPLY, state.blendMode)
        }
    }

    @Test
    fun legacyRectanglesAreStillSaved() {
        val file = save(90, AnnotationType.RECT, listOf(0.1f, 0.1f, 0.5f, 0.3f))
        PDDocument.load(file).use { document ->
            val saved = document.getPage(0).annotations.single()
            assertEquals("Square", saved.subtype)
            // Displayed x runs along user-space y on a page rotated by 90 degrees.
            assertEquals(60f + 0.1f * 400, saved.rectangle.lowerLeftX, 0.1f)
            assertEquals(60f + 0.3f * 400, saved.rectangle.upperRightX, 0.1f)
            assertEquals(100f + 0.1f * 600, saved.rectangle.lowerLeftY, 0.1f)
            assertEquals(100f + 0.5f * 600, saved.rectangle.upperRightY, 0.1f)
        }
    }
}
