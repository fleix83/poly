package ch.weissheimer.poly.export

import android.graphics.Matrix
import android.media.ExifInterface
import java.io.InputStream

/**
 * Cameras store photos unrotated plus an orientation tag. The viewer applies
 * that tag, BitmapFactory does not. Returns the matrix that turns decoded
 * pixels into what is displayed, or null if nothing needs to change.
 */
fun exifOrientationMatrix(jpeg: InputStream): Matrix? {
    val orientation = runCatching {
        ExifInterface(jpeg).getAttributeInt(
            ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL,
        )
    }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

    val matrix = Matrix()
    when (orientation) {
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
        ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.setScale(1f, -1f)
        ExifInterface.ORIENTATION_TRANSPOSE -> {
            matrix.setRotate(90f)
            matrix.postScale(-1f, 1f)
        }
        ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
        ExifInterface.ORIENTATION_TRANSVERSE -> {
            matrix.setRotate(-90f)
            matrix.postScale(-1f, 1f)
        }
        ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(270f)
        else -> return null
    }
    return matrix
}
