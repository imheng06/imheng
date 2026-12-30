package app.mynotes.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.pdf.PdfRenderer
import app.mynotes.R
import app.mynotes.data.db.AttachmentEntity
import app.mynotes.data.NoteRepository
import app.mynotes.security.VaultLockedException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** The native side, built from the sources in native/ocr. */
internal object Tesseract {
    init { System.loadLibrary("mynotes_ocr") }
    @JvmStatic external fun open(dir: String, lang: String): Long
    @JvmStatic external fun read(h: Long, px: ByteArray, w: Int, ht: Int, mode: Int, dpi: Int): ByteArray?
    @JvmStatic external fun cancel(h: Long)
    @JvmStatic external fun close(h: Long)
}

/** Reads printed English and Khmer text in pictures, on the phone itself. */
class Ocr(private val app: Context, private val notes: NoteRepository, private val scope: CoroutineScope, private val pdfText: (AttachmentEntity) -> String = { "" }) {
    class Line(val l: Int, val t: Int, val r: Int, val b: Int, val sure: Int, val text: String, val lastOfParagraph: Boolean)
    data class Work(val id: String, val progress: Float)

    private val flow = MutableStateFlow<Work?>(null)
    val work: StateFlow<Work?> = flow.asStateFlow()
    private val lock = Mutex()
    private var job: Job? = null

    private fun data(): File {
        val d = File(app.filesDir, "ocr").apply { mkdirs() }
        for (l in listOf("khm", "eng")) { val f = File(d, "$l.traineddata"); if (!f.exists()) { val t = File(d, "$l.part"); app.assets.open("ocr/$l.traineddata").use { i -> t.outputStream().use(i::copyTo) }; t.renameTo(f) } }
        return d
    }

    /** The lines of a picture, from top to bottom. */
    suspend fun lines(b: Bitmap): List<Line> = lock.withLock { withContext(Dispatchers.Default) {
        val grey = grey(b)
        val h = Tesseract.open(data().path, "khm+eng"); if (h == 0L) throw IOException("ocr")
        // The native code blocks its thread, so another one passes on a cancellation.
        val stop = launch(start = CoroutineStart.UNDISPATCHED) { try { awaitCancellation() } finally { Tesseract.cancel(h) } }
        try {
            val out = Tesseract.read(h, grey, b.width, b.height, 3, 300)?.decodeToString()
            ensureActive()
            parse(out ?: throw IOException("ocr"))
        } finally { withContext(NonCancellable) { stop.cancelAndJoin() }; Tesseract.close(h) }
    } }

    suspend fun text(b: Bitmap): String = join(lines(b))

    /** Reads a stored picture or PDF and saves the text next to it. The original stays as it is. */
    fun start(id: String, done: (Int?) -> Unit) {
        if (job?.isActive == true) return
        flow.value = Work(id, 0f)
        job = scope.launch(Dispatchers.IO) {
            val problem = try {
                val a = notes.attachmentEntity(id) ?: throw IOException("gone")
                val t = if (a.isPdf) runCatching { pdfText(a) }.getOrDefault("").ifBlank { null } ?: pdf(a) { flow.value = Work(id, it) } else text(picture(a))
                notes.describe(id, text = t); if (t.isBlank()) R.string.ocr_nothing else null
            } catch (e: CancellationException) { null } catch (e: VaultLockedException) { R.string.private_locked } catch (e: Exception) { R.string.ocr_failed } catch (e: LinkageError) { R.string.ocr_failed } catch (e: OutOfMemoryError) { R.string.ocr_failed }
            flow.value = null
            withContext(Dispatchers.Main) { done(problem) }
        }
    }

    fun cancel() { job?.cancel() }

    private fun picture(a: AttachmentEntity): Bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(java.nio.ByteBuffer.wrap(notes.files.open(a).use { it.readBytes() }))) { d, i, _ -> d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE; fit(i.size.width, i.size.height)?.let { (w, h) -> d.setTargetSize(w, h) } }

    private suspend fun pdf(a: AttachmentEntity, progress: (Float) -> Unit): String = notes.files.openSeekable(a).use { fd -> PdfRenderer(fd).use { r ->
        val s = StringBuilder()
        for (i in 0 until minOf(r.pageCount, 100)) {
            progress(i.toFloat() / r.pageCount)
            val b = r.openPage(i).use { p -> val w = 1800; Bitmap.createBitmap(w, (w.toLong() * p.height / p.width).toInt().coerceIn(1, 4000), Bitmap.Config.ARGB_8888).also { it.eraseColor(Color.WHITE); p.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY) } }
            val t = text(b); b.recycle(); if (t.isNotBlank()) { if (s.isNotEmpty()) s.append("\n\n"); s.append(t) }
        }
        s.toString()
    } }

    companion object {
        /** Letters should be 20 to 40 pixels high; phone photos are often much larger, and small ones too small. */
        fun fit(w: Int, h: Int): Pair<Int, Int>? { val m = maxOf(w, h); val s = when { m > 2600 -> 2600f / m; m < 1100 -> minOf(2f, 1400f / m); else -> return null }; return (w * s).toInt().coerceAtLeast(1) to (h * s).toInt().coerceAtLeast(1) }

        internal fun grey(b: Bitmap): ByteArray {
            val src = if (b.config == Bitmap.Config.ARGB_8888 && !b.hasAlpha()) b else Bitmap.createBitmap(b.width, b.height, Bitmap.Config.ARGB_8888).also { Canvas(it).run { drawColor(Color.WHITE); drawBitmap(b, 0f, 0f, null) } }
            val out = ByteArray(b.width * b.height); val row = IntArray(b.width)
            for (y in 0 until b.height) { src.getPixels(row, 0, b.width, 0, y, b.width, 1); for (x in row.indices) { val c = row[x]; out[y * b.width + x] = ((Color.red(c) * 77 + Color.green(c) * 151 + Color.blue(c) * 28) shr 8).toByte() } }
            return out
        }

        internal fun parse(s: String): List<Line> {
            val out = ArrayList<Line>(); val l = s.lines()
            l.forEachIndexed { i, x -> val p = x.split('\t', limit = 6); if (p.size == 6 && p[4].toInt() >= 25) out.add(Line(p[0].toInt(), p[1].toInt(), p[2].toInt(), p[3].toInt(), p[4].toInt(), p[5], l.getOrNull(i + 1).isNullOrEmpty())) }
            return out
        }

        fun join(l: List<Line>) = buildString { l.forEach { append(it.text); append(if (it.lastOfParagraph) "\n\n" else "\n") } }.trim()
    }
}
