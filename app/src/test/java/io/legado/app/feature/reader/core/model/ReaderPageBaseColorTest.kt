package io.legado.app.feature.reader.core.model

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderPageBaseColorTest {

    @Test
    fun `opaque page color is kept as is`() {
        val page = Color(0xFFF5F0DC)
        assertEquals(page, opaqueReaderPageBaseColor(page, Color.White))
    }

    @Test
    fun `transparent page color falls back to opaque base`() {
        val result = opaqueReaderPageBaseColor(Color.Transparent, Color(0xFFFFFFFF))
        assertEquals(1f, result.alpha, 0f)
        assertEquals(Color(0xFFFFFFFF), result)
    }

    @Test
    fun `semi transparent page color is composited onto opaque base`() {
        // 半透明底色（如自定义主题/半透明背景图）同样不能透出下层页。
        val color = Color(0x80FFFFFF)
        val fallback = Color(0xFF000000)
        val result = opaqueReaderPageBaseColor(color, fallback)
        assertEquals(1f, result.alpha, 0f)
        assertEquals(color.compositeOver(fallback), result)
        assertTrue(result.red > 0.5f)
    }

    @Test
    fun `transparent fallback is forced opaque`() {
        val result = opaqueReaderPageBaseColor(Color.Transparent, Color.Transparent)
        assertEquals(1f, result.alpha, 0f)
    }
}
