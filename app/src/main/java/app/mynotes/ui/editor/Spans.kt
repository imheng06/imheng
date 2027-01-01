package app.mynotes.ui.editor

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.text.Layout
import android.text.Spanned
import android.text.TextPaint
import android.text.style.AlignmentSpan
import android.text.style.ForegroundColorSpan
import android.text.style.LeadingMarginSpan
import android.text.style.LineBackgroundSpan
import android.text.style.LineHeightSpan
import android.text.style.MetricAffectingSpan
import android.text.style.ParagraphStyle
import android.text.style.ReplacementSpan
import android.text.style.UpdateAppearance
import app.mynotes.domain.Align
import app.mynotes.domain.Block
import app.mynotes.domain.BlockType
import app.mynotes.domain.Embed
import app.mynotes.domain.MathLine
import app.mynotes.domain.Run

/** Colours and sizes of the editor, shared by all its spans. */
class LineLook(val density: Float) {
    var accent = 0; var muted = 0; var error = 0; var line = 0; var mono = 0; var find = 0; var findNow = 0
    /** Index 0 is unused; the numbers in a note point into these lists. */
    var highlights = IntArray(6); var colors = IntArray(7)
    var width = 0
    /** Boxes to tick look like drops. */
    var glass = false
    val margin = (30 * density).toInt()
    val indent = (24 * density).toInt()
    val gutter = (20 * density).toInt()
}

/** Formatting of a stretch of text. Stretches never overlap. */
internal class InkSpan(val s: Run, private val look: LineLook) : MetricAffectingSpan() {
    override fun updateMeasureState(p: TextPaint) {
        val want = (if (s.bold) Typeface.BOLD else 0) or (if (s.italic) Typeface.ITALIC else 0)
        if (want == 0) return
        val old = p.typeface ?: Typeface.DEFAULT
        val tf = Typeface.create(old, old.style or want)
        val fake = want and tf.style.inv()
        if (fake and Typeface.BOLD != 0) p.isFakeBoldText = true
        if (fake and Typeface.ITALIC != 0) p.textSkewX = -0.25f
        p.typeface = tf
    }
    override fun updateDrawState(p: TextPaint) {
        updateMeasureState(p)
        if (s.color > 0) p.color = look.colors[s.color.coerceIn(0, 6)]
        if (s.link != null) { p.color = look.accent; p.isUnderlineText = true }
        if (s.underline) p.isUnderlineText = true
        if (s.strike) p.isStrikeThruText = true
        if (s.highlight > 0) p.bgColor = look.highlights[s.highlight.coerceIn(0, 5)]
    }
}

/** Makes one line a heading, list item and so on. It covers the line without its line break. */
internal class LineSpan(val k: Block, private val look: LineLook) : MetricAffectingSpan(), LeadingMarginSpan, AlignmentSpan, LineBackgroundSpan, ParagraphStyle {
    val type get() = k.type
    val checked get() = k.checked
    val isObject get() = !type.hasText
    var number = 1

    override fun updateMeasureState(p: TextPaint) {
        when (type) {
            BlockType.TITLE -> { p.textSize *= 1.5f; p.isFakeBoldText = true }
            BlockType.HEADING -> { p.textSize *= 1.27f; p.isFakeBoldText = true }
            BlockType.SUBHEADING -> { p.textSize *= 1.1f; p.isFakeBoldText = true }
            BlockType.MONO -> { p.typeface = Typeface.create(Typeface.MONOSPACE, p.typeface?.style ?: 0); p.textSize *= 0.9f }
            else -> {}
        }
    }
    override fun updateDrawState(p: TextPaint) {
        updateMeasureState(p)
        if (checked) { p.color = look.muted; p.isStrikeThruText = true }
        if (type == BlockType.QUOTE) p.color = look.muted
    }

    override fun getAlignment(): Layout.Alignment = when (k.align) { Align.START -> Layout.Alignment.ALIGN_NORMAL; Align.CENTER -> Layout.Alignment.ALIGN_CENTER; Align.END -> Layout.Alignment.ALIGN_OPPOSITE }

    override fun getLeadingMargin(first: Boolean) = if (isObject) 0 else k.indent * look.indent + when { type.isList -> look.margin; type == BlockType.QUOTE -> (14 * look.density).toInt(); type == BlockType.MONO -> (10 * look.density).toInt(); else -> 0 }

    override fun drawBackground(c: Canvas, p: Paint, left: Int, right: Int, top: Int, baseline: Int, bottom: Int, text: CharSequence, start: Int, end: Int, lineNumber: Int) {
        if (type != BlockType.MONO || bottom <= top) return
        val col = p.color; val st = p.style
        p.color = look.mono; p.style = Paint.Style.FILL
        c.drawRect(left + k.indent * look.indent.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat(), p)
        p.color = col; p.style = st
    }

    override fun drawLeadingMargin(c: Canvas, p: Paint, x: Int, dir: Int, top: Int, baseline: Int, bottom: Int, text: CharSequence, start: Int, end: Int, first: Boolean, layout: Layout?) {
        if (bottom <= top) return
        val d = look.density
        val style = p.style; val color = p.color; val width = p.strokeWidth; val strike = p.isStrikeThruText; val face = p.typeface; val skew = p.textSkewX
        val x0 = x + dir * k.indent * look.indent
        p.isStrikeThruText = false; p.textSkewX = 0f
        if (type == BlockType.QUOTE) {
            p.style = Paint.Style.FILL; p.color = look.accent
            c.drawRect(minOf(x0.toFloat(), x0 + dir * 3 * d), top.toFloat(), maxOf(x0.toFloat(), x0 + dir * 3 * d), bottom.toFloat(), p)
        }
        if (type.isList && (text as Spanned).getSpanStart(this) == start) {
            // Centre on the letters, not on the line: Khmer lines are tall and uneven.
            val cy = baseline - p.textSize * 0.34f
            val cx = x0 + dir * 11 * d
            p.color = look.accent
            when (type) {
                BlockType.BULLET -> when (k.indent % 3) {
                    1 -> { p.style = Paint.Style.STROKE; p.strokeWidth = 1.4f * d; c.drawCircle(cx, cy, 2.7f * d, p) }
                    2 -> { p.style = Paint.Style.FILL; c.drawRect(cx - 2.4f * d, cy - 2.4f * d, cx + 2.4f * d, cy + 2.4f * d, p) }
                    else -> { p.style = Paint.Style.FILL; c.drawCircle(cx, cy, 2.8f * d, p) }
                }
                BlockType.DASH -> { p.style = Paint.Style.STROKE; p.strokeWidth = 1.8f * d; c.drawLine(cx - 5 * d, cy, cx + 5 * d, cy, p) }
                BlockType.NUMBERED -> { p.style = Paint.Style.FILL; val s = "$number."; c.drawText(s, if (dir > 0) x0 + (24 * d - p.measureText(s)).coerceAtLeast(0f) else x0 - 24 * d, baseline.toFloat(), p) }
                else -> {
                    val r = 9.5f * d
                    if (look.glass) drop(c, p, cx, cy, d) else {
                    p.strokeWidth = 1.6f * d; p.color = if (checked) look.accent else look.muted
                    p.style = if (checked) Paint.Style.FILL_AND_STROKE else Paint.Style.STROKE
                    c.drawCircle(cx, cy, r, p)
                    if (checked) {
                        p.style = Paint.Style.STROKE; p.color = if (light(look.accent)) 0xFF1B1B1D.toInt() else 0xFFFFFFFF.toInt(); p.strokeWidth = 2.1f * d
                        c.drawPath(Path().apply { moveTo(cx - 4.2f * d, cy + 0.2f * d); lineTo(cx - 1.2f * d, cy + 3.4f * d); lineTo(cx + 4.4f * d, cy - 3.4f * d) }, p)
                    } }
                }
            }
        }
        p.style = style; p.color = color; p.strokeWidth = width; p.isStrikeThruText = strike; p.typeface = face; p.textSkewX = skew
    }

    private fun drop(c: Canvas, p: Paint, cx: Float, cy: Float, d: Float) {
        val r = 10 * d; val round = 7 * d; val dark = light(look.accent)
        p.style = Paint.Style.FILL; p.color = if (dark) 0x30FFFFFF else 0x8CFFFFFF.toInt(); c.drawRoundRect(cx - r, cy - r, cx + r, cy + r, round, round, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = d; p.color = if (dark) 0x80FFFFFF.toInt() else 0x59000000; c.drawRoundRect(cx - r, cy - r, cx + r, cy + r, round, round, p)
        p.strokeWidth = 1.3f * d; p.color = if (dark) 0x4DFFFFFF else -1; val i = r - 1.3f * d; c.drawRoundRect(cx - i, cy - i, cx + i, cy + i, round - d, round - d, p)
        if (!checked) return
        p.color = look.accent; p.strokeWidth = 2.2f * d; val cap = p.strokeCap; p.strokeCap = Paint.Cap.ROUND
        c.drawPath(Path().apply { moveTo(cx - 4.4f * d, cy + 0.3f * d); lineTo(cx - 1.3f * d, cy + 3.5f * d); lineTo(cx + 4.8f * d, cy - 3.5f * d) }, p); p.strokeCap = cap
    }

    private fun light(c: Int) = ((c shr 16 and 255) * 3 + (c shr 8 and 255) * 6 + (c and 255)) > 1500
}

/** Keeps room in the text for a view that lies on top of it, or draws a divider. */
internal class ObjectSpan(val embed: Embed?, private val look: LineLook) : ReplacementSpan() {
    var height = (28 * look.density).toInt()
    var hidden = false
    override fun getSize(p: Paint, t: CharSequence?, s: Int, e: Int, fm: Paint.FontMetricsInt?): Int {
        if (fm != null) { val h = if (hidden) 0 else height; fm.ascent = -h; fm.top = -h; fm.descent = 0; fm.bottom = 0; fm.leading = 0 }
        return if (hidden) 0 else (look.width - 1).coerceAtLeast(1)
    }
    override fun draw(c: Canvas, t: CharSequence?, s: Int, e: Int, x: Float, top: Int, y: Int, bottom: Int, p: Paint) {
        if (embed != null || hidden) return
        val col = p.color; val w = p.strokeWidth; val cy = (top + bottom) / 2f
        p.color = look.line; p.strokeWidth = 1.2f * look.density
        c.drawLine(x, cy, x + look.width, cy, p)
        p.color = col; p.strokeWidth = w
    }
}

/** Folds a line away: no height and nothing drawn. Lies over the line including its line break. */
internal class HiddenLine : LineHeightSpan, ParagraphStyle, android.text.style.UpdateLayout {
    override fun chooseHeight(t: CharSequence, s: Int, e: Int, spanstartv: Int, lineHeight: Int, fm: Paint.FontMetricsInt) { fm.ascent = 0; fm.descent = 0; fm.top = 0; fm.bottom = 0; fm.leading = 0 }
}
internal class HiddenText : ReplacementSpan() {
    override fun getSize(p: Paint, t: CharSequence?, s: Int, e: Int, fm: Paint.FontMetricsInt?): Int { if (fm != null) { fm.ascent = 0; fm.descent = 0; fm.top = 0; fm.bottom = 0 }; return 0 }
    override fun draw(c: Canvas, t: CharSequence?, s: Int, e: Int, x: Float, top: Int, y: Int, bottom: Int, p: Paint) = Unit
}

// Marks that belong to the screen, not to the note.
internal class TagSpan(color: Int) : ForegroundColorSpan(color)
internal class FindSpan(private val look: LineLook, val now: Boolean) : android.text.style.CharacterStyle(), UpdateAppearance { override fun updateDrawState(p: TextPaint) { p.bgColor = if (now) look.findNow else look.find } }
internal class MathSpan(val m: MathLine)
