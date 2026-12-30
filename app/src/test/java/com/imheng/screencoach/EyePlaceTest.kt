package com.imheng.screencoach

import org.junit.Assert.assertEquals
import org.junit.Test

class EyePlaceTest {
    @Test fun `the eye stays at the same edge when the phone is turned`() {
        val eye = 147
        val right = EyePlace.toShare(1080 - eye, 1080, eye)
        val bottom = EyePlace.toShare(2392 - eye, 2392, eye)
        assertEquals(2392 - eye, EyePlace.toPixels(right, 2392, eye))
        assertEquals(1080 - eye, EyePlace.toPixels(bottom, 1080, eye))
        assertEquals("it cannot leave the screen", 1f, EyePlace.toShare(5000, 1080, eye))
        assertEquals("it cannot leave the screen", 0f, EyePlace.toShare(-30, 1080, eye))
    }

    @Test fun `the size has limits`() {
        assertEquals(EyePlace.SMALLEST_DP, EyePlace.resize(EyePlace.NORMAL_DP, -20))
        assertEquals(EyePlace.LARGEST_DP, EyePlace.resize(EyePlace.NORMAL_DP, +20))
        assertEquals(64, EyePlace.resize(56, +1))
    }
}
