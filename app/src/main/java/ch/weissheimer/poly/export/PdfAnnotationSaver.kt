package ch.weissheimer.poly.export

import android.content.Context
import ch.weissheimer.poly.annotation.Annotation
import ch.weissheimer.poly.annotation.AnnotationType
import ch.weissheimer.poly.annotation.Marker
import ch.weissheimer.poly.annotation.PDF_MARKER_ALPHA
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.blend.BlendMode
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDColor
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceRGB
import com.tom_roush.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotation
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationMarkup
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationSquareCircle
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAppearanceDictionary
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAppearanceStream
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDBorderStyleDictionary
import java.io.File
import java.io.OutputStream

/**
 * Writes Poly's markings into a copy of the PDF as real annotations, visible
 * in Adobe Reader/Drive: highlighter strokes as Ink, rectangles from earlier
 * app versions as Square. Password protection of the source is kept.
 *
 * With replaceEmbedded, markings Poly saved into the source earlier are
 * replaced by the given ones. Only pass it if those were imported, i.e. are
 * part of the given list unless the user deleted them.
 */
object PdfAnnotationSaver {

    fun save(
        context: Context,
        source: File,
        annotations: List<Annotation>,
        output: OutputStream,
        password: String? = null,
        replaceEmbedded: Boolean = false,
    ) {
        PDFBoxResourceLoader.init(context.applicationContext)
        val changedPages = mutableSetOf<COSDictionary>()
        PDDocument.load(source, password.orEmpty()).use { document ->
            if (replaceEmbedded) PdfEmbeddedMarkings.extract(document, changedPages)
            for (annotation in annotations) {
                val pageIndex = annotation.pageIndex ?: continue
                if (pageIndex !in 0 until document.numberOfPages) continue

                val page = document.getPage(pageIndex)
                val geometry = PdfPageGeometry.of(page)
                val composeColor = annotation.color.color
                val color = PDColor(
                    floatArrayOf(composeColor.red, composeColor.green, composeColor.blue),
                    PDDeviceRGB.INSTANCE,
                )
                val pdfAnnotation = when (annotation.type) {
                    AnnotationType.FREEHAND -> ink(document, annotation.points, geometry, color)
                    AnnotationType.RECT -> square(annotation.points, geometry, color)
                    AnnotationType.TEXT_HIGHLIGHT -> null
                } ?: continue
                PdfEmbeddedMarkings.tag(pdfAnnotation)
                pdfAnnotation.isPrinted = true
                // A new list instead of add(): it is stored directly in the page, so
                // writing the page is enough for the incremental save below.
                page.annotations = page.annotations.toList() + pdfAnnotation
                changedPages.add(page.cosObject)
            }
            if (document.isEncrypted) {
                // Appending keeps the file's own encryption: same password, same
                // permissions. A full save would need the owner password.
                document.saveIncremental(output, changedPages)
            } else {
                document.save(output)
            }
        }
    }

    private fun square(points: List<Float>, geometry: PdfPageGeometry, color: PDColor): PDAnnotation? {
        if (points.size != 4) return null
        val (x0, y0) = geometry.toUserSpace(points[0], points[1])
        val (x1, y1) = geometry.toUserSpace(points[2], points[3])
        return PDAnnotationSquareCircle(PDAnnotationSquareCircle.SUB_TYPE_SQUARE).apply {
            rectangle = PDRectangle(
                minOf(x0, x1), minOf(y0, y1), maxOf(x0, x1) - minOf(x0, x1), maxOf(y0, y1) - minOf(y0, y1),
            )
            this.color = color
            interiorColor = color
            constantOpacity = 0.35f
        }
    }

    private fun ink(
        document: PDDocument,
        points: List<Float>,
        geometry: PdfPageGeometry,
        color: PDColor,
    ): PDAnnotation? {
        if (points.size < 4) return null
        val lineWidth = Marker.STROKE_FRACTION * geometry.displayWidth
        val userPoints = points.chunked(2).filter { it.size == 2 }
            .flatMap { (x, y) -> geometry.toUserSpace(x, y).toList() }
        val xs = userPoints.filterIndexed { index, _ -> index % 2 == 0 }
        val ys = userPoints.filterIndexed { index, _ -> index % 2 == 1 }
        val bounds = PDRectangle(
            xs.min() - lineWidth, ys.min() - lineWidth,
            xs.max() - xs.min() + 2 * lineWidth, ys.max() - ys.min() + 2 * lineWidth,
        )

        // Own appearance: viewers' default ink has neither round caps nor
        // multiply blending, so text would be covered instead of highlighted.
        val appearance = PDAppearanceStream(document).apply {
            resources = PDResources()
            bBox = bounds
        }
        PDPageContentStream(document, appearance).use { content ->
            content.setGraphicsStateParameters(
                PDExtendedGraphicsState().apply {
                    strokingAlphaConstant = PDF_MARKER_ALPHA
                    blendMode = BlendMode.MULTIPLY
                }
            )
            content.setStrokingColor(color)
            content.setLineWidth(lineWidth)
            content.setLineCapStyle(1)
            content.setLineJoinStyle(1)
            var lastX = 0f
            var lastY = 0f
            Marker.trace(
                userPoints,
                moveTo = { x, y ->
                    content.moveTo(x, y)
                    lastX = x
                    lastY = y
                },
                lineTo = { x, y -> content.lineTo(x, y) },
                quadTo = { cx, cy, x, y ->
                    // PDF only knows cubic curves.
                    content.curveTo(
                        lastX + (cx - lastX) * 2 / 3, lastY + (cy - lastY) * 2 / 3,
                        x + (cx - x) * 2 / 3, y + (cy - y) * 2 / 3,
                        x, y,
                    )
                    lastX = x
                    lastY = y
                },
            )
            content.stroke()
        }

        return PDAnnotationMarkup().apply {
            cosObject.setName(COSName.SUBTYPE, PDAnnotationMarkup.SUB_TYPE_INK)
            rectangle = bounds
            this.color = color
            constantOpacity = PDF_MARKER_ALPHA
            borderStyle = PDBorderStyleDictionary().apply { width = lineWidth }
            setInkList(arrayOf(userPoints.toFloatArray()))
            this.appearance = PDAppearanceDictionary().apply { setNormalAppearance(appearance) }
        }
    }
}
