package app.mynotes.ui.editor

import android.annotation.SuppressLint
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.os.Bundle
import android.os.SystemClock
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.Layout
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextPaint
import android.text.TextWatcher
import android.text.style.CharacterStyle
import android.text.style.LeadingMarginSpan
import android.text.style.MetricAffectingSpan
import android.text.style.ParagraphStyle
import android.text.style.StyleSpan
import android.text.style.UnderlineSpan
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import android.widget.EditText
import app.mynotes.R
import app.mynotes.domain.Block
import app.mynotes.domain.BlockType
import app.mynotes.domain.Markdown
import app.mynotes.domain.RichDoc
import app.mynotes.domain.Run
import app.mynotes.importer.SpannedCodec

enum class Inline { BOLD, ITALIC, UNDERLINE }

/** What the toolbar highlights. */
data class EditorStatus(val type: BlockType = BlockType.PARAGRAPH, val inline: Set<Inline> = emptySet(), val canUndo: Boolean = false, val canRedo: Boolean = false)

// The editor's own span types. Keyboards add spans too (for example to underline the word being typed);
// only these ones belong to the note.
private class NoteBold : StyleSpan(Typeface.BOLD)
private class NoteItalic : StyleSpan(Typeface.ITALIC)
private class NoteUnderline : UnderlineSpan()

/** Look of list markers, shared by all lines of an editor. */
class LineLook(val density: Float) {
    var accent = 0; var muted = 0
    val margin = (30 * density).toInt()
}

/** Makes one line a heading or list item. It covers the line without its line break. */
private class LineSpan(val type: BlockType, val checked: Boolean, private val look: LineLook) : MetricAffectingSpan(), LeadingMarginSpan, ParagraphStyle {
    var number = 1

    override fun updateMeasureState(p: TextPaint) { if (type == BlockType.HEADING) { p.textSize *= 1.3f; p.isFakeBoldText = true } }
    override fun updateDrawState(p: TextPaint) {
        updateMeasureState(p)
        if (checked) { p.color = look.muted; p.isStrikeThruText = true }
    }

    override fun getLeadingMargin(first: Boolean) = if (type.isList) look.margin else 0

    override fun drawLeadingMargin(c: Canvas, p: Paint, x: Int, dir: Int, top: Int, baseline: Int, bottom: Int, text: CharSequence, start: Int, end: Int, first: Boolean, layout: Layout?) {
        if (!type.isList || (text as Spanned).getSpanStart(this) != start) return
        val style = p.style; val color = p.color; val width = p.strokeWidth; val strike = p.isStrikeThruText
        val d = look.density
        // Centre on the letters, not on the line: Khmer lines are tall and uneven.
        val cy = baseline - p.textSize * 0.34f
        p.isStrikeThruText = false
        when (type) {
            BlockType.BULLET -> { p.style = Paint.Style.FILL; p.color = look.accent; c.drawCircle(x + dir * 11 * d, cy, 2.8f * d, p) }
            BlockType.NUMBERED -> { p.style = Paint.Style.FILL; p.color = look.accent; val s = "$number."; c.drawText(s, if (dir > 0) x + (24 * d - p.measureText(s)).coerceAtLeast(0f) else x - 24 * d, baseline.toFloat(), p) }
            BlockType.CHECK -> {
                val r = 8.5f * d; val cx = x + dir * 11 * d
                p.strokeWidth = 1.8f * d; p.color = if (checked) look.accent else look.muted
                p.style = if (checked) Paint.Style.FILL_AND_STROKE else Paint.Style.STROKE
                c.drawRoundRect(cx - r, cy - r, cx + r, cy + r, 3.5f * d, 3.5f * d, p)
                if (checked) {
                    p.style = Paint.Style.STROKE; p.color = 0xFFFFFFFF.toInt().let { if (isLight(look.accent)) 0xFF10201A.toInt() else it }; p.strokeWidth = 2.2f * d
                    c.drawPath(Path().apply { moveTo(cx - 4.2f * d, cy + 0.2f * d); lineTo(cx - 1.2f * d, cy + 3.4f * d); lineTo(cx + 4.4f * d, cy - 3.4f * d) }, p)
                }
            }
            else -> {}
        }
        p.style = style; p.color = color; p.strokeWidth = width; p.isStrikeThruText = strike
    }

    private fun isLight(c: Int) = ((c shr 16 and 255) * 3 + (c shr 8 and 255) * 6 + (c and 255)) > 1500
}

/**
 * The body of a note. A plain EditText holds the text; [LineSpan] marks the kind of each line and the Note*
 * spans mark formatting. Line kinds are worked out again after every edit, because Android's own span rules
 * would carry a bullet to the wrong line when lines are split or joined.
 */
@SuppressLint("AppCompatCustomView", "ViewConstructor")
class RichEditText(context: Context) : EditText(context) {
    val look = LineLook(resources.displayMetrics.density)
    /** Called after every change made by the user. */
    var onEdited: () -> Unit = {}
    var onStatus: (EditorStatus) -> Unit = {}
    var onLimit: () -> Unit = {}

    private var ready = false
    private var internal = 0
    private var status = EditorStatus()
    /** Formatting chosen with the toolbar for the next typed character. */
    private var pending: Set<Inline>? = null

    private class Snapshot(val doc: RichDoc, val selection: Int)
    private val undo = ArrayDeque<Snapshot>()
    private val redo = ArrayDeque<Snapshot>()
    private var lastEdit = 0L

    init {
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT
        imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        background = null
        isFallbackLineSpacing = true
        setPadding(0, 0, 0, 0)
        setHorizontallyScrolling(false)
        filters = arrayOf(object : InputFilter.LengthFilter(RichDoc.MAX_CHARS) {
            override fun filter(s: CharSequence, st: Int, en: Int, d: Spanned, ds: Int, de: Int): CharSequence? =
                super.filter(s, st, en, d, ds, de).also { if (it != null && it.length < en - st) onLimit() }
        })
        addTextChangedListener(Watcher())
        ready = true
    }

    // --- Document in and out -----------------------------------------------------------------------------

    fun setDoc(doc: RichDoc, selection: Int = 0) {
        quietly {
            setText(build(doc), BufferType.EDITABLE)
            renumber()
        }
        setSelection(selection.coerceIn(0, length()))
        pending = null
        report()
    }

    /** Replaces the content because something else changed the note; earlier undo steps no longer apply. */
    fun reset(doc: RichDoc) { undo.clear(); redo.clear(); lastEdit = 0; setDoc(doc, selectionStart.coerceIn(0, doc.plainText.length)) }

    private fun build(doc: RichDoc): SpannableStringBuilder {
        // All text first: a span that is already there would grow over text appended after it.
        val sb = SpannableStringBuilder(doc.blocks.joinToString("\n") { it.text })
        var start = 0
        for (b in doc.blocks) {
            var s = start
            for (r in b.runs) {
                val e = s + r.text.length
                if (r.bold) style(sb, Inline.BOLD, s, e)
                if (r.italic) style(sb, Inline.ITALIC, s, e)
                if (r.underline) style(sb, Inline.UNDERLINE, s, e)
                s = e
            }
            if (b.type != BlockType.PARAGRAPH) sb.setSpan(LineSpan(b.type, b.checked, look), start, s, LINE)
            start = s + 1
        }
        return sb
    }

    fun toDoc(): RichDoc {
        val t = text ?: return RichDoc.EMPTY
        if (t.isEmpty() && lineSpan(t, 0, 0) == null) return RichDoc.EMPTY
        val blocks = ArrayList<Block>()
        forLines(t, 0, t.length) { s, e ->
            val runs = ArrayList<Run>()
            var p = s
            while (p < e) {
                val q = t.nextSpanTransition(p, e, CharacterStyle::class.java)
                val st = inlineAt(t, p, q)
                runs.add(Run(t.substring(p, q), Inline.BOLD in st, Inline.ITALIC in st, Inline.UNDERLINE in st))
                p = q
            }
            val l = lineSpan(t, s, e)
            blocks.add(Block(l?.type ?: BlockType.PARAGRAPH, l?.checked ?: false, runs))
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
    private fun lineSpan(t: Spanned, s: Int, e: Int): LineSpan? = t.getSpans(s, e, LineSpan::class.java).firstOrNull { t.getSpanStart(it) == s }

    private fun setLine(t: Editable, s: Int, e: Int, type: BlockType, checked: Boolean) {
        var ok = false
        for (x in t.getSpans(s, e, LineSpan::class.java)) {
            val xs = t.getSpanStart(x)
            if (xs < s) { if (t.getSpanEnd(x) >= s) t.setSpan(x, xs, (s - 1).coerceAtLeast(xs), LINE); continue }
            if (!ok && xs == s && x.type == type && x.checked == checked) { if (t.getSpanEnd(x) != e) t.setSpan(x, s, e, LINE); ok = true } else t.removeSpan(x)
        }
        if (!ok && type != BlockType.PARAGRAPH) t.setSpan(LineSpan(type, checked, look), s, e, LINE)
    }

    private fun renumber() {
        val t = text ?: return
        val l = t.getSpans(0, t.length, LineSpan::class.java).filter { it.type == BlockType.NUMBERED }.sortedBy { t.getSpanStart(it) }
        var prevEnd = -2; var n = 0
        for (x in l) {
            val s = t.getSpanStart(x)
            n = if (s == prevEnd + 1) n + 1 else 1
            prevEnd = t.getSpanEnd(x)
            if (x.number != n) { x.number = n; t.setSpan(x, s, prevEnd, LINE) }
        }
    }

    /** Applies [type] to all selected lines, or turns them back into normal text if they all have it. */
    fun toggleLine(type: BlockType) = edit {
        val t = text
        val a = selectionStart.coerceAtLeast(0); val b = selectionEnd.coerceAtLeast(a)
        var all = true
        forLines(t, a, b) { s, e -> if (lineSpan(t, s, e)?.type != type) all = false }
        forLines(t, a, b) { s, e -> setLine(t, s, e, if (all) BlockType.PARAGRAPH else type, false) }
    }

    fun toggleCheckAt(offset: Int): Boolean {
        val t = text
        val s = lineStart(t, offset); val e = lineEnd(t, offset)
        val l = lineSpan(t, s, e)?.takeIf { it.type == BlockType.CHECK } ?: return false
        edit { setLine(t, s, e, BlockType.CHECK, !l.checked) }
        return true
    }

    // --- Inline formatting -------------------------------------------------------------------------------

    private fun cls(i: Inline) = when (i) { Inline.BOLD -> NoteBold::class.java; Inline.ITALIC -> NoteItalic::class.java; Inline.UNDERLINE -> NoteUnderline::class.java }
    private fun style(t: Spannable, i: Inline, s: Int, e: Int) {
        if (e > s) t.setSpan(when (i) { Inline.BOLD -> NoteBold(); Inline.ITALIC -> NoteItalic(); Inline.UNDERLINE -> NoteUnderline() }, s, e, Spanned.SPAN_EXCLUSIVE_INCLUSIVE)
    }

    private fun inlineAt(t: Spanned, s: Int, e: Int): Set<Inline> = Inline.entries.filterTo(HashSet()) { i -> t.getSpans(s, e, cls(i)).any { t.getSpanStart(it) <= s && t.getSpanEnd(it) >= e && t.getSpanEnd(it) > t.getSpanStart(it) } }

    private fun clear(t: Editable, i: Inline, s: Int, e: Int) {
        for (x in t.getSpans(s, e, cls(i))) {
            val xs = t.getSpanStart(x); val xe = t.getSpanEnd(x)
            t.removeSpan(x)
            if (xs < s) style(t, i, xs, s)
            if (xe > e) style(t, i, e, xe)
        }
    }

    fun toggleInline(i: Inline) {
        val a = minOf(selectionStart, selectionEnd).coerceAtLeast(0); val b = maxOf(selectionStart, selectionEnd)
        if (a >= b) {
            val cur = pending ?: current()
            pending = if (i in cur) cur - i else cur + i
            report()
            return
        }
        edit {
            val t = text
            var all = true
            var p = a
            while (p < b) { val q = t.nextSpanTransition(p, b, cls(i)); if (t.substring(p, q).isNotBlank() && i !in inlineAt(t, p, q)) all = false; p = q }
            clear(t, i, a, b)
            if (!all) style(t, i, a, b)
        }
    }

    /** Formatting that the next typed character would get. */
    private fun current(): Set<Inline> {
        val t = text ?: return emptySet()
        val a = selectionStart.coerceAtLeast(0); val b = selectionEnd.coerceAtLeast(a)
        return when { b > a -> inlineAt(t, a, b); a > 0 && t[a - 1] != '\n' -> inlineAt(t, a - 1, a); else -> emptySet() }
    }

    // --- Following the user's edits ----------------------------------------------------------------------

    private inline fun quietly(f: () -> Unit) { internal++; try { f() } finally { internal-- } }

    private inline fun edit(f: () -> Unit) {
        remember(force = true)
        quietly(f)
        renumber()
        changed()
    }

    private fun changed() { redo.clear(); lastEdit = SystemClock.uptimeMillis(); report(); invalidate(); onEdited() }

    private fun remember(force: Boolean = false) {
        // Fast typing becomes one undo step instead of one per letter.
        if (!force && undo.isNotEmpty() && SystemClock.uptimeMillis() - lastEdit < 900) return
        undo.addLast(Snapshot(toDoc(), selectionStart.coerceAtLeast(0)))
        if (undo.size > 60) undo.removeFirst()
    }

    private inner class Watcher : TextWatcher {
        private var first: LineSpan? = null
        private var last: LineSpan? = null
        private var fromLineStart = false
        private var removedBreak = false
        private var style: Set<Inline> = emptySet()
        private var at = 0; private var added = 0; private var removed = 0

        override fun beforeTextChanged(s: CharSequence, start: Int, count: Int, after: Int) {
            if (internal > 0) return
            val t = s as Spanned
            remember()
            val ls = lineStart(t, start)
            first = lineSpan(t, ls, lineEnd(t, ls))
            fromLineStart = ls == start
            removedBreak = (start until start + count).any { t[it] == '\n' }
            val le = lineStart(t, start + count)
            last = if (removedBreak) lineSpan(t, le, lineEnd(t, le)) else first
            // A keyboard replaces the whole word while composing; the new letters keep the word's formatting.
            style = pending ?: if (count > 0) inlineAt(t, start, start + 1) else current()
        }

        override fun onTextChanged(s: CharSequence, start: Int, before: Int, count: Int) { if (internal == 0) { at = start; added = count; removed = before } }

        override fun afterTextChanged(t: Editable) {
            if (internal > 0 || !ready) return
            quietly {
                val end = at + added
                if (added > 0) {
                    // Foreign formatting (fonts, colours) from other apps is not part of a note.
                    t.getSpans(at, end, CharacterStyle::class.java).forEach { x -> if (x !is NoteBold && x !is NoteItalic && x !is NoteUnderline && x !is LineSpan && t.getSpanFlags(x) and Spanned.SPAN_COMPOSING == 0 && x !is android.text.style.SuggestionSpan) t.removeSpan(x) }
                    for (i in Inline.entries) { clear(t, i, at, end); if (i in style) style(t, i, at, end) }
                    pending = null
                }
                val f = first; val breaks = (at until end).count { t[it] == '\n' }
                when {
                    breaks == 0 -> {
                        // If whole lines were deleted, the text that moved up keeps its own kind.
                        val keep = if (removedBreak && fromLineStart) last else f
                        setLine(t, lineStart(t, at), lineEnd(t, at), keep?.type ?: BlockType.PARAGRAPH, keep?.checked ?: false)
                    }
                    added == 1 && removed == 0 && f != null && f.type.isList && fromLineStart && (at + 1 == t.length || t[at + 1] == '\n') -> {
                        // Enter on an empty item ends the list.
                        t.delete(at, at + 1)
                        setLine(t, at, lineEnd(t, at), BlockType.PARAGRAPH, false)
                    }
                    else -> {
                        var n = 0
                        forLines(t, at, end) { s, e ->
                            when {
                                // Enter in front of a heading pushes the heading down.
                                f?.type == BlockType.HEADING && fromLineStart && added == 1 -> { setLine(t, s, e, if (n == 0) BlockType.PARAGRAPH else f.type, false); n++ }
                                n++ == 0 -> setLine(t, s, e, f?.type ?: BlockType.PARAGRAPH, f?.checked ?: false && !(fromLineStart && s == e))
                                f?.type?.isList == true -> setLine(t, s, e, f.type, f.checked && fromLineStart && e > end && s == end)
                                else -> setLine(t, s, e, BlockType.PARAGRAPH, false)
                            }
                        }
                        if (removedBreak) { val s = lineStart(t, end); setLine(t, s, lineEnd(t, s), last?.type ?: BlockType.PARAGRAPH, last?.checked ?: false) }
                    }
                }
                autoFormat(t, end)
                if (breaks > 0 || removedBreak || f?.type == BlockType.NUMBERED) renumber()
            }
            changed()
        }

        /** Typing "- ", "1. " or "[] " at the start of a line begins a list. */
        private fun autoFormat(t: Editable, end: Int) {
            if (added != 1 || removed != 0 || first != null || t[end - 1] != ' ') return
            val s = lineStart(t, at)
            val type = when (t.substring(s, end)) { "- ", "* " -> BlockType.BULLET; "1. " -> BlockType.NUMBERED; "[] ", "[ ] " -> BlockType.CHECK; else -> return }
            t.delete(s, end)
            setLine(t, s, lineEnd(t, s), type, false)
        }
    }

    /** Backspace at the start of a list item first removes the marker. */
    private fun backspaceAtMarker(): Boolean {
        val a = selectionStart
        if (a < 0 || a != selectionEnd) return false
        val t = text
        if (lineStart(t, a) != a || lineSpan(t, a, lineEnd(t, a)) == null) return false
        edit { setLine(t, a, lineEnd(t, a), BlockType.PARAGRAPH, false) }
        return true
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
        if (event.isCtrlPressed) when (keyCode) {
            KeyEvent.KEYCODE_B -> { toggleInline(Inline.BOLD); return true }
            KeyEvent.KEYCODE_I -> { toggleInline(Inline.ITALIC); return true }
            KeyEvent.KEYCODE_U -> { toggleInline(Inline.UNDERLINE); return true }
            KeyEvent.KEYCODE_Z -> { if (event.isShiftPressed) redo() else undo(); return true }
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

    // --- Paste -------------------------------------------------------------------------------------------

    override fun onTextContextMenuItem(id: Int): Boolean {
        if (id == android.R.id.undo) { undo(); return true }
        if (id == android.R.id.redo) { redo(); return true }
        if (id != android.R.id.paste && id != android.R.id.pasteAsPlainText) return super.onTextContextMenuItem(id)
        val item = context.getSystemService(ClipboardManager::class.java)?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0) ?: return true
        val html = item.htmlText
        val plain = item.coerceToText(context)?.toString().orEmpty()
        insert(if (id == android.R.id.paste && html != null && SpannedCodec.hasFormatting(html)) SpannedCodec.fromHtml(html) else Markdown.parseShared(plain))
        return true
    }

    /** Inserts formatted text at the cursor. */
    fun insert(doc: RichDoc) {
        if (doc.blocks.isEmpty()) return
        val a = minOf(selectionStart, selectionEnd).coerceAtLeast(0); val b = maxOf(selectionStart, selectionEnd).coerceAtLeast(a)
        if (length() - (b - a) + doc.plainText.length > RichDoc.MAX_CHARS) { onLimit(); return }
        edit {
            val t = text
            val s0 = lineStart(t, a)
            val before = lineSpan(t, s0, lineEnd(t, s0))
            val keepFirst = a > s0 || before != null
            val plain = build(RichDoc(blocks = doc.blocks.map { it.copy(type = BlockType.PARAGRAPH, checked = false) }))
            t.replace(a, b, plain)
            var n = 0
            forLines(t, a, a + plain.length) { s, e ->
                val k = doc.blocks.getOrNull(n) ?: Block()
                if (n == 0 && keepFirst) setLine(t, s, e, before?.type ?: BlockType.PARAGRAPH, before?.checked ?: false) else setLine(t, s, e, k.type, k.checked)
                n++
            }
            setSelection(a + plain.length)
        }
    }

    // --- Touch, cursor and accessibility -------------------------------------------------------------------

    private var downX = 0f; private var downY = 0f

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.action == MotionEvent.ACTION_DOWN) { downX = e.x; downY = e.y }
        val slop = 12 * look.density
        if (e.action == MotionEvent.ACTION_UP && kotlin.math.abs(e.x - downX) < slop && kotlin.math.abs(e.y - downY) < slop && e.eventTime - e.downTime < 400) {
            val inMargin = if (layoutDirection == LAYOUT_DIRECTION_RTL) e.x > width - look.margin else e.x < look.margin
            val l = layout
            if (inMargin && l != null) {
                val y = (e.y - totalPaddingTop + scrollY).toInt()
                val line = l.getLineForVertical(y)
                if (y <= l.getLineBottom(line) && toggleCheckAt(l.getLineStart(line))) { cancelLongPress(); performClick(); return true }
            }
        }
        return super.onTouchEvent(e)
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
        if (ready && internal == 0) { pending = null; report() }
    }

    private fun report() {
        val t = text ?: return
        val s = lineStart(t, selectionStart.coerceIn(0, t.length))
        val n = EditorStatus(lineSpan(t, s, lineEnd(t, s))?.type ?: BlockType.PARAGRAPH, pending ?: current(), undo.isNotEmpty(), redo.isNotEmpty())
        if (n != status) { status = n; onStatus(n) }
    }

    private companion object { const val LINE = Spanned.SPAN_INCLUSIVE_INCLUSIVE }
}
