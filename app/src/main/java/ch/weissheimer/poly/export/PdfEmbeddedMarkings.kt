package ch.weissheimer.poly.export

import ch.weissheimer.poly.annotation.AnnotationColor
import ch.weissheimer.poly.annotation.AnnotationType
import ch.weissheimer.poly.annotation.EmbeddedMarking
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotation
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationMarkup
import java.io.File

/** Recognizes, reads and removes the annotations Poly itself wrote into a PDF. */
object PdfEmbeddedMarkings {

    /** Private dictionary key; names stay readable even in encrypted files. */
    private val MARKER_KEY: COSName = COSName.getPDFName("PolyMarker")

    /** Identifies files written before [MARKER_KEY] was introduced. */
    const val CONTENTS = "Poly Markierung"

    fun tag(annotation: PDAnnotation) {
        annotation.contents = CONTENTS
        annotation.cosObject.setBoolean(MARKER_KEY, true)
    }

    /**
     * Cheap check whether [file] can contain Poly markings, so ordinary PDFs
     * do not have to go through pdfbox just to be displayed.
     */
    fun mayContain(file: File): Boolean {
        val patterns = listOf(MARKER_KEY.name.toByteArray(), CONTENTS.toByteArray())
        val overlap = patterns.maxOf { it.size } - 1
        val buffer = ByteArray(256 * 1024)
        file.inputStream().use { input ->
            var kept = 0
            while (true) {
                val read = input.read(buffer, kept, buffer.size - kept)
                if (read < 0) return false
                val length = kept + read
                if (patterns.any { buffer.contains(it, length) }) return true
                kept = minOf(overlap, length)
                System.arraycopy(buffer, length - kept, buffer, 0, kept)
            }
        }
    }

    private fun ByteArray.contains(pattern: ByteArray, length: Int): Boolean {
        for (start in 0..length - pattern.size) {
            var i = 0
            while (i < pattern.size && this[start + i] == pattern[i]) i++
            if (i == pattern.size) return true
        }
        return false
    }

    /**
     * Takes Poly's markings out of [document] and returns them. Annotations of
     * other apps, and any of ours that cannot be read back, stay in the file.
     *
     * @param changedPages receives the pages that were modified.
     */
    fun extract(
        document: PDDocument,
        changedPages: MutableSet<COSDictionary> = mutableSetOf(),
    ): List<EmbeddedMarking> {
        val found = mutableListOf<EmbeddedMarking>()
        document.pages.forEachIndexed { index, page ->
            val geometry = PdfPageGeometry.of(page)
            val remaining = mutableListOf<PDAnnotation>()
            val before = found.size
            for (annotation in page.annotations) {
                val marking = read(annotation, index, geometry)
                if (marking != null) found += marking else remaining += annotation
            }
            if (found.size > before) {
                page.annotations = remaining
                changedPages += page.cosObject
            }
        }
        return found
    }

    private fun read(annotation: PDAnnotation, pageIndex: Int, geometry: PdfPageGeometry): EmbeddedMarking? {
        val ours = annotation.cosObject.getBoolean(MARKER_KEY, false) || annotation.contents == CONTENTS
        if (!ours) return null
        val rgb = annotation.color?.components?.takeIf { it.size == 3 } ?: return null
        val color = AnnotationColor.entries.minBy { candidate ->
            val (r, g, b) = candidate.color
            (r - rgb[0]) * (r - rgb[0]) + (g - rgb[1]) * (g - rgb[1]) + (b - rgb[2]) * (b - rgb[2])
        }
        return when (annotation.subtype) {
            PDAnnotationMarkup.SUB_TYPE_INK -> {
                val stroke = (annotation as? PDAnnotationMarkup)?.inkList?.singleOrNull() ?: return null
                if (stroke.size < 4 || stroke.size % 2 != 0) return null
                val points = (stroke.indices step 2).flatMap {
                    geometry.toNormalized(stroke[it], stroke[it + 1]).toList()
                }
                EmbeddedMarking(AnnotationType.FREEHAND, color, pageIndex, points)
            }

            "Square" -> {
                val box = annotation.rectangle ?: return null
                val (x0, y0) = geometry.toNormalized(box.lowerLeftX, box.lowerLeftY)
                val (x1, y1) = geometry.toNormalized(box.upperRightX, box.upperRightY)
                EmbeddedMarking(
                    AnnotationType.RECT, color, pageIndex,
                    listOf(minOf(x0, x1), minOf(y0, y1), maxOf(x0, x1), maxOf(y0, y1)),
                )
            }

            else -> null
        }
    }
}

/**
 * Maps normalized coordinates of the page as displayed (crop box, rotated,
 * origin top left) to PDF user space (unrotated, origin bottom left) and back.
 */
class PdfPageGeometry(
    private val left: Float,
    private val bottom: Float,
    private val width: Float,
    private val height: Float,
    rotation: Int,
) {
    private val rotation = ((rotation % 360) + 360) % 360

    val displayWidth: Float get() = if (rotation == 90 || rotation == 270) height else width

    fun toUserSpace(x: Float, y: Float): Pair<Float, Float> = when (rotation) {
        90 -> left + y * width to bottom + x * height
        180 -> left + (1 - x) * width to bottom + y * height
        270 -> left + (1 - y) * width to bottom + (1 - x) * height
        else -> left + x * width to bottom + (1 - y) * height
    }

    fun toNormalized(userX: Float, userY: Float): Pair<Float, Float> {
        val u = (userX - left) / width
        val v = (userY - bottom) / height
        return when (rotation) {
            90 -> v to u
            180 -> 1 - u to v
            270 -> 1 - v to 1 - u
            else -> u to 1 - v
        }
    }

    companion object {
        fun of(page: PDPage): PdfPageGeometry = page.cropBox.let {
            PdfPageGeometry(it.lowerLeftX, it.lowerLeftY, it.width, it.height, page.rotation)
        }
    }
}
