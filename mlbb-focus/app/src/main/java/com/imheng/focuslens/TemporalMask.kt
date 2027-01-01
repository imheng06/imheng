package com.imheng.focuslens

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Keeps the mask steady over time. It measures how far the camera moved, moves the old mask along with it and
 * blends the new one in, so single-frame mistakes do not flicker and the mask does not trail behind the camera.
 */
class TemporalMask(private val w: Int, private val h: Int, private val hud: FloatArray) {
    val mask = FloatArray(w * h)
    private val warped = FloatArray(w * h)
    private val luma = FloatArray(w * h)
    private val prevLuma = FloatArray(w * h)
    private var started = false
    var dx = 0f; private set
    var dy = 0f; private set
    var sceneCut = false; private set

    fun reset() { started = false }

    /** [rgba] is the network input (2w x 2h). Pass null for [raw] to carry the old mask along without a new one. */
    fun update(rgba: java.nio.ByteBuffer, raw: FloatArray?, useHud: Boolean) {
        for (y in 0 until h) for (x in 0 until w) {
            val a = (y * 2 * w * 2 + x * 2) * 4; val b = a + 4 + w * 2 * 4
            luma[y * w + x] = .5f * (lum(rgba, a) + lum(rgba, b))
        }
        if (started) {
            estimateMotion()
            if (sceneCut) { dx = 0f; dy = 0f } else warp()
        }
        if (!started || sceneCut) {
            if (raw != null) { raw.copyInto(mask); started = true } else mask.fill(1f)
        } else if (raw == null) {
            warped.copyInto(mask)
        } else for (i in mask.indices) {
            val p = warped[i]; val n = raw[i]
            // Appear quickly so that nothing important stays blurred, disappear slowly so that nothing blinks.
            mask[i] = p + (n - p) * (if (n > p) .75f else .4f)
        }
        if (useHud) for (i in mask.indices) mask[i] = max(mask[i], hud[i])
        luma.copyInto(prevLuma)
    }

    private fun lum(b: java.nio.ByteBuffer, i: Int) =
        .3f * (b.get(i).toInt() and 255) + .59f * (b.get(i + 1).toInt() and 255) + .11f * (b.get(i + 2).toInt() and 255)

    private fun sad(mx: Int, my: Int): Float {
        var s = 0f; var n = 0
        var y = R
        while (y < h - R) {
            var x = R
            while (x < w - R) {
                val i = y * w + x
                if (hud[i] < .1f) { s += min(40f, abs(luma[i] - prevLuma[(y - my) * w + x - mx])); n++ }
                x += 2
            }
            y += 2
        }
        return s / max(1, n)
    }

    private fun estimateMotion() {
        var best = sad(0, 0); var bx = 0; var by = 0
        for (my in -R..R) for (mx in -R..R) if (mx != 0 || my != 0) {
            val s = sad(mx, my); if (s < best - .02f) { best = s; bx = mx; by = my }
        }
        sceneCut = best > 24f
        fun refine(a: Float, b: Float, c: Float): Float { val d = a - 2 * b + c; return if (d > 1e-3f) (.5f * (a - c) / d).coerceIn(-.5f, .5f) else 0f }
        dx = bx + if (abs(bx) < R) refine(sad(bx - 1, by), best, sad(bx + 1, by)) else 0f
        dy = by + if (abs(by) < R) refine(sad(bx, by - 1), best, sad(bx, by + 1)) else 0f
    }

    private fun warp() {
        for (y in 0 until h) for (x in 0 until w) {
            val sx = (x - dx).coerceIn(0f, w - 1.001f); val sy = (y - dy).coerceIn(0f, h - 1.001f)
            val x0 = floor(sx).toInt(); val y0 = floor(sy).toInt(); val fx = sx - x0; val fy = sy - y0; val i = y0 * w + x0
            warped[y * w + x] = (mask[i] * (1 - fx) + mask[i + 1] * fx) * (1 - fy) + (mask[i + w] * (1 - fx) + mask[i + w + 1] * fx) * fy
        }
    }

    companion object {
        private const val R = 4

        /** Soft-edged zones where the match HUD sits on a phone: minimap, score bar, skills, items, joystick knob. */
        fun standardHud(w: Int, h: Int, aspect: Float = 2.2f): FloatArray {
            val m = FloatArray(w * h); val soft = .035f
            fun disc(cx: Float, cy: Float, r: Float) { for (y in 0 until h) for (x in 0 until w) {
                val px = (x + .5f) / w * aspect; val py = (y + .5f) / h
                val d = kotlin.math.hypot(px - cx, py - cy); m[y * w + x] = max(m[y * w + x], ((r + soft - d) / soft).coerceIn(0f, 1f)) } }
            fun box(l: Float, t: Float, r: Float, b: Float, c: Float) { for (y in 0 until h) for (x in 0 until w) {
                val px = (x + .5f) / w * aspect; val py = (y + .5f) / h
                val qx = max(0f, max(l + c - px, px - (r - c))); val qy = max(0f, max(t + c - py, py - (b - c)))
                val d = kotlin.math.hypot(qx, qy) - c; m[y * w + x] = max(m[y * w + x], ((soft - d) / soft).coerceIn(0f, 1f)) } }
            box(.0f, -.1f, .32f, .31f, .03f)                       // minimap
            box(aspect / 2 - .36f, -.1f, aspect / 2 + .36f, .05f, .02f) // score bar
            disc(aspect - .2f, .82f, .11f)                            // basic attack
            for (a in intArrayOf(175, 210, 242, 272)) { val t = Math.toRadians(a.toDouble())
                disc(aspect - .2f + .25f * kotlin.math.cos(t).toFloat(), .82f + .25f * kotlin.math.sin(t).toFloat(), .06f) }
            box(aspect - 1.02f, .87f, aspect - .5f, 1.1f, .04f)         // recall, heal, battle spell
            disc(.33f, .76f, .06f)                                     // joystick knob
            return m
        }
    }
}
