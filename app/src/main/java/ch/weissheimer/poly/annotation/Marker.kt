package ch.weissheimer.poly.annotation

import kotlin.math.abs
import kotlin.math.hypot

/** Ink opacity on PDF pages, on screen and in the saved file (multiply blend). */
const val PDF_MARKER_ALPHA = 0.6f

/**
 * Geometry of the highlighter pen, shared by screen drawing, hit testing and
 * all exporters so a stroke looks the same everywhere. Points are normalized
 * [x0,y0,x1,y1,…] page/image coordinates.
 */
object Marker {

    /** Stroke width relative to page/image width (≈ one text line on A4). */
    const val STROKE_FRACTION = 0.025f

    /** Minimum normalized travel before another point is recorded. */
    private const val MIN_STEP = 0.003f

    /** Extra tap tolerance around a stroke, relative to the width. */
    private const val TAP_TOLERANCE = 0.01f

    /** Appends a point unless it is practically identical to the last one. */
    fun extend(points: List<Float>, x: Float, y: Float): List<Float> {
        if (points.size >= 2 &&
            abs(x - points[points.size - 2]) <= MIN_STEP &&
            abs(y - points[points.size - 1]) <= MIN_STEP
        ) {
            return points
        }
        return points + listOf(x, y)
    }

    /**
     * Emits the stroke as a smooth curve: recorded points become quadratic
     * control points, the curve runs through the midpoints between them.
     */
    inline fun trace(
        points: List<Float>,
        moveTo: (x: Float, y: Float) -> Unit,
        lineTo: (x: Float, y: Float) -> Unit,
        quadTo: (cx: Float, cy: Float, x: Float, y: Float) -> Unit,
    ) {
        val count = points.size / 2
        if (count < 2) return
        moveTo(points[0], points[1])
        for (i in 1 until count - 1) {
            val cx = points[2 * i]
            val cy = points[2 * i + 1]
            quadTo(cx, cy, (cx + points[2 * i + 2]) / 2f, (cy + points[2 * i + 3]) / 2f)
        }
        lineTo(points[2 * count - 2], points[2 * count - 1])
    }

    /** @param aspect height/width of the page or image. */
    fun hitTest(annotation: Annotation, x: Float, y: Float, aspect: Float): Boolean {
        val points = annotation.points
        return when (annotation.type) {
            AnnotationType.RECT -> points.size == 4 &&
                x >= points[0] - TAP_TOLERANCE && x <= points[2] + TAP_TOLERANCE &&
                y >= points[1] - TAP_TOLERANCE && y <= points[3] + TAP_TOLERANCE

            AnnotationType.FREEHAND -> (0..points.size - 4 step 2).any { i ->
                distanceToSegment(
                    x, y * aspect,
                    points[i], points[i + 1] * aspect,
                    points[i + 2], points[i + 3] * aspect,
                ) <= STROKE_FRACTION / 2 + TAP_TOLERANCE
            }

            AnnotationType.TEXT_HIGHLIGHT -> false
        }
    }

    private fun distanceToSegment(
        px: Float, py: Float,
        x1: Float, y1: Float,
        x2: Float, y2: Float,
    ): Float {
        val dx = x2 - x1
        val dy = y2 - y1
        val lengthSquared = dx * dx + dy * dy
        val t = if (lengthSquared == 0f) 0f else {
            (((px - x1) * dx + (py - y1) * dy) / lengthSquared).coerceIn(0f, 1f)
        }
        return hypot(px - (x1 + t * dx), py - (y1 + t * dy))
    }
}
