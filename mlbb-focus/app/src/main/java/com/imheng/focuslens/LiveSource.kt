package com.imheng.focuslens

import android.content.Context
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.opengl.EGLSurface
import android.opengl.GLES30
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.view.Surface
import java.util.concurrent.CountDownLatch

/**
 * Real-time player of the effect. Frames come in through [input] (from a video player or from screen capture),
 * and go out to whichever surface was set with [setOutput] (the screen or a video encoder).
 * [gentle] leaves room for a game: at most 30 frames a second, two network threads, a new mask every second frame.
 */
class LiveSource(private val context: Context, private val settings: Settings, private val gentle: Boolean = false, private val onError: (Throwable) -> Unit) {
    private val thread = HandlerThread("focus-gl", Process.THREAD_PRIORITY_DISPLAY).apply { start() }
    private val handler = Handler(thread.looper)
    private lateinit var egl: Egl
    private lateinit var pipe: FocusPipeline
    private lateinit var texture: SurfaceTexture
    private var oesTex = 0; private var stillTex = 0
    private val st = FloatArray(16)
    private var out: EGLSurface? = null; private var outW = 0; private var outH = 0
    private var w = 0; private var h = 0
    private var waiting = 0
    private var encoding = false
    private val minStep = if (gentle) 2 else 1
    private var stepEvery = minStep; private var lastTaken = 0L; private var counter = 0
    private var firstNs = -1L; private var lastOut = 0L
    lateinit var input: Surface; private set

    @Volatile var fps = 0f; private set
    @Volatile var frameMs = 0f; private set
    @Volatile var networkMs = 0f; private set
    @Volatile var frames = 0L; private set
    @Volatile var maskEvery = minStep; private set
    private var windowStart = 0L; private var windowFrames = 0

    init {
        val ready = CountDownLatch(1); var error: Throwable? = null
        handler.post {
            try {
                egl = Egl(); pipe = FocusPipeline(context, settings, if (gentle) 2 else 4)
                val a = IntArray(1); GLES30.glGenTextures(1, a, 0); oesTex = a[0]
                texture = SurfaceTexture(oesTex); texture.setOnFrameAvailableListener({ waiting++; handler.removeCallbacks(tick); handler.post(tick) }, handler)
                input = Surface(texture)
            } catch (e: Throwable) { error = e }
            ready.countDown()
        }
        ready.await(); error?.let { thread.quitSafely(); throw it }
    }

    private val tick = Runnable { guard {
        if (waiting > 0) { // take the newest frame, drop what came while we were busy
        while (waiting > 0) { texture.updateTexImage(); waiting-- }; texture.getTransformMatrix(st); 
        if (stillTex == 0 && (!gentle || texture.timestamp - lastTaken > 30_000_000L)) { lastTaken = texture.timestamp; render(true) } }
    } }

    private inline fun guard(f: () -> Unit) { try { f() } catch (e: Throwable) { onError(e) } }

    private fun render(newFrame: Boolean) {
        val o = out ?: return
        if (w == 0 || outW == 0) return
        val t = System.nanoTime(); egl.makeCurrent(o)
        val still = stillTex != 0; val tex = if (still) stillTex else oesTex; val m = if (still) pipe.flipY else st
        val think = counter++ % stepEvery == 0 || still
        if (newFrame || still) { if (still) pipe.reset(); pipe.process(tex, !still, m, w, h, think) }
        pipe.draw(tex, !still, m, outW, outH)
        if (encoding) {
            if (firstNs < 0) firstNs = texture.timestamp
            val ns = maxOf(texture.timestamp - firstNs, lastOut + 1000); lastOut = ns; egl.time(o, ns)
        }
        egl.swap(o)
        if (!newFrame) return
        val ms = (System.nanoTime() - t) / 1e6f
        frameMs = if (frames == 0L) ms else frameMs * .9f + ms * .1f
        if (think) networkMs = if (networkMs == 0f) pipe.timing.network else networkMs * .9f + pipe.timing.network * .1f
        frames++; windowFrames++
        val now = System.nanoTime(); if (windowStart == 0L) windowStart = now
        if (now - windowStart > 1_000_000_000L) {
            fps = windowFrames * 1e9f / (now - windowStart); windowStart = now; windowFrames = 0
            // A slow phone runs the network on fewer frames; the mask is moved along with the camera in between.
            if (!still) { if (frameMs > 30f && stepEvery < 4) stepEvery++ else if (frameMs < 18f && stepEvery > minStep) stepEvery--; maskEvery = stepEvery }
        }
    }

    /** [frameW] x [frameH] is the upright size of the incoming picture. */
    fun setFrameSize(frameW: Int, frameH: Int, setBuffer: Boolean = false) { handler.post { guard { w = frameW; h = frameH; pipe.reset(); if (setBuffer) texture.setDefaultBufferSize(frameW, frameH) } } }

    fun setOutput(s: Surface, sw: Int, sh: Int, forEncoder: Boolean = false) { handler.post { guard {
        out?.let(egl::destroy); encoding = forEncoder; out = egl.window(s); outW = sw; outH = sh; render(false)
    } } }

    /** Returns only after the surface is no longer used. */
    fun clearOutput() { val l = CountDownLatch(1); if (handler.post { guard { out?.let(egl::destroy); out = null }; l.countDown() }) l.await() }

    /** Shows a still picture instead of the incoming frames. Pass null to go back. */
    fun setStill(b: Bitmap?) { handler.post { guard {
        egl.makeCurrent(null); if (stillTex != 0) pipe.delete(stillTex); stillTex = 0
        if (b != null) { stillTex = pipe.upload(b); w = b.width; h = b.height; render(false) }
    } } }

    /** Redraws after a setting changed while nothing is moving. */
    fun refresh() { handler.post { guard { render(stillTex == 0 && frames > 0) } } }

    /** Runs the pipeline [n] times on the current picture with every stage timed. Blocks the caller. */
    fun benchmark(n: Int): String {
        var text = "Open a video or screenshot first."; val l = CountDownLatch(1)
        handler.post { guard {
            val o = out
            if (o != null && w > 0 && (stillTex != 0 || frames > 0)) {
                egl.makeCurrent(o); pipe.measure = true
                val tex = if (stillTex != 0) stillTex else oesTex; val m = if (stillTex != 0) pipe.flipY else st
                val s = FloatArray(4); val all = FloatArray(n); val c0 = Process.getElapsedCpuTime(); val t0 = System.nanoTime()
                for (i in -3 until n) {
                    pipe.process(tex, stillTex == 0, m, w, h); pipe.draw(tex, stillTex == 0, m, outW, outH)
                    if (i >= 0) pipe.timing.let { s[0] += it.read; s[1] += it.network; s[2] += it.steady; s[3] += it.draw; all[i] = it.total }
                }
                val wall = (System.nanoTime() - t0) / 1e6; val cpu = Process.getElapsedCpuTime() - c0
                pipe.measure = false; all.sort(); egl.swap(o)
                val mem = android.os.Debug.MemoryInfo().also { android.os.Debug.getMemoryInfo(it) }
                text = String.format(java.util.Locale.US,
                    "%s, Android %s\nPicture %d x %d, %d frames\n\nShrink and read back  %.1f ms\nAI network            %.1f ms\nSteady the mask       %.1f ms\nBlur and draw (GPU)   %.1f ms\nTotal, typical        %.1f ms (%.0f fps)\nTotal, slowest 5%%     %.1f ms\n\nCPU use %.0f%% of one core (%d cores)\nRAM %d MB",
                    android.os.Build.MODEL, android.os.Build.VERSION.RELEASE, w, h, n, s[0] / n, s[1] / n, s[2] / n, s[3] / n, all[n / 2], 1000 / all[n / 2], all[(n * .95f).toInt()],
                    cpu * 100.0 / wall, Runtime.getRuntime().availableProcessors(), mem.totalPss / 1024)
            }
        }; l.countDown() }
        l.await(); return text
    }

    fun release() {
        handler.post { runCatching { out?.let(egl::destroy); out = null; input.release(); texture.release(); pipe.close(); egl.close() }; thread.quitSafely() }
        if (Thread.currentThread() != thread) thread.join(3000)
    }
}
