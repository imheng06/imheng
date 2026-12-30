package com.imheng.screencoach

import kotlin.math.roundToInt

/**
 * Size and place of the eye. The place is kept as a share (0 to 1) of the free width and height, so that the eye stays
 * at the same edge when the phone is turned. Free of Android classes so that it can be unit tested.
 */
object EyePlace {
    const val SMALLEST_DP = 32
    const val NORMAL_DP = 56
    const val LARGEST_DP = 88
    private const val STEP_DP = 8

    fun resize(dp: Int, steps: Int) = (dp + steps * STEP_DP).coerceIn(SMALLEST_DP, LARGEST_DP)

    fun toPixels(share: Float, screen: Int, eye: Int) = (share * (screen - eye)).roundToInt().coerceAtLeast(0)

    fun toShare(pixels: Int, screen: Int, eye: Int) =
        if (screen <= eye) 0f else (pixels.toFloat() / (screen - eye)).coerceIn(0f, 1f)
}
