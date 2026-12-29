package ch.weissheimer.poly

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.net.Uri
import androidx.compose.ui.geometry.Offset
import androidx.test.platform.app.InstrumentationRegistry
import ch.weissheimer.poly.annotation.AnnotationSession
import ch.weissheimer.poly.core.DocumentFormat
import ch.weissheimer.poly.data.AnnotationRepository
import ch.weissheimer.poly.data.DocumentInfo
import ch.weissheimer.poly.data.db.AnnotationDao
import ch.weissheimer.poly.data.db.AnnotationEntity
import ch.weissheimer.poly.ui.viewer.ViewerState
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf

val targetContext: Context get() = InstrumentationRegistry.getInstrumentation().targetContext

private object NoOpAnnotationDao : AnnotationDao {
    override suspend fun byHash(fileHash: String) = emptyList<AnnotationEntity>()
    override suspend fun byUri(fileUri: String) = emptyList<AnnotationEntity>()
    override suspend fun upsert(entity: AnnotationEntity) = Unit
    override suspend fun upsertAll(entities: List<AnnotationEntity>) = Unit
    override suspend fun delete(id: String) = Unit
    override suspend fun countByHash(fileHash: String) = 0
    override fun observeAnnotatedHashes() = flowOf(emptyList<String>())
}

fun viewerState(file: File, format: DocumentFormat): ViewerState {
    val document = DocumentInfo(
        uri = Uri.fromFile(file), displayName = file.name, sizeBytes = file.length(),
        mimeType = null, format = format, sha256 = UUID.randomUUID().toString(),
    )
    val session = AnnotationSession(
        CoroutineScope(Dispatchers.Main), AnnotationRepository(NoOpAnnotationDao), document,
    )
    return ViewerState(document, session, onContentTap = {})
}

fun testFile(name: String) = File(targetContext.cacheDir, name)

/** A4 pages with text lines and one red dot at (0.7, 0.3) of the page. */
fun createPdf(name: String, pages: Int = 3): File {
    val pdf = PdfDocument()
    repeat(pages) { index ->
        val page = pdf.startPage(PdfDocument.PageInfo.Builder(595, 842, index + 1).create())
        val text = Paint().apply { textSize = 12f; color = Color.BLACK }
        for (line in 0 until 45) {
            page.canvas.drawText("Zeile $line – the quick brown fox jumps over it", 40f, 60f + line * 17f, text)
        }
        page.canvas.drawCircle(595 * 0.7f, 842 * 0.3f, 5f, Paint().apply { color = Color.RED })
        pdf.finishPage(page)
    }
    return testFile(name).also { file ->
        file.outputStream().use { pdf.writeTo(it) }
        pdf.close()
    }
}

/** Tall white image (fills the screen when zoomed) with one red dot at (0.7, 0.4). */
fun createImage(name: String): File {
    val bitmap = Bitmap.createBitmap(1000, 2000, Bitmap.Config.ARGB_8888)
    Canvas(bitmap).apply {
        drawColor(Color.WHITE)
        drawCircle(700f, 800f, 12f, Paint().apply { color = Color.RED })
    }
    return testFile(name).also { file ->
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}

/** Center and pixel count of all red pixels in the searched area. */
class RedBlob(val center: Offset, val pixels: Int)

fun Bitmap.findRed(near: Offset? = null, radius: Int = Int.MAX_VALUE): RedBlob? {
    val pixels = IntArray(width * height)
    copy(Bitmap.Config.ARGB_8888, false).getPixels(pixels, 0, width, 0, 0, width, height)
    var sumX = 0L
    var sumY = 0L
    var count = 0
    for (y in 0 until height) for (x in 0 until width) {
        if (near != null && (Offset(x.toFloat(), y.toFloat()) - near).getDistance() > radius) continue
        val color = pixels[y * width + x]
        if (Color.red(color) > 200 && Color.green(color) < 130 && Color.blue(color) < 130) {
            sumX += x
            sumY += y
            count++
        }
    }
    return if (count == 0) null else RedBlob(Offset(sumX.toFloat() / count, sumY.toFloat() / count), count)
}

/** Kept in the app's external files dir for visual inspection. */
fun Bitmap.saveScreenshot(name: String) {
    File(targetContext.getExternalFilesDir(null), "$name.png").outputStream().use {
        compress(Bitmap.CompressFormat.PNG, 100, it)
    }
}
