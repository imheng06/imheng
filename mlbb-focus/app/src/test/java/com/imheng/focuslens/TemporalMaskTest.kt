package com.imheng.focuslens

import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import kotlin.math.sin

class TemporalMaskTest {
    private val w = 224; private val h = 104; private val none = FloatArray(w * h)
    private fun scene(px: Int, py: Int, seed: Double = 1.0) = ByteBuffer.allocate(w * h * 16).also { b ->
        for (y in 0 until h * 2) for (x in 0 until w * 2) { val u = x - px; val v = y - py
            val c = (128 + 50 * sin(u * .09 * seed + 2 * sin(v * .05)) + 50 * sin(v * .13 * seed + u * .03)).toInt().toByte(); b.put(c).put(c).put(c).put(-1) } }
    private fun square(cx: Int, cy: Int) = FloatArray(w * h) { val x = it % w; val y = it / w; if (x in cx - 6..cx + 6 && y in cy - 6..cy + 6) 1f else 0f }

    @Test fun followsTheCamera() {
        val t = TemporalMask(w, h, none); t.update(scene(0, 0), square(100, 50), false)
        t.update(scene(4, -2), null, false)                      // camera moved by 2,-1 cells, no new network result
        assertEquals(2f, t.dx, .3f); assertEquals(-1f, t.dy, .3f)
        assertTrue(t.mask[49 * w + 108] > .6f); assertTrue(t.mask[49 * w + 94] < .4f)
    }
    @Test fun oneMissedFrameDoesNotBlink() {
        val t = TemporalMask(w, h, none); repeat(3) { t.update(scene(0, 0), square(100, 50), false) }
        t.update(scene(0, 0), none, false); assertTrue(t.mask[50 * w + 100] > .55f)
        repeat(5) { t.update(scene(0, 0), none, false) }; assertTrue(t.mask[50 * w + 100] < .1f)
    }
    @Test fun newSceneStartsFresh() {
        val t = TemporalMask(w, h, none); t.update(scene(0, 0), square(100, 50), false); t.update(scene(90, 70, 2.3), square(30, 30), false)
        assertTrue(t.sceneCut); assertEquals(0f, t.mask[50 * w + 100], .01f); assertEquals(1f, t.mask[30 * w + 30], .01f)
    }
    @Test fun hudStaysSharp() {
        val hud = TemporalMask.standardHud(w, h); val t = TemporalMask(w, h, hud); t.update(scene(0, 0), none, true)
        assertEquals(1f, t.mask[10 * w + 10], .01f); assertEquals(0f, t.mask[52 * w + 112], .01f)
    }
}
