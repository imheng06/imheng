package app.mynotes.ui.common

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.util.Base64
import android.view.View
import androidx.core.content.FileProvider
import androidx.core.content.res.ResourcesCompat
import app.mynotes.R
import app.mynotes.data.AttachmentItem
import app.mynotes.data.NoteRepository
import app.mynotes.data.db.AttachmentEntity
import app.mynotes.domain.Block
import app.mynotes.domain.BlockType
import app.mynotes.domain.Embed
import app.mynotes.domain.Export
import app.mynotes.domain.FileKind
import app.mynotes.domain.Ink
import app.mynotes.domain.Label
import app.mynotes.domain.Markdown
import app.mynotes.domain.Markup
import app.mynotes.domain.MathLine
import app.mynotes.domain.NoteMath
import app.mynotes.domain.Picture
import app.mynotes.domain.RichDoc
import app.mynotes.domain.Stroke
import app.mynotes.domain.Tool
import app.mynotes.ui.editor.GraphView
import app.mynotes.ui.editor.LineSpan
import app.mynotes.ui.editor.RichEditText
import app.mynotes.ui.ink.InkRenderer
import app.mynotes.ui.theme.markColors
import app.mynotes.ui.theme.textColors
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.graphics.blend.BlendMode
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import com.tom_roush.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.util.Matrix
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class ExportKind { TEXT, MARKDOWN, PDF, HTML }

/** Notes and files on their way to other apps. Only the share sheet, opened by the user, hands them over. */
class Exports(private val app: Context, private val notes: NoteRepository, private val thumbnails: Thumbnails) {
    /** Copies for other apps. Emptied when the app starts and whenever it locks. */
    val dir get() = File(app.cacheDir, "shared").apply { mkdirs() }

    fun clear() { dir.deleteRecursively() }

    private fun file(name: String): File { val d = File(dir, java.util.UUID.randomUUID().toString()).apply { mkdirs() }; return File(d, name.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trim('.', ' ').take(100).ifEmpty { "note" }) }

    private fun send(c: Context, f: File, mime: String, view: Boolean = false) {
        val u = FileProvider.getUriForFile(app, app.packageName + ".files", f)
        if (view) { c.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(u, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)); return }
        c.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, u).apply { clipData = ClipData.newRawUri(null, u) }.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null))
    }

    suspend fun share(c: Context, title: String, doc: RichDoc, files: List<AttachmentItem>, kind: ExportKind, private: Boolean) {
        notes.files.ensureSpace(0)
        val name = title.ifBlank { app.getString(R.string.untitled) }
        if (kind == ExportKind.TEXT) { c.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, title).putExtra(Intent.EXTRA_TEXT, Export.text(title, doc)), null)); return }
        val f = file(name + when (kind) { ExportKind.MARKDOWN -> ".md"; ExportKind.PDF -> ".pdf"; else -> ".html" })
        when (kind) {
            ExportKind.PDF -> { val r = NotePdf(c, title, doc, files, this); r.load(); withContext(Dispatchers.Main) { FileOutputStream(f).use { r.write(it, 595, 842) } } }
            ExportKind.HTML -> withContext(Dispatchers.IO) { f.writeText(html(title, doc, files)) }
            else -> withContext(Dispatchers.IO) { f.writeText((if (title.isBlank()) "" else "# ${title.trim()}\n\n") + Markdown.render(doc)) }
        }
        send(c, f, when (kind) { ExportKind.PDF -> "application/pdf"; ExportKind.HTML -> "text/html"; else -> "text/markdown" })
    }

    private suspend fun html(title: String, doc: RichDoc, files: List<AttachmentItem>): String {
        val pics = HashMap<String, String>()
        for (e in doc.blocks.mapNotNull { it.embed }) { val a = files.firstOrNull { it.ref == e.file } ?: continue; picture(a, 1400)?.let { b -> val o = ByteArrayOutputStream(); b.compress(Bitmap.CompressFormat.JPEG, 85, o); pics[a.ref] = "<img alt=\"\" src=\"data:image/jpeg;base64,${Base64.encodeToString(o.toByteArray(), Base64.NO_WRAP)}\">" } }
        return Export.html(title, doc, file = { e -> pics[e.file] ?: "<p>[${e.name.replace("&", "&amp;").replace("<", "&lt;")}]</p>" })
    }

    /** What a file looks like on paper, or null for files without a picture. */
    internal suspend fun picture(a: AttachmentItem, px: Int): Bitmap? = if (a.kind == FileKind.IMAGE || a.kind == FileKind.DRAWING || a.kind == FileKind.VIDEO) thumbnails.load(a.id, px, false, "export") else null

    suspend fun shareText(c: Context, name: String, text: String, mime: String) { val f = withContext(Dispatchers.IO) { notes.files.ensureSpace(0); file(name).apply { writeText(text) } }; send(c, f, mime) }

    suspend fun shareFile(c: Context, a: AttachmentItem, view: Boolean = false) {
        val (f, mime) = withContext(Dispatchers.IO) {
            val e = notes.attachmentEntity(a.id) ?: throw IOException("gone")
            notes.files.ensureSpace(a.size)
            val layered = notes.layersOf(e).isNotEmpty(); val g = file(a.name.substringBeforeLast('.', a.name) + when { a.kind == FileKind.DRAWING -> ".png"; layered && a.isImage -> ".jpg"; '.' in a.name -> "." + a.name.substringAfterLast('.'); else -> "" })
            FileOutputStream(g).use { write(e, it) }
            g to when { a.kind == FileKind.DRAWING -> "image/png"; layered && a.isImage -> "image/jpeg"; else -> a.mime }
        }
        send(c, f, mime, view)
    }

    /** Writes a file the way it is seen: with what was drawn on it. Files without drawings are copied byte for byte. */
    suspend fun write(e: AttachmentEntity, out: java.io.OutputStream) = withContext(Dispatchers.IO) {
        val layer = notes.layersOf(e).firstOrNull()?.let { notes.markup(it) }?.takeIf { !it.isEmpty }
        when {
            FileKind.of(e.mime) == FileKind.DRAWING -> InkRenderer.bitmap(notes.ink(e), 1800, false).compress(Bitmap.CompressFormat.PNG, 100, out)
            layer != null && e.isPdf -> notes.files.open(e).use { flatten(it, layer, out) }
            layer != null && e.isImage -> InkRenderer.over(thumbnails.image(e, 3000), layer.pages[0]).compress(Bitmap.CompressFormat.JPEG, 92, out)
            else -> notes.files.open(e).use { it.copyTo(out) }
        }
    }

    /** Adds the drawings to the pages. The PDF keeps its own text, links and quality. */
    private fun flatten(input: java.io.InputStream, m: Markup, out: java.io.OutputStream) {
        PDFBoxResourceLoader.init(app)
        PDDocument.load(input, com.tom_roush.pdfbox.io.MemoryUsageSetting.setupMainMemoryOnly()).use { d ->
            for ((i, ink) in m.pages) {
                if (i >= d.numberOfPages || ink.isEmpty) continue
                val page = d.getPage(i); val b = page.cropBox; val turn = ((page.rotation % 360) + 360) % 360
                val w = if (turn % 180 == 0) b.width else b.height; val h = if (turn % 180 == 0) b.height else b.width; val s = w / Ink.WIDTH
                PDPageContentStream(d, page, PDPageContentStream.AppendMode.APPEND, true, true).use { c ->
                    // From "top left, y down" to the page's own axes, also for pages that are stored turned.
                    c.transform(when (turn) { 90 -> Matrix(0f, s, s, 0f, b.lowerLeftX, b.lowerLeftY); 180 -> Matrix(-s, 0f, 0f, s, b.upperRightX, b.lowerLeftY); 270 -> Matrix(0f, -s, -s, 0f, b.upperRightX, b.upperRightY); else -> Matrix(s, 0f, 0f, -s, b.lowerLeftX, b.lowerLeftY + h) })
                    for (k in ink.marks) if (k is Stroke && k.count > 1) {
                        c.saveGraphicsState()
                        val g = PDExtendedGraphicsState(); val a = k.alpha * if (k.tool == Tool.HIGHLIGHTER) 0.45f else 1f; g.strokingAlphaConstant = a; if (k.tool == Tool.HIGHLIGHTER) g.blendMode = BlendMode.MULTIPLY; c.setGraphicsStateParameters(g)
                        val v = if (k.color == 0) 0xFF1B1C1E.toInt() else k.color
                        c.setStrokingColor(Color.red(v) / 255f, Color.green(v) / 255f, Color.blue(v) / 255f); c.setLineCapStyle(if (k.tool == Tool.HIGHLIGHTER) 2 else 1); c.setLineJoinStyle(1)
                        val p = k.pts; val varied = k.tool == Tool.PEN || k.tool == Tool.PENCIL
                        if (varied) for (j in 1 until k.count) { c.setLineWidth(k.width * (0.45f + 1.1f * p[j * 3 + 2].coerceIn(0f, 1f))); c.moveTo(p[j * 3 - 3], p[j * 3 - 2]); c.lineTo(p[j * 3], p[j * 3 + 1]); c.stroke() }
                        else { c.setLineWidth(k.width); c.moveTo(p[0], p[1]); for (j in 1 until k.count) c.lineTo(p[j * 3], p[j * 3 + 1]); c.stroke() }
                        c.restoreGraphicsState()
                    } else if (k is Picture || k is Label) {
                        // Drawn by Android first, because PDF tools cannot shape Khmer letters.
                        val r = k.bounds.grow(4f); val z = 2f; val pic = Bitmap.createBitmap((r.w * z).toInt().coerceIn(1, 3000), (r.h * z).toInt().coerceIn(1, 3000), Bitmap.Config.ARGB_8888)
                        Canvas(pic).run { scale(z, z); translate(-r.l, -r.t); InkRenderer(0xFF1B1C1E.toInt()).draw(this, k) }
                        c.saveGraphicsState(); c.transform(Matrix(1f, 0f, 0f, -1f, r.l, r.b)); c.drawImage(LosslessFactory.createFromImage(d, pic), 0f, 0f, r.w, r.h); c.restoreGraphicsState()
                    }
                }
            }
            d.save(out)
        }
    }

    /** The text that a PDF contains as text. Empty for scans. */
    fun pdfText(e: AttachmentEntity): String { PDFBoxResourceLoader.init(app); return notes.files.open(e).use { i -> PDDocument.load(i, com.tom_roush.pdfbox.io.MemoryUsageSetting.setupMainMemoryOnly()).use { d -> PDFTextStripper().apply { endPage = 300 }.getText(d).trim() } } }

    suspend fun print(c: Context, title: String, doc: RichDoc, files: List<AttachmentItem>) {
        val r = NotePdf(c, title, doc, files, this); r.load()
        val name = title.ifBlank { app.getString(R.string.untitled) }
        c.getSystemService(PrintManager::class.java).print(name, object : PrintDocumentAdapter() {
            private var w = 595; private var h = 842
            override fun onLayout(old: PrintAttributes?, now: PrintAttributes, cancel: CancellationSignal?, done: LayoutResultCallback, extras: Bundle?) {
                if (cancel?.isCanceled == true) { done.onLayoutCancelled(); return }
                now.mediaSize?.let { w = it.widthMils * 72 / 1000; h = it.heightMils * 72 / 1000 }
                done.onLayoutFinished(PrintDocumentInfo.Builder("$name.pdf").setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT).build(), old != now)
            }
            override fun onWrite(pages: Array<out PageRange>?, to: ParcelFileDescriptor, cancel: CancellationSignal?, done: WriteResultCallback) {
                try { FileOutputStream(to.fileDescriptor).use { r.write(it, w, h) }; done.onWriteFinished(arrayOf(PageRange.ALL_PAGES)) } catch (e: Exception) { done.onWriteFailed(null) }
            }
        }, null)
    }
}

/** Letters of the editor on the screen, in sp. */
private const val SCREEN_TEXT = 17f

/** Lays a note out on paper with the same spans as the editor, so that Khmer text is shaped correctly. */
internal class NotePdf(private val context: Context, private val title: String, private val doc: RichDoc, private val files: List<AttachmentItem>, private val exports: Exports) {
    private val pics = HashMap<String, Bitmap>()

    suspend fun load() { for (e in doc.blocks.mapNotNull { it.embed }) { val a = files.firstOrNull { it.ref == e.file } ?: continue; exports.picture(a, 1500)?.let { pics[a.ref] = it } } }

    /** Must run on the main thread because it borrows the editor. Returns the number of pages. */
    fun write(out: java.io.OutputStream, pw: Int, ph: Int): Int {
        val pdf = PdfDocument(); val m = 48f; val w = (pw - 2 * m).toInt(); val bottom = ph - m
        var number = 0; var page: PdfDocument.Page? = null; var y = m
        fun next(): Canvas { page?.let(pdf::finishPage); page = pdf.startPage(PdfDocument.PageInfo.Builder(pw, ph, ++number).create()); y = m; return page!!.canvas }
        var c = next()
        val face = ResourcesCompat.getFont(context, R.font.note_font)
        fun paint(size: Float, bold: Boolean = false) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size; color = 0xFF1B1C1E.toInt(); typeface = if (bold) Typeface.create(face, Typeface.BOLD) else face }
        fun layout(t: CharSequence, p: TextPaint, width: Int) = StaticLayout.Builder.obtain(t, 0, t.length, p, width).setLineSpacing(0f, 1.15f).setBreakStrategy(Layout.BREAK_STRATEGY_HIGH_QUALITY).setUseLineSpacingFromFallbacks(true).build()
        /** Draws line by line, so that long paragraphs continue on the next page. */
        fun text(l: StaticLayout) {
            var from = 0
            while (from < l.lineCount) {
                val top = l.getLineTop(from); var to = from
                while (to < l.lineCount && y + l.getLineBottom(to) - top <= bottom) to++
                if (to == from) { if (y > m) { c = next(); continue } else to = from + 1 }
                c.save(); c.clipRect(0f, y, pw.toFloat(), y + l.getLineBottom(to - 1) - top); c.translate(m, y - top); l.draw(c); c.restore()
                y += l.getLineBottom(to - 1) - top; from = to
            }
        }
        if (title.isNotBlank()) { text(layout(title.trim(), paint(21f, true), w)); y += 8f }
        val density = context.resources.displayMetrics.density
        val e = RichEditText(context).apply { look.run { accent = 0xFF7A5B00.toInt(); muted = 0xFF6A6D72.toInt(); error = 0xFFB3261E.toInt(); line = 0xFFC9CBCF.toInt(); mono = 0xFFF2F3F5.toInt(); colors = textColors(false); highlights = markColors(false); width = (w * density).toInt() } ; typeface = face; setDoc(doc.copy(blocks = doc.blocks.map { if (it.folded) it.copy(folded = false) else it })); settle() }
        val t = e.text!!; var at = 0
        // Laid out exactly as large as on the screen and then scaled down, so that ticks and margins fit the letters.
        val k = 11.5f / SCREEN_TEXT / density; val maths = NoteMath.solve(doc.blocks.map { if (it.type.hasText && it.type != BlockType.MONO) it.text else "" })
        for ((i, b) in doc.blocks.withIndex()) {
            val len = if (b.type.hasText) b.text.length else 1
            if (b.type.hasText) {
                val s = SpannableStringBuilder(t, at, (at + len).coerceAtMost(t.length))
                (maths[i] as? MathLine.Result)?.let { m ->
                    val lines = s.getSpans(0, s.length, LineSpan::class.java); val a = s.length; s.append(' ').append(m.value)
                    lines.forEach { x -> s.setSpan(x, 0, s.length, s.getSpanFlags(x)) }
                    s.setSpan(ForegroundColorSpan(0xFF7A5B00.toInt()), a, s.length, 0); s.setSpan(StyleSpan(Typeface.BOLD), a, s.length, 0)
                }
                val l = layout(s, paint(SCREEN_TEXT * density), (w / k).toInt())
                var from = 0
                while (from < l.lineCount) {
                    val top = l.getLineTop(from); var to = from
                    while (to < l.lineCount && y + (l.getLineBottom(to) - top) * k <= bottom) to++
                    if (to == from) { if (y > m) { c = next(); continue } else to = from + 1 }
                    val h = (l.getLineBottom(to - 1) - top) * k
                    c.save(); c.clipRect(0f, y, pw.toFloat(), y + h); c.translate(m, y); c.scale(k, k); c.translate(0f, -top.toFloat()); l.draw(c); c.restore()
                    y += h; from = to
                }
                y += 1.5f
            } else {
                val o = b.embed; val pic = o?.file?.let(pics::get)
                when {
                    o == null -> { if (y + 14 > bottom) c = next(); c.drawLine(m, y + 7, m + w, y + 7, Paint().apply { color = 0xFFC9CBCF.toInt() }); y += 14 }
                    pic != null -> { var pw2 = w.toFloat().coerceAtMost(pic.width * 0.75f); var h = pw2 * pic.height / pic.width; val max = (bottom - m) * 0.9f; if (h > max) { pw2 *= max / h; h = max }; if (y + h > bottom) c = next(); c.drawBitmap(pic, null, RectF(m, y + 4, m + pw2, y + 4 + h), Paint(Paint.FILTER_BITMAP_FLAG)); y += h + 10 }
                    o.graph != null -> { val g = GraphView(context); g.colors = textColors(false); g.text = 0xFF1B1C1E.toInt(); g.axis = 0xFFC9CBCF.toInt(); g.page = -1; g.show(o.graph, doc.blocks.map { if (it.type.hasText) it.text else "" }); val gw = (w * density).toInt(); val gh = (220 * density).toInt()
                        g.measure(View.MeasureSpec.makeMeasureSpec(gw, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(gh, View.MeasureSpec.EXACTLY)); g.layout(0, 0, gw, gh); if (y + 230 > bottom) c = next(); c.save(); c.translate(m, y + 4); c.scale(1 / density, 1 / density); g.draw(c); c.restore(); y += 232 }
                    o.table != null -> { val tb = o.table.normalized(); val sum = (0 until tb.columns).sumOf { (tb.widths.getOrElse(it) { 0 }.takeIf { x -> x > 0 } ?: 120) }.toFloat(); val ws = List(tb.columns) { (tb.widths.getOrElse(it) { 0 }.takeIf { x -> x > 0 } ?: 120) / sum * w }; val line = Paint().apply { style = Paint.Style.STROKE; color = 0xFFB9BCC1.toInt(); strokeWidth = 0.7f }
                        y += 4; for (r in tb.rows) { val ls = r.mapIndexed { i, s -> layout(s, paint(10.5f), (ws[i] - 10).toInt().coerceAtLeast(10)) }; val h = (ls.maxOfOrNull { it.height } ?: 12) + 8f; if (y + h > bottom && y > m) c = next(); var x = m; ls.forEachIndexed { i, l -> c.drawRect(x, y, x + ws[i], y + h, line); c.save(); c.clipRect(x, y, x + ws[i], y + h); c.translate(x + 5, y + 4); l.draw(c); c.restore(); x += ws[i] }; y += h }; y += 6 }
                    else -> { text(layout("📎 " + (o.name.ifBlank { o.url ?: "" }), paint(10.5f), w)); y += 3 }
                }
            }
            at += len + 1
        }
        page?.let(pdf::finishPage)
        try { pdf.writeTo(out) } finally { pdf.close() }
        return number
    }
}
