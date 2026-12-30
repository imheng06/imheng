package app.mynotes.ui.ink

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import app.mynotes.domain.Box
import app.mynotes.domain.Ink
import app.mynotes.domain.Mark
import app.mynotes.domain.Stroke
import app.mynotes.domain.Tool
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

enum class InkMode { DRAW, ERASE, LASSO }

/**
 * The sheet one draws on. One finger or a pen draws, two fingers move and zoom.
 * Finished marks are kept in a picture of the visible part, so that a new line costs the same on a full sheet.
 */
@SuppressLint("ViewConstructor")
class InkView(context: Context) : View(context) {
    var mode = InkMode.DRAW; set(v) { field = v; if (v != InkMode.LASSO) select(emptySet()) }
    var tool = Tool.PEN; var color = 0; var size = 5f; var alphaValue = 1f
    /** Rubs out whole lines instead of parts. */
    var eraseWhole = false; var eraseSize = 26f
    var auto = 0xFF1B1C1E.toInt(); var sheet = -1; var accent = 0xFF3366CC.toInt(); var dark = false
    var onChange: () -> Unit = {}
    var onSelect: (Int) -> Unit = {}
    /** A page of a PDF or a picture below the ink. The sheet then has its shape. */
    var under: Bitmap? = null; set(v) { field = v; stale() }
    var ruler = false; set(v) { field = v; if (v) { val p = toSheet(width / 2f, height / 2f); rx = p[0]; ry = p[1] }; invalidate() }

    internal var doc = Ink(); private set
    private val undo = ArrayDeque<Ink>(); private val redo = ArrayDeque<Ink>()
    val canUndo get() = undo.isNotEmpty(); val canRedo get() = redo.isNotEmpty()
    var selection = emptySet<Int>(); private set

    private var zoom = 1f; private var px = 0f; private var py = 0f
    private val scale get() = width / Ink.WIDTH * zoom
    private var layer: Bitmap? = null; private var dirty = true
    /** Where the picture was made, to move it along while fingers are zooming. */
    private var lz = 1f; private var lx = 0f; private var ly = 0f
    private var rx = 500f; private var ry = 400f; private var ra = 0f

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val density = resources.displayMetrics.density

    init { isFocusable = true }

    fun show(i: Ink) { doc = i; undo.clear(); redo.clear(); selection = emptySet(); zoom = 1f; px = 0f; py = 0f; stale() }
    fun content() = doc
    fun setPaper(p: Int) = change(doc.copy(paper = p))
    private fun stale() { dirty = true; invalidate() }

    private fun change(i: Ink) { if (i == doc) return; undo.addLast(doc); while (undo.size > 100) undo.removeFirst(); redo.clear(); doc = i; stale(); onChange() }
    fun undo() { val i = undo.removeLastOrNull() ?: return; redo.addLast(doc); doc = i; select(emptySet()); stale(); onChange() }
    fun redo() { val i = redo.removeLastOrNull() ?: return; undo.addLast(doc); doc = i; select(emptySet()); stale(); onChange() }

    // --- Selection ---------------------------------------------------------------------------------------

    private fun select(s: Set<Int>) { if (s == selection) return; selection = s; drag = null; onSelect(s.size); stale() }
    private fun bounds(): Box? = selection.map { doc.marks[it].bounds }.reduceOrNull { a, b -> a + b }?.grow(10f)
    fun deleteSelection() { val s = selection; val m = doc.marks.filterIndexed { i, _ -> i !in s }; select(emptySet()); change(doc.copy(marks = m)) }
    fun duplicateSelection() { val add = selection.sorted().map { doc.marks[it].moved(1f, 40f, 40f) }; val n = doc.marks.size; change(doc.copy(marks = doc.marks + add)); select((n until n + add.size).toSet()) }
    fun colorSelection(c: Int) { val s = selection; change(doc.copy(marks = doc.marks.mapIndexed { i, m -> if (i !in s) m else when (m) { is Stroke -> m.with(color = c); is app.mynotes.domain.Label -> m.copy(color = c); else -> m } })) }
    fun selectAll() { mode = InkMode.LASSO; select(doc.marks.indices.toSet()) }
    /** Puts marks in the middle of what is visible and selects them, ready to be moved. */
    fun insert(marks: List<Mark>) {
        val b = marks.map { it.bounds }.reduceOrNull { a, c -> a + c } ?: return
        val c = toSheet(width / 2f, height / 2f); val n = doc.marks.size
        mode = InkMode.LASSO
        change(doc.copy(marks = doc.marks + marks.map { it.moved(1f, c[0] - (b.l + b.r) / 2, c[1] - (b.t + b.b) / 2) })); select((n until n + marks.size).toSet())
    }
    fun clear() { select(emptySet()); change(doc.copy(marks = emptyList())) }

    // --- Drawing -----------------------------------------------------------------------------------------

    private fun toSheet(x: Float, y: Float) = floatArrayOf((x - px) / scale, (y - py) / scale)
    /** Keeps the sheet in view: centred if smaller than the screen, otherwise without empty space at the edges. */
    private fun fit() {
        val w = Ink.WIDTH * scale; val h = doc.height * scale
        px = if (w <= width) (width - w) / 2 else px.coerceIn(width - w, 0f)
        py = if (h <= height) 0f else py.coerceIn(height - h, 0f)
    }

    private fun paintSheet(c: Canvas) {
        c.save(); c.translate(px, py); c.scale(scale, scale)
        paint.style = Paint.Style.FILL; paint.color = sheet; c.drawRect(0f, 0f, Ink.WIDTH, doc.height, paint)
        c.clipRect(0f, 0f, Ink.WIDTH, doc.height)
        val b = under; if (b != null) { paint.alpha = 255; c.drawBitmap(b, null, RectF(0f, 0f, Ink.WIDTH, doc.height), paint) } else InkRenderer.paper(c, doc.paper, doc.height, if (dark) 0x33FFFFFF else 0x22000000)
        val r = InkRenderer(auto); val view = Box(-px / scale, -py / scale, (width - px) / scale, (height - py) / scale)
        doc.marks.forEachIndexed { i, m -> if (drag == null || i !in selection) { val k = m.bounds; if (k.r >= view.l && k.l <= view.r && k.b >= view.t && k.t <= view.b) r.draw(c, m) } }
        c.restore()
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { layer = null; if (ow > 0) { px *= w.toFloat() / ow; py *= w.toFloat() / ow }; stale() }

    override fun onDraw(c: Canvas) {
        if (width == 0) return
        fit()
        val l = layer ?: Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { layer = it; dirty = true }
        if (dirty && !moving) { l.eraseColor(0); paintSheet(Canvas(l)); lz = zoom; lx = px; ly = py; dirty = false }
        val m = Matrix(); val k = zoom / lz; m.setScale(k, k); m.postTranslate(px - lx * k, py - ly * k)
        paint.alpha = 255; c.drawBitmap(l, m, paint)
        c.save(); c.translate(px, py); c.scale(scale, scale); c.clipRect(0f, 0f, Ink.WIDTH, doc.height)
        current?.let { InkRenderer(auto).draw(c, it) }
        drag?.let { d -> val r = InkRenderer(auto); selection.forEach { r.draw(c, doc.marks[it].moved(d.s, d.dx, d.dy)) } }
        val th = 1.6f * density / scale
        paint.style = Paint.Style.STROKE; paint.strokeWidth = th; paint.color = accent
        loop?.let { p -> paint.pathEffect = DashPathEffect(floatArrayOf(6 * th, 4 * th), 0f); c.drawPath(p, paint) }
        bounds()?.let { b -> val d = drag; val x = if (d == null) b else Box(b.l * d.s + d.dx, b.t * d.s + d.dy, b.r * d.s + d.dx, b.b * d.s + d.dy)
            paint.pathEffect = DashPathEffect(floatArrayOf(6 * th, 4 * th), 0f); c.drawRect(x.l, x.t, x.r, x.b, paint)
            paint.pathEffect = null; paint.style = Paint.Style.FILL; c.drawCircle(x.r, x.b, HANDLE * density / scale / 2.2f, paint) }
        paint.pathEffect = null; paint.style = Paint.Style.STROKE
        rub?.let { paint.color = if (dark) -1 else 0xFF777777.toInt(); c.drawCircle(it[0], it[1], eraseSize, paint) }
        if (ruler) { c.save(); c.rotate(Math.toDegrees(ra.toDouble()).toFloat(), rx, ry); paint.style = Paint.Style.FILL; paint.color = if (dark) 0x66AAB4C0 else 0x55808C9A; c.drawRect(rx - 900, ry - RULER, rx + 900, ry + RULER, paint)
            paint.color = if (dark) 0xBBFFFFFF.toInt() else 0x99000000.toInt(); paint.strokeWidth = 1.2f; var x = -880f; var n = 0; while (x < 880) { val h = if (n % 5 == 0) 22f else 12f; c.drawLine(rx + x, ry - RULER, rx + x, ry - RULER + h, paint); c.drawLine(rx + x, ry + RULER, rx + x, ry + RULER - h, paint); x += 20; n++ }; c.restore() }
        c.restore()
    }

    // --- Fingers and pen ---------------------------------------------------------------------------------

    private class Move(val s: Float, val dx: Float, val dy: Float)
    private var current: Stroke? = null; private var pts = FloatArray(0); private var n = 0
    private var loop: Path? = null; private val loopPts = ArrayList<Float>(); private var rub: FloatArray? = null
    private var drag: Move? = null; private var resizing = false; private var sx = 0f; private var sy = 0f
    private var moving = false; private var two = false; private var before: Ink? = null; private var stylus = false
    private var fx = 0f; private var fy = 0f; private var fd = 1f; private var fa = 0f; private var movesRuler = false
    private var speed = 0f; private var straight = false; private var edge = 0
    private val hold = Runnable { if (current != null && n > 8 && tool != Tool.PENCIL) { straight = true; performHapticFeedback(HapticFeedbackConstants.GESTURE_END); line() } }

    private fun add(x: Float, y: Float, p: Float) { if (n * 3 + 3 > pts.size) pts = pts.copyOf(maxOf(300, pts.size * 2)); pts[n * 3] = x; pts[n * 3 + 1] = y; pts[n * 3 + 2] = p; n++ }
    private fun stroke() = Stroke(tool, color, size, alphaValue, pts.copyOf(n * 3))
    /** The stroke as a straight line between its ends. */
    private fun line() { val a = pts.copyOf(3); val b = pts.copyOfRange(n * 3 - 3, n * 3); a[2] = 0.5f; b[2] = 0.5f; pts = a + b; n = 2; current = stroke(); invalidate() }

    private fun onRuler(x: Float, y: Float): FloatArray { val c = cos(ra); val s = sin(ra); val dx = x - rx; val dy = y - ry; return floatArrayOf(dx * c + dy * s, -dx * s + dy * c) }
    /** Moves a point onto the edge of the ruler that the stroke started at. */
    private fun snap(p: FloatArray): FloatArray { if (edge == 0) return p; val q = onRuler(p[0], p[1]); val c = cos(ra); val s = sin(ra); val v = edge * (RULER + size / 2); return floatArrayOf(rx + q[0] * c - v * s, ry + q[0] * s + v * c) }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val pen = e.getToolType(0).let { it == MotionEvent.TOOL_TYPE_STYLUS || it == MotionEvent.TOOL_TYPE_ERASER }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                two = false; stylus = pen; val p = toSheet(e.x, e.y); before = doc
                val m = if (e.getToolType(0) == MotionEvent.TOOL_TYPE_ERASER || pen && e.buttonState and MotionEvent.BUTTON_STYLUS_PRIMARY != 0) InkMode.ERASE else mode
                when (m) {
                    InkMode.DRAW -> { n = 0; straight = false; speed = 0f; edge = 0
                        if (ruler) { val q = onRuler(p[0], p[1]); val d = abs(q[1]); if (abs(d - RULER) < 40 || d < RULER) edge = if (q[1] < 0) -1 else 1 }
                        val s = snap(p); add(s[0], s[1], if (pen) e.pressure else 0.5f); sx = e.x; sy = e.y; current = stroke() }
                    InkMode.ERASE -> { rub = p; erase(p) }
                    InkMode.LASSO -> { val b = bounds(); val r = HANDLE * density / scale; sx = p[0]; sy = p[1]
                        if (b != null && hypot(p[0] - b.r, p[1] - b.b) < r) { resizing = true; drag = Move(1f, 0f, 0f); dirty = true }
                        else if (b != null && b.has(p[0], p[1])) { resizing = false; drag = Move(1f, 0f, 0f); dirty = true }
                        else { select(emptySet()); loopPts.clear(); loopPts.add(p[0]); loopPts.add(p[1]); loop = Path().apply { moveTo(p[0], p[1]) } } }
                }
                invalidate()
            }
            MotionEvent.ACTION_POINTER_DOWN -> if (!stylus && e.pointerCount == 2) {
                // A second finger means moving the sheet: forget what the first one began.
                removeCallbacks(hold); current = null; loop = null; rub = null; drag = null
                before?.let { if (it !== doc) { doc = it; stale() } }
                two = true; moving = true; fingers(e); movesRuler = ruler && toSheet(fx, fy).let { abs(onRuler(it[0], it[1])[1]) < RULER * 2.2f }; invalidate()
            }
            MotionEvent.ACTION_MOVE -> when {
                two && e.pointerCount >= 2 -> {
                    val ox = fx; val oy = fy; val od = fd; val oa = fa; fingers(e)
                    if (movesRuler) { rx += (fx - ox) / scale; ry += (fy - oy) / scale; ra += (fa - oa).let { if (it > 3) it - 6.2832f else if (it < -3) it + 6.2832f else it } }
                    else { val z = (zoom * fd / od).coerceIn(1f, 8f); val k = z / zoom; px = fx - (ox - px) * k; py = fy - (oy - py) * k; zoom = z; dirty = true }
                    invalidate()
                }
                two -> {}
                else -> follow(e, pen)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { // A quick stroke ends where the finger leaves, which can be far from the last movement.
                if (e.actionMasked == MotionEvent.ACTION_UP && !two) follow(e, pen)
                removeCallbacks(hold); finish(e.actionMasked == MotionEvent.ACTION_CANCEL); if (e.actionMasked == MotionEvent.ACTION_UP) performClick() }
        }
        return true
    }

    /** What the finger or pen does now, up to its newest position. */
    private fun follow(e: MotionEvent, pen: Boolean) {
        when {
            current != null -> {
                for (h in 0 until e.historySize) point(e.getHistoricalX(h), e.getHistoricalY(h), e.getHistoricalPressure(h), pen); point(e.x, e.y, e.pressure, pen)
                if (hypot(e.x - sx, e.y - sy) > 9 * density) { sx = e.x; sy = e.y; removeCallbacks(hold); if (!straight && edge == 0) postDelayed(hold, 650) }
                current = stroke(); invalidate()
            }
            rub != null -> { for (h in 0 until e.historySize) erase(toSheet(e.getHistoricalX(h), e.getHistoricalY(h))); rub = toSheet(e.x, e.y).also(::erase); invalidate() }
            drag != null -> { val p = toSheet(e.x, e.y); val b = bounds()!!
                drag = if (resizing) { val s = (hypot(p[0] - b.l, p[1] - b.t) / hypot(b.w, b.h)).coerceIn(0.1f, 10f); Move(s, b.l - b.l * s, b.t - b.t * s) } else Move(1f, p[0] - sx, p[1] - sy); invalidate() }
            loop != null -> { val p = toSheet(e.x, e.y); loopPts.add(p[0]); loopPts.add(p[1]); loop!!.lineTo(p[0], p[1]); invalidate() }
        }
    }

    override fun performClick(): Boolean { super.performClick(); return true }

    private fun fingers(e: MotionEvent) { fx = (e.getX(0) + e.getX(1)) / 2; fy = (e.getY(0) + e.getY(1)) / 2; val dx = e.getX(1) - e.getX(0); val dy = e.getY(1) - e.getY(0); fd = hypot(dx, dy).coerceAtLeast(1f); fa = atan2(dy, dx) }

    private fun point(x: Float, y: Float, pressure: Float, pen: Boolean) {
        val p = snap(toSheet(x, y))
        if (straight) { pts[3] = p[0]; pts[4] = p[1]; return }
        val d = hypot(p[0] - pts[n * 3 - 3], p[1] - pts[n * 3 - 2]); if (d < 1.2f / zoom) return
        // Fingers have no real pressure; a quick line is thinner, like ink that has less time to flow.
        speed = speed * 0.75f + d * 0.25f
        add(p[0], p[1], if (pen) pressure else (0.62f - speed / 160f).coerceIn(0.32f, 0.62f))
    }

    private fun erase(p: FloatArray) {
        var hit = false; val out = ArrayList<Mark>(doc.marks.size)
        for (m in doc.marks) { val left = if (m is Stroke) m.erase(p[0], p[1], eraseSize) else if (eraseWhole && m.bounds.has(p[0], p[1])) emptyList() else null; if (left == null) out.add(m) else { hit = true; if (!eraseWhole) out.addAll(left) } }
        if (hit) { doc = doc.copy(marks = out); stale() }
    }

    private fun finish(cancelled: Boolean) {
        val old = before; before = null
        if (two) { two = false; moving = false; stale(); return }
        val s = current; val d = drag
        when {
            cancelled -> { if (old != null) doc = old }
            s != null -> { val m = stroke(); change(grown(doc.copy(marks = doc.marks + m), m.bounds)) }
            rub != null -> if (old != null && old !== doc) { val now = doc; doc = old; change(now) }
            d != null -> { drag = null; if (d.s != 1f || abs(d.dx) + abs(d.dy) > 1) change(doc.copy(marks = doc.marks.mapIndexed { i, m -> if (i in selection) m.moved(d.s, d.dx, d.dy) else m })) }
            loop != null -> select(if (loopPts.size < 12) doc.marks.indices.filter { doc.marks[it].bounds.grow(12f).has(loopPts[0], loopPts[1]) }.takeLast(1).toSet() else Ink.inside(doc.marks, loopPts.toFloatArray()).toSet())
        }
        current = null; rub = null; loop = null; drag = null; stale()
    }

    /** A drawing gets longer when one writes near its lower edge. */
    private fun grown(i: Ink, b: Box) = if (under == null && b.b > i.height - 120 && i.height < 20_000) i.copy(height = i.height + 700) else i

    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); removeCallbacks(hold); layer = null }

    private companion object { const val HANDLE = 26f; const val RULER = 46f }
}
