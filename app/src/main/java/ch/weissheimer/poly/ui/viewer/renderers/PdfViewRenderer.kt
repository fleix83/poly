package ch.weissheimer.poly.ui.viewer.renderers

import android.graphics.Bitmap
import androidx.compose.animation.core.animate
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import ch.weissheimer.poly.R
import ch.weissheimer.poly.annotation.AnnotationType
import ch.weissheimer.poly.annotation.Marker
import ch.weissheimer.poly.annotation.PDF_MARKER_ALPHA
import ch.weissheimer.poly.ui.viewer.DocumentRenderer
import ch.weissheimer.poly.ui.viewer.RendererCapabilities
import ch.weissheimer.poly.ui.viewer.RendererError
import ch.weissheimer.poly.ui.viewer.RendererLoading
import ch.weissheimer.poly.ui.viewer.ViewerState
import ch.weissheimer.poly.ui.viewer.annotationGestures
import ch.weissheimer.poly.ui.viewer.drawMarking
import ch.weissheimer.poly.ui.viewer.pinchToZoom
import ch.weissheimer.poly.viewer.pdf.PdfPageStore
import ch.weissheimer.poly.viewer.pdf.PdfPasswordRequiredException
import ch.weissheimer.poly.viewer.pdf.PdfWrongPasswordException
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private sealed interface PdfLoad {
    data object Loading : PdfLoad
    data class NeedsPassword(val wrongAttempt: Boolean) : PdfLoad
    data class Ready(val store: PdfPageStore) : PdfLoad
    data object Failed : PdfLoad
}

class PdfViewRenderer : DocumentRenderer {

    override val capabilities = RendererCapabilities(pageable = true, zoomable = true)

    @Composable
    override fun Content(state: ViewerState, modifier: Modifier) {
        val context = LocalContext.current.applicationContext
        val store = remember(state.document) {
            PdfPageStore(context, state.document.uri, state.document.sha256)
        }
        var password by remember { mutableStateOf<String?>(null) }
        var attempt by remember { mutableIntStateOf(0) }

        val load by produceState<PdfLoad>(PdfLoad.Loading, store, attempt) {
            value = PdfLoad.Loading
            value = try {
                store.open(password)
                state.pdfPassword = password
                state.pdfHasEmbeddedMarkings = store.embeddedMarkings.isNotEmpty()
                PdfLoad.Ready(store)
            } catch (e: PdfPasswordRequiredException) {
                PdfLoad.NeedsPassword(wrongAttempt = false)
            } catch (e: PdfWrongPasswordException) {
                PdfLoad.NeedsPassword(wrongAttempt = true)
            } catch (e: Exception) {
                PdfLoad.Failed
            }
        }

        androidx.compose.runtime.DisposableEffect(store) {
            onDispose { store.close() }
        }

        when (val l = load) {
            PdfLoad.Loading -> RendererLoading(modifier)
            PdfLoad.Failed -> RendererError(stringResource(R.string.pdf_error), modifier)
            is PdfLoad.NeedsPassword -> {
                RendererError(stringResource(R.string.pdf_password_title), modifier)
                PasswordDialog(
                    wrongAttempt = l.wrongAttempt,
                    onConfirm = { entered ->
                        password = entered
                        attempt++
                    },
                )
            }
            is PdfLoad.Ready -> PdfPages(l.store, state, modifier)
        }
    }
}

@Composable
private fun PasswordDialog(
    wrongAttempt: Boolean,
    onConfirm: (String) -> Unit,
) {
    var value by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = {},
        title = { Text(stringResource(R.string.pdf_password_title)) },
        text = {
            androidx.compose.foundation.layout.Column {
                Text(stringResource(R.string.pdf_password_prompt))
                OutlinedTextField(
                    value = value,
                    onValueChange = { value = it },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    isError = wrongAttempt,
                    supportingText = if (wrongAttempt) {
                        { Text(stringResource(R.string.pdf_password_wrong)) }
                    } else null,
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(value) }, enabled = value.isNotEmpty()) {
                Text(stringResource(R.string.action_ok))
            }
        },
    )
}

/** Highlighter stroke being drawn, in normalized page coordinates. */
private class PdfStrokePreview(
    val pageIndex: Int,
    val points: List<Float>,
)

@Composable
private fun PdfPages(store: PdfPageStore, state: ViewerState, modifier: Modifier) {
    val session = state.annotations
    LaunchedEffect(Unit) { session.load(null, store.embeddedMarkings) }

    BoxWithConstraints(modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val baseWidthPx = with(density) { maxWidth.roundToPx() }

        val listState = rememberLazyListState()
        val zoomState = remember(store, baseWidthPx) {
            PdfZoomState(listState, baseWidthPx.toFloat(), store.pageAspects)
        }
        var pinchAnchor by remember { mutableStateOf<PdfAnchor?>(null) }
        var zoomAnimation by remember { mutableStateOf<Job?>(null) }
        val scope = rememberCoroutineScope()
        var sliderVisible by remember { mutableStateOf(false) }

        val currentPage by remember {
            derivedStateOf { listState.firstVisibleItemIndex + 1 }
        }
        val renderWidthPx = (baseWidthPx * zoomState.settledZoom).roundToInt()

        var containerCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
        val pageCoords = remember { HashMap<Int, LayoutCoordinates>() }
        var preview by remember { mutableStateOf<PdfStrokePreview?>(null) }

        /** Container position → normalized coordinates on [page], clamped to its edges. */
        fun normalizeOn(page: LayoutCoordinates, position: Offset): Offset? {
            val container = containerCoords ?: return null
            if (!container.isAttached || !page.isAttached) return null
            val local = page.localPositionOf(container, position)
            return Offset(
                (local.x / page.size.width).coerceIn(0f, 1f),
                (local.y / page.size.height).coerceIn(0f, 1f),
            )
        }

        /** Container position → page index and normalized page coordinates. */
        fun locate(position: Offset): Pair<Int, Offset>? {
            val container = containerCoords ?: return null
            if (!container.isAttached) return null
            for ((index, coords) in pageCoords) {
                if (!coords.isAttached) continue
                val y = coords.localPositionOf(container, position).y
                if (y >= 0f && y <= coords.size.height) {
                    return normalizeOn(coords, position)?.let { index to it }
                }
            }
            return null
        }

        Box(
            Modifier
                .fillMaxSize()
                .onGloballyPositioned { containerCoords = it }
                .annotationGestures(
                    enabled = session.modeActive,
                    onTap = { position ->
                        val (page, point) = locate(position) ?: return@annotationGestures
                        val aspect = store.pageAspects.getOrElse(page) { 1.414f }
                        session.editTarget = session.annotations.lastOrNull { annotation ->
                            annotation.pageIndex == page &&
                                Marker.hitTest(annotation, point.x, point.y, aspect)
                        }
                    },
                    onDragStart = { position ->
                        preview = locate(position)?.let { (page, point) ->
                            PdfStrokePreview(page, listOf(point.x, point.y))
                        }
                    },
                    onDrag = { position ->
                        // The stroke stays on the page where it started.
                        val current = preview ?: return@annotationGestures
                        val coords = pageCoords[current.pageIndex] ?: return@annotationGestures
                        val point = normalizeOn(coords, position) ?: return@annotationGestures
                        preview = PdfStrokePreview(
                            current.pageIndex,
                            Marker.extend(current.points, point.x, point.y),
                        )
                    },
                    onDragEnd = { cancelled ->
                        val stroke = preview
                        if (!cancelled && stroke != null && stroke.points.size >= 4) {
                            session.add(
                                session.newShape(
                                    AnnotationType.FREEHAND, stroke.points, stroke.pageIndex,
                                )
                            )
                        }
                        preview = null
                    },
                )
                .pinchToZoom(
                    onAnchor = { position ->
                        zoomAnimation?.cancel()
                        pinchAnchor = zoomState.anchorAt(position)
                    },
                    onTransform = { position, change ->
                        pinchAnchor?.let { zoomState.moveTo(it, position, zoomState.zoom * change) }
                    },
                    onEnd = { zoomState.settle() },
                )
                .pointerInput(zoomState) {
                    detectTapGestures(
                        onTap = { state.onContentTap() },
                        onDoubleTap = { position ->
                            val anchor = zoomState.anchorAt(position) ?: return@detectTapGestures
                            val target = if (zoomState.zoom > PdfZoomState.MIN_ZOOM) {
                                PdfZoomState.MIN_ZOOM
                            } else {
                                PdfZoomState.DOUBLE_TAP_ZOOM
                            }
                            zoomAnimation?.cancel()
                            zoomAnimation = scope.launch {
                                animate(zoomState.zoom, target) { value, _ ->
                                    zoomState.moveTo(anchor, position, value)
                                }
                                zoomState.settle()
                            }
                        },
                    )
                },
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .clipToBounds()
                    .scrollable(
                        state = rememberScrollableState(zoomState::scrollHorizontallyBy),
                        orientation = Orientation.Horizontal,
                    ),
            ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.layout { measurable, constraints ->
                        val column = measurable.measure(
                            Constraints.fixed(
                                (constraints.maxWidth * zoomState.zoom).roundToInt(),
                                constraints.maxHeight,
                            )
                        )
                        layout(constraints.maxWidth, constraints.maxHeight) {
                            column.place(-zoomState.offsetX.roundToInt(), 0)
                        }
                    },
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(
                        top = 8.dp + state.topContentInset,
                        bottom = 8.dp,
                    ),
                    verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
                ) {
                    items(
                        count = store.pageCount,
                        key = { it },
                    ) { index ->
                        PdfPage(
                            store = store,
                            index = index,
                            renderWidthPx = renderWidthPx,
                            aspect = store.pageAspects.getOrElse(index) { 1.414f },
                            session = session,
                            preview = preview,
                            onPositioned = { coords -> pageCoords[index] = coords },
                        )
                    }
                }
            }

            // "3/12" indicator, tap opens the page slider.
            Surface(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 16.dp),
                shape = RoundedCornerShape(50),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.9f),
                onClick = { sliderVisible = true },
            ) {
                Text(
                    stringResource(R.string.pdf_page_indicator, currentPage, store.pageCount),
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        }

        if (sliderVisible) {
            var target by remember { mutableFloatStateOf(currentPage.toFloat()) }
            AlertDialog(
                onDismissRequest = { sliderVisible = false },
                title = { Text(stringResource(R.string.pdf_goto_page)) },
                text = {
                    androidx.compose.foundation.layout.Column {
                        Text(
                            stringResource(
                                R.string.pdf_page_indicator,
                                target.roundToInt(),
                                store.pageCount,
                            ),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        if (store.pageCount > 1) {
                            Slider(
                                value = target,
                                onValueChange = { target = it },
                                valueRange = 1f..store.pageCount.toFloat(),
                            )
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        sliderVisible = false
                        scope.launch { listState.scrollToItem(target.roundToInt() - 1) }
                    }) { Text(stringResource(R.string.action_ok)) }
                },
                dismissButton = {
                    TextButton(onClick = { sliderVisible = false }) {
                        Text(stringResource(R.string.action_cancel))
                    }
                },
            )
        }
    }
}

@Composable
private fun PdfPage(
    store: PdfPageStore,
    index: Int,
    renderWidthPx: Int,
    aspect: Float,
    session: ch.weissheimer.poly.annotation.AnnotationSession,
    preview: PdfStrokePreview?,
    onPositioned: (LayoutCoordinates) -> Unit,
) {
    val bitmap by produceState<Bitmap?>(null, store, index, renderWidthPx) {
        value = runCatching { store.renderPage(index, renderWidthPx) }.getOrNull() ?: value
    }
    Box(
        Modifier
            .fillMaxWidth()
            .aspectRatio(1f / aspect)
            .background(androidx.compose.ui.graphics.Color.White)
            .onGloballyPositioned(onPositioned),
    ) {
        bitmap?.let {
            Image(
                bitmap = it.asImageBitmap(),
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Canvas(Modifier.fillMaxSize()) {
            // Multiply like real marker ink: text underneath stays black.
            val page = size.toRect()
            for (annotation in session.annotations) {
                if (annotation.pageIndex != index) continue
                drawMarking(
                    annotation.type, annotation.points,
                    annotation.color.color.copy(alpha = PDF_MARKER_ALPHA), page, BlendMode.Multiply,
                )
            }
            if (preview?.pageIndex == index) {
                drawMarking(
                    AnnotationType.FREEHAND, preview.points,
                    session.activeColor.color.copy(alpha = PDF_MARKER_ALPHA), page, BlendMode.Multiply,
                )
            }
        }
    }
}
