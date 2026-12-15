package com.dundueni.app.feature.capture

import java.nio.ByteBuffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class CaptureFrameRowsTest {
    @Test fun excludesRowPaddingEvenWhenTheLastRowHasNone() {
        val source = ByteBuffer.wrap(byteArrayOf(
            99,
            1, 2, 3, 4, 5, 6, 7, 8, 90, 91, 92, 93,
            9, 10, 11, 12, 13, 14, 15, 16,
        ))
        source.position(1)
        val packed = packedRgbaPixels(source, width = 2, height = 2, rowStride = 12)
        assertArrayEquals(ByteArray(16) { (it + 1).toByte() }, ByteArray(packed.remaining()).also { packed.get(it) })
        assertEquals(1, source.position())
    }
}
