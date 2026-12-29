package ch.weissheimer.poly.export

import org.junit.Assert.assertEquals
import org.junit.Test

class PdfPageGeometryTest {

    @Test
    fun `user space round trip for every rotation`() {
        for (rotation in listOf(0, 90, 180, 270, -90)) {
            val geometry = PdfPageGeometry(60f, 100f, 400f, 600f, rotation)
            val (userX, userY) = geometry.toUserSpace(0.1f, 0.7f)
            val (x, y) = geometry.toNormalized(userX, userY)
            assertEquals("rotation $rotation", 0.1f, x, 1e-4f)
            assertEquals("rotation $rotation", 0.7f, y, 1e-4f)
        }
    }
}
