package com.imheng.focuslens

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.*

/**
 * Records a match with the effect already in the picture. The game runs untouched: this only reads the picture
 * that Android's own screen recording gives out, and never draws over the game or sends touches to it.
 */
class CaptureService : Service() {
    companion object {
        const val START = "start"; const val STOP = "stop"; const val CODE = "code"; const val DATA = "data"
        private const val CHANNEL = "capture"; private const val NOTE = 1
        val settings = Settings()
        @Volatile var running = false; private set
        @Volatile var lastVideo: Uri? = null
        @Volatile var lastReport: String? = null
        /** Called on the main thread when a recording has ended. */
        var onEnd: (() -> Unit)? = null
    }

    private val main = Handler(Looper.getMainLooper())
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var live: LiveSource? = null
    private var encoder: Encoder? = null
    private var file: Uri? = null; private var fd: ParcelFileDescriptor? = null
    private var drain: HandlerThread? = null
    private var started = 0L
    @Volatile private var draining = false

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        when (i?.action) {
            START -> if (!running) begin(i) 
            STOP -> end(null)
            else -> stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun note(text: String): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(CHANNEL, "Recording", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this, 1, Intent(this, CaptureService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
        val open = PendingIntent.getActivity(this, 2, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL).setSmallIcon(android.R.drawable.presence_video_online).setContentTitle("Recording with focus effect")
            .setContentText(text).setOngoing(true).setOnlyAlertOnce(true).setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "Stop and save", stop).build()).build()
    }

    private fun begin(i: Intent) {
        startForeground(NOTE, note("Starting"), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        running = true; lastReport = null; lastVideo = null
        try {
            @Suppress("DEPRECATION") val data: Intent = i.getParcelableExtra(DATA)!!
            val p = checkNotNull(getSystemService(MediaProjectionManager::class.java).getMediaProjection(i.getIntExtra(CODE, 0), data)) { "Screen recording was not allowed" }
            projection = p
            p.registerCallback(object : MediaProjection.Callback() { override fun onStop() = end(null) }, main)
            val b = getSystemService(Context.WINDOW_SERVICE).let { (it as android.view.WindowManager).maximumWindowMetrics.bounds }
            val long = maxOf(b.width(), b.height()); val short = minOf(b.width(), b.height())
            val h = 720; val w = (h * long / short) / 16 * 16 // matches are played in landscape
            val u = Gallery.create(this, true); file = u; val f = contentResolver.openFileDescriptor(u, "rw")!!; fd = f
            val e = Encoder(f.fileDescriptor, w, h, 30); encoder = e
            val l = LiveSource(this, settings, gentle = true) { t -> main.post { end("Stopped: ${t.message}") } }; live = l
            l.setFrameSize(w, h, true); l.setOutput(e.surface, w, h, true)
            val t = HandlerThread("encoder").apply { start() }; drain = t; draining = true
            Handler(t.looper).post { while (draining) try { e.drain(false, 50_000) } catch (x: Exception) { if (draining) main.post { end("Stopped: ${x.message}") }; break } }
            display = p.createVirtualDisplay("FocusLens", w, h, resources.displayMetrics.densityDpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, l.input, null, main)
            started = SystemClock.elapsedRealtime(); main.postDelayed(status, 1000)
        } catch (t: Throwable) { end("Could not start: ${t.message}") }
    }

    private val status = object : Runnable { override fun run() {
        val l = live ?: return
        getSystemService(NotificationManager::class.java).notify(NOTE, note(String.format(java.util.Locale.US, "%.0f fps, %.0f ms per frame", l.fps, l.frameMs)))
        main.postDelayed(this, 2000)
    } }

    private fun end(error: String?) {
        if (!running) { stopSelf(); return }
        running = false; main.removeCallbacks(status)
        display?.release(); display = null
        val l = live; live = null; val e = encoder; encoder = null; var ok = false
        if (l != null) { l.clearOutput(); l.release() }
        if (e != null) { draining = false; drain?.quitSafely(); drain?.join(2000); runCatching { if (e.written > 0) e.drain(true) }; ok = e.close() }
        runCatching { fd?.close() }; fd = null
        file?.let { Gallery.finish(this, it, ok); if (ok) lastVideo = it }; file = null
        projection?.let { projection = null; it.stop() }
        val s = (SystemClock.elapsedRealtime() - started) / 1000f
        lastReport = error ?: if (!ok || l == null) "Nothing was recorded." else String.format(java.util.Locale.US,
            "Saved %.0f s to Movies/FocusLens.\n%d frames, %.1f fps, %.0f ms per frame, AI %.0f ms, new mask every %d frame(s).", s, l.frames, l.frames / maxOf(s, .1f), l.frameMs, l.networkMs, l.maskEvery)
        android.util.Log.i("FocusLens", lastReport!!)
        stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); onEnd?.invoke()
    }

    override fun onDestroy() { end(null); super.onDestroy() }
}
