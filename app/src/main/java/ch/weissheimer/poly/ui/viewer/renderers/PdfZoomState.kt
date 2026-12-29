package ch.weissheimer.poly.ui.viewer.renderers

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import kotlin.math.roundToInt

/** A point on a PDF page: [x] and [y] are fractions of the page size. */
class PdfAnchor(val pageIndex: Int, val x: Float, val y: Float)

/**
 * Zoom and horizontal position of the PDF page column. The vertical position
 * lives in [listState]; zoom and both offsets take effect in the same layout
 * pass, so the anchored point does not jitter.
 */
class PdfZoomState(
    private val listState: LazyListState,
    private val viewportWidth: Float,
    private val pageAspects: List<Float>,
) {
    var zoom by mutableFloatStateOf(MIN_ZOOM)
        private set

    /** Zoom the page bitmaps are rendered for; follows once a gesture ends. */
    var settledZoom by mutableFloatStateOf(MIN_ZOOM)
        private set

    /** Pixels scrolled to the right, 0..[maxOffsetX]. */
    var offsetX by mutableFloatStateOf(0f)
        private set

    private val maxOffsetX get() = viewportWidth * (zoom - 1f)

    /** The page point currently shown at viewport [position]. */
    fun anchorAt(position: Offset): PdfAnchor? {
        val info = listState.layoutInfo
        val y = position.y - info.beforeContentPadding
        val page = info.visibleItemsInfo.minByOrNull { item ->
            maxOf(item.offset - y, y - (item.offset + item.size), 0f)
        } ?: return null
        return PdfAnchor(
            pageIndex = page.index,
            x = (position.x + offsetX) / (viewportWidth * zoom),
            y = (y - page.offset) / page.size,
        )
    }

    /** Applies [targetZoom] and puts [anchor] at viewport [position]. */
    fun moveTo(anchor: PdfAnchor, position: Offset, targetZoom: Float) {
        zoom = targetZoom.coerceIn(MIN_ZOOM, MAX_ZOOM)
        val pageWidth = viewportWidth * zoom
        val pageHeight = pageWidth * pageAspects[anchor.pageIndex]
        offsetX = (anchor.x * pageWidth - position.x).coerceIn(0f, maxOffsetX)
        val pageTop = position.y - listState.layoutInfo.beforeContentPadding - anchor.y * pageHeight
        listState.requestScrollToItem(anchor.pageIndex, -pageTop.roundToInt())
    }

    fun settle() {
        settledZoom = zoom
    }

    /** Drag/fling handler for one-finger panning; returns the consumed part. */
    fun scrollHorizontallyBy(delta: Float): Float {
        val before = offsetX
        offsetX = (before - delta).coerceIn(0f, maxOffsetX)
        return before - offsetX
    }

    companion object {
        const val MIN_ZOOM = 1f
        const val MAX_ZOOM = 4f
        const val DOUBLE_TAP_ZOOM = 2.5f
    }
}
