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
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

class Frame(val jpeg: ByteArray, val luma: IntArray)

/**
 * Takes single pictures of the screen. Between pictures nothing is copied, so games stay smooth.
 *
 * Throws from the constructor if Android refuses the capture.
 */
class ScreenGrabber(context: Context, private val projection: MediaProjection, onStopped: () -> Unit) {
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

    init {
        // Android 14+ requires the callback first, and allows only one display for each permission.
        projection.registerCallback(callback, handler)
        display = projection.createVirtualDisplay(
            "ScreenCoach", 16, 16, density, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            /* surface = */ null, null, handler,
        )
    }

    /** One picture of the screen, which now has this size (it changes when the phone is turned). Null if none came. */
    suspend fun grab(screenWidth: Int, screenHeight: Int): Frame? = withContext(dispatcher) {
        val (width, height) = FrameMath.captureSize(screenWidth, screenHeight)
        val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        try {
            val arrived = CompletableDeferred<Unit>()
            reader.setOnImageAvailableListener({ arrived.complete(Unit) }, handler)
            display.resize(width, height, density)
            display.surface = reader.surface
            withTimeoutOrNull(5_000) { arrived.await() }
            var frame = reader.acquireLatestImage()?.use(::toFrame)
            // On some phones the first picture after a pause can still be empty.
            repeat(3) {
                if (frame?.let { FrameMath.isBlack(it.luma) } != true) return@repeat
                delay(150)
                reader.acquireLatestImage()?.use(::toFrame)?.let { frame = it }
            }
            frame
        } finally {
            display.surface = null
            // Android may still be drawing into it for a moment.
            handler.postDelayed(reader::close, 1000)
        }
    }

    private fun toFrame(image: Image): Frame {
        val plane = image.planes[0]
        // Rows can be padded, so copy the padded width and crop.
        val padded = Bitmap.createBitmap(plane.rowStride / plane.pixelStride, image.height, Bitmap.Config.ARGB_8888)
        padded.copyPixelsFromBuffer(plane.buffer)
        val picture = Bitmap.createBitmap(padded, 0, 0, image.width, image.height)
        val tiny = Bitmap.createScaledBitmap(picture, TINY, TINY, true)
        val pixels = IntArray(TINY * TINY).also { tiny.getPixels(it, 0, TINY, 0, 0, TINY, TINY) }
        val out = ByteArrayOutputStream()
        picture.compress(Bitmap.CompressFormat.JPEG, 80, out)
        setOf(padded, picture, tiny).forEach { it.recycle() }
        return Frame(out.toByteArray(), FrameMath.luma(pixels))
    }

    fun stop() {
        projection.unregisterCallback(callback)
        display.release()
        projection.stop()
        thread.quitSafely()
    }

    private companion object {
        const val TINY = 32
    }
}
