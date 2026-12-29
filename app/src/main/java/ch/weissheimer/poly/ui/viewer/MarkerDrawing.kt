package ch.weissheimer.poly.ui.viewer

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import ch.weissheimer.poly.annotation.AnnotationType
import ch.weissheimer.poly.annotation.Marker

/** Smooth highlighter path for normalized [points] inside [bounds]. */
fun markerPath(points: List<Float>, bounds: Rect): Path = Path().apply {
    fun x(value: Float) = bounds.left + value * bounds.width
    fun y(value: Float) = bounds.top + value * bounds.height
    Marker.trace(
        points,
        moveTo = { px, py -> moveTo(x(px), y(py)) },
        lineTo = { px, py -> lineTo(x(px), y(py)) },
        quadTo = { cx, cy, px, py -> quadraticTo(x(cx), y(cy), x(px), y(py)) },
    )
}

/** Draws a RECT or FREEHAND marking; [bounds] is the page/image on the canvas. */
fun DrawScope.drawMarking(
    type: AnnotationType,
    points: List<Float>,
    color: Color,
    bounds: Rect,
    blendMode: BlendMode = BlendMode.SrcOver,
) {
    when (type) {
        AnnotationType.RECT -> if (points.size == 4) {
            drawRect(
                color = color,
                topLeft = Offset(
                    bounds.left + points[0] * bounds.width,
                    bounds.top + points[1] * bounds.height,
                ),
                size = Size(
                    (points[2] - points[0]) * bounds.width,
                    (points[3] - points[1]) * bounds.height,
                ),
                blendMode = blendMode,
            )
        }

        AnnotationType.FREEHAND -> drawPath(
            path = markerPath(points, bounds),
            color = color,
            style = Stroke(
                width = bounds.width * Marker.STROKE_FRACTION,
                cap = StrokeCap.Round,
                join = StrokeJoin.Round,
            ),
            blendMode = blendMode,
        )

        AnnotationType.TEXT_HIGHLIGHT -> Unit
    }
}
