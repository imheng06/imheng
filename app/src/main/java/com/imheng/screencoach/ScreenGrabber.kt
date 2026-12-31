package com.imheng.screencoach

import android.content.Context
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Takes single pictures of the screen. Between pictures nothing is copied and no picture memory is held, so games stay
 * smooth. Throws from the constructor if Android refuses the capture.
 */
class ScreenGrabber(context: Context, internal val projection: MediaProjection, onStopped: () -> Unit) {
    private val thread = HandlerThread("screen-grabber", Process.THREAD_PRIORITY_BACKGROUND).apply { start() }
    private val handler = Handler(thread.looper)
    private val dispatcher = handler.asCoroutineDispatcher()
    private val main = Handler(context.mainLooper)
    private val density = context.resources.displayMetrics.densityDpi

    private val callback = object : MediaProjection.Callback() {
        override fun onStop() {
            main.post(onStopped)
        }
    }
    private val display: VirtualDisplay
    private var size = 16 to 16

    /** Set on [thread], also read elsewhere when a cancelled [grab] ends after the thread has. */
    @Volatile private var released = false

    init {
        // Android 14+ requires the callback first, and allows only one display for each permission.
        projection.registerCallback(callback, handler)
        display = projection.createVirtualDisplay(
            "ScreenCoach", size.first, size.second, density, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            /* surface = */ null, null, handler,
        )
    }

    /** One picture of the screen, which now has this size (it changes when the phone is turned). Null if none came. */
    suspend fun grab(screenWidth: Int, screenHeight: Int): Bitmap? = withContext(dispatcher) {
        if (released) return@withContext null
        val wanted = FrameMath.captureSize(screenWidth, screenHeight)
        val reader = ImageReader.newInstance(wanted.first, wanted.second, PixelFormat.RGBA_8888, 2)
        try {
            val arrived = CompletableDeferred<Unit>()
            reader.setOnImageAvailableListener({ arrived.complete(Unit) }, handler)
            if (wanted != size) {
                display.resize(wanted.first, wanted.second, density)
                size = wanted
            }
            display.surface = reader.surface
            withTimeoutOrNull(5_000) { arrived.await() }
            var picture: Bitmap? = null
            for (attempt in 1..4) {
                reader.acquireLatestImage()?.use {
                    picture?.recycle()
                    picture = toBitmap(it)
                }
                // On some phones the first picture can still be empty.
                if (picture?.let(::isBlack) != true) break
                delay(150)
            }
            picture
        } finally {
            // The user may have tapped Stop meanwhile; a released display must not be touched any more.
            if (!released) display.surface = null
            // Android may still be drawing into it for a moment.
            if (!handler.postDelayed(reader::close, 1000)) reader.close()
        }
    }

    private fun toBitmap(image: Image): Bitmap {
        val plane = image.planes[0]
        // Rows can be padded, so copy the padded width and crop.
        val padded = Bitmap.createBitmap(plane.rowStride / plane.pixelStride, image.height, Bitmap.Config.ARGB_8888)
        padded.copyPixelsFromBuffer(plane.buffer)
        if (padded.width == image.width) return padded
        return Bitmap.createBitmap(padded, 0, 0, image.width, image.height).also { padded.recycle() }
    }

    fun stop() {
        projection.unregisterCallback(callback)
        projection.stop()
        handler.post {
            released = true
            display.release()
            thread.quitSafely()
        }
    }
}

/** Protected apps (banking, some video) give a black picture. */
fun isBlack(picture: Bitmap) = FrameMath.isBlack(tiny(picture))

/** The picture as 32 x 32 pixels, enough to tell whether it is black or has changed. */
fun tiny(picture: Bitmap): IntArray {
    val side = 32
    val small = Bitmap.createScaledBitmap(picture, side, side, true)
    return IntArray(side * side).also {
        small.getPixels(it, 0, side, 0, 0, side, side)
        small.recycle()
    }
}
