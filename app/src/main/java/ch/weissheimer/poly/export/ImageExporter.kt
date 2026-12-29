package ch.weissheimer.poly.export

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.net.Uri
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asAndroidPath
import ch.weissheimer.poly.annotation.Annotation
import ch.weissheimer.poly.annotation.AnnotationType
import ch.weissheimer.poly.annotation.Marker
import ch.weissheimer.poly.ui.viewer.markerPath
import java.io.OutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Burns rect/freehand markings into a copy of the image (flattening).
 * Animated GIFs are exported as a still of the first frame.
 */
object ImageExporter {

    suspend fun flatten(
        context: Context,
        uri: Uri,
        annotations: List<Annotation>,
        output: OutputStream,
        asPng: Boolean,
    ): Unit = withContext(Dispatchers.IO) {
        val decoded = context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream)
        } ?: throw IllegalArgumentException("Cannot decode $uri")

        // Markings are relative to the image as displayed, i.e. upright.
        val orientation = if (asPng) null else {
            context.contentResolver.openInputStream(uri)?.use(::exifOrientationMatrix)
        }
        val source = if (orientation == null) decoded else {
            Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, orientation, true).also {
                if (it != decoded) decoded.recycle()
            }
        }

        val bitmap = if (source.isMutable && source.config == Bitmap.Config.ARGB_8888) {
            source
        } else {
            source.copy(Bitmap.Config.ARGB_8888, true).also {
                if (it != source) source.recycle()
            }
        }

        val canvas = Canvas(bitmap)
        val width = bitmap.width.toFloat()
        val height = bitmap.height.toFloat()
        val bounds = Rect(0f, 0f, width, height)

        for (annotation in annotations) {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = android.graphics.Color.argb(
                    (0.4f * 255).toInt(),
                    (annotation.color.color.red * 255).toInt(),
                    (annotation.color.color.green * 255).toInt(),
                    (annotation.color.color.blue * 255).toInt(),
                )
            }
            when (annotation.type) {
                AnnotationType.RECT -> if (annotation.points.size == 4) {
                    paint.style = Paint.Style.FILL
                    canvas.drawRect(
                        annotation.points[0] * width,
                        annotation.points[1] * height,
                        annotation.points[2] * width,
                        annotation.points[3] * height,
                        paint,
                    )
                }
                AnnotationType.FREEHAND -> if (annotation.points.size >= 4) {
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = width * Marker.STROKE_FRACTION
                    paint.strokeCap = Paint.Cap.ROUND
                    paint.strokeJoin = Paint.Join.ROUND
                    canvas.drawPath(markerPath(annotation.points, bounds).asAndroidPath(), paint)
                }
                AnnotationType.TEXT_HIGHLIGHT -> Unit
            }
        }

        val format = if (asPng) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
        bitmap.compress(format, 92, output)
        bitmap.recycle()
    }
}
