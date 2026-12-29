package ch.weissheimer.poly

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipe
import ch.weissheimer.poly.annotation.AnnotationColor
import ch.weissheimer.poly.annotation.AnnotationType
import ch.weissheimer.poly.annotation.ReAnchor
import ch.weissheimer.poly.core.DocumentFormat
import ch.weissheimer.poly.data.FileRepository
import ch.weissheimer.poly.ui.viewer.DocumentRenderer
import ch.weissheimer.poly.ui.viewer.ViewerState
import ch.weissheimer.poly.ui.viewer.renderers.HtmlRenderer
import ch.weissheimer.poly.ui.viewer.renderers.ImageRenderer
import ch.weissheimer.poly.ui.viewer.renderers.MarkdownRenderer
import ch.weissheimer.poly.ui.viewer.renderers.PdfViewRenderer
import ch.weissheimer.poly.ui.viewer.renderers.TextRenderer
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Real gestures on the real renderers, judged by what ends up on screen. */
class ViewerGestureTest {

    @get:Rule
    val compose = createComposeRule()

    private val viewer get() = compose.onNodeWithTag("viewer")

    private fun show(renderer: DocumentRenderer, state: ViewerState) {
        compose.setContent {
            MaterialTheme {
                Box(Modifier.fillMaxSize().background(Color.White).testTag("viewer")) {
                    renderer.Content(state, Modifier.fillMaxSize())
                }
            }
        }
    }

    private fun screenshot(name: String? = null): Bitmap {
        compose.waitForIdle()
        return viewer.captureToImage().asAndroidBitmap().also { if (name != null) it.saveScreenshot(name) }
    }

    private fun waitForRed(): RedBlob {
        compose.waitUntil(15_000) { screenshot().findRed() != null }
        // First match only: with several pages visible, use the topmost dot.
        val bitmap = screenshot()
        val top = (0 until bitmap.height step 4).first { y ->
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, y + 1).findRed() != null
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, minOf(bitmap.height, top + 80)).findRed()!!
    }

    private fun pinchAt(center: Offset, from: Float, to: Float) = viewer.performTouchInput {
        pinch(
            start0 = center - Offset(from, 0f), end0 = center - Offset(to, 0f),
            start1 = center + Offset(from, 0f), end1 = center + Offset(to, 0f),
        )
    }

    private fun assertNear(expected: Offset, actual: Offset, tolerance: Float) = assertTrue(
        "expected $expected, was $actual", (expected - actual).getDistance() <= tolerance,
    )

    @Test
    fun pdfPinchKeepsContentUnderFingers() {
        show(PdfViewRenderer(), viewerState(createPdf("pinch.pdf"), DocumentFormat.PDF))
        val before = waitForRed()

        pinchAt(before.center, from = 80f, to = 200f)
        val zoomed = screenshot("pdf_zoomed").findRed(before.center, 200)!!
        assertNear(before.center, zoomed.center, 4f)
        assertTrue("not zoomed", zoomed.pixels > before.pixels * 4)

        pinchAt(before.center, from = 200f, to = 80f)
        val restored = screenshot().findRed(before.center, 200)!!
        assertNear(before.center, restored.center, 4f)
    }

    @Test
    fun pdfPinchOnLaterPageKeepsContentUnderFingers() {
        show(PdfViewRenderer(), viewerState(createPdf("later.pdf", pages = 6), DocumentFormat.PDF))
        waitForRed()
        repeat(2) {
            viewer.performTouchInput {
                swipe(Offset(centerX, height * 0.8f), Offset(centerX, height * 0.3f), 600)
            }
        }
        val before = waitForRed()
        pinchAt(before.center, from = 80f, to = 200f)
        val zoomed = screenshot().findRed(before.center, 200)!!
        assertNear(before.center, zoomed.center, 4f)
    }

    @Test
    fun pdfDoubleTapZoomsAtTapPositionAndBack() {
        show(PdfViewRenderer(), viewerState(createPdf("tap.pdf"), DocumentFormat.PDF))
        val before = waitForRed()

        viewer.performTouchInput { doubleClick(before.center) }
        val zoomed = screenshot().findRed(before.center, 200)!!
        assertNear(before.center, zoomed.center, 4f)
        assertTrue("not zoomed", zoomed.pixels > before.pixels * 4)

        viewer.performTouchInput { doubleClick(before.center) }
        assertNear(before.center, screenshot().findRed(before.center, 200)!!.center, 4f)
    }

    @Test
    fun pdfMarkingDrawsHighlighterStrokeAndTwoFingersStillZoom() {
        val state = viewerState(createPdf("mark.pdf"), DocumentFormat.PDF)
        state.annotations.modeActive = true
        show(PdfViewRenderer(), state)
        val dot = waitForRed()

        viewer.performTouchInput {
            swipe(Offset(width * 0.1f, dot.center.y + 60), Offset(width * 0.6f, dot.center.y + 90), 400)
        }
        compose.waitForIdle()
        val stroke = state.annotations.annotations.single()
        assertEquals(AnnotationType.FREEHAND, stroke.type)
        assertEquals(0, stroke.pageIndex)
        screenshot("pdf_marker")

        pinchAt(dot.center, from = 80f, to = 200f)
        assertEquals("pinch must not mark", 1, state.annotations.annotations.size)
        val zoomed = screenshot("pdf_marker_zoomed").findRed(dot.center, 200)!!
        assertNear(dot.center, zoomed.center, 4f)
        assertTrue("not zoomed", zoomed.pixels > dot.pixels * 4)
    }

    @Test
    fun imagePinchWorksWhileMarking() {
        val state = viewerState(createImage("image.png"), DocumentFormat.PNG)
        state.annotations.modeActive = true
        show(ImageRenderer(), state)
        val before = waitForRed()

        pinchAt(before.center, from = 80f, to = 200f)
        val zoomed = screenshot().findRed()!!
        assertTrue("not zoomed", zoomed.pixels > before.pixels * 3)
        assertNear(before.center, zoomed.center, 20f)
        assertEquals("pinch must not mark", 0, state.annotations.annotations.size)

        viewer.performTouchInput {
            swipe(Offset(width * 0.2f, centerY + 100), Offset(width * 0.8f, centerY + 100), 400)
        }
        compose.waitForIdle()
        assertEquals(AnnotationType.FREEHAND, state.annotations.annotations.single().type)
        screenshot("image_marker")
    }

    /** Markings and export both rely on the photo being displayed upright. */
    @Test
    fun rotatedPhotoIsDisplayedUpright() {
        val file = testFile("rotated.jpg")
        val pixels = Bitmap.createBitmap(400, 200, Bitmap.Config.ARGB_8888)
        android.graphics.Canvas(pixels).apply {
            drawColor(android.graphics.Color.WHITE)
            drawCircle(300f, 50f, 15f, android.graphics.Paint().apply { color = android.graphics.Color.RED })
        }
        file.outputStream().use { pixels.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        android.media.ExifInterface(file.path).apply {
            setAttribute(android.media.ExifInterface.TAG_ORIENTATION, "6")
            saveAttributes()
        }
        show(ImageRenderer(), viewerState(file, DocumentFormat.JPEG))
        // Upright the photo is 200x400 with the dot at (150, 300).
        waitForRed()
        val screen = screenshot()
        val dot = screen.findRed()!!.center
        val scale = minOf(screen.width / 200f, screen.height / 400f)
        val expected = Offset(screen.width / 2f + 50 * scale, screen.height / 2f + 100 * scale)
        assertNear(expected, dot, 12f)
    }

    private val paragraphs = (1..60).joinToString("\n\n") { index ->
        val word = if (index == 9) "ZIELWORT" else "irgendwas"
        "Absatz $index mit etwas mehr Text, damit die Zeilen beim Vergrössern umbrechen $word und weiter."
    }

    /** Highlights the target word red so it can be found on screen. */
    private fun ViewerState.markTarget(text: String) = compose.runOnIdle {
        val start = text.indexOf("ZIELWORT")
        annotations.activeColor = AnnotationColor.RED
        annotations.add(annotations.newTextHighlight(ReAnchor.contextFor(text, start, start + 8)))
    }

    /** Pale red text highlight (alpha 0.4 on white). */
    private fun highlightCenter(bitmap: Bitmap): Offset? {
        var sum = Offset.Zero
        var count = 0
        for (y in 0 until bitmap.height step 2) for (x in 0 until bitmap.width step 2) {
            val color = bitmap.getPixel(x, y)
            val red = android.graphics.Color.red(color)
            val green = android.graphics.Color.green(color)
            if (red > 225 && red - green in 30..90) {
                sum += Offset(x.toFloat(), y.toFloat())
                count++
            }
        }
        return if (count < 50) null else sum / count.toFloat()
    }

    private fun assertTextZoomAnchored(name: String) {
        compose.waitUntil(10_000) { highlightCenter(screenshot()) != null }
        val before = highlightCenter(screenshot())!!
        val center = Offset(before.x.coerceIn(260f, 800f), before.y)
        viewer.performTouchInput {
            // Fingers above each other's x only, so both stay on screen.
            pinch(
                start0 = center - Offset(0f, 100f), end0 = center - Offset(0f, 170f),
                start1 = center + Offset(0f, 100f), end1 = center + Offset(0f, 170f),
            )
        }
        val after = highlightCenter(screenshot(name))!!
        // The word may wrap to a neighbouring line; it must not run away.
        assertTrue("moved from $before to $after", abs(after.y - before.y) < 130f)
    }

    @Test
    fun textPinchKeepsLineUnderFingers() {
        val file = testFile("zoom.txt").apply { writeText(paragraphs) }
        val state = viewerState(file, DocumentFormat.TXT)
        show(TextRenderer(FileRepository(targetContext)), state)
        compose.waitUntil(10_000) { state.annotations.loaded }
        state.markTarget(paragraphs)
        assertTextZoomAnchored("text_zoomed")
    }

    @Test
    fun markdownPinchKeepsLineUnderFingers() {
        val file = testFile("zoom.md").apply { writeText(paragraphs) }
        val state = viewerState(file, DocumentFormat.MARKDOWN)
        show(MarkdownRenderer(FileRepository(targetContext)), state)
        compose.waitUntil(10_000) { state.annotations.loaded }
        state.markTarget(paragraphs)
        assertTextZoomAnchored("markdown_zoomed")
    }

    @Test
    fun webViewReportsTextAndCreatesHighlight() {
        val file = testFile("mark.html").apply {
            writeText(
                "<html><head><meta name=viewport content='width=device-width'></head>" +
                    "<body><p>" + "Ein Satz zum Markieren mit dem Finger. ".repeat(40) + "</p></body></html>"
            )
        }
        val state = viewerState(file, DocumentFormat.HTML)
        state.annotations.modeActive = true
        show(HtmlRenderer(FileRepository(targetContext)), state)
        compose.waitUntil(15_000) { state.annotations.loaded }
        Thread.sleep(1_000)
        viewer.performTouchInput {
            swipe(Offset(width * 0.2f, 200f), Offset(width * 0.7f, 205f), 500)
        }
        compose.waitUntil(5_000) { state.annotations.annotations.isNotEmpty() }
        assertTrue(state.annotations.annotations.single().anchor!!.quotedText.isNotBlank())
    }
}
