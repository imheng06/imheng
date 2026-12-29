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
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.withContext

class Frame(val jpeg: ByteArray, val luma: IntArray)

/**
 * Mirrors the screen into memory and hands out the newest picture on request.
 *
 * Android only sends a picture when the screen changes, so the newest one is kept open. Older ones must be
 * released at once, otherwise the queue fills up and every later picture is stale. Everything that touches
 * the reader runs on [thread].
 */
class ScreenGrabber(context: Context, private val projection: MediaProjection, onStopped: () -> Unit) {
    private val thread = HandlerThread("screen-grabber").apply { start() }
    private val handler = Handler(thread.looper)
    private val dispatcher = handler.asCoroutineDispatcher()
    private val main = Handler(context.mainLooper)
    private val density = context.resources.displayMetrics.densityDpi

    private var reader: ImageReader? = null
    private var display: VirtualDisplay? = null
    private var newest: Image? = null
    private var size = 0 to 0

    private val callback = object : MediaProjection.Callback() {
        override fun onStop() {
            main.post(onStopped)
        }
    }

    /** Throws if Android refuses the capture. */
    fun start(screenWidth: Int, screenHeight: Int) {
        // Android 14+ requires the callback to be registered before the display is created.
        projection.registerCallback(callback, handler)
        size = FrameMath.captureSize(screenWidth, screenHeight)
        val r = newReader()
        reader = r
        display = projection.createVirtualDisplay(
            "ScreenCoach", size.first, size.second, density,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, r.surface, null, handler,
        )
    }

    /** Call when the phone is rotated. Reuses the same display: Android 14+ allows only one per permission. */
    fun resize(screenWidth: Int, screenHeight: Int) {
        handler.post {
            val wanted = FrameMath.captureSize(screenWidth, screenHeight)
            val d = display ?: return@post
            if (wanted == size) return@post
            size = wanted
            val old = reader
            val r = newReader()
            reader = r
            d.resize(size.first, size.second, density)
            d.surface = r.surface
            newest?.close()
            newest = null
            // Android switches to the new reader a moment later and may still draw into the old one.
            handler.postDelayed({ old?.close() }, 2000)
        }
    }

    /** The newest picture, or null if none has arrived yet. */
    suspend fun grab(): Frame? = withContext(dispatcher) {
        val image = newest ?: return@withContext null
        val plane = image.planes[0]
        // Rows can be padded, so copy the padded width and crop.
        val paddedWidth = plane.rowStride / plane.pixelStride
        plane.buffer.rewind()
        val padded = Bitmap.createBitmap(paddedWidth, image.height, Bitmap.Config.ARGB_8888)
        padded.copyPixelsFromBuffer(plane.buffer)
        val picture = Bitmap.createBitmap(padded, 0, 0, image.width, image.height)
        val tiny = Bitmap.createScaledBitmap(picture, TINY, TINY, true)
        val pixels = IntArray(TINY * TINY).also { tiny.getPixels(it, 0, TINY, 0, 0, TINY, TINY) }
        val out = ByteArrayOutputStream()
        picture.compress(Bitmap.CompressFormat.JPEG, 80, out)
        setOf(padded, picture, tiny).forEach { it.recycle() }
        Frame(out.toByteArray(), FrameMath.luma(pixels))
    }

    fun stop() {
        projection.unregisterCallback(callback)
        projection.stop()
        handler.post {
            display?.release()
            display = null
            newest?.close()
            newest = null
            reader?.close()
            reader = null
            thread.quitSafely()
        }
    }

    // 3 buffers: one held as "newest", plus the two acquireLatestImage needs.
    private fun newReader() = ImageReader.newInstance(size.first, size.second, PixelFormat.RGBA_8888, 3).apply {
        setOnImageAvailableListener({ r ->
            if (r === reader) {
                r.acquireLatestImage()?.let {
                    newest?.close()
                    newest = it
                }
            }
        }, handler)
    }

    private companion object {
        const val TINY = 32
    }
}
