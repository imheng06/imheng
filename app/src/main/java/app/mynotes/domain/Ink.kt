package app.mynotes.domain

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlin.math.hypot
import kotlin.math.roundToInt

@Serializable enum class Tool { PEN, PENCIL, MARKER, HIGHLIGHTER }

/** Points as whole tenths, each as the difference to the one before: about a third of the size of plain numbers. */
internal object Points : KSerializer<FloatArray> {
    private val list = ListSerializer(Int.serializer())
    override val descriptor: SerialDescriptor = list.descriptor
    override fun serialize(encoder: Encoder, value: FloatArray) {
        val last = IntArray(3); val out = ArrayList<Int>(value.size)
        value.forEachIndexed { i, v -> val n = (v * if (i % 3 == 2) 100 else 10).roundToInt(); out.add(n - last[i % 3]); last[i % 3] = n }
        list.serialize(encoder, out)
    }
    override fun deserialize(decoder: Decoder): FloatArray {
        val l = list.deserialize(decoder); val last = IntArray(3)
        return FloatArray(l.size - l.size % 3) { i -> last[i % 3] += l[i]; last[i % 3] / if (i % 3 == 2) 100f else 10f }
    }
}

data class Box(val l: Float, val t: Float, val r: Float, val b: Float) {
    val w get() = r - l; val h get() = b - t
    fun grow(d: Float) = Box(l - d, t - d, r + d, b + d)
    operator fun plus(o: Box) = Box(minOf(l, o.l), minOf(t, o.t), maxOf(r, o.r), maxOf(b, o.b))
    fun has(x: Float, y: Float) = x in l..r && y in t..b
}

/** One thing on a drawing. Coordinates run from 0 to [Ink.WIDTH] across; colour 0 is black on light and white on dark paper. */
@Serializable
sealed interface Mark {
    val bounds: Box
    /** Scales by [s] around the origin and then moves. */
    fun moved(s: Float, dx: Float, dy: Float): Mark
}

@Serializable @SerialName("s")
class Stroke(@SerialName("t") val tool: Tool, @SerialName("c") val color: Int, @SerialName("w") val width: Float, @SerialName("a") val alpha: Float = 1f, /** x, y and pressure of every point. */ @SerialName("p") @Serializable(Points::class) val pts: FloatArray) : Mark {
    val count get() = pts.size / 3
    override val bounds: Box by lazy {
        var l = Float.MAX_VALUE; var t = l; var r = -l; var b = -l
        for (i in 0 until count) { val x = pts[i * 3]; val y = pts[i * 3 + 1]; l = minOf(l, x); r = maxOf(r, x); t = minOf(t, y); b = maxOf(b, y) }
        if (count == 0) Box(0f, 0f, 0f, 0f) else Box(l, t, r, b).grow(width / 2)
    }
    override fun moved(s: Float, dx: Float, dy: Float) = Stroke(tool, color, width * s, alpha, FloatArray(pts.size) { i -> when (i % 3) { 0 -> pts[i] * s + dx; 1 -> pts[i] * s + dy; else -> pts[i] } })
    fun with(color: Int = this.color) = Stroke(tool, color, width, alpha, pts)
    override fun equals(other: Any?) = other is Stroke && tool == other.tool && color == other.color && width == other.width && alpha == other.alpha && pts.contentEquals(other.pts)
    override fun hashCode() = pts.contentHashCode()

    /** What is left after rubbing along a circle at x, y: this stroke, some pieces of it, or nothing. */
    fun erase(x: Float, y: Float, r: Float): List<Stroke>? {
        if (!bounds.grow(r).has(x, y)) return null
        val rr = r + width / 2
        fun near(i: Int): Boolean {
            val px = pts[i * 3]; val py = pts[i * 3 + 1]
            if (hypot(px - x, py - y) < rr) return true
            if (i + 1 >= count) return false
            // Fast strokes have points far apart, so the line between two points counts as well.
            val qx = pts[i * 3 + 3] - px; val qy = pts[i * 3 + 4] - py; val l = qx * qx + qy * qy; if (l == 0f) return false
            val k = (((x - px) * qx + (y - py) * qy) / l).coerceIn(0f, 1f)
            return hypot(px + qx * k - x, py + qy * k - y) < rr
        }
        val out = ArrayList<Stroke>(); var from = 0; var hit = false
        fun piece(to: Int) { if (to - from >= 2) out.add(Stroke(tool, color, width, alpha, pts.copyOfRange(from * 3, to * 3))) }
        for (i in 0 until count) if (near(i)) { hit = true; piece(if (hypot(pts[i * 3] - x, pts[i * 3 + 1] - y) < rr) i else i + 1); from = i + 1 }
        if (!hit) return null
        piece(count)
        return out
    }
}

/** A picture placed on a drawing, stored inside it as Base64 so that the drawing stays complete on its own. */
@Serializable @SerialName("i")
data class Picture(@SerialName("d") val data: String, val x: Float, val y: Float, val w: Float, val h: Float) : Mark {
    override val bounds get() = Box(x, y, x + w, y + h)
    override fun moved(s: Float, dx: Float, dy: Float) = copy(x = x * s + dx, y = y * s + dy, w = w * s, h = h * s)
}

@Serializable @SerialName("x")
data class Label(@SerialName("s") val text: String, val x: Float, val y: Float, val size: Float, @SerialName("c") val color: Int) : Mark {
    /** An estimate; the screen knows the real width. */
    override val bounds get() = Box(x, y, x + text.lines().maxOf { it.length } * size * 0.62f, y + text.lines().size * size * 1.4f)
    override fun moved(s: Float, dx: Float, dy: Float) = copy(x = x * s + dx, y = y * s + dy, size = size * s)
}

/** A sheet with drawings. Used for drawings in notes and for layers on top of pictures and PDF pages. */
@Serializable
data class Ink(@SerialName("h") val height: Float = 1300f, @SerialName("m") val marks: List<Mark> = emptyList(), /** 0 plain, 1 lines, 2 grid, 3 dots */ @SerialName("g") val paper: Int = 0) {
    val isEmpty get() = marks.isEmpty()
    fun toJson() = json.encodeToString(serializer(), this)

    companion object {
        const val WIDTH = 1000f
        internal val json = Json { ignoreUnknownKeys = true; coerceInputValues = true; classDiscriminator = "k" }
        fun fromJson(s: String): Ink = json.decodeFromString(serializer(), s)

        /** The marks that lie mostly inside the drawn loop. */
        fun inside(marks: List<Mark>, loop: FloatArray): List<Int> = marks.indices.filter { i ->
            when (val m = marks[i]) {
                is Stroke -> (0 until m.count).count { inside(loop, m.pts[it * 3], m.pts[it * 3 + 1]) } * 2 > m.count
                else -> m.bounds.let { b -> inside(loop, (b.l + b.r) / 2, (b.t + b.b) / 2) }
            }
        }

        private fun inside(p: FloatArray, x: Float, y: Float): Boolean {
            var c = false; val n = p.size / 2; var j = n - 1
            for (i in 0 until n) { val yi = p[i * 2 + 1]; val yj = p[j * 2 + 1]; if ((yi > y) != (yj > y) && x < (p[j * 2] - p[i * 2]) * (y - yi) / (yj - yi) + p[i * 2]) c = !c; j = i }
            return c
        }
    }
}

/** Layers on the pages of a PDF or on a picture (page 0). */
@Serializable
data class Markup(@SerialName("p") val pages: Map<Int, Ink> = emptyMap()) {
    val isEmpty get() = pages.values.all { it.isEmpty }
    fun toJson() = Ink.json.encodeToString(serializer(), this)
    companion object { fun fromJson(s: String): Markup = Ink.json.decodeFromString(serializer(), s) }
}
