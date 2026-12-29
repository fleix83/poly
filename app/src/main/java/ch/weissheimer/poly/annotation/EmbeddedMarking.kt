package ch.weissheimer.poly.annotation

import kotlin.math.abs

/** A Poly marking found inside a PDF file (as opposed to the app's database). */
data class EmbeddedMarking(
    val type: AnnotationType,
    val color: AnnotationColor,
    val pageIndex: Int,
    val points: List<Float>,
) {
    /**
     * Same shape in the same place. Colour is ignored: recolouring a marking
     * after saving must not bring the old one back as a second marking.
     */
    fun sameShapeAs(type: AnnotationType, pageIndex: Int?, points: List<Float>): Boolean =
        this.type == type && this.pageIndex == pageIndex && this.points.size == points.size &&
            this.points.indices.all { abs(this.points[it] - points[it]) < TOLERANCE }

    private companion object {
        const val TOLERANCE = 0.002f
    }
}
