package com.imheng.screencoach

import kotlin.math.abs
import kotlin.math.roundToInt

/** Pure helpers for screen pictures, kept free of Android classes so they can be unit tested. */
object FrameMath {
    /** Long edge of the picture: enough to read small text. More would only use up the free Claude limit faster. */
    const val LONG_EDGE = 1568

    /** Picture size with the screen's shape, never larger than the screen, with even sides. */
    fun captureSize(width: Int, height: Int, longEdge: Int = LONG_EDGE): Pair<Int, Int> {
        val scale = minOf(1.0, longEdge.toDouble() / maxOf(width, height))
        fun even(v: Int) = ((v * scale / 2).roundToInt() * 2).coerceAtLeast(2)
        return even(width) to even(height)
    }

    /** At most [most] of these, evenly spread, always with the last one. */
    fun <T> spread(all: List<T>, most: Int): List<T> =
        if (all.size <= most) all else List(most) { all[(it + 1) * all.size / most - 1] }

    /** Whether fewer than one in ten of these ARGB pixels is brighter than almost black. */
    fun isBlack(argb: IntArray): Boolean = argb.count { brightness(it) > 8 } < argb.size / 10

    /** Whether two small pictures of the same size show something different, more than a new time in the status bar. */
    fun hasChanged(before: IntArray, now: IntArray): Boolean =
        before.size != now.size || before.indices.sumOf { abs(brightness(before[it]) - brightness(now[it])) } > before.size * 3

    private fun brightness(p: Int) = ((p shr 16 and 0xFF) * 299 + (p shr 8 and 0xFF) * 587 + (p and 0xFF) * 114) / 1000
}
