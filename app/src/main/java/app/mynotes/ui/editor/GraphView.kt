package app.mynotes.ui.editor

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import app.mynotes.domain.NoteMath
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

/** Draws equations. Two fingers zoom, a sideways drag moves the picture. */
@SuppressLint("ViewConstructor")
class GraphView(context: Context) : View(context) {
    private var fs: List<Pair<String, ((Double) -> Double)?>> = emptyList()
    var axis = 0; var text = 0; var colors = IntArray(0); var page = 0
    private var cx = 0.0; private var cy = 0.0; private var span = 20.0
    private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val path = Path(); private val d = resources.displayMetrics.density

    fun show(equations: List<String>, lines: List<String>) {
        fs = equations.map { it to NoteMath.graph(it, lines) }
        contentDescription = equations.joinToString(", "); invalidate()
    }
    val broken get() = fs.filter { it.second == null }.map { it.first }
    fun color(i: Int) = colors.getOrElse(1 + (i + 3) % 5) { text }

    private fun nice(x: Double): Double { val e = 10.0.pow(floor(log10(x))); val f = x / e; return (if (f < 1.5) 1.0 else if (f < 3.5) 2.0 else if (f < 7.5) 5.0 else 10.0) * e }

    override fun onDraw(c: Canvas) {
        c.drawColor(page)
        val u = width / span; val step = nice(span / 7)
        fun sx(x: Double) = (width / 2 + (x - cx) * u).toFloat()
        fun sy(y: Double) = (height / 2 - (y - cy) * u).toFloat()
        val h = height / u
        p.textSize = 11 * d
        var x = ceil((cx - span / 2) / step) * step
        while (x < cx + span / 2) { line(c, sx(x), 0f, sx(x), height.toFloat(), abs(x) < step / 2); if (abs(x) > step / 2) label(c, x, sx(x), sy(0.0).coerceIn(0f, height - 16 * d) + 12 * d, true); x += step }
        var y = ceil((cy - h / 2) / step) * step
        while (y < cy + h / 2) { line(c, 0f, sy(y), width.toFloat(), sy(y), abs(y) < step / 2); if (abs(y) > step / 2) label(c, y, sx(0.0).coerceIn(4 * d, width - 40 * d) + 4 * d, sy(y) - 2 * d, false); y += step }
        fs.forEachIndexed { i, (_, f) ->
            if (f == null) return@forEachIndexed
            path.rewind(); var on = false; var last = 0f
            var px = 0f
            while (px <= width) {
                val v = f((px - width / 2) / u + cx); val q = if (v.isFinite()) sy(v) else Float.NaN
                // A jump across the whole picture is a pole, not a line.
                if (q.isNaN() || abs(q) > 50f * height || on && abs(q - last) > 3f * height) on = false
                else { if (on) path.lineTo(px, q) else path.moveTo(px, q); on = true; last = q }
                px += d
            }
            p.style = Paint.Style.STROKE; p.strokeWidth = 2.4f * d; p.strokeJoin = Paint.Join.ROUND; p.color = color(i)
            c.drawPath(path, p)
        }
        p.style = Paint.Style.FILL
    }

    private fun line(c: Canvas, x0: Float, y0: Float, x1: Float, y1: Float, main: Boolean) { p.color = if (main) text else axis; p.strokeWidth = if (main) 1.2f * d else 0.6f * d; p.alpha = if (main) 180 else 255; c.drawLine(x0, y0, x1, y1, p); p.alpha = 255 }
    private fun label(c: Canvas, v: Double, x: Float, y: Float, center: Boolean) { p.color = text; p.alpha = 170; val s = NoteMath.format(Math.round(v * 1e9) / 1e9); c.drawText(s, if (center) x - p.measureText(s) / 2 else x, y, p); p.alpha = 255 }

    private val zoom = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(g: ScaleGestureDetector): Boolean { span = (span / g.scaleFactor).coerceIn(0.01, 1e6); invalidate(); return true }
    })
    private val move = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onScroll(a: MotionEvent?, b: MotionEvent, dx: Float, dy: Float): Boolean {
            if (abs(dx) > abs(dy) || b.pointerCount > 1) parent.requestDisallowInterceptTouchEvent(true)
            val u = width / span; cx += dx / u; cy -= dy / u; invalidate(); return true
        }
        override fun onDoubleTap(e: MotionEvent): Boolean { cx = 0.0; cy = 0.0; span = 20.0; invalidate(); return true }
        override fun onLongPress(e: MotionEvent) { performLongClick() }
    })
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean { if (e.pointerCount > 1) parent.requestDisallowInterceptTouchEvent(true); zoom.onTouchEvent(e); if (!zoom.isInProgress) move.onTouchEvent(e); return true }
}
