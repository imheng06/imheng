package com.imheng.focuslens

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs

/** Put test pictures (*.png) and clip.mp4 into the app's external files folder first. Results are written to the same place. */
@RunWith(AndroidJUnit4::class)
class PipelineTest {
    private val c get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val dir get() = c.getExternalFilesDir(null)!!

    private fun detail(b: Bitmap): Double { var s = 0L; var n = 0
        for (y in 0 until b.height - 1 step 2) for (x in 0 until b.width - 1 step 2) { val a = b.getPixel(x, y); val r = b.getPixel(x + 1, y); s += abs((a shr 8 and 255) - (r shr 8 and 255)); n++ }
        return s.toDouble() / n }

    @Test fun pictures() {
        val files = dir.listFiles { f -> f.name.endsWith(".png") && !f.name.startsWith("out_") }.orEmpty(); assumeTrue(files.isNotEmpty())
        for (f in files) for (flat in listOf(false, true)) {
            val b = BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 })
            val s = Settings().apply { this.flat = flat }; val egl = Egl()
            try { FocusPipeline(c, s).use { p ->
                val t = p.upload(b); p.measure = true; p.process(t, false, p.flipY, b.width, b.height)
                val out = p.toBitmap(t, false, p.flipY)
                assertEquals(b.width, out.width); assertTrue("background must lose detail", detail(out) < detail(b))
                File(dir, "out_${if (flat) "flat" else "blur"}_${f.name}").outputStream().use { out.compress(Bitmap.CompressFormat.PNG, 100, it) }
                File(dir, "mask_${f.name}.raw").writeBytes(ByteArray(p.mask.size) { (p.mask[it] * 255).toInt().toByte() })
                // With the compare line all the way right the picture must come out untouched.
                s.split = 1.01f; val same = p.toBitmap(t, false, p.flipY)
                for (i in 0 until 200) { val x = (i * 7919) % b.width; val y = (i * 104729) % b.height; assertTrue(abs((same.getPixel(x, y) shr 8 and 255) - (b.getPixel(x, y) shr 8 and 255)) <= 2) }
                Log.i("FocusLens", "${f.name} flat=$flat read ${p.timing.read} net ${p.timing.network} steady ${p.timing.steady} draw ${p.timing.draw}")
            } } finally { egl.close() }
        }
    }

    @Test fun exportsVideo() {
        val src = File(dir, "clip.mp4"); assumeTrue(src.exists()); val out = File(dir, "out_clip.mp4")
        val r = ParcelFileDescriptor.open(out, ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_TRUNCATE).use {
            VideoExporter.export(c, Uri.fromFile(src), it.fileDescriptor, Settings()) { true } }!!
        fun count(f: File, kind: String): Int { val e = MediaExtractor(); e.setDataSource(f.path)
            val t = (0 until e.trackCount).firstOrNull { e.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith(kind) } ?: return 0
            e.selectTrack(t); var n = 0; while (e.sampleTime >= 0) { n++; e.advance() }; e.release(); return n }
        assertEquals("every frame is kept", count(src, "video/"), count(out, "video/")); assertTrue("sound is kept", count(out, "audio/") > 0)
        Log.i("FocusLens", "export ${r.frames} frames ${r.seconds}s net ${r.networkMs}ms flicker ${r.maskFlicker}")
    }
}
