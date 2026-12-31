package com.imheng.screencoach

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameMathTest {
    @Test fun `a picture keeps the shape of the screen and is limited in size`() {
        assertEquals(1568 to 706, FrameMath.captureSize(2400, 1080))
        assertEquals(706 to 1568, FrameMath.captureSize(1080, 2400))
        assertEquals(720 to 1280, FrameMath.captureSize(720, 1280))
    }

    @Test fun `a protected screen is black even if a few spots are not`() {
        fun screen(litSpots: Int) = IntArray(1024) { if (it < litSpots) 0xFFC8C8C8.toInt() else 0xFF000000.toInt() }
        assertTrue(FrameMath.isBlack(screen(litSpots = 50)))
        assertFalse(FrameMath.isBlack(screen(litSpots = 200)))
    }

    @Test fun `a new time in the status bar is not a change`() {
        fun screen(changedSpots: Int) = IntArray(1024) { if (it < changedSpots) 0xFFFFFFFF.toInt() else 0xFF406080.toInt() }
        assertFalse(FrameMath.hasChanged(screen(0), screen(5)))
        assertTrue(FrameMath.hasChanged(screen(0), screen(100)))
        assertTrue("the first look is always new", FrameMath.hasChanged(IntArray(0), screen(0)))
    }
}
