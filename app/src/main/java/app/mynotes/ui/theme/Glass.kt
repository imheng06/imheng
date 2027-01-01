package app.mynotes.ui.theme

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalGraphicsContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toIntSize
import app.mynotes.R
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.hypot

/**
 * Glass like water: clear, without colour. Behind everything lies still water with light on its ground, and each
 * pane bends that light at its edges, the way a drop does. Nothing of this moves by itself, so it costs no
 * battery while the phone lies still.
 */
class Glass internal constructor(internal val night: Float)

/** The glass everything is made of, or null while the plain look is chosen in the settings. */
val LocalGlass = staticCompositionLocalOf<Glass?> { null }

/** Buttons are single drops here, as in the bar at the top of a screen. */
val LocalDrops = staticCompositionLocalOf { false }

// --- The water ---------------------------------------------------------------------------------------------

private const val TILE = 420f

// a: width, height, radius, width of the bending edge. b: place on the screen, height of the screen, one dp.
// c: how soft the light below is, night, spots of light on a small drop, strength of the rims.
private const val WATER = """
uniform shader water;
uniform float4 a; uniform float4 b; uniform float4 c;
float box(float2 p, float2 h, float r) { float2 q = abs(p) - h + r; return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r; }
float ground(float2 p, float s) {
  // Slanted, so that the light never repeats straight below itself.
  half3 t = water.eval(float2(p.x + p.y * 0.31, p.y)).rgb;
  float l = s < 0.5 ? mix(float(t.r), float(t.g), s * 2.0) : mix(float(t.g), float(t.b), s * 2.0 - 1.0);
  float y = p.y / b.z;
  return mix(mix(0.847, 0.796, y) + l * 0.141, mix(0.118, 0.07, y) + l * 0.11, c.y);
}
float2 bend(float2 p, float2 h, float r, float d) {
  float2 q = abs(p) - h + r; float2 s = float2(p.x < 0.0 ? -1.0 : 1.0, p.y < 0.0 ? -1.0 : 1.0);
  float2 n = q.x > 0.0 && q.y > 0.0 ? normalize(q) * s : q.x > q.y ? float2(s.x, 0.0) : float2(0.0, s.y);
  float t = clamp(1.0 + d / a.w, 0.0, 1.0);
  return n * (t * t * 1.6 * a.w);
}
"""

private const val GROUND = WATER + "half4 main(float2 p) { float k = a.w <= 0.0 ? 1.0 : clamp((a.w > 0.5 && c.x < 0.5 ? a.y - p.y : p.y) / (b.w * 12.0), 0.0, 1.0); return half4(half3(ground(p + b.xy, 0.0)), 1.0) * half(k); }"

private const val PANE = WATER + """
float spot(float2 p, float2 at, float2 r, float e) { float2 q = p - at; q = float2(q.x * 0.961 - q.y * 0.276, q.x * 0.276 + q.y * 0.961) / r; return 1.0 - smoothstep(1.0 - e, 1.0 + e, length(q)); }
half4 main(float2 xy) {
  float2 h = a.xy * 0.5; float2 p = xy - h; float r = a.z; float u = b.w * c.w; float d = box(p, h, r);
  float v = 0.5 + dot(p, float2(0.643, 0.766)) / (1.286 * h.x + 1.532 * h.y);
  float w = mix(1.0, 0.16, c.y);
  float veil = w * max(v < 0.45 ? mix(0.22, 0.05, v / 0.45) : mix(0.05, 0.15, (v - 0.45) / 0.55), 0.24 * smoothstep(0.5, 1.0, c.x));
  // Most of a large pane is calm: no edge bends the light there, and no rim is near.
  if (d < -max(a.w, 15.0 * u)) return half4(half3(mix(ground(xy + b.xy, c.x) * 1.03, 1.0, veil)), 1.0);
  float s1 = 0.26 * (1.0 - smoothstep(-16.0 * u, 16.0 * u, box(p - float2(0.0, 9.0 * u), h - 5.0 * u, max(r - 5.0 * u, 0.0))));
  float s2 = 0.11 * (1.0 - smoothstep(-3.0 * b.w, 3.0 * b.w, box(p - float2(0.0, 2.0 * b.w), h, r)));
  float s3 = 0.16 * (1.0 - smoothstep(0.1 * b.w, 1.0 * b.w, d));
  float shade = 1.0 - (1.0 - s1) * (1.0 - s2) * (1.0 - s3);
  float inside = clamp(0.5 - d, 0.0, 1.0);
  if (inside <= 0.0) return half4(0.0, 0.0, 0.0, shade);
  float g = ground(xy + b.xy - bend(p, h, r, d), c.x);
  g = mix(g * 1.03, 1.0, veil);
  g = mix(g, 1.0, w * 0.55 * smoothstep(-10.0 * u, 10.0 * u, box(p + float2(4.0, 6.0) * u, h, r)));
  g = mix(g, 0.0, 0.11 * smoothstep(-9.0 * u, 9.0 * u, box(p - float2(4.0, 6.0) * u, h, r)));
  g = mix(g, 1.0, w * 1.3 * 0.65 * smoothstep(-1.8 * u, 1.8 * u, box(p + float2(1.6, 2.0) * u, h, r)));
  g = mix(g, 1.0, w * 1.3 * 0.72 * smoothstep(-1.6 * u, 1.6 * u, box(p - float2(1.6, 2.0) * u, h, r)));
  g = mix(g, 1.0, mix(0.72, 0.22, c.y) * smoothstep(-1.5 * b.w, -0.3 * b.w, d));
  if (c.z > 0.0) {
    g = mix(g, 1.0, mix(1.0, 0.45, c.y) * c.z * 0.95 * spot(xy, a.xy * float2(0.32, 0.175), a.xy * float2(0.17, 0.07), 0.16));
    g = mix(g, 1.0, mix(1.0, 0.25, c.y) * c.z * 0.7 * spot(xy, a.xy * float2(0.66, 0.85), a.xy * float2(0.24, 0.07), 0.9));
  }
  g = clamp(g, 0.0, 1.0);
  return half4(half3(g * inside), inside + (1.0 - inside) * shade);
}
"""

// What lies below a floating pane, seen through it. The pane itself is drawn before; its rims stay free.
private const val LENS = """
uniform shader below; uniform float4 a; uniform float4 c;
float box(float2 p, float2 h, float r) { float2 q = abs(p) - h + r; return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r; }
half4 main(float2 xy) {
  float2 h = a.xy * 0.5; float2 p = xy - h; float r = a.z; float d = box(p, h, r);
  if (d > 0.0) return half4(0.0);
  float2 q = abs(p) - h + r; float2 s = float2(p.x < 0.0 ? -1.0 : 1.0, p.y < 0.0 ? -1.0 : 1.0);
  float2 n = q.x > 0.0 && q.y > 0.0 ? normalize(q) * s : q.x > q.y ? float2(s.x, 0.0) : float2(0.0, s.y);
  float t = clamp(1.0 + d / a.w, 0.0, 1.0);
  return below.eval(xy - n * (t * t * 1.6 * a.w)) * half(c.x * smoothstep(0.0, 1.0, -d / c.y));
}
"""

/** The three programs of the glass. They are built when glass is first drawn and then kept. */
private class Programs(tile: Bitmap, density: Float) {
    private val light = BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT).apply { filterMode = BitmapShader.FILTER_MODE_LINEAR; val s = TILE * density / tile.width; setLocalMatrix(Matrix().apply { setScale(s, s) }) }
    val ground = RuntimeShader(GROUND).apply { setInputShader("water", light) }
    val pane = RuntimeShader(PANE).apply { setInputShader("water", light) }
    val lens = RuntimeShader(LENS)
    val paint = Paint(Paint.FILTER_BITMAP_FLAG)

    companion object {
        private var tile: Bitmap? = null; private var now: Pair<Float, Programs>? = null
        fun get(c: Context, density: Float): Programs = now?.takeIf { it.first == density }?.second ?: run {
            val t = tile ?: BitmapFactory.decodeResource(c.resources, R.drawable.water, BitmapFactory.Options().apply { inScaled = false }).also { tile = it }
            Programs(t, density).also { now = density to it }
        }
    }
}

private val DrawScope.canvas get() = drawContext.canvas.nativeCanvas

/** Knows where it is on the screen, because what one sees through glass depends on that. */
private abstract class Placed : Modifier.Node(), DrawModifierNode, GlobalPositionAwareModifierNode, CompositionLocalConsumerModifierNode {
    protected var at = Offset.Zero; protected var tall = 1f
    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        val p = coordinates.positionInRoot(); val t = coordinates.findRootCoordinates().size.height.toFloat()
        if (p != at || t != tall) { at = p; tall = t; invalidateDraw() }
    }
    protected fun programs(density: Float) = Programs.get(currentValueOf(androidx.compose.ui.platform.LocalContext), density)
}

// --- The ground --------------------------------------------------------------------------------------------

/** Where the water ends softly, so that what scrolls below a bar fades away instead of being cut. */
enum class Shore { NONE, BELOW, ABOVE }

/** Fills the place with the water that lies behind everything. */
@Composable
fun Modifier.water(shore: Shore = Shore.NONE): Modifier = LocalGlass.current?.let { then(WaterElement(it, shore)) } ?: this

private data class WaterElement(val glass: Glass, val shore: Shore) : ModifierNodeElement<WaterNode>() {
    override fun create() = WaterNode(glass, shore)
    override fun update(node: WaterNode) { node.glass = glass; node.shore = shore; node.invalidateDraw() }
    override fun InspectorInfo.inspectableProperties() { name = "water" }
}

private class WaterNode(var glass: Glass, var shore: Shore) : Placed() {
    override fun ContentDrawScope.draw() {
        if (size.minDimension > 0) {
            if (!canvas.isHardwareAccelerated) drawRect(if (glass.night > 0) Color(0xFF17181A) else Color(0xFFD6D6D7))
            else programs(density).run {
                ground.setFloatUniform("a", size.width, size.height, 0f, if (shore == Shore.NONE) 0f else 1f)
                ground.setFloatUniform("b", at.x, at.y, tall, density); ground.setFloatUniform("c", if (shore == Shore.ABOVE) 1f else 0f, glass.night, 0f, 0f)
                paint.shader = ground; canvas.drawRect(0f, 0f, size.width, size.height, paint)
            }
        }
        drawContent()
    }
}

// --- A pane ------------------------------------------------------------------------------------------------

/**
 * Draws a pane of glass with [shape] behind the content. [soft] goes from 0, perfectly clear, to 1, calm enough
 * to read a page on. [spot] puts the light on it that a small round drop has. A list can build one tall pane from
 * several rows: only the [first] and the [last] row have a closed end. With [below] the pane shows what lies there.
 */
@Composable
fun Modifier.glass(shape: Shape, soft: Float = 0f, spot: Boolean = false, first: Boolean = true, last: Boolean = true, below: Backdrop? = null): Modifier =
    LocalGlass.current?.let { then(PaneElement(it, shape, soft, spot, first, last, below)) } ?: this

private data class PaneElement(val glass: Glass, val shape: Shape, val soft: Float, val spot: Boolean, val first: Boolean, val last: Boolean, val below: Backdrop?) : ModifierNodeElement<PaneNode>() {
    override fun create() = PaneNode(this)
    override fun update(node: PaneNode) { node.look = this; node.invalidateDraw() }
    override fun InspectorInfo.inspectableProperties() { name = "glass" }
}

private class PaneNode(var look: PaneElement) : Placed() {
    private var lens: GraphicsLayer? = null; private var seen: List<Any>? = null

    override fun onDetach() { lens?.let { currentValueOf(LocalGraphicsContext).releaseGraphicsLayer(it) }; lens = null; seen = null }

    override fun ContentDrawScope.draw() {
        if (size.minDimension >= 1) {
            val small = minOf(size.width, size.height); val more = 60.dp.toPx()
            val top = if (look.first) 0f else -more; val full = Size(size.width, size.height - top + if (look.last) 0f else more)
            val round = when (val o = look.shape.createOutline(size, layoutDirection, this)) { is Outline.Rounded -> o.roundRect.run { maxOf(topLeftCornerRadius.x, bottomLeftCornerRadius.x) }; else -> 0f }.coerceAtMost(minOf(full.width, full.height) / 2)
            val edge = minOf(20.dp.toPx(), 0.34f * minOf(full.width, full.height), maxOf(round, 6.dp.toPx())); val rim = if (look.spot) (small / 44.dp.toPx()).coerceIn(0.5f, 1.4f) else 1f
            if (!canvas.isHardwareAccelerated) plain(round)
            else {
                val p = programs(density); val c = canvas; val around = 30.dp.toPx() * rim
                p.pane.setFloatUniform("a", full.width, full.height, round, edge); p.pane.setFloatUniform("b", at.x, at.y + top, tall, density)
                p.pane.setFloatUniform("c", look.soft, look.glass.night, if (look.spot) 1f else 0f, rim); p.paint.shader = p.pane
                val n = c.save()
                if (!look.first || !look.last) c.clipRect(-around, if (look.first) -around else 0f, size.width + around, if (look.last) size.height + around else size.height)
                c.translate(0f, top); c.drawRect(-around, -around, full.width + around, full.height + around, p.paint); c.restoreToCount(n)
                look.below?.let { through(it, p, round, edge) }
            }
        }
        drawContent()
    }

    /** Shows what scrolls below, bent at the edges and a little blurred, so that signs on the glass stay readable. */
    private fun ContentDrawScope.through(b: Backdrop, p: Programs, round: Float, edge: Float) {
        if (!b.drawn) return
        val l = lens ?: currentValueOf(LocalGraphicsContext).createGraphicsLayer().also { lens = it }
        val now = listOf(size, round, edge, look.soft)
        if (now != seen) {
            seen = now
            p.lens.setFloatUniform("a", size.width, size.height, round, edge); p.lens.setFloatUniform("c", if (look.spot) 0.42f else 0.8f - look.soft * 0.35f, 6.dp.toPx(), 0f, 0f)
            val blur = (if (look.spot) 5f else 3f + look.soft * 5f).dp.toPx()
            l.renderEffect = RenderEffect.createChainEffect(RenderEffect.createRuntimeShaderEffect(p.lens, "below"), RenderEffect.createBlurEffect(blur, blur, Shader.TileMode.CLAMP)).asComposeRenderEffect()
        }
        val off = b.at - at
        l.record(size.toIntSize()) { translate(off.x, off.y) { drawLayer(b.layer) } }
        drawLayer(l)
    }

    /** For a picture that is not drawn by the graphics chip, where the programs above do not run. */
    private fun DrawScope.plain(round: Float) {
        val dark = look.glass.night > 0; val r = androidx.compose.ui.geometry.CornerRadius(round)
        drawRoundRect(if (dark) Color(0xFF2A2B2E) else Color(0xFFECECED), cornerRadius = r)
        drawRoundRect(if (dark) Color(0x40FFFFFF) else Color(0x30000000), cornerRadius = r, style = Stroke(1.dp.toPx()))
    }
}

// --- Seeing through ----------------------------------------------------------------------------------------

/** Holds the picture of a part of the screen, for panes that float above it. */
class Backdrop internal constructor(internal val layer: GraphicsLayer) {
    internal var at = Offset.Zero; internal var drawn = false
    /** Nothing is kept while no pane floats above. */
    var used by mutableStateOf(true)
}

@Composable
fun rememberBackdrop(): Backdrop? { if (LocalGlass.current == null) return null; val l = rememberGraphicsLayer(); return remember(l) { Backdrop(l) } }

/** What [b] shows. The pane that floats above must not be a part of it. */
fun Modifier.backdrop(b: Backdrop?): Modifier = if (b == null) this else then(BackdropElement(b))

private data class BackdropElement(val b: Backdrop) : ModifierNodeElement<BackdropNode>() {
    override fun create() = BackdropNode(b)
    override fun update(node: BackdropNode) { node.b = b; node.invalidateDraw() }
    override fun InspectorInfo.inspectableProperties() { name = "backdrop" }
}

private class BackdropNode(var b: Backdrop) : Placed() {
    override fun ContentDrawScope.draw() {
        if (!b.used || !canvas.isHardwareAccelerated) { b.drawn = false; return drawContent() }
        b.at = at; b.drawn = true
        b.layer.record { this@draw.drawContent() }
        drawLayer(b.layer)
    }
}

// --- Touch -------------------------------------------------------------------------------------------------

/** Glass gives way a little under the finger and springs back. */
@Composable
fun Modifier.squeeze(source: InteractionSource, to: Float = 0.955f): Modifier {
    if (LocalGlass.current == null) return this
    val k = remember { Animatable(1f) }
    LaunchedEffect(source) {
        var press: Job? = null
        source.interactions.collect {
            when (it) {
                is PressInteraction.Press -> press = launch { k.animateTo(to, spring(0.8f, 1400f)) }
                // A short tap is still seen: it is pressed in fully before it springs back.
                is PressInteraction.Release, is PressInteraction.Cancel -> { val p = press; launch { p?.join(); k.animateTo(1f, spring(0.42f, 420f)) } }
            }
        }
    }
    return graphicsLayer { scaleX = k.value; scaleY = k.value }
}

/** A ring runs over the water from where it was touched. */
internal data class WaterRing(val dark: Boolean) : IndicationNodeFactory { override fun create(interactionSource: InteractionSource): DelegatableNode = RingNode(interactionSource, dark) }

private class RingNode(private val source: InteractionSource, private val dark: Boolean) : Modifier.Node(), DrawModifierNode {
    private val ring = Animatable(1f); private val held = Animatable(0f); private var from = Offset.Zero; private var focus = false

    override fun onAttach() {
        coroutineScope.launch {
            var run: Job? = null
            source.interactions.collect {
                when (it) {
                    is PressInteraction.Press -> { from = it.pressPosition; run?.cancel(); run = launch { ring.snapTo(0f); ring.animateTo(1f, tween(620, easing = LinearOutSlowInEasing)) }; launch { held.animateTo(1f, tween(90)) } }
                    is PressInteraction.Release, is PressInteraction.Cancel -> launch { held.animateTo(0f, tween(360)) }
                    is FocusInteraction.Focus -> { focus = true; invalidateDraw() }
                    is FocusInteraction.Unfocus -> { focus = false; invalidateDraw() }
                }
            }
        }
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        val ink = if (dark) Color.White else Color.Black
        if (held.value > 0 || focus) drawRect(ink.copy(alpha = 0.055f * if (focus) 1f else held.value))
        val t = ring.value
        if (t < 1f) {
            val far = hypot(maxOf(from.x, size.width - from.x), maxOf(from.y, size.height - from.y)); val r = 6.dp.toPx() + (far + 12.dp.toPx()) * t; val fade = (1 - t) * (1 - t)
            drawCircle(ink.copy(alpha = 0.16f * fade), r, from, style = Stroke(2.dp.toPx() + 10.dp.toPx() * t))
            drawCircle(Color.White.copy(alpha = (if (dark) 0.35f else 0.9f) * fade), (r - 5.dp.toPx()).coerceAtLeast(0f), from, style = Stroke(2.dp.toPx() + 6.dp.toPx() * t))
        }
    }
}
