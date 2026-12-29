package ch.weissheimer.poly.annotation

import ch.weissheimer.poly.core.DocumentFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkerTest {

    private fun stroke(vararg points: Float) = Annotation(
        id = "a", fileHash = "h", fileUri = "u", format = DocumentFormat.PDF,
        type = AnnotationType.FREEHAND, color = AnnotationColor.YELLOW, anchor = null,
        pageIndex = 0, points = points.toList(), createdAt = 0, updatedAt = 0,
    )

    @Test
    fun `extend skips jitter but keeps real movement`() {
        val start = listOf(0.5f, 0.5f)
        assertEquals(start, Marker.extend(start, 0.501f, 0.501f))
        assertEquals(listOf(0.5f, 0.5f, 0.51f, 0.5f), Marker.extend(start, 0.51f, 0.5f))
    }

    @Test
    fun `hit test follows the stroke, not its bounding box`() {
        val diagonal = stroke(0.1f, 0.1f, 0.9f, 0.9f)
        assertTrue(Marker.hitTest(diagonal, 0.5f, 0.5f, aspect = 1f))
        assertFalse(Marker.hitTest(diagonal, 0.8f, 0.2f, aspect = 1f))
    }

    @Test
    fun `hit test tolerance is equal in both directions on long pages`() {
        val horizontal = stroke(0.1f, 0.5f, 0.9f, 0.5f)
        assertTrue(Marker.hitTest(horizontal, 0.5f, 0.51f, aspect = 1f))
        assertFalse(Marker.hitTest(horizontal, 0.5f, 0.51f, aspect = 4f))
    }

    @Test
    fun `trace starts and ends at the recorded points`() {
        val visited = mutableListOf<Pair<Float, Float>>()
        Marker.trace(
            listOf(0f, 0f, 1f, 1f, 2f, 0f),
            moveTo = { x, y -> visited += x to y },
            lineTo = { x, y -> visited += x to y },
            quadTo = { _, _, x, y -> visited += x to y },
        )
        assertEquals(listOf(0f to 0f, 1.5f to 0.5f, 2f to 0f), visited)
    }
}
