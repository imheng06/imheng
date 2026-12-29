package com.imheng.screencoach

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameMathTest {
    @Test fun `capture keeps the shape and is limited in size`() {
        assertEquals(1344 to 604, FrameMath.captureSize(2400, 1080))
        assertEquals(604 to 1344, FrameMath.captureSize(1080, 2400))
        assertEquals(720 to 1280, FrameMath.captureSize(720, 1280))
    }

    @Test fun `luma of black white and red`() {
        assertArrayEquals(
            intArrayOf(0, 255, 76),
            FrameMath.luma(intArrayOf(0xFF000000.toInt(), 0xFFFFFFFF.toInt(), 0xFFFF0000.toInt())),
        )
    }

    @Test fun `unchanged screens are the same and changed ones are not`() {
        val a = IntArray(1024) { 100 }
        assertFalse(FrameMath.isSame(null, a))
        assertTrue(FrameMath.isSame(a, IntArray(1024) { 101 }))
        assertFalse(FrameMath.isSame(a, IntArray(1024) { if (it < 100) 200 else 100 }))
    }

    @Test fun `protected screen is black even with the bubble on it`() {
        assertTrue(FrameMath.isBlack(IntArray(1000) { if (it < 50) 200 else 0 }))
        assertFalse(FrameMath.isBlack(IntArray(1000) { if (it < 200) 60 else 0 }))
    }
}
