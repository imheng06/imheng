package app.mynotes.ui.editor

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextPaint
import android.text.TextWatcher
import android.text.style.CharacterStyle
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import android.widget.EditText
import app.mynotes.R
import app.mynotes.domain.Align
import app.mynotes.domain.Block
import app.mynotes.domain.BlockType
import app.mynotes.domain.Embed
import app.mynotes.domain.Export
import app.mynotes.domain.Markdown
import app.mynotes.domain.MathLine
import app.mynotes.domain.NoteMath
import app.mynotes.domain.RichDoc
import app.mynotes.domain.Run
import app.mynotes.domain.SearchText
import app.mynotes.domain.Tags
import app.mynotes.importer.SpannedCodec
import kotlin.math.abs

enum class Inline { BOLD, ITALIC, UNDERLINE, STRIKE }

/** What the toolbar shows about the place of the cursor. */
data class EditorStatus(
    val type: BlockType = BlockType.PARAGRAPH, val inline: Set<Inline> = emptySet(), val canUndo: Boolean = false, val canRedo: Boolean = false,
    val highlight: Int = 0, val color: Int = 0, val align: Align = Align.START, val indent: Int = 0, val link: String? = null, val selecting: Boolean = false,
    /** Characters in the text, tables included. */ val characters: Int = 0,
)

/** Something in the text that was tapped. */
sealed interface EditorTap {
    data class Link(val url: String) : EditorTap
    data class Tag(val name: String) : EditorTap
    data class Maths(val line: MathLine, val text: String) : EditorTap
}

/**
 * The body of a note. A plain EditText holds the text; [LineSpan] marks the kind of each line and [InkSpan]
 * its formatting. Line kinds are worked out again after every edit, because Android's own span rules would
 * carry a bullet to the wrong line when lines are split or joined.
 *
 * Tables, pictures and other objects are one character on a line of their own. [NoteBody] lays a real view
 * over the room that [ObjectSpan] keeps free for it.
 */
@SuppressLint("AppCompatCustomView", "ViewConstructor")
class RichEditText(context: Context) : EditText(context) {
    val look = LineLook(resources.displayMetrics.density)
    /** Called after every change made by the user. */
    var onEdited: () -> Unit = {}
    var onStatus: (EditorStatus) -> Unit = {}
    var onLimit: () -> Unit = {}
    /** The set of objects in the text is different now. */
    var onObjects: () -> Unit = {}
    var onTap: (EditorTap) -> Unit = {}
    /** The user typed ">>" to link to another note. */
    var onLinkWanted: () -> Unit = {}
    /** A picture or file arrived from the keyboard, the clipboard or by drag and drop. */
    var onContent: (List<Uri>) -> Unit = {}
    /** Ticked items move below the open ones. */
    var sortChecked = false
    /** Part of the text that should become visible, in pixels from the top of this view. */
    var onReveal: (Int) -> Unit = {}

    private var ready = false
    private var internal = 0
    internal var status = EditorStatus(); private set
    /** Formatting chosen with the toolbar for the next typed character. */
    private var pending: Run? = null

    private class Snapshot(val doc: RichDoc, val selection: Int)
    private val undo = ArrayDeque<Snapshot>()
    private val redo = ArrayDeque<Snapshot>()
    private var lastEdit = 0L

    init {
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT
        imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        background = null
        isFallbackLineSpacing = true
        setPadding(look.gutter, 0, look.gutter, 0)
        setHorizontallyScrolling(false)
        filters = arrayOf(object : InputFilter.LengthFilter(RichDoc.MAX_CHARS) {
            override fun filter(s: CharSequence, st: Int, en: Int, d: Spanned, ds: Int, de: Int): CharSequence? =
                super.filter(s, st, en, d, ds, de).also { if (it != null && it.length < en - st) onLimit() }
        })
        addTextChangedListener(Watcher())
        setOnReceiveContentListener(arrayOf("image/*", "video/*", "application/pdf")) { _, payload ->
            val uris = (0 until payload.clip.itemCount).mapNotNull { payload.clip.getItemAt(it).uri }
            if (uris.isEmpty()) payload else { onContent(uris); null }
        }
        ready = true
    }

    // --- Document in and out -----------------------------------------------------------------------------

    /** [selection] counts characters of the editor, where an object is one character. */
    fun setDoc(doc: RichDoc, selection: Int = 0) {
        quietly {
            setText(build(doc), BufferType.EDITABLE)
            renumber(); refold()
        }
        setSelection(selection.coerceIn(0, length()))
        pending = null; found = emptyList()
        report(); solveSoon(0); onObjects()
    }

    /** Replaces the content because something else changed the note; earlier undo steps no longer apply. */
    fun reset(doc: RichDoc) { undo.clear(); redo.clear(); lastEdit = 0; setDoc(doc, selectionStart.coerceAtLeast(0)) }

    private fun build(doc: RichDoc): SpannableStringBuilder {
        // All text first: a span that is already there would grow over text appended after it.
        val sb = SpannableStringBuilder(doc.blocks.joinToString("\n") { it.shown })
        var start = 0
        for (b in doc.blocks) {
            var s = start
            if (!b.type.hasText) { s++; sb.setSpan(ObjectSpan(b.embed, look), start, s, INK) }
            else for (r in b.runs) { val e = s + r.text.length; ink(sb, r, s, e); s = e }
            mark(sb, b, start, s)
            if (b.type.hasText) retag(sb, start, s)
            start = s + 1
        }
        return sb
    }

    private val Block.shown get() = if (type.hasText) text else "$OBJ"

    fun toDoc(): RichDoc = text?.let { docOf(it, 0, it.length) } ?: RichDoc.EMPTY

    private fun docOf(t: Spanned, from: Int, to: Int): RichDoc {
        if (t.isEmpty() && lineSpan(t, 0, 0) == null) return RichDoc.EMPTY
        val blocks = ArrayList<Block>()
        forLines(t, from, to) { ls, le ->
            val k = lineSpan(t, ls, le)?.k ?: PLAIN
            // A cut right in front of an object leaves an empty line, not a second copy of it.
            if (!k.type.hasText) { blocks.add(if (from > ls || to == ls && le > ls) PLAIN else k); return@forLines }
            val s = maxOf(ls, from); val e = minOf(le, to)
            val runs = ArrayList<Run>()
            var p = s
            while (p < e) { val q = t.nextSpanTransition(p, e, InkSpan::class.java); runs.add(inkAt(t, p).copy(text = t.substring(p, q))); p = q }
            blocks.add(k.copy(runs = runs))
        }
        return RichDoc(blocks = blocks).normalized()
    }

    // --- Lines -------------------------------------------------------------------------------------------

    private fun lineStart(t: CharSequence, at: Int): Int { var i = at; while (i > 0 && t[i - 1] != '\n') i--; return i }
    private fun lineEnd(t: CharSequence, at: Int): Int { var i = at; while (i < t.length && t[i] != '\n') i++; return i }

    private inline fun forLines(t: CharSequence, from: Int, to: Int, f: (Int, Int) -> Unit) {
        var s = lineStart(t, from)
        while (true) { val e = lineEnd(t, s); f(s, e); if (e >= to || e >= t.length) return; s = e + 1 }
    }

    /** The span of a line must start exactly at the line; others are leftovers from joined lines. */
    private fun lineSpan(t: Spanned, s: Int, e: Int): LineSpan? = around(t, s, e).firstOrNull { t.getSpanStart(it) == s }

    /** Android sometimes leaves out spans that only touch an empty range, so this asks for a wider one. */
    private fun around(t: Spanned, s: Int, e: Int): List<LineSpan> = t.getSpans((s - 1).coerceAtLeast(0), (e + 1).coerceAtMost(t.length), LineSpan::class.java).filter { t.getSpanStart(it) <= e && t.getSpanEnd(it) >= s }

    private fun mark(t: SpannableStringBuilder, b: Block, s: Int, e: Int) { val k = b.copy(runs = emptyList()); if (k != PLAIN) t.setSpan(LineSpan(k, look), s, e, LINE) }

    private fun setLine(t: Editable, s: Int, e: Int, k: Block) {
        var ok = false
        for (x in around(t, s, e)) {
            val xs = t.getSpanStart(x)
            if (xs < s) { if (t.getSpanEnd(x) >= s) t.setSpan(x, xs, (s - 1).coerceAtLeast(xs), LINE); continue }
            if (!ok && xs == s && x.k == k) { if (t.getSpanEnd(x) != e) t.setSpan(x, s, e, LINE); ok = true } else t.removeSpan(x)
        }
        if (!ok && k != PLAIN) t.setSpan(LineSpan(k, look), s, e, LINE)
    }

    private fun renumber() {
        val t = text ?: return
        if (t.getSpans(0, t.length, LineSpan::class.java).none { it.type == BlockType.NUMBERED }) return
        val spans = ArrayList<LineSpan?>()
        forLines(t, 0, t.length) { s, e -> spans.add(lineSpan(t, s, e)) }
        val n = RichDoc.numbers(spans.map { (it?.type ?: BlockType.PARAGRAPH) to (it?.k?.indent ?: 0) })
        spans.forEachIndexed { i, x -> if (x != null && x.type == BlockType.NUMBERED && x.number != n[i]) { x.number = n[i]; t.setSpan(x, t.getSpanStart(x), t.getSpanEnd(x), LINE) } }
    }

    private inline fun selectedLines(f: (Int, Int, Block) -> Unit) {
        val t = text
        val a = minOf(selectionStart, selectionEnd).coerceAtLeast(0); val b = maxOf(selectionStart, selectionEnd).coerceAtLeast(a)
        forLines(t, a, b) { s, e -> val k = lineSpan(t, s, e)?.k ?: PLAIN; if (k.type.hasText) f(s, e, k) }
    }

    /** Applies [type] to all selected lines, or turns them back into normal text if they all have it. */
    fun toggleLine(type: BlockType) = edit {
        var all = true
        selectedLines { _, _, k -> if (k.type != type) all = false }
        selectedLines { s, e, k -> setLine(text, s, e, k.copy(type = if (all) BlockType.PARAGRAPH else type, checked = false, folded = false)) }
    }

    fun indent(by: Int) = edit { selectedLines { s, e, k -> setLine(text, s, e, k.copy(indent = (k.indent + by).coerceIn(0, Block.MAX_INDENT))) } }
    fun align(a: Align) = edit { selectedLines { s, e, k -> setLine(text, s, e, k.copy(align = a)) } }

    /** Ticks or unticks every selected item. */
    fun checkAll(on: Boolean) = edit { selectedLines { s, e, k -> if (k.type == BlockType.CHECK) setLine(text, s, e, k.copy(checked = on)) } }

    fun checkEvery(on: Boolean) = edit { val t = text; forLines(t, 0, t.length) { s, e -> val k = lineSpan(t, s, e)?.k; if (k?.type == BlockType.CHECK) setLine(t, s, e, k.copy(checked = on)) } }
    fun deleteChecked() = applyDoc(toDoc().let { d -> d.copy(blocks = d.blocks.filterNot { it.type == BlockType.CHECK && it.checked }.ifEmpty { listOf(PLAIN) }) }, 0)
    /** Puts ticked items below the open ones in every checklist of the note. */
    fun sortCheckedNow() {
        val l = toDoc().blocks; val out = ArrayList<Block>(); var i = 0
        while (i < l.size) {
            if (l[i].type != BlockType.CHECK) { out.add(l[i++]); continue }
            val groups = ArrayList<List<Block>>(); val level = l[i].indent
            while (i < l.size && l[i].type == BlockType.CHECK) { val f = family(l, i).let { r -> if (l[i].indent < level) i..i else r }; groups.add(l.slice(f)); i = f.last + 1 }
            groups.sortedBy { it[0].checked }.forEach(out::addAll)
        }
        applyDoc(RichDoc(blocks = out), 0)
    }

    /** Writes a result behind the line it belongs to. */
    fun insertAfter(line: String, what: String) {
        val t = text; var end = -1
        forLines(t, 0, t.length) { s, e -> if (end < 0 && t.substring(s, e) == line) end = e }
        if (end >= 0) { setSelection(end); insert(RichDoc(blocks = listOf(Block(runs = listOf(Run((if (line.endsWith(' ')) "" else " ") + what)))))) }
    }

    /** Works out numbers and results at once, for a view that is only used to print. */
    internal fun settle() { quietly { renumber() }; solve() }

    fun toggleCheckAt(offset: Int): Boolean {
        val t = text
        val s = lineStart(t, offset); val e = lineEnd(t, offset)
        val k = lineSpan(t, s, e)?.k?.takeIf { it.type == BlockType.CHECK } ?: return false
        performHapticFeedback(if (k.checked) HapticFeedbackConstants.CLOCK_TICK else HapticFeedbackConstants.CONFIRM)
        if (sortChecked && !k.checked) { sinkChecked(lineIndex(s)); return true }
        edit { setLine(t, s, e, k.copy(checked = !k.checked)) }
        return true
    }

    private fun lineIndex(at: Int): Int { val t = text; var n = 0; for (i in 0 until at) if (t[i] == '\n') n++; return n }
    /** Editor offset where line [n] of [doc] starts. */
    private fun offsetOf(doc: RichDoc, n: Int) = doc.blocks.take(n).sumOf { it.shown.length + 1 }

    /** An item with everything indented below it. */
    private fun family(l: List<Block>, i: Int): IntRange { var e = i; while (e + 1 < l.size && l[e + 1].type.isList && l[e + 1].indent > l[i].indent) e++; return i..e }

    /** Ticks an item and moves it below the open items of its list. */
    private fun sinkChecked(i: Int) {
        val l = toDoc().blocks.toMutableList(); val f = family(l, i); val level = l[i].indent
        val moved = l.slice(f).map { if (it.type == BlockType.CHECK) it.copy(checked = true) else it }
        var to = f.last + 1
        // Walk to the end of this group, stopping in front of items that are done already.
        while (to < l.size && l[to].type == BlockType.CHECK && l[to].indent >= level) { if (l[to].indent == level && l[to].checked) break; to++ }
        l.addAll(to, moved); l.subList(f.first, f.last + 1).clear()
        applyDoc(RichDoc(blocks = l), selectionStart)
    }

    /** Moves the line at the cursor with its sub-items up or down. */
    fun moveLine(by: Int) {
        val l = toDoc().blocks; val i = lineIndex(selectionStart.coerceAtLeast(0)); val f = family(l, i)
        if (by < 0) { if (i > 0) { var to = i - 1; while (to > 0 && l[to].type.isList && l[i].type.isList && l[to].indent > l[i].indent) to--; moveBlocks(f, to) } }
        else if (f.last + 1 < l.size) moveBlocks(f, family(l, f.last + 1).last + 1)
    }

    /** Moves lines so that they stand in front of line [to]. */
    private fun moveBlocks(from: IntRange, to: Int) {
        if (to in from || to == from.last + 1) return
        val l = toDoc().blocks.toMutableList(); if (from.last >= l.size) return
        val part = l.slice(from)
        l.addAll(to.coerceIn(0, l.size), part)
        val shift = if (to <= from.first) part.size else 0
        l.subList(from.first + shift, from.last + 1 + shift).clear()
        val doc = RichDoc(blocks = l).normalized()
        val at = if (to <= from.first) to else to - part.size
        applyDoc(doc, offsetOf(doc, at) + (doc.blocks.getOrNull(at)?.shown?.length ?: 0))
    }

    // --- Collapsed sections ------------------------------------------------------------------------------

    private var folded = false

    private fun refold() {
        val t = text ?: return
        val any = t.getSpans(0, t.length, LineSpan::class.java).any { it.k.folded }
        if (!any && !folded) return
        t.getSpans(0, t.length, HiddenLine::class.java).forEach { t.removeSpan(it) }
        t.getSpans(0, t.length, HiddenText::class.java).forEach { t.removeSpan(it) }
        t.getSpans(0, t.length, ObjectSpan::class.java).forEach { if (it.hidden) { it.hidden = false; t.setSpan(it, t.getSpanStart(it), t.getSpanEnd(it), INK) } }
        folded = any
        if (!any) return
        var level = 0
        forLines(t, 0, t.length) { s, e ->
            val k = lineSpan(t, s, e)?.k ?: PLAIN; val l = k.type.level
            if (level > 0 && (l == 0 || l > level)) {
                val o = t.getSpans(s, e, ObjectSpan::class.java).firstOrNull()
                if (o != null) { o.hidden = true; t.setSpan(o, s, e, INK) } else if (e > s) t.setSpan(HiddenText(), s, e, INK)
                t.setSpan(HiddenLine(), s, minOf(e + 1, t.length), INK)
            } else level = if (k.folded) l else 0
        }
    }

    private fun hiddenAt(t: Spanned, at: Int): Boolean { if (!folded) return false; val s = lineStart(t, at); val e = lineEnd(t, at); return t.getSpans(s, e, HiddenLine::class.java).any { t.getSpanStart(it) == s } }

    fun toggleFoldAt(offset: Int) {
        val t = text; val s = lineStart(t, offset); val e = lineEnd(t, offset)
        val k = lineSpan(t, s, e)?.k?.takeIf { it.type.level > 0 } ?: return
        // Collapsing is remembered with the note but is not worth an undo step.
        quietly { setLine(t, s, e, k.copy(folded = !k.folded)); refold() }
        if (hiddenAt(t, selectionStart.coerceAtLeast(0))) setSelection(e)
        onObjects(); requestLayout(); invalidate(); onEdited()
    }

    // --- Formatting --------------------------------------------------------------------------------------

    private fun ink(t: Editable, r: Run, s: Int, e: Int) { if (e > s && !r.isPlain) t.setSpan(InkSpan(if (r.text.isEmpty()) r else r.copy(text = ""), look), s, e, INK) }
    private fun inkAt(t: Spanned, p: Int): Run = t.getSpans(p, p + 1, InkSpan::class.java).firstOrNull { t.getSpanStart(it) <= p && t.getSpanEnd(it) > p }?.s ?: NONE

    /** Changes the formatting of a stretch of text. */
    private fun restyle(t: Editable, a: Int, b: Int, f: (Run) -> Run) {
        if (b <= a) return
        val parts = ArrayList<Triple<Int, Int, Run>>()
        var p = a
        while (p < b) { val q = t.nextSpanTransition(p, b, InkSpan::class.java); parts.add(Triple(p, q, f(inkAt(t, p)))); p = q }
        for (x in t.getSpans(a, b, InkSpan::class.java)) {
            val xs = t.getSpanStart(x); val xe = t.getSpanEnd(x)
            t.removeSpan(x)
            if (xs < a) ink(t, x.s, xs, a)
            if (xe > b) ink(t, x.s, b, xe)
        }
        var i = 0
        while (i < parts.size) { var j = i; while (j + 1 < parts.size && parts[j + 1].third == parts[i].third) j++; ink(t, parts[i].third, parts[i].first, parts[j].second); i = j + 1 }
    }

    private fun Run.has(i: Inline) = when (i) { Inline.BOLD -> bold; Inline.ITALIC -> italic; Inline.UNDERLINE -> underline; Inline.STRIKE -> strike }
    private fun Run.with(i: Inline, on: Boolean) = when (i) { Inline.BOLD -> copy(bold = on); Inline.ITALIC -> copy(italic = on); Inline.UNDERLINE -> copy(underline = on); Inline.STRIKE -> copy(strike = on) }

    /** Formats the selection, or the text typed next if nothing is selected. */
    private fun format(f: (Run) -> Run) {
        val a = minOf(selectionStart, selectionEnd).coerceAtLeast(0); val b = maxOf(selectionStart, selectionEnd)
        if (a >= b) { pending = f(pending ?: current()); report() } else edit { restyle(text, a, b, f) }
    }

    fun toggleInline(i: Inline) {
        val t = text; val a = minOf(selectionStart, selectionEnd).coerceAtLeast(0); val b = maxOf(selectionStart, selectionEnd)
        var all = true
        if (a >= b) all = (pending ?: current()).has(i)
        else { var p = a; while (p < b) { val q = t.nextSpanTransition(p, b, InkSpan::class.java); if (t.substring(p, q).isNotBlank() && !inkAt(t, p).has(i)) all = false; p = q } }
        format { it.with(i, !all) }
    }

    fun highlight(n: Int) = format { it.copy(highlight = n) }
    fun colour(n: Int) = format { it.copy(color = n) }
    fun clearFormat() = format { NONE }

    /** Text covered by the selection, or by the link at the cursor. */
    fun linkText(): String = linkRange().let { text.substring(it.first, it.last + 1) }
    private fun linkRange(): IntRange {
        val t = text; val a = minOf(selectionStart, selectionEnd).coerceAtLeast(0); val b = maxOf(selectionStart, selectionEnd).coerceAtLeast(a)
        if (b > a) return a until b
        val x = t.getSpans(a, a, InkSpan::class.java).firstOrNull { it.s.link != null } ?: return a until a
        return t.getSpanStart(x) until t.getSpanEnd(x)
    }
    /** Makes the selected text a link, or inserts [label]. A null [url] removes the link. */
    fun link(url: String?, label: String = "") {
        val r = linkRange(); val a = r.first; val b = r.last + 1
        edit {
            val t = text
            val show = label.replace('\n', ' ').ifBlank { if (b > a) t.substring(a, b) else url.orEmpty() }
            val style = if (b > a) inkAt(t, a) else NONE
            if (t.substring(a, b) != show) t.replace(a, b, show)
            restyle(t, a, a + show.length) { (if (b > a) it else style).copy(link = url) }
            retag(t, lineStart(t, a), lineEnd(t, a))
            setSelection(a + show.length)
        }
    }

    /** Formatting that the next typed character would get. */
    private fun current(): Run {
        val t = text ?: return NONE
        val a = minOf(selectionStart, selectionEnd).coerceAtLeast(0); val b = maxOf(selectionStart, selectionEnd).coerceAtLeast(a)
        if (b > a) return inkAt(t, a)
        if (a == 0 || t[a - 1] == '\n') return NONE
        val r = inkAt(t, a - 1)
        // Text typed right behind a link does not belong to it.
        return if (r.link != null && (a >= t.length || inkAt(t, a).link != r.link)) r.copy(link = null) else r
    }

    /** Shows #tags in colour. */
    private fun retag(t: Editable, s: Int, e: Int) {
        t.getSpans(s, e, TagSpan::class.java).forEach { t.removeSpan(it) }
        if (lineSpan(t, s, e)?.type == BlockType.MONO) return
        Tags.ranges(t.subSequence(s, e).toString()).forEach { t.setSpan(TagSpan(look.accent), s + it.first, s + it.last + 1, INK) }
    }

    // --- Following the user's edits ----------------------------------------------------------------------

    private inline fun quietly(f: () -> Unit) { internal++; try { f() } finally { internal-- } }

    private inline fun edit(f: () -> Unit) {
        remember(force = true)
        quietly { f(); renumber(); refold() }
        changed()
    }

    /** Replaces the whole text as one undoable step. */
    private fun applyDoc(doc: RichDoc, selection: Int) { remember(force = true); setDoc(doc.normalized(), selection); changed() }

    private fun changed() { redo.clear(); lastEdit = SystemClock.uptimeMillis(); report(); invalidate(); solveSoon(); onEdited() }

    private fun remember(force: Boolean = false) {
        // Fast typing becomes one undo step instead of one per letter.
        if (!force && undo.isNotEmpty() && SystemClock.uptimeMillis() - lastEdit < 900) return
        undo.addLast(Snapshot(toDoc(), selectionStart.coerceAtLeast(0)))
        // Snapshots share unchanged text only in part, so long notes keep fewer steps.
        val max = if (length() > 50_000) 15 else 60
        while (undo.size > max) undo.removeFirst()
    }

    /** What a new line below a line of kind [k] becomes. */
    private fun follow(k: Block) = if (k.type.level > 0 || !k.type.hasText) PLAIN else k.copy(checked = false, folded = false)

    private inner class Watcher : TextWatcher {
        private var first = PLAIN
        private var last = PLAIN
        private var fromLineStart = false
        private var removedBreak = false
        private var objects = false
        private var style = NONE
        private var at = 0; private var added = 0; private var removed = 0

        override fun beforeTextChanged(s: CharSequence, start: Int, count: Int, after: Int) {
            if (internal > 0) return
            val t = s as Spanned
            remember()
            val ls = lineStart(t, start)
            first = lineSpan(t, ls, lineEnd(t, ls))?.k ?: PLAIN
            fromLineStart = ls == start
            removedBreak = (start until start + count).any { t[it] == '\n' }
            val le = lineStart(t, start + count)
            last = if (removedBreak) lineSpan(t, le, lineEnd(t, le))?.k ?: PLAIN else first
            objects = t.getSpans(ls, lineEnd(t, start + count), ObjectSpan::class.java).isNotEmpty()
            // A keyboard replaces the whole word while composing; the new letters keep the word's formatting.
            style = pending ?: if (count > 0) inkAt(t, start) else current()
        }

        override fun onTextChanged(s: CharSequence, start: Int, before: Int, count: Int) { if (internal == 0) { at = start; added = count; removed = before } }

        override fun afterTextChanged(t: Editable) {
            if (internal > 0 || !ready) return
            var link = false
            quietly {
                val end = at + added
                if (added > 0) {
                    // Foreign formatting (fonts, colours) from other apps is not part of a note.
                    t.getSpans(at, end, CharacterStyle::class.java).forEach { x -> if (x !is InkSpan && x !is LineSpan && x !is TagSpan && x !is ObjectSpan && x !is HiddenText && x !is FindSpan && t.getSpanFlags(x) and Spanned.SPAN_COMPOSING == 0 && x !is android.text.style.SuggestionSpan) t.removeSpan(x) }
                    restyle(t, at, end) { style }
                    pending = null
                }
                if (objects || (at until end).any { t[it] == OBJ }) separate(t, end) else lines(t, end)
                val to = (at + added).coerceAtMost(t.length)
                if (removedBreak || breaks(t, to) > 0 || first.type == BlockType.NUMBERED) renumber()
                if (folded) refold()
                forLines(t, at.coerceAtMost(t.length), to) { s, e -> if (t.getSpans(s, e, ObjectSpan::class.java).isEmpty()) retag(t, s, e) }
                if (added == 1 && removed == 0 && at >= 1 && at < t.length && t[at] == '>' && t[at - 1] == '>' && (at < 2 || t[at - 2].isWhitespace())) { t.delete(at - 1, at + 1); link = true }
            }
            if (objects) onObjects()
            changed()
            if (link) onLinkWanted()
        }

        private fun breaks(t: CharSequence, end: Int) = (at until end.coerceAtMost(t.length)).count { t[it] == '\n' }

        private fun lines(t: Editable, end: Int) {
            val f = first; val breaks = breaks(t, end)
            when {
                // If whole lines were deleted, the text that moved up keeps its own kind.
                breaks == 0 -> setLine(t, lineStart(t, at), lineEnd(t, at), if (removedBreak && fromLineStart) last else f)
                added == 1 && removed == 0 && f.type != BlockType.PARAGRAPH && f.type.level == 0 && fromLineStart && (at + 1 == t.length || t[at + 1] == '\n') -> {
                    // Enter on an empty item goes one level up, and in the end leaves the list.
                    t.delete(at, at + 1)
                    setLine(t, at, lineEnd(t, at), if (f.type.isList && f.indent > 0) f.copy(checked = false, indent = f.indent - 1) else PLAIN)
                }
                else -> {
                    var n = 0
                    forLines(t, at, end) { s, e ->
                        when {
                            // Enter in front of a heading pushes the heading down.
                            f.type.level > 0 && fromLineStart && added == 1 -> { setLine(t, s, e, if (n == 0) PLAIN else f); n++ }
                            n++ == 0 -> setLine(t, s, e, f.copy(checked = f.checked && !(fromLineStart && s == e), folded = false))
                            else -> setLine(t, s, e, follow(f).copy(checked = f.checked && fromLineStart && e > end && s == end))
                        }
                    }
                    if (removedBreak) { val s = lineStart(t, end); setLine(t, s, lineEnd(t, s), last) }
                }
            }
            autoFormat(t, end)
        }

        /** Objects stand alone on their line. Whatever was typed next to one gets a line of its own. */
        private fun separate(t: Editable, to: Int) {
            var end = to
            var p = lineStart(t, at)
            // An object whose character was overwritten is gone.
            val places = HashSet<Int>()
            t.getSpans(0, t.length, ObjectSpan::class.java).forEach { val s = t.getSpanStart(it); if (t.getSpanEnd(it) != s + 1 || t[s] != OBJ || !places.add(s)) t.removeSpan(it) }
            while (p < lineEnd(t, end.coerceAtMost(t.length))) {
                if (t[p] == OBJ) {
                    if (t.getSpans(p, p + 1, ObjectSpan::class.java).none { t.getSpanStart(it) == p }) { t.delete(p, p + 1); if (p < end) end--; continue }
                    if (p > 0 && t[p - 1] != '\n') { val stay = p == end && selectionStart == p; t.insert(p, "\n"); if (stay) setSelection(p); end++; p++ }
                    if (p + 1 < t.length && t[p + 1] != '\n') { t.insert(p + 1, "\n"); end++ }
                }
                p++
            }
            forLines(t, at.coerceAtMost(t.length), end.coerceAtMost(t.length)) { s, e ->
                val o = t.getSpans(s, e, ObjectSpan::class.java).firstOrNull { t.getSpanStart(it) == s && t.getSpanEnd(it) > s }
                val k = when { o != null -> if (o.embed == null) Block(BlockType.DIVIDER) else Block.of(o.embed); s <= at && first.type.hasText -> first; removedBreak && last.type.hasText && e >= end -> last; else -> PLAIN }
                setLine(t, s, e, k)
            }
            added = (end - at).coerceAtLeast(0)
        }

        /** Typing "- ", "1. " or "[] " at the start of a line begins a list. */
        private fun autoFormat(t: Editable, end: Int) {
            if (added != 1 || removed != 0 || first.type != BlockType.PARAGRAPH || end > t.length || end < 1) return
            val s = lineStart(t, at)
            if (t[end - 1] == '\n') {
                if (at - lineStart(t, at) == 3 && t.substring(at - 3, at) == "---") { t.setSpan(ObjectSpan(null, look), at - 3, at - 2, INK); t.replace(at - 3, at, "$OBJ"); t.getSpans(at - 3, at - 2, ObjectSpan::class.java).forEach { t.removeSpan(it) }; t.setSpan(ObjectSpan(null, look), at - 3, at - 2, INK); setLine(t, at - 3, at - 2, Block(BlockType.DIVIDER)); at -= 2; onObjects() }
                return
            }
            if (t[end - 1] != ' ') return
            val type = when (t.substring(s, end)) { "- " -> BlockType.DASH; "* " -> BlockType.BULLET; "1. " -> BlockType.NUMBERED; "[] ", "[ ] " -> BlockType.CHECK; "# " -> BlockType.TITLE; "## " -> BlockType.HEADING; "### " -> BlockType.SUBHEADING; "> " -> BlockType.QUOTE; else -> return }
            t.delete(s, end)
            setLine(t, s, lineEnd(t, s), first.copy(type = type))
            at = s; added = 0
            if (type == BlockType.NUMBERED) renumber()
        }
    }

    /** Backspace at the start of a line first takes away what is special about it. */
    private fun backspaceAtMarker(): Boolean {
        val a = selectionStart
        if (a < 0 || a != selectionEnd) return false
        val t = text
        if (lineStart(t, a) != a) return false
        val k = lineSpan(t, a, lineEnd(t, a))?.k ?: PLAIN
        if (k != PLAIN && k.type.hasText) {
            edit { setLine(t, a, lineEnd(t, a), when { k.type != BlockType.PARAGRAPH && k.indent > 0 && k.type.isList -> k.copy(indent = k.indent - 1); k.type != BlockType.PARAGRAPH -> k.copy(type = BlockType.PARAGRAPH, checked = false, folded = false); else -> PLAIN }) }
            return true
        }
        if (a > 0) {
            val ps = lineStart(t, a - 1)
            // Joining with a hidden line would swallow the text.
            if (hiddenAt(t, a - 1)) return true
            if (lineSpan(t, ps, a - 1)?.isObject == true) { edit { drop(t, ps) }; onObjects(); return true }
        }
        return false
    }

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
        val c = super.onCreateInputConnection(outAttrs) ?: return null
        return object : InputConnectionWrapper(c, false) {
            override fun deleteSurroundingText(before: Int, after: Int) = if (before == 1 && after == 0 && backspaceAtMarker()) true else super.deleteSurroundingText(before, after)
            override fun deleteSurroundingTextInCodePoints(before: Int, after: Int) = if (before == 1 && after == 0 && backspaceAtMarker()) true else super.deleteSurroundingTextInCodePoints(before, after)
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_DEL && event.hasNoModifiers() && backspaceAtMarker()) return true
        if (keyCode == KeyEvent.KEYCODE_TAB && !event.isCtrlPressed) { indent(if (event.isShiftPressed) -1 else 1); return true }
        if (event.isAltPressed && keyCode == KeyEvent.KEYCODE_DPAD_UP) { moveLine(-1); return true }
        if (event.isAltPressed && keyCode == KeyEvent.KEYCODE_DPAD_DOWN) { moveLine(1); return true }
        if (event.isCtrlPressed) when (keyCode) {
            KeyEvent.KEYCODE_B -> { toggleInline(Inline.BOLD); return true }
            KeyEvent.KEYCODE_I -> { toggleInline(Inline.ITALIC); return true }
            KeyEvent.KEYCODE_U -> { toggleInline(Inline.UNDERLINE); return true }
            KeyEvent.KEYCODE_X -> if (event.isShiftPressed) { toggleInline(Inline.STRIKE); return true }
            KeyEvent.KEYCODE_L -> if (event.isShiftPressed) { toggleLine(BlockType.CHECK); return true }
            KeyEvent.KEYCODE_T -> if (event.isShiftPressed) { toggleLine(BlockType.TITLE); return true }
            KeyEvent.KEYCODE_H -> if (event.isShiftPressed) { toggleLine(BlockType.HEADING); return true }
            KeyEvent.KEYCODE_Z -> { if (event.isShiftPressed) redo() else undo(); return true }
            KeyEvent.KEYCODE_Y -> { redo(); return true }
        }
        return super.onKeyDown(keyCode, event)
    }

    // --- Undo --------------------------------------------------------------------------------------------

    fun undo() = step(undo, redo)
    fun redo() = step(redo, undo)

    private fun step(from: ArrayDeque<Snapshot>, to: ArrayDeque<Snapshot>) {
        val now = toDoc()
        var s = from.removeLastOrNull() ?: return
        while (s.doc == now) s = from.removeLastOrNull() ?: return report()
        to.addLast(Snapshot(now, selectionStart.coerceAtLeast(0)))
        setDoc(s.doc, s.selection)
        lastEdit = 0
        onEdited()
    }

    // --- Copy and paste ----------------------------------------------------------------------------------

    override fun onTextContextMenuItem(id: Int): Boolean {
        when (id) {
            android.R.id.undo -> { undo(); return true }
            android.R.id.redo -> { redo(); return true }
            android.R.id.copy, android.R.id.cut -> {
                val a = minOf(selectionStart, selectionEnd); val b = maxOf(selectionStart, selectionEnd)
                if (a < 0 || a == b) return true
                val d = docOf(text, a, b); val plain = Export.text("", d)
                copied = plain to d
                try { context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newHtmlText("Jarvis Note", plain, Export.html("", d, page = false))) } catch (e: RuntimeException) { return super.onTextContextMenuItem(id) }
                if (id == android.R.id.cut) { val o = text.getSpans(a, b, ObjectSpan::class.java).isNotEmpty(); text.delete(a, b); if (o) onObjects() } else setSelection(b)
                return true
            }
            android.R.id.paste, android.R.id.pasteAsPlainText -> {
                val clip = context.getSystemService(ClipboardManager::class.java)?.primaryClip?.takeIf { it.itemCount > 0 } ?: return true
                val item = clip.getItemAt(0)
                if (item.uri != null && item.text == null) { onContent((0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri }); return true }
                val plain = item.coerceToText(context)?.toString().orEmpty()
                val own = copied?.takeIf { it.first == plain }?.second
                val html = item.htmlText
                insert(when {
                    id == android.R.id.pasteAsPlainText -> RichDoc.fromPlainText(plain)
                    // Files stay with the note they belong to; everything else can be pasted anywhere.
                    own != null -> { val here = toDoc().fileIds.toSet(); own.copy(blocks = own.blocks.filter { it.embed?.file == null || it.embed.file in here }) }
                    html != null && SpannedCodec.hasFormatting(html) -> SpannedCodec.fromHtml(html)
                    else -> Markdown.parseShared(plain)
                })
                return true
            }
        }
        return super.onTextContextMenuItem(id)
    }

    /** Inserts formatted text at the cursor, replacing the selection. */
    fun insert(doc: RichDoc) {
        if (doc.blocks.isEmpty()) return
        val t = text
        val a = minOf(selectionStart, selectionEnd).coerceAtLeast(0); val b = maxOf(selectionStart, selectionEnd).coerceAtLeast(a)
        if (length() - (b - a) + doc.plainText.length > RichDoc.MAX_CHARS) { onLimit(); return }
        val before = if (t.isEmpty()) mutableListOf(PLAIN) else docOf(t, 0, a).blocks.ifEmpty { listOf(PLAIN) }.toMutableList()
        val after = if (b >= t.length) mutableListOf(PLAIN) else docOf(t, b, t.length).blocks.ifEmpty { listOf(PLAIN) }.toMutableList()
        val mid = doc.blocks.toMutableList()
        val head = before.last(); val f = mid.first()
        if (head.type.hasText && f.type.hasText) {
            before.removeAt(before.lastIndex)
            mid[0] = if (head.runs.isEmpty() && head == PLAIN) f else head.copy(runs = head.runs + f.runs)
        } else if (head == PLAIN && before.size >= 1) before.removeAt(before.lastIndex)
        val tail = after.first(); val l = mid.last()
        var cursor: Int
        if (l.type.hasText && tail.type.hasText) { after.removeAt(0); cursor = l.text.length.let { mid.last().text.length }; mid[mid.lastIndex] = mid.last().let { it.copy(runs = it.runs + tail.runs) } }
        else cursor = if (tail.type.hasText) 0 else mid.last().shown.length
        val out = RichDoc(blocks = before + mid + after).normalized()
        val n = before.size + mid.size - 1
        val line = if (!l.type.hasText && tail.type.hasText) n + 1 else n
        cursor += offsetOf(out, line)
        applyDoc(out, cursor)
    }

    /** Puts an object on its own line at the cursor. */
    private var touched = false
    override fun onFocusChanged(on: Boolean, direction: Int, from: android.graphics.Rect?) { super.onFocusChanged(on, direction, from); if (on) touched = true }
    /** Without a cursor chosen by the user, new things go below the text and not above it. */
    fun endIfUntouched() { if (!touched && !isFocused) setSelection(length()) }
    /** Puts the cursor on the line below a file that this note shows. */
    fun goBelow(ref: String) { val t = text ?: return; objects().firstOrNull { it.embed?.file == ref }?.let { setSelection((t.getSpanEnd(it) + 1).coerceAtMost(t.length)) } }
    fun insertObject(e: Embed) = insert(RichDoc(blocks = listOf(Block.of(e))))
    fun insertDivider() = insert(RichDoc(blocks = listOf(Block(BlockType.DIVIDER))))

    // --- Objects -----------------------------------------------------------------------------------------

    /** All objects from top to bottom, without dividers. */
    internal fun objects(): List<ObjectSpan> { val t = text ?: return emptyList(); return t.getSpans(0, t.length, ObjectSpan::class.java).filter { it.embed != null }.sortedBy { t.getSpanStart(it) } }

    /** Top edge of an object in this view, or null while it is folded away. */
    internal fun topOf(o: ObjectSpan): Int? { val l = layout ?: return null; val s = text.getSpanStart(o); if (s < 0 || o.hidden) return null; return l.getLineTop(l.getLineForOffset(s)) + totalPaddingTop }

    internal fun setHeight(o: ObjectSpan, h: Int) {
        if (o.height == h) return
        o.height = h
        val s = text.getSpanStart(o); if (s >= 0) quietly { text.setSpan(o, s, s + 1, INK) }
    }

    /** Stores a change made inside an object, such as typing into a table cell. */
    internal fun updateObject(o: ObjectSpan, e: Embed): ObjectSpan {
        val t = text; val s = t.getSpanStart(o)
        if (s < 0 || o.embed == e) return o
        remember()
        return putObject(o, e).also { changed() }
    }

    private fun putObject(o: ObjectSpan, e: Embed): ObjectSpan {
        val t = text; val s = t.getSpanStart(o)
        val n = ObjectSpan(e, look).also { it.height = o.height; it.hidden = o.hidden }
        quietly { t.removeSpan(o); t.setSpan(n, s, s + 1, INK); setLine(t, s, s + 1, Block.of(e)) }
        return n
    }

    internal fun removeObject(o: ObjectSpan) {
        val t = text; val s = t.getSpanStart(o); if (s < 0) return
        edit { drop(t, s) }
        onObjects()
    }

    /** Deletes the object line that starts at [s]; the line below moves up unchanged. */
    private fun drop(t: Editable, s: Int) {
        t.getSpans(s, s + 1, ObjectSpan::class.java).forEach { if (t.getSpanStart(it) == s) t.removeSpan(it) }
        t.getSpans(s, s + 1, LineSpan::class.java).forEach { if (t.getSpanStart(it) == s) t.removeSpan(it) }
        t.delete(s, (s + 2).coerceAtMost(t.length))
    }

    /** Puts the cursor below an object so that writing can go on there. */
    internal fun leaveObject(o: ObjectSpan) {
        val t = text; val s = t.getSpanStart(o); if (s < 0) return
        if (s + 1 >= t.length) edit { t.insert(s + 1, "\n"); setLine(t, s, s + 1, Block.of(o.embed!!)); setLine(t, s + 2, s + 2, PLAIN) }
        requestFocus(); setSelection((s + 2).coerceAtMost(t.length))
    }

    internal fun selectObject(o: ObjectSpan) { val s = text.getSpanStart(o); if (s >= 0) setSelection(s) }

    // --- Maths -------------------------------------------------------------------------------------------

    private val solver = Runnable { solve() }
    private fun solveSoon(ms: Long = 150) { removeCallbacks(solver); if (ms == 0L) solve() else postDelayed(solver, ms) }

    private fun solve() {
        val t = text ?: return
        val old = t.getSpans(0, t.length, MathSpan::class.java)
        if ('=' !in t && old.isEmpty()) return
        val starts = ArrayList<Int>(); val lines = ArrayList<String>()
        forLines(t, 0, t.length) { s, e -> starts.add(s); val y = lineSpan(t, s, e)?.type; lines.add(if (y == BlockType.MONO || y?.hasText == false) "" else t.substring(s, e)) }
        quietly {
            old.forEach { t.removeSpan(it) }
            NoteMath.solve(lines).forEachIndexed { i, m ->
                if (m is MathLine.Result || m is MathLine.Equation) { val e = starts[i] + lines[i].trimEnd().length; t.setSpan(MathSpan(m), e - 1, e, INK) }
                if (m is MathLine.Failed) t.setSpan(MathSpan(m), starts[i] + m.from, (starts[i] + m.to).coerceAtLeast(starts[i] + m.from + 1).coerceAtMost(t.length), INK)
            }
        }
        invalidate()
    }

    // --- Find --------------------------------------------------------------------------------------------

    /** A match: [r] in the text, or [cell] in one field of the table that lies at [r]. */
    private class Hit(val r: IntRange, val row: Int = 0, val col: Int = 0, val cell: IntRange? = null)
    private var found: List<Hit> = emptyList()
    private var foundAt = -1

    /** Shows matches inside tables: the text that is looked for, and the field of the current match, if it is in a table. */
    internal var onFind: (query: String, now: ObjectSpan?, row: Int, col: Int, at: Int) -> Unit = { _, _, _, _, _ -> }

    /** Marks all places where [query] occurs and returns how many there are. */
    fun find(query: String): Int {
        val t = text
        t.getSpans(0, t.length, FindSpan::class.java).forEach { t.removeSpan(it) }
        val q = SearchText.normalize(query)
        val l = ArrayList<Hit>()
        fun all(s: String, add: (IntRange) -> Unit) { var from = 0; while (l.size < 2000) { val r = SearchText.find(s, q, from) ?: break; add(r); from = r.last + 1 } }
        if (q.isNotEmpty()) {
            all(t.toString()) { l.add(Hit(it)) }
            for (o in objects()) { val at = t.getSpanStart(o); o.embed?.table?.rows?.forEachIndexed { r, row -> row.forEachIndexed { c, s -> all(s) { l.add(Hit(at..at, r, c, it)) } } } }
            l.sortBy { it.r.first }
        }
        found = l; foundAt = -1
        l.forEach { if (it.cell == null) t.setSpan(FindSpan(look, false), it.r.first, it.r.last + 1, INK) }
        onFind(q, null, 0, 0, 0); this.query = q
        invalidate()
        return l.size
    }
    private var query = ""

    /** Goes to the next or previous match and returns its number, starting at 1. */
    fun findStep(by: Int): Int {
        if (found.isEmpty()) return 0
        val from = selectionStart
        foundAt = if (foundAt < 0) found.indexOfFirst { it.r.first >= from }.let { if (it < 0) 0 else it } else (foundAt + by).mod(found.size)
        val h = found[foundAt]; val t = text
        t.getSpans(0, t.length, FindSpan::class.java).filter { it.now }.forEach { t.removeSpan(it) }
        reveal(h.r.first)
        if (h.cell == null) { t.setSpan(FindSpan(look, true), h.r.first, h.r.last + 1, INK); onFind(query, null, 0, 0, 0) } else onFind(query, tableAt(h.r.first), h.row, h.col, h.cell.first)
        setSelection(h.r.first); invalidate()
        return foundAt + 1
    }

    private fun tableAt(at: Int) = text.getSpans(at, at + 1, ObjectSpan::class.java).firstOrNull { it.embed?.table != null }

    private fun reveal(at: Int) {
        // A match inside a collapsed section opens that section.
        val t = text
        while (hiddenAt(t, at)) {
            val head = t.getSpans(0, at, LineSpan::class.java).filter { it.k.folded && t.getSpanStart(it) < at }.maxByOrNull { t.getSpanStart(it) } ?: break
            toggleFoldAt(t.getSpanStart(head))
        }
        val l = layout ?: return
        onReveal(l.getLineTop(l.getLineForOffset(at)) + totalPaddingTop)
    }

    fun replaceFound(query: String, with: String) {
        val h = found.getOrNull(foundAt) ?: return
        val keep = foundAt
        edit { swap(h, with) }
        if (h.cell != null) onObjects()
        setSelection((h.r.first + if (h.cell == null) with.length else 0).coerceAtMost(length()))
        if (find(query) > 0) { foundAt = -1; if (keep < found.size) { foundAt = keep - 1; findStep(1) } else findStep(1) }
    }

    fun replaceAll(query: String, with: String): Int {
        val l = found; if (l.isEmpty()) return 0
        edit { for (h in l.asReversed()) swap(h, with) }
        if (l.any { it.cell != null }) onObjects()
        find(query)
        return l.size
    }

    private fun swap(h: Hit, with: String) {
        val t = text; val r = h.r; val s = with.replace('\n', ' ')
        if (h.cell != null) {
            val o = tableAt(r.first) ?: return; val e = o.embed!!; val b = e.table!!
            putObject(o, e.copy(table = b.copy(rows = b.rows.mapIndexed { i, x -> if (i != h.row) x else x.mapIndexed { j, y -> if (j == h.col) y.replaceRange(h.cell, s) else y } })))
            return
        }
        val st = inkAt(t, r.first)
        t.replace(r.first, r.last + 1, s); restyle(t, r.first, r.first + s.length) { st }
        retag(t, lineStart(t, r.first), lineEnd(t, r.first))
    }

    // --- Drawing -----------------------------------------------------------------------------------------

    private val pen = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val arrow = Path()

    override fun onMeasure(w: Int, h: Int) {
        val inner = MeasureSpec.getSize(w) - totalPaddingLeft - totalPaddingRight
        if (inner > 0) look.width = inner
        super.onMeasure(w, h)
    }

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        val l = layout ?: return; val t = text ?: return
        val clip = c.clipBounds
        val from = l.getLineStart(l.getLineForVertical((clip.top - totalPaddingTop).coerceAtLeast(0))); val to = l.getLineEnd(l.getLineForVertical((clip.bottom - totalPaddingTop).coerceAtLeast(0)))
        val d = look.density
        for (x in t.getSpans(from, to, LineSpan::class.java)) if (x.type.level > 0) {
            val s = t.getSpanStart(x); val line = l.getLineForOffset(s)
            if (l.getLineTop(line) == l.getLineBottom(line) || (!x.k.folded && !(selectionStart in s..t.getSpanEnd(x) && isFocused))) continue
            val cy = l.getLineBaseline(line) + totalPaddingTop - paint.textSize * 0.36f; val cx = look.gutter * 0.45f
            pen.color = look.accent; pen.style = Paint.Style.STROKE; pen.strokeWidth = 2f * d; pen.strokeCap = Paint.Cap.ROUND
            arrow.rewind()
            if (x.k.folded) { arrow.moveTo(cx - 2 * d, cy - 4 * d); arrow.lineTo(cx + 2.5f * d, cy); arrow.lineTo(cx - 2 * d, cy + 4 * d) } else { arrow.moveTo(cx - 4 * d, cy - 2 * d); arrow.lineTo(cx, cy + 2.5f * d); arrow.lineTo(cx + 4 * d, cy - 2 * d) }
            c.drawPath(arrow, pen)
        }
        for (x in t.getSpans(from, to, MathSpan::class.java)) {
            val s = t.getSpanStart(x); val e = t.getSpanEnd(x); if (e <= s || hiddenAt(t, s)) continue
            val line = l.getLineForOffset(e - 1); val base = (l.getLineBaseline(line) + totalPaddingTop).toFloat()
            when (val m = x.m) {
                is MathLine.Result -> if (e >= lineEnd(t, e) || t.substring(e, lineEnd(t, e)).isBlank()) {
                    pen.set(paint); pen.color = look.accent; pen.isFakeBoldText = true; pen.style = Paint.Style.FILL
                    val w = pen.measureText(m.value); val left = l.getPrimaryHorizontal(e).let { if (it == 0f) l.getLineRight(line) else it } + totalPaddingLeft + 6 * d
                    // Without room behind the text the answer goes to the right edge, on a patch of its own.
                    val x0 = minOf(left, width - totalPaddingRight - w)
                    if (x0 < left) { val col = pen.color; pen.color = look.mono; c.drawRect(x0 - 3 * d, base + pen.ascent(), x0 + w, base + pen.descent(), pen); pen.color = col }
                    c.drawText(m.value, x0, base, pen)
                }
                is MathLine.Failed, is MathLine.Equation -> {
                    pen.color = if (m is MathLine.Failed) look.error else look.accent; pen.style = Paint.Style.FILL
                    val a = l.getPrimaryHorizontal(if (m is MathLine.Equation) lineStart(t, s) else s) + totalPaddingLeft; val b = l.getSecondaryHorizontal(e) + totalPaddingLeft
                    var p = minOf(a, b); while (p < maxOf(a, b)) { c.drawCircle(p, base + 4 * d, 1.1f * d, pen); p += 4 * d }
                }
                else -> {}
            }
        }
        drag?.let { g ->
            pen.color = look.accent; pen.style = Paint.Style.FILL
            val y = (if (g.target >= l.lineCountOfText(t)) l.height else l.getLineTop(l.getLineForOffset(startOfLine(t, g.target)))) + totalPaddingTop
            c.drawRoundRect(look.gutter.toFloat(), y - 1.5f * d, (width - look.gutter).toFloat(), y + 1.5f * d, 2 * d, 2 * d, pen)
        }
    }

    private fun android.text.Layout.lineCountOfText(t: CharSequence) = t.count { it == '\n' } + 1
    private fun startOfLine(t: CharSequence, n: Int): Int { var p = 0; repeat(n) { p = lineEnd(t, p) + 1 }; return p.coerceAtMost(t.length) }

    // --- Touch, cursor and accessibility -------------------------------------------------------------------

    private class Drag(val from: IntRange, var target: Int)
    private var drag: Drag? = null
    private var downX = 0f; private var downY = 0f
    private val startDrag = Runnable {
        val at = offsetAt(downY) ?: return@Runnable
        val l = toDoc().blocks; val i = lineIndex(at)
        if (l.getOrNull(i)?.type?.isList != true) return@Runnable
        drag = Drag(family(l, i), i)
        parent?.requestDisallowInterceptTouchEvent(true)
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); invalidate()
    }

    private fun offsetAt(y: Float): Int? { val l = layout ?: return null; val v = (y - totalPaddingTop + scrollY).toInt(); val line = l.getLineForVertical(v.coerceAtLeast(0)); return if (v > l.getLineBottom(line)) null else l.getLineStart(line) }

    /** True if x lies left of the text of the line that contains [at], where its marker or arrow is. */
    private fun inMargin(x: Float, at: Int): Boolean {
        val t = text; val k = lineSpan(t, lineStart(t, at), lineEnd(t, at))?.k ?: return false
        val edge = look.gutter + k.indent * look.indent + (if (k.type.isList) look.margin else 0)
        return when { k.type.level > 0 -> x < look.gutter; k.type.isList && layoutDirection == LAYOUT_DIRECTION_RTL -> x > width - edge; k.type.isList -> x < edge; else -> false }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val slop = 12 * look.density
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x; downY = e.y
                val at = offsetAt(e.y)
                if (at != null && inMargin(e.x, at)) { postDelayed(startDrag, 350); return true }
            }
            MotionEvent.ACTION_MOVE -> {
                drag?.let { g ->
                    val at = offsetAt(e.y); val t = text
                    var n = if (at == null) lineIndex(t.length) + 1 else lineIndex(at)
                    if (at != null) { val l = layout; val line = l.getLineForOffset(at); if (e.y - totalPaddingTop > (l.getLineTop(line) + l.getLineBottom(line)) / 2) n++ }
                    if (n != g.target) { g.target = n; performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); invalidate() }
                    return true
                }
                if (abs(e.x - downX) > slop || abs(e.y - downY) > slop) removeCallbacks(startDrag)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(startDrag)
                drag?.let { g -> drag = null; invalidate(); if (e.actionMasked == MotionEvent.ACTION_UP) moveBlocks(g.from, g.target); return true }
                if (e.actionMasked == MotionEvent.ACTION_UP && abs(e.x - downX) < slop && abs(e.y - downY) < slop && e.eventTime - e.downTime < 400) {
                    val at = offsetAt(e.y)
                    if (at != null && inMargin(e.x, at)) {
                        val t = text; val k = lineSpan(t, lineStart(t, at), lineEnd(t, at))?.k
                        if (k != null && k.type.level > 0) toggleFoldAt(at) else if (!toggleCheckAt(at)) { requestFocus(); setSelection(lineStart(t, at)) }
                        performClick(); return true
                    }
                    if (at != null) tapped(e.x, e.y)?.let { cancelLongPress(); onTap(it); performClick(); return true }
                }
            }
        }
        return super.onTouchEvent(e)
    }

    private fun tapped(x: Float, y: Float): EditorTap? {
        val l = layout; val t = text; val line = l.getLineForVertical((y - totalPaddingTop).toInt()); val hx = x - totalPaddingLeft
        t.getSpans(l.getLineStart(line), l.getLineEnd(line), MathSpan::class.java).firstOrNull { m ->
            val s = t.getSpanStart(m); val e = t.getSpanEnd(m)
            if (m.m is MathLine.Result) hx >= l.getPrimaryHorizontal(e - 1) - 4 * look.density else m.m is MathLine.Failed && hx in l.getPrimaryHorizontal(s)..l.getSecondaryHorizontal(e) || m.m is MathLine.Equation && hx > l.getSecondaryHorizontal(e) - 30 * look.density && hx < l.getSecondaryHorizontal(e) + 40 * look.density
        }?.let { val s = t.getSpanStart(it); return EditorTap.Maths(it.m, t.substring(lineStart(t, s), lineEnd(t, s))) }
        if (hx > l.getLineRight(line) || hx < l.getLineLeft(line)) return null
        val at = l.getOffsetForHorizontal(line, hx).coerceAtMost((t.length - 1).coerceAtLeast(0))
        inkAt(t, at).link?.let { return EditorTap.Link(it) }
        // While writing, a tap into a tag places the cursor; only a reader follows it.
        if (!isFocused) t.getSpans(at, at + 1, TagSpan::class.java).firstOrNull()?.let { return EditorTap.Tag(t.substring(t.getSpanStart(it) + 1, t.getSpanEnd(it))) }
        return null
    }

    override fun performClick(): Boolean = super.performClick()

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        val t = text ?: return
        val s = lineStart(t, selectionStart.coerceIn(0, t.length))
        if (lineSpan(t, s, lineEnd(t, s))?.type == BlockType.CHECK) info.addAction(AccessibilityNodeInfo.AccessibilityAction(R.id.action_toggle_check, context.getString(R.string.toggle_check)))
    }

    override fun performAccessibilityAction(action: Int, arguments: Bundle?): Boolean =
        if (action == R.id.action_toggle_check) toggleCheckAt(selectionStart.coerceAtLeast(0)) else super.performAccessibilityAction(action, arguments)

    override fun onSelectionChanged(selStart: Int, selEnd: Int) {
        super.onSelectionChanged(selStart, selEnd)
        if (!ready || internal > 0) return
        val t = text ?: return
        if (selStart == selEnd && hiddenAt(t, selStart)) {
            // The cursor jumps over folded text, in the direction it was moving.
            var p = selStart
            if (p > lastSel) { while (p < t.length && hiddenAt(t, p)) p = lineEnd(t, p) + 1; if (p > t.length || hiddenAt(t, p.coerceAtMost(t.length))) p = lastSel } else { while (p > 0 && hiddenAt(t, p)) p = lineStart(t, p) - 1 }
            setSelection(p.coerceIn(0, t.length)); return
        }
        lastSel = selStart
        pending = null; report()
        if (folded || t.getSpans(selStart, selStart, LineSpan::class.java).any { it.type.level > 0 }) invalidate()
    }
    private var lastSel = 0

    private fun report() {
        val t = text ?: return
        val s = lineStart(t, minOf(selectionStart, selectionEnd).coerceIn(0, t.length)); val k = lineSpan(t, s, lineEnd(t, s))?.k ?: PLAIN; val r = pending ?: current()
        val n = EditorStatus(k.type, Inline.entries.filterTo(HashSet()) { r.has(it) }, undo.isNotEmpty(), redo.isNotEmpty(), r.highlight, r.color, k.align, k.indent, r.link, selectionStart != selectionEnd, characters(t))
        if (n != status) { status = n; onStatus(n) }
    }

    private fun characters(t: CharSequence): Int = count(t) + objects().sumOf { o -> o.embed?.table?.rows?.sumOf { r -> r.sumOf(::count) } ?: 0 }
    private fun count(t: CharSequence): Int { var n = 0; for (i in 0 until t.length) { val c = t[i]; if (c != OBJ && c != '\n' && !c.isLowSurrogate()) n++ }; return n }

    private companion object {
        const val LINE = Spanned.SPAN_INCLUSIVE_INCLUSIVE
        const val INK = Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        const val OBJ = '\uFFFC'
        val PLAIN = Block()
        val NONE = Run("")
        /** The last copied piece, so that pasting inside the app loses nothing. Kept in memory only. */
        var copied: Pair<String, RichDoc>? = null
    }
}
