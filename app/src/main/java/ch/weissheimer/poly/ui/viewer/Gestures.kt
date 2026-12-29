package ch.weissheimer.poly.ui.viewer

import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput

/**
 * Two-finger pan and zoom around the fingers. Works in the Initial pass
 * (before children see the events), so single-finger scrolling of the child
 * keeps working.
 *
 * [onAnchor] fires when fingers settle on the content (gesture start or a
 * finger added/removed): remember the content point under that position.
 * [onTransform] then asks to scale by the given factor and to put exactly
 * that content point under the new position. Anchoring absolutely instead of
 * accumulating deltas keeps the content from drifting away from the fingers.
 */
@Composable
fun Modifier.pinchToZoom(
    onAnchor: (centroid: Offset) -> Unit,
    onTransform: (centroid: Offset, zoomChange: Float) -> Unit,
    onEnd: () -> Unit = {},
): Modifier {
    val currentOnAnchor by rememberUpdatedState(onAnchor)
    val currentOnTransform by rememberUpdatedState(onTransform)
    val currentOnEnd by rememberUpdatedState(onEnd)
    return pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                var active = false
                var fingers = 0
                do {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val pressed = event.changes.filter { it.pressed }
                    if (pressed.size >= 2) {
                        val centroid = pressed.centroid()
                        if (pressed.size != fingers) {
                            currentOnAnchor(centroid)
                        } else {
                            currentOnTransform(centroid, event.calculateZoom())
                        }
                        active = true
                    }
                    fingers = pressed.size
                    // Also swallow the last remaining finger, otherwise lifting
                    // unevenly would end the pinch with a stray tap or scroll.
                    if (active) event.changes.forEach { it.consume() }
                } while (pressed.isNotEmpty())
                if (active) currentOnEnd()
            }
        }
    }
}

private fun List<PointerInputChange>.centroid(): Offset =
    fold(Offset.Zero) { sum, change -> sum + change.position } / size.toFloat()
