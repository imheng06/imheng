package com.imheng.screencoach

import kotlin.math.roundToInt

/** Pure helpers for screen pictures, kept free of Android classes so they can be unit tested. */
object FrameMath {
    /** Long edge of the picture: enough to read small text. More would only use up the free Claude limit faster. */
    const val LONG_EDGE = 1568

    /** Picture size with the screen's shape, never larger than the screen, with even sides. */
    fun captureSize(width: Int, height: Int): Pair<Int, Int> {
        val scale = minOf(1.0, LONG_EDGE.toDouble() / maxOf(width, height))
        fun even(v: Int) = ((v * scale / 2).roundToInt() * 2).coerceAtLeast(2)
        return even(width) to even(height)
    }

    /** Whether fewer than one in ten of these ARGB pixels is brighter than almost black. */
    fun isBlack(argb: IntArray): Boolean = argb.count { brightness(it) > 8 } < argb.size / 10

    private fun brightness(p: Int) = ((p shr 16 and 0xFF) * 299 + (p shr 8 and 0xFF) * 587 + (p and 0xFF) * 114) / 1000
}
