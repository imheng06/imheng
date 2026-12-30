package com.imheng.screencoach

import android.graphics.Bitmap
import android.util.Base64
import java.io.ByteArrayOutputStream

/** Small pictures of the last seconds, only in memory, so that Claude can see what just happened. */
class Recent {
    private class Shot(val atMs: Long, val jpeg: ByteArray)

    private val shots = ArrayDeque<Shot>()

    fun add(jpeg: ByteArray, nowMs: Long) {
        shots.addLast(Shot(nowMs, jpeg))
        while (shots.first().atMs < nowMs - KEEP_MS) shots.removeFirst()
    }

    /** Oldest first: how many milliseconds ago each picture was taken, and the picture. */
    fun since(backMs: Long, nowMs: Long): List<Pair<Long, ByteArray>> =
        FrameMath.spread(shots.filter { it.atMs >= nowMs - backMs }, MOST).map { nowMs - it.atMs to it.jpeg }

    fun forget() = shots.clear()

    companion object {
        const val EVERY_MS = 2_000L
        const val KEEP_MS = 12_000L
        const val MOST = 5
        private const val SMALL_EDGE = 900

        /** Claude refuses tool results of more than about 150,000 characters; base64 makes 4 of 3 bytes. */
        const val BYTES_IN_ALL = 100_000

        fun small(picture: Bitmap) = Jpeg.within(picture, SMALL_EDGE, BYTES_IN_ALL / MOST)
    }
}

object Jpeg {
    /** As sharp as possible within this many bytes. */
    fun within(picture: Bitmap, longEdge: Int, bytes: Int): ByteArray {
        var edge = longEdge
        while (true) {
            val (w, h) = FrameMath.captureSize(picture.width, picture.height, edge)
            val scaled = if (w == picture.width) picture else Bitmap.createScaledBitmap(picture, w, h, true)
            try {
                for (quality in intArrayOf(75, 60, 45, 30)) {
                    val out = ByteArrayOutputStream()
                    scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
                    if (out.size() <= bytes || edge < 400 && quality == 30) return out.toByteArray()
                }
            } finally {
                if (scaled !== picture) scaled.recycle()
            }
            edge = edge * 3 / 4
        }
    }

    fun toText(jpeg: ByteArray): String = Base64.encodeToString(jpeg, Base64.NO_WRAP)
}
