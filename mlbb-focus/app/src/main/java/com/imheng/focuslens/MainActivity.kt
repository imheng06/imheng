package com.imheng.focuslens

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.drawable.GradientDrawable
import android.media.MediaPlayer
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.*
import android.view.*
import android.widget.*
import kotlin.concurrent.thread

class MainActivity : Activity() {
    private val settings get() = CaptureService.settings
    private val ui = Handler(Looper.getMainLooper())
    private lateinit var screen: SurfaceView
    private lateinit var hint: TextView
    private lateinit var status: TextView
    private lateinit var save: Button
    private lateinit var record: Button
    private lateinit var divider: SeekBar
    private var live: LiveSource? = null
    private var player: MediaPlayer? = null
    private var video: Uri? = null
    private var still: Bitmap? = null
    private var busy = false
    @Volatile private var cancelled = false

    private companion object { const val PICK_VIDEO = 1; const val PICK_IMAGE = 2; const val PROJECT = 3; const val GAME = "com.mobile.legends"
        const val BG = 0xFF101418.toInt(); const val PANEL = 0xFF1B2229.toInt(); const val ACCENT = 0xFF5CC8E8.toInt(); const val TEXT = 0xFFE8EEF2.toInt(); const val DIM = 0xFF9FB0BC.toInt() }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(b: Bundle?) {
        super.onCreate(b); build()
        CaptureService.onEnd = { if (!isDestroyed) showRecording() }
        ui.post(ticker)
    }

    private fun build() {
        val root = LinearLayout(this).apply { orientation = if (wide()) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL; setBackgroundColor(BG)
            setOnApplyWindowInsetsListener { v, i -> val s = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()).takeIf { Build.VERSION.SDK_INT >= 30 }; if (s != null) v.setPadding(s.left, s.top, s.right, s.bottom); i }
            if (Build.VERSION.SDK_INT < 30) fitsSystemWindows = true }
        val stage = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        screen = SurfaceView(this).apply {
            contentDescription = "Preview"
            holder.addCallback(object : SurfaceHolder.Callback {
                override fun surfaceCreated(h: SurfaceHolder) {}
                override fun surfaceChanged(h: SurfaceHolder, f: Int, w: Int, hh: Int) { live?.setOutput(h.surface, w, hh) }
                override fun surfaceDestroyed(h: SurfaceHolder) { live?.clearOutput() }
            })
        }
        stage.addView(screen, FrameLayout.LayoutParams(-1, -1))
        hint = label("For the smoothest play, record the match with your phone's own screen recorder, then open the video here to add the effect.", 15f, DIM).apply { gravity = Gravity.CENTER; setPadding(dp(24), 0, dp(24), 0) }
        stage.addView(hint, FrameLayout.LayoutParams(-1, -1))

        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(12), dp(16), dp(16)) }
        record = button("Record a match with the effect") { if (CaptureService.running) stopCapture() else askCapture() }
        panel.addView(record)
        panel.addView(row(button("Open video", true) { pick("video/*", PICK_VIDEO) }, button("Open screenshot") { pick("image/*", PICK_IMAGE) }))
        save = button("Save with effect") { export() }.apply { isEnabled = false; alpha = .45f }
        panel.addView(row(save, button("Speed test") { speedTest() }))
        status = label("", 13f, DIM).apply { setPadding(0, dp(8), 0, 0) }; panel.addView(status)
        panel.addView(slider("Background blur", 30, settings.blur.toInt()) { settings.blur = it.toFloat() })
        panel.addView(slider("Compare: original on the left", 100, (settings.split * 100).toInt()) { settings.split = it / 100f }.also { divider = it.getChildAt(1) as SeekBar })
        panel.addView(toggle("Flat map, like low graphics", settings.flat) { settings.flat = it })
        panel.addView(toggle("Keep the match buttons and minimap sharp", settings.hudZones) { settings.hudZones = it })
        panel.addView(toggle("Show what was detected", settings.showMask) { settings.showMask = it })
        val scroll = ScrollView(this).apply { addView(panel); isFillViewport = true }
        if (wide()) { root.addView(stage, LinearLayout.LayoutParams(0, -1, 1.7f)); root.addView(scroll, LinearLayout.LayoutParams(0, -1, 1f)) }
        else { root.addView(stage, LinearLayout.LayoutParams(-1, 0, 1f)); root.addView(scroll, LinearLayout.LayoutParams(-1, -2)) }
        setContentView(root)
    }
    private fun wide() = resources.configuration.screenWidthDp > resources.configuration.screenHeightDp

    override fun onConfigurationChanged(c: android.content.res.Configuration) {
        super.onConfigurationChanged(c); build(); if (video != null || still != null) ready()
    }

    private fun label(t: String, size: Float, c: Int) = TextView(this).apply { text = t; textSize = size; setTextColor(c) }
    private fun button(t: String, main: Boolean = false, f: () -> Unit) = Button(this).apply {
        text = t; isAllCaps = false; textSize = 15f; minHeight = dp(48); stateListAnimator = null; setTextColor(if (main) BG else TEXT)
        background = android.graphics.drawable.RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), GradientDrawable().apply { cornerRadius = dp(12).toFloat(); setColor(if (main) ACCENT else PANEL) }, null)
        setOnClickListener { f() } }
    private fun row(a: View, b: View) = LinearLayout(this).apply { setPadding(0, dp(8), 0, 0)
        addView(a, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) }); addView(b, LinearLayout.LayoutParams(0, -2, 1f)) }
    private fun slider(t: String, top: Int, at: Int, f: (Int) -> Unit) = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(12), 0, 0); addView(label(t, 14f, TEXT))
        addView(SeekBar(this@MainActivity).apply { max = top; progress = at; contentDescription = t; minimumHeight = dp(40); setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, p: Int, user: Boolean) { f(p); live?.refresh() }
            override fun onStartTrackingTouch(s: SeekBar) {}; override fun onStopTrackingTouch(s: SeekBar) {} }) }) }
    private fun toggle(t: String, on: Boolean, f: (Boolean) -> Unit) = Switch(this).apply { text = t; textSize = 14f; setTextColor(TEXT); isChecked = on; minHeight = dp(44); setOnCheckedChangeListener { _, v -> f(v); live?.refresh() } }
    private fun say(t: String) { AlertDialog.Builder(this).setMessage(t).setPositiveButton("OK", null).show() }

    // ---- opening

    private fun pick(type: String, code: Int) { if (!busy) startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(type), code) }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        if (result != RESULT_OK || data == null) return
        when (code) { PICK_VIDEO -> data.data?.let(::openVideo); PICK_IMAGE -> data.data?.let(::openImage); PROJECT -> startCapture(result, data) }
    }

    private fun source(): LiveSource? = live ?: try {
        LiveSource(applicationContext, settings) { e -> android.util.Log.e("FocusLens", "live", e); ui.post { status.text = "Graphics problem: ${e.message}" } }.also { live = it
            if (screen.holder.surface.isValid && screen.width > 0) it.setOutput(screen.holder.surface, screen.width, screen.height) }
    } catch (e: Throwable) { android.util.Log.e("FocusLens", "start", e); say("The effect cannot run on this phone: ${e.message}"); null }

    private fun ready() { hint.visibility = View.GONE; save.isEnabled = true; save.alpha = 1f; save.text = if (video != null) "Save video with effect" else "Save picture with effect"; status.text = "" }

    fun openVideo(u: Uri) {
        val l = source() ?: return; closeMedia(); l.setStill(null)
        val p = MediaPlayer(); player = p
        try {
            p.setDataSource(this, u); p.setSurface(l.input); p.isLooping = true
            p.setOnVideoSizeChangedListener { _, w, h -> if (w > 0) l.setFrameSize(w, h) }
            p.setOnErrorListener { _, _, _ -> closeMedia(); hint.visibility = View.VISIBLE; say("This video cannot be played."); true }
            p.setOnPreparedListener { it.start() }; p.prepareAsync(); video = u; ready()
        } catch (e: Exception) { closeMedia(); say("This video cannot be opened.") }
    }

    fun openImage(u: Uri) {
        val l = source() ?: return
        val b = try { ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, u)) { d, i, _ -> d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val m = maxOf(i.size.width, i.size.height); if (m > 3200) d.setTargetSize(i.size.width * 3200 / m, i.size.height * 3200 / m) } } catch (e: Exception) { say("This picture cannot be opened."); return }
        closeMedia(); still = b.copy(Bitmap.Config.ARGB_8888, false); l.setStill(still); ready()
    }

    private fun closeMedia() { player?.let { runCatching { it.stop() }; it.release() }; player = null; video = null; still = null }

    // ---- saving

    private fun export() {
        if (busy) { cancelled = true; return }
        val u = video; val b = still; if (u == null && b == null) return
        busy = true; cancelled = false; player?.pause(); window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val s = Settings().also { it.blur = settings.blur; it.flat = settings.flat; it.hudZones = settings.hudZones }
        if (u != null) save.text = "Cancel"
        thread(name = "export") {
            var out: Uri? = null; var ok = false
            val text = try {
                out = Gallery.create(this, u != null)
                if (u != null) contentResolver.openFileDescriptor(out, "rw")!!.use { fd ->
                    val r = VideoExporter.export(applicationContext, u, fd.fileDescriptor, s) { p -> ui.post { if (busy) status.text = "Saving ${(p * 100).toInt()}%" }; !cancelled }
                    ok = r != null; if (r == null) "Cancelled." else "Saved to Movies/FocusLens. ${r.frames} frames in ${r.seconds.toInt()} s."
                } else {
                    val egl = Egl(); try { FocusPipeline(applicationContext, s).use { p -> val t = p.upload(b!!); p.process(t, false, p.flipY, b.width, b.height)
                        contentResolver.openOutputStream(out)!!.use { p.toBitmap(t, false, p.flipY).compress(Bitmap.CompressFormat.PNG, 100, it) } } } finally { egl.close() }
                    ok = true; "Saved to Pictures/FocusLens."
                }
            } catch (e: Throwable) { android.util.Log.e("FocusLens", "export", e); "Could not save: ${e.message}" }
            out?.let { Gallery.finish(this, it, ok) }
            ui.post { busy = false; if (!isDestroyed) { window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); if (video != null || still != null) ready(); status.text = text; runCatching { player?.start() } } }
        }
    }

    private fun speedTest() {
        val l = live; if (l == null || (video == null && still == null)) { say("Open a video or screenshot first."); return }
        if (busy) return; busy = true; player?.pause(); status.text = "Testing"
        thread { val r = l.benchmark(60); android.util.Log.i("FocusLens", r); ui.post { busy = false; if (!isDestroyed) { status.text = ""; say(r); runCatching { player?.start() } } } }
    }

    // ---- recording

    private fun askCapture() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != android.content.pm.PackageManager.PERMISSION_GRANTED) requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 9)
        else project()
    }
    override fun onRequestPermissionsResult(c: Int, p: Array<out String>, r: IntArray) { if (c == 9) project() }

    private fun project() {
        AlertDialog.Builder(this).setTitle("Record a match")
            .setMessage("Android will ask what to share. Choose Mobile Legends, or the entire screen.\n\nYour game screen looks normal while you play. The effect is in the saved video. To finish, open the notification and tap Stop and save.\n\nThis uses some of the phone's power while you play. If the game slows down, record with the phone's own recorder and open that video here instead.\n\nThe video has no sound.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Continue") { _, _ -> player?.pause(); startActivityForResult(getSystemService(MediaProjectionManager::class.java).createScreenCaptureIntent(), PROJECT) }.show()
    }

    private fun startCapture(code: Int, data: Intent) {
        closeMedia(); live?.release(); live = null; hint.visibility = View.VISIBLE; save.isEnabled = false; save.alpha = .45f
        startForegroundService(Intent(this, CaptureService::class.java).setAction(CaptureService.START).putExtra(CaptureService.CODE, code).putExtra(CaptureService.DATA, data))
        packageManager.getLaunchIntentForPackage(GAME)?.let { startActivity(it) }
    }
    private fun stopCapture() { startService(Intent(this, CaptureService::class.java).setAction(CaptureService.STOP)) }
    private fun showRecording() { CaptureService.lastVideo?.let(::openRecorded); CaptureService.lastReport?.let { status.text = it } }

    /** A recording already has the effect, so it is played as it is. */
    private fun openRecorded(u: Uri) { hint.text = "Your last recording is in the gallery, in Movies/FocusLens."; hint.visibility = View.VISIBLE
        hint.setOnClickListener { runCatching { startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(u, "video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) } } }

    private val ticker = object : Runnable { override fun run() {
        record.text = if (CaptureService.running) "Stop and save the recording" else "Record a match with the effect"
        val l = live; if (!busy && l != null && player?.let { runCatching { it.isPlaying }.getOrDefault(false) } == true)
            status.text = String.format(java.util.Locale.US, "%.0f fps, %.0f ms per frame, AI %.0f ms", l.fps, l.frameMs, l.networkMs)
        ui.postDelayed(this, 700)
    } }

    override fun onStop() { super.onStop(); if (!busy) player?.pause() }
    override fun onStart() { super.onStart(); if (!busy) runCatching { player?.start() } }
    override fun onDestroy() { ui.removeCallbacksAndMessages(null); CaptureService.onEnd = null; cancelled = true; closeMedia(); live?.release(); live = null; super.onDestroy() }
}
