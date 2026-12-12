package com.aryanpoonacha.empireearth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.nio.ByteBuffer

class GameViewTest {
    private fun header() = ByteBuffer.allocate(100).putInt(0, 104).putInt(16, 1024).putInt(20, 768)
        .putInt(48, 4096).putInt(76, 256)

    @Test fun checksTheEntirePixelRangeBeforeUpload() {
        val offset = 104 + 256 * 12
        val size = offset + 4096L * 768
        assertEquals(offset, pixelOffset(header(), size))
        assertNull(pixelOffset(header(), size - 1))
        assertNull(pixelOffset(ByteBuffer.allocate(99), size))
        for ((field, value) in listOf(0 to 99, 0 to Int.MAX_VALUE, 16 to 0, 16 to -1, 16 to 4097,
            20 to 0, 20 to 4097, 48 to 4095, 76 to -1, 76 to Int.MAX_VALUE)) {
            assertNull(pixelOffset(header().putInt(field, value), Int.MAX_VALUE.toLong()))
        }
    }
}
