package app.mynotes.media

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Corners from top left clockwise, each as x and y between 0 and 1. */
class Quad(val p: FloatArray) {
    fun moved(i: Int, x: Float, y: Float) = Quad(p.copyOf().also { it[i * 2] = x.coerceIn(0f, 1f); it[i * 2 + 1] = y.coerceIn(0f, 1f) })
    /** Corners in order and no inward bend. */
    val valid: Boolean get() { var s = 0; for (i in 0..3) { val a = i * 2; val b = (i + 1) % 4 * 2; val c = (i + 2) % 4 * 2; val k = (p[b] - p[a]) * (p[c + 1] - p[b + 1]) - (p[b + 1] - p[a + 1]) * (p[c] - p[b]); if (abs(k) < 1e-5) return false; if (s == 0) s = if (k > 0) 1 else -1 else if ((k > 0) != (s > 0)) return false }; return s > 0 }
    val area: Float get() { var a = 0f; for (i in 0..3) { val j = (i + 1) % 4; a += p[i * 2] * p[j * 2 + 1] - p[j * 2] * p[i * 2 + 1] }; return a / 2 }
    fun far(o: Quad): Float = (0..3).maxOf { hypot(p[it * 2] - o.p[it * 2], p[it * 2 + 1] - o.p[it * 2 + 1]) }

    companion object { val FULL = Quad(floatArrayOf(0.03f, 0.03f, 0.97f, 0.03f, 0.97f, 0.97f, 0.03f, 0.97f)) }
}

enum class Look { COLOR, ENHANCED, GREY, BLACK_WHITE }

/** Finds a sheet of paper in a picture and turns it into a straight, clean page. */
object Paper {
    private const val SIDE = 200

    fun find(b: Bitmap): Quad? {
        val s = SIDE.toFloat() / max(b.width, b.height); val w = max(8, (b.width * s).toInt()); val h = max(8, (b.height * s).toInt())
        val small = Bitmap.createScaledBitmap(b, w, h, true); val px = IntArray(w * h); small.getPixels(px, 0, w, 0, 0, w, h)
        return find(IntArray(w * h) { val c = px[it]; ((c shr 16 and 255) * 77 + (c shr 8 and 255) * 151 + (c and 255) * 28) shr 8 }, w, h)
    }

    /**
     * Looks for the four long straight edges of a sheet. Every pixel with a strong change of brightness votes for
     * the lines through it; the best pairs of nearly parallel lines form candidates, which are judged by how much
     * of their outline really lies on edges.
     */
    fun find(grey: IntArray, w: Int, h: Int): Quad? {
        val g = blur(grey, w, h); val mag = IntArray(w * h); val ang = FloatArray(w * h); var sum = 0L
        for (y in 1 until h - 1) for (x in 1 until w - 1) {
            val i = y * w + x
            val gx = g[i - w + 1] + 2 * g[i + 1] + g[i + w + 1] - g[i - w - 1] - 2 * g[i - 1] - g[i + w - 1]
            val gy = g[i + w - 1] + 2 * g[i + w] + g[i + w + 1] - g[i - w - 1] - 2 * g[i - w] - g[i - w + 1]
            mag[i] = abs(gx) + abs(gy); ang[i] = kotlin.math.atan2(gy.toFloat(), gx.toFloat()); sum += mag[i]
        }
        val cut = max(48, (sum * 2.2 / (w * h)).toInt())
        val edge = BooleanArray(w * h)
        for (y in 1 until h - 1) for (x in 1 until w - 1) {
            val i = y * w + x; if (mag[i] < cut) continue
            // Keep only the ridge of each edge, so that thick edges do not win by their width.
            val a = ang[i]; val dx = Math.round(kotlin.math.cos(a)); val dy = Math.round(kotlin.math.sin(a))
            if (mag[i] >= mag[i + dy * w + dx] && mag[i] >= mag[i - dy * w - dx]) edge[i] = true
        }
        val turns = 180; val diag = hypot(w.toFloat(), h.toFloat()).toInt() + 1; val votes = IntArray(turns * (2 * diag + 1))
        val cos = FloatArray(turns) { kotlin.math.cos(it * Math.PI / turns).toFloat() }; val sin = FloatArray(turns) { kotlin.math.sin(it * Math.PI / turns).toFloat() }
        for (y in 1 until h - 1) for (x in 1 until w - 1) if (edge[y * w + x]) {
            val t0 = Math.round(Math.toDegrees(ang[y * w + x].toDouble())).toInt()
            for (d in -8..8) { val t = ((t0 + d) % 180 + 180) % 180; votes[t * (2 * diag + 1) + Math.round(x * cos[t] + y * sin[t]) + diag]++ }
        }
        class Line(val t: Int, val r: Int)
        val lines = ArrayList<Line>(); val need = min(w, h) / 6
        repeat(18) {
            var best = need; var at = -1
            for (i in votes.indices) if (votes[i] > best) { best = votes[i]; at = i }
            if (at < 0) return@repeat
            val t = at / (2 * diag + 1); val r = at % (2 * diag + 1) - diag; lines.add(Line(t, r))
            for (dt in -7..7) for (dr in -6..6) { var tt = t + dt; var rr = r + dr; if (tt < 0) { tt += 180; rr = -rr } else if (tt >= 180) { tt -= 180; rr = -rr }; val i = tt * (2 * diag + 1) + rr + diag; if (rr in -diag..diag) votes[i] = 0 }
        }
        fun cross(a: Line, b: Line): FloatArray? { val d = cos[a.t] * sin[b.t] - cos[b.t] * sin[a.t]; if (abs(d) < 0.3f) return null; return floatArrayOf((a.r * sin[b.t] - b.r * sin[a.t]) / d, (cos[a.t] * b.r - cos[b.t] * a.r) / d) }
        // Tolerant to a pixel or two beside the line, because paper is never perfectly flat.
        fun support(x0: Float, y0: Float, x1: Float, y1: Float): Float { val n = max(4, hypot(x1 - x0, y1 - y0).toInt()); var k = 0; var inside = 0
            for (i in 0..n) { val x = Math.round(x0 + (x1 - x0) * i / n); val y = Math.round(y0 + (y1 - y0) * i / n); if (x !in 2 until w - 2 || y !in 2 until h - 2) continue; inside++; var hit = false; for (dy in -2..2) for (dx in -2..2) if (edge[(y + dy) * w + x + dx]) hit = true; if (hit) k++ }
            return if (inside < n / 2) 0f else k.toFloat() / (n + 1) }
        fun apart(a: Line, b: Line): Int { val d = abs(a.t - b.t); return min(d, 180 - d) }
        var best: Quad? = null; var top = 0f; val n = lines.size
        for (a in 0 until n) for (b in a + 1 until n) if (apart(lines[a], lines[b]) < 32) for (c in 0 until n) if (c != a && c != b && apart(lines[a], lines[c]) > 45) for (d in c + 1 until n) if (d != a && d != b && apart(lines[c], lines[d]) < 32 && apart(lines[a], lines[d]) > 45) {
            val q = listOf(cross(lines[a], lines[c]), cross(lines[a], lines[d]), cross(lines[b], lines[d]), cross(lines[b], lines[c])); if (q.any { it == null || it[0] < -w * 0.04f || it[0] > w * 1.04f || it[1] < -h * 0.04f || it[1] > h * 1.04f }) continue
            val o = order(q.map { it!! }, w, h); if (!o.valid || o.area < 0.12f) continue
            var s = 1f; var all = 0f; for (i in 0..3) { val j = (i + 1) % 4; val v = support(o.p[i * 2] * w, o.p[i * 2 + 1] * h, o.p[j * 2] * w, o.p[j * 2 + 1] * h); s = min(s, v); all += v / 4 }
            if (s < 0.42f || all < 0.6f) continue
            val score = all * 1.2f + s + kotlin.math.sqrt(o.area) * 0.9f
            if (score > top) { top = score; best = o }
        }
        return best
    }

    private fun order(q: List<FloatArray>, w: Int, h: Int): Quad {
        val cx = q.map { it[0] }.average(); val cy = q.map { it[1] }.average()
        val s = q.sortedBy { kotlin.math.atan2(it[1] - cy, it[0] - cx) }; val first = s.indices.minBy { s[it][0] / w + s[it][1] / h }
        return Quad(FloatArray(8) { i -> val p = s[(first + i / 2) % 4]; if (i % 2 == 0) (p[0] / w).coerceIn(0f, 1f) else (p[1] / h).coerceIn(0f, 1f) })
    }

    private fun blur(g: IntArray, w: Int, h: Int): IntArray { val o = g.copyOf(); for (y in 1 until h - 1) for (x in 1 until w - 1) { val i = y * w + x; o[i] = (g[i - w - 1] + 2 * g[i - w] + g[i - w + 1] + 2 * g[i - 1] + 4 * g[i] + 2 * g[i + 1] + g[i + w - 1] + 2 * g[i + w] + g[i + w + 1]) / 16 }; return o }

    /** Cuts the sheet out and pulls it straight. */
    fun straighten(b: Bitmap, q: Quad, max: Int = 2400): Bitmap {
        val p = FloatArray(8) { q.p[it] * if (it % 2 == 0) b.width else b.height }
        fun d(i: Int, j: Int) = hypot(p[i * 2] - p[j * 2], p[i * 2 + 1] - p[j * 2 + 1])
        var w = max(d(0, 1), d(3, 2)); var h = max(d(0, 3), d(1, 2)); val s = min(1f, max / max(w, h)); w = max(16f, w * s); h = max(16f, h * s)
        val out = Bitmap.createBitmap(w.toInt(), h.toInt(), Bitmap.Config.ARGB_8888)
        val m = Matrix().apply { setPolyToPoly(p, 0, floatArrayOf(0f, 0f, w, 0f, w, h, 0f, h), 0, 4) }
        Canvas(out).drawBitmap(b, m, Paint(Paint.FILTER_BITMAP_FLAG)); return out
    }

    fun turned(b: Bitmap, degrees: Int): Bitmap = if (degrees % 360 == 0) b else Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { postRotate(degrees.toFloat()) }, true)

    fun apply(b: Bitmap, look: Look): Bitmap = when (look) {
        Look.COLOR -> b
        Look.GREY -> filtered(b, ColorMatrix().apply { setSaturation(0f) })
        Look.ENHANCED, Look.BLACK_WHITE -> clean(b, look == Look.BLACK_WHITE)
    }

    private fun filtered(b: Bitmap, m: ColorMatrix) = Bitmap.createBitmap(b.width, b.height, Bitmap.Config.ARGB_8888).also { Canvas(it).drawBitmap(b, 0f, 0f, Paint().apply { colorFilter = ColorMatrixColorFilter(m) }) }

    /** Divides by the brightness of the paper around each spot. That removes shadows and leaves white paper with dark letters. */
    private fun clean(b: Bitmap, bw: Boolean): Bitmap {
        val w = b.width; val h = b.height; val cell = max(12, max(w, h) / 48); val cw = (w + cell - 1) / cell; val ch = (h + cell - 1) / cell
        val hist = Array(cw * ch) { IntArray(64) }; val row = IntArray(w)
        for (y in 0 until h step 2) { b.getPixels(row, 0, w, 0, y, w, 1); for (x in 0 until w step 2) { val c = row[x]; hist[y / cell * cw + x / cell][(((c shr 16 and 255) * 77 + (c shr 8 and 255) * 151 + (c and 255) * 28) shr 8) / 4]++ } }
        val raw = FloatArray(cw * ch) { i -> val t = hist[i]; var left = t.sum() / 6; var v = 63; while (v > 0 && left > 0) { left -= t[v]; if (left > 0) v-- }; (v * 4 + 2).toFloat() }
        // A cell full of dark print or a picture takes the paper colour from its neighbours.
        val bg = FloatArray(cw * ch) { i -> val cx = i % cw; val cy = i / cw; var m = 0f; for (dy in -1..1) for (dx in -1..1) { val x = cx + dx; val y = cy + dy; if (x in 0 until cw && y in 0 until ch) m = max(m, raw[y * cw + x]) }; max(40f, m) }
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        for (y in 0 until h) {
            b.getPixels(row, 0, w, 0, y, w, 1); val fy = (y.toFloat() / cell - 0.5f).coerceIn(0f, ch - 1f); val y0 = fy.toInt(); val y1 = min(ch - 1, y0 + 1); val ty = fy - y0
            for (x in 0 until w) {
                val fx = (x.toFloat() / cell - 0.5f).coerceIn(0f, cw - 1f); val x0 = fx.toInt(); val x1 = min(cw - 1, x0 + 1); val tx = fx - x0
                val k = (bg[y0 * cw + x0] * (1 - tx) + bg[y0 * cw + x1] * tx) * (1 - ty) + (bg[y1 * cw + x0] * (1 - tx) + bg[y1 * cw + x1] * tx) * ty
                val c = row[x]
                if (bw) { val v = (((c shr 16 and 255) * 77 + (c shr 8 and 255) * 151 + (c and 255) * 28) shr 8) / k; val g = ((v - 0.62f) / 0.16f * 255).toInt().coerceIn(0, 255); row[x] = -0x1000000 or (g shl 16) or (g shl 8) or g }
                else { fun f(v: Int): Int { val n = v / k; return ((n - 0.12f) / 0.80f * 255).toInt().coerceIn(0, 255) }; row[x] = -0x1000000 or (f(c shr 16 and 255) shl 16) or (f(c shr 8 and 255) shl 8) or f(c and 255) }
            }
            out.setPixels(row, 0, w, 0, y, w, 1)
        }
        return out
    }
}
