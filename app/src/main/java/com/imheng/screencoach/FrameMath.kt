package com.imheng.screencoach

import kotlin.math.abs
import kotlin.math.roundToInt

/** Pure helpers for screen pictures, kept free of Android classes so they can be unit tested. */
object FrameMath {
    /** Long edge of the picture sent to the AI: small enough to be cheap, big enough to read text. */
    const val LONG_EDGE = 1344

    /** Capture size with the screen's shape, never larger than the screen, with even sides. */
    fun captureSize(width: Int, height: Int): Pair<Int, Int> {
        val scale = minOf(1.0, LONG_EDGE.toDouble() / maxOf(width, height))
        fun even(v: Int) = ((v * scale / 2).roundToInt() * 2).coerceAtLeast(2)
        return even(width) to even(height)
    }

    /** Brightness (0..255) of each ARGB pixel. */
    fun luma(argb: IntArray) = IntArray(argb.size) {
        val p = argb[it]
        ((p shr 16 and 0xFF) * 299 + (p shr 8 and 0xFF) * 587 + (p and 0xFF) * 114) / 1000
    }

    /** True when the picture is so close to the last one that sending it again would waste money. */
    fun isSame(a: IntArray?, b: IntArray): Boolean =
        a != null && a.size == b.size && a.indices.sumOf { abs(a[it] - b[it]) } < a.size * 2

    /** Protected apps (banking, some video) give a black picture. Our own bubble may still be visible. */
    fun isBlack(luma: IntArray): Boolean = luma.count { it > 8 } < luma.size / 10
}
