package com.imheng.focuslens

import android.content.Context
import android.graphics.SurfaceTexture
import android.media.*
import android.net.Uri
import android.opengl.GLES30
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import java.io.FileDescriptor
import java.nio.ByteBuffer
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit

/** Turns a recorded match into a new MP4 with the effect on every frame. Every frame gets its own mask. */
object VideoExporter {
    class Result(val frames: Int, val seconds: Float, val networkMs: Float, val maskFlicker: Float)

    /** Call from a background thread. [progress] gets 0..1 and returns false to cancel. */
    fun export(context: Context, source: Uri, out: FileDescriptor, settings: Settings, progress: (Float) -> Boolean): Result? {
        val ex = MediaExtractor(); ex.setDataSource(context, source, null)
        fun find(kind: String) = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith(kind) }
        val vt = requireNotNull(find("video/")) { "This file has no video" }; val at = find("audio/mp4a")
        val vf = ex.getTrackFormat(vt); ex.selectTrack(vt)
        val rot = if (vf.containsKey(MediaFormat.KEY_ROTATION)) vf.getInteger(MediaFormat.KEY_ROTATION) else 0
        var w = vf.getInteger(MediaFormat.KEY_WIDTH); var h = vf.getInteger(MediaFormat.KEY_HEIGHT); if (rot % 180 != 0) { val t = w; w = h; h = t }
        val fps = if (vf.containsKey(MediaFormat.KEY_FRAME_RATE)) vf.getInteger(MediaFormat.KEY_FRAME_RATE).coerceIn(10, 120) else 30
        val duration = if (vf.containsKey(MediaFormat.KEY_DURATION)) vf.getLong(MediaFormat.KEY_DURATION) else 1L
        val scale = minOf(1f, 1080f / minOf(w, h)); val ow = (w * scale).toInt() / 2 * 2; val oh = (h * scale).toInt() / 2 * 2

        val egl = Egl(); val cb = HandlerThread("frames").apply { start() }
        var pipe: FocusPipeline? = null; var enc: Encoder? = null; var dec: MediaCodec? = null; var ok = false
        val t0 = System.nanoTime()
        try {
            val p = FocusPipeline(context, settings); pipe = p
            val e = Encoder(out, ow, oh, fps, at?.let(ex::getTrackFormat)); enc = e
            val win = egl.window(e.surface); egl.makeCurrent(win)
            val a = IntArray(1); GLES30.glGenTextures(1, a, 0); val st = SurfaceTexture(a[0]); val arrived = Semaphore(0)
            st.setOnFrameAvailableListener({ arrived.release() }, Handler(cb.looper))
            val surf = Surface(st); val d = MediaCodec.createDecoderByType(vf.getString(MediaFormat.KEY_MIME)!!); dec = d
            d.configure(vf, surf, null, 0); d.start()
            val info = MediaCodec.BufferInfo(); val m = FloatArray(16); var fed = false; var done = false; var n = 0; var net = 0f; var firstUs = -1L
            val last = FloatArray(Segmenter.OW * Segmenter.OH); var flick = 0f
            while (!done) {
                if (!fed) { val i = d.dequeueInputBuffer(0); if (i >= 0) {
                    val s = ex.readSampleData(d.getInputBuffer(i)!!, 0)
                    if (s < 0) { d.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); fed = true } else { d.queueInputBuffer(i, 0, s, ex.sampleTime, 0); ex.advance() } } }
                val i = d.dequeueOutputBuffer(info, 5_000)
                if (i >= 0) {
                    val show = info.size > 0; d.releaseOutputBuffer(i, show)
                    if (show) {
                        check(arrived.tryAcquire(20, TimeUnit.SECONDS)) { "The video decoder stopped" }
                        st.updateTexImage(); st.getTransformMatrix(m)
                        p.process(a[0], true, m, w, h); p.draw(a[0], true, m, ow, oh); net += p.timing.network
                        if (n > 0) { var f = 0f; for (k in last.indices) f += kotlin.math.abs(last[k] - p.mask[k]); flick += f / last.size }
                        p.mask.copyInto(last)
                        if (firstUs < 0) firstUs = info.presentationTimeUs
                        egl.time(win, (info.presentationTimeUs - firstUs) * 1000); egl.swap(win); e.drain(false); n++
                        if (!progress((info.presentationTimeUs.toFloat() / duration).coerceIn(0f, 1f))) return null
                    }
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) done = true
                }
            }
            e.drain(true)
            if (at != null && e.audioTrack >= 0) copyAudio(ex, vt, at, e, firstUs)
            surf.release(); st.release(); egl.destroy(win); ok = true
            return Result(n, (System.nanoTime() - t0) / 1e9f, net / maxOf(n, 1), flick / maxOf(n - 1, 1))
        } finally {
            dec?.let { runCatching { it.stop() }; it.release() }
            val finished = enc?.close() ?: false
            pipe?.close(); egl.close(); ex.release(); cb.quitSafely()
            check(!ok || finished) { "The video could not be saved" }
        }
    }

    private fun copyAudio(ex: MediaExtractor, vt: Int, at: Int, e: Encoder, startUs: Long) {
        ex.unselectTrack(vt); ex.selectTrack(at); ex.seekTo(0, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        val b = ByteBuffer.allocate(1 shl 20); val i = MediaCodec.BufferInfo()
        while (true) {
            val s = ex.readSampleData(b, 0); if (s < 0) break
            val t = ex.sampleTime - startUs; if (t >= 0) { i.set(0, s, t, if (ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0); e.writeAudio(b, i) }
            ex.advance()
        }
    }
}
