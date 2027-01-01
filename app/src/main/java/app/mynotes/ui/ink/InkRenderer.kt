package app.mynotes.ui.ink

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.util.Base64
import android.util.LruCache
import app.mynotes.domain.Ink
import app.mynotes.domain.Label
import app.mynotes.domain.Mark
import app.mynotes.domain.Picture
import app.mynotes.domain.Stroke
import app.mynotes.domain.Tool

/** Draws marks onto any canvas whose units are those of [Ink]. */
class InkRenderer(private val auto: Int, private val face: Typeface? = null) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.ROUND }
    private val path = Path()

    fun draw(c: Canvas, marks: List<Mark>) = marks.forEach { draw(c, it) }

    fun draw(c: Canvas, m: Mark) {
        when (m) {
            is Stroke -> stroke(c, m)
            is Picture -> picture(m)?.let { p.alpha = 255; p.isFilterBitmap = true; c.drawBitmap(it, null, RectF(m.x, m.y, m.x + m.w, m.y + m.h), p) }
            is Label -> { p.style = Paint.Style.FILL; p.color = color(m.color); p.textSize = m.size; p.typeface = face; m.text.lines().forEachIndexed { i, s -> c.drawText(s, m.x, m.y + m.size * (1.05f + 1.4f * i), p) } }
        }
    }

    private fun color(c: Int) = if (c == 0) auto else c

    private fun stroke(c: Canvas, s: Stroke) {
        val n = s.count; if (n == 0) return
        val a = s.pts
        p.style = Paint.Style.STROKE; p.shader = null; p.color = color(s.color); p.alpha = (255 * s.alpha * if (s.tool == Tool.HIGHLIGHTER) 0.38f else 1f).toInt(); p.strokeCap = if (s.tool == Tool.HIGHLIGHTER) Paint.Cap.SQUARE else Paint.Cap.ROUND
        if (s.tool == Tool.PENCIL) p.shader = grain(p.color)
        if (n == 1) { p.style = Paint.Style.FILL; c.drawCircle(a[0], a[1], s.width / 2, p); p.shader = null; return }
        val varied = (s.tool == Tool.PEN || s.tool == Tool.PENCIL) && s.alpha >= 1f && (0 until n).any { kotlin.math.abs(a[it * 3 + 2] - a[2]) > 0.02f }
        // Curves through the middle of neighbouring points hide the corners of the measured line.
        if (!varied) {
            path.rewind(); path.moveTo(a[0], a[1])
            for (i in 1 until n - 1) path.quadTo(a[i * 3], a[i * 3 + 1], (a[i * 3] + a[i * 3 + 3]) / 2, (a[i * 3 + 1] + a[i * 3 + 4]) / 2)
            path.lineTo(a[n * 3 - 3], a[n * 3 - 2]); p.strokeWidth = s.width * if (s.tool == Tool.PEN || s.tool == Tool.PENCIL) weight(a[2]) else 1f
            c.drawPath(path, p)
        } else {
            var x = a[0]; var y = a[1]
            for (i in 1 until n) {
                val end = i == n - 1
                val mx = if (end) a[i * 3] else (a[i * 3] + a[i * 3 + 3]) / 2; val my = if (end) a[i * 3 + 1] else (a[i * 3 + 1] + a[i * 3 + 4]) / 2
                path.rewind(); path.moveTo(x, y); path.quadTo(a[i * 3], a[i * 3 + 1], mx, my); p.strokeWidth = s.width * weight(a[i * 3 + 2]); c.drawPath(path, p); x = mx; y = my
            }
        }
        p.shader = null
    }

    private fun weight(pressure: Float) = 0.45f + 1.1f * pressure.coerceIn(0f, 1f)

    companion object {
        private val grains = LruCache<Int, Shader>(12)
        /** Speckles like graphite on paper. */
        private fun grain(color: Int): Shader = grains.get(color) ?: run {
            val n = 64; val r = java.util.Random(7); val px = IntArray(n * n) { val a = (Color.alpha(color) * (0.45 + 0.55 * r.nextDouble())).toInt(); (color and 0xFFFFFF) or (a shl 24) }
            BitmapShader(Bitmap.createBitmap(px, n, n, Bitmap.Config.ARGB_8888), Shader.TileMode.REPEAT, Shader.TileMode.REPEAT).also { grains.put(color, it) }
        }

        private val pictures = LruCache<String, Bitmap>(8)
        private fun picture(m: Picture): Bitmap? { val k = "${m.data.length}/${m.data.hashCode()}"; return pictures.get(k) ?: runCatching { val b = Base64.decode(m.data, Base64.NO_WRAP); BitmapFactory.decodeByteArray(b, 0, b.size) }.getOrNull()?.also { pictures.put(k, it) } }
        /** Private drawings must not stay in memory after locking. */
        fun forget() = pictures.evictAll()

        fun paper(c: Canvas, kind: Int, h: Float, color: Int) {
            if (kind == 0) return
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; strokeWidth = 1.4f }; val step = 50f
            if (kind == 3) { var y = step; while (y < h) { var x = step; while (x < Ink.WIDTH) { c.drawCircle(x, y, 2.4f, p); x += step }; y += step }; return }
            var y = step; while (y < h) { c.drawLine(0f, y, Ink.WIDTH, y, p); y += step }
            if (kind == 2) { var x = step; while (x < Ink.WIDTH) { c.drawLine(x, 0f, x, h, p); x += step } }
        }

        /** A drawing as a picture. */
        fun bitmap(i: Ink, px: Int, dark: Boolean, face: Typeface? = null): Bitmap {
            val s = px / Ink.WIDTH; val b = Bitmap.createBitmap(px, (i.height * s).toInt().coerceIn(1, px * 6), Bitmap.Config.ARGB_8888); val c = Canvas(b)
            c.drawColor(if (dark) 0xFF1D1E20.toInt() else Color.WHITE); c.scale(s, s)
            paper(c, i.paper, i.height, if (dark) 0x33FFFFFF else 0x22000000)
            InkRenderer(if (dark) Color.WHITE else 0xFF1B1C1E.toInt(), face).draw(c, i.marks)
            return b
        }

        /** Puts a layer on top of a picture or page. Automatic ink is black there, because pages are white. */
        fun over(b: Bitmap, i: Ink?, face: Typeface? = null): Bitmap {
            if (i == null || i.isEmpty) return b
            val m = if (b.isMutable) b else b.copy(Bitmap.Config.ARGB_8888, true)
            Canvas(m).run { scale(b.width / Ink.WIDTH, b.width / Ink.WIDTH); InkRenderer(0xFF1B1C1E.toInt(), face).draw(this, i.marks) }
            return m
        }
    }
}
