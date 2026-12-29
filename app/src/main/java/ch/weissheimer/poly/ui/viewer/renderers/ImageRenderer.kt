package ch.weissheimer.poly.ui.viewer.renderers

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import ch.weissheimer.poly.annotation.Annotation
import ch.weissheimer.poly.annotation.AnnotationTool
import ch.weissheimer.poly.annotation.AnnotationType
import ch.weissheimer.poly.annotation.Marker
import ch.weissheimer.poly.ui.viewer.DocumentRenderer
import ch.weissheimer.poly.ui.viewer.RendererCapabilities
import ch.weissheimer.poly.ui.viewer.ViewerState
import ch.weissheimer.poly.ui.viewer.annotationGestures
import ch.weissheimer.poly.ui.viewer.drawMarking
import me.saket.telephoto.zoomable.ZoomableState
import me.saket.telephoto.zoomable.coil3.ZoomableAsyncImage
import me.saket.telephoto.zoomable.rememberZoomableImageState
import me.saket.telephoto.zoomable.rememberZoomableState

class ImageRenderer : DocumentRenderer {

    override val capabilities = RendererCapabilities(zoomable = true)

    @Composable
    override fun Content(state: ViewerState, modifier: Modifier) {
        val session = state.annotations
        LaunchedEffect(Unit) { session.load(null) }

        val zoomableState = rememberZoomableState()
        val imageState = rememberZoomableImageState(zoomableState)

        // Live preview while drawing (normalized image coordinates).
        var previewPoints by remember { mutableStateOf<List<Float>?>(null) }
        var previewTool by remember { mutableStateOf(AnnotationTool.FREEHAND) }
        var dragStart by remember { mutableStateOf<Offset?>(null) }

        fun imageBounds(): Rect? =
            zoomableState.transformedContentBounds.takeIf { it.width > 0f && it.height > 0f }

        fun normalize(position: Offset): Pair<Float, Float>? {
            val bounds = imageBounds() ?: return null
            return Pair(
                ((position.x - bounds.left) / bounds.width).coerceIn(0f, 1f),
                ((position.y - bounds.top) / bounds.height).coerceIn(0f, 1f),
            )
        }

        Box(
            modifier
                .fillMaxSize()
                .annotationGestures(
                    enabled = session.modeActive,
                    onTap = { position ->
                        val normalized = normalize(position) ?: return@annotationGestures
                        val aspect = imageBounds()?.let { it.height / it.width } ?: 1f
                        session.editTarget = session.annotations.lastOrNull { annotation ->
                            Marker.hitTest(annotation, normalized.first, normalized.second, aspect)
                        }
                    },
                    onDragStart = { position ->
                        dragStart = position
                        previewTool = session.activeTool
                        val normalized = normalize(position)
                        previewPoints = if (normalized != null) {
                            listOf(normalized.first, normalized.second)
                        } else null
                    },
                    onDrag = { position ->
                        val start = dragStart ?: return@annotationGestures
                        val normalized = normalize(position) ?: return@annotationGestures
                        when (previewTool) {
                            AnnotationTool.RECT -> {
                                val startNorm = normalize(start) ?: return@annotationGestures
                                previewPoints = listOf(
                                    minOf(startNorm.first, normalized.first),
                                    minOf(startNorm.second, normalized.second),
                                    maxOf(startNorm.first, normalized.first),
                                    maxOf(startNorm.second, normalized.second),
                                )
                            }
                            AnnotationTool.FREEHAND -> {
                                val points = previewPoints ?: return@annotationGestures
                                previewPoints =
                                    Marker.extend(points, normalized.first, normalized.second)
                            }
                        }
                    },
                    onDragEnd = { cancelled ->
                        val points = previewPoints
                        if (!cancelled && points != null) {
                            when (previewTool) {
                                AnnotationTool.RECT -> if (points.size == 4 &&
                                    points[2] - points[0] > 0.01f && points[3] - points[1] > 0.01f
                                ) {
                                    session.add(session.newShape(AnnotationType.RECT, points))
                                }
                                AnnotationTool.FREEHAND -> if (points.size >= 4) {
                                    session.add(session.newShape(AnnotationType.FREEHAND, points))
                                }
                            }
                        }
                        previewPoints = null
                        dragStart = null
                    },
                ),
        ) {
            ZoomableAsyncImage(
                model = state.document.uri,
                contentDescription = state.document.displayName,
                modifier = Modifier.fillMaxSize(),
                state = imageState,
                onClick = { state.onContentTap() },
            )
            AnnotationOverlay(
                zoomableState = zoomableState,
                annotations = session.annotations,
                previewPoints = previewPoints,
                previewTool = previewTool,
                previewColor = session.activeColor.color,
            )
        }
    }
}

@Composable
private fun AnnotationOverlay(
    zoomableState: ZoomableState,
    annotations: List<Annotation>,
    previewPoints: List<Float>?,
    previewTool: AnnotationTool,
    previewColor: androidx.compose.ui.graphics.Color,
) {
    Canvas(Modifier.fillMaxSize()) {
        val bounds = zoomableState.transformedContentBounds
        if (bounds.width <= 0f || bounds.height <= 0f) return@Canvas

        for (annotation in annotations) {
            drawMarking(
                annotation.type, annotation.points, annotation.color.color.copy(alpha = 0.45f), bounds,
            )
        }
        previewPoints?.let { points ->
            val type = when (previewTool) {
                AnnotationTool.RECT -> AnnotationType.RECT
                AnnotationTool.FREEHAND -> AnnotationType.FREEHAND
            }
            drawMarking(type, points, previewColor.copy(alpha = 0.55f), bounds)
        }
    }
}
