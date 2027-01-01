package app.mynotes.ui.common

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarColors
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.contentColorFor
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.mynotes.R
import app.mynotes.ui.theme.Backdrop
import app.mynotes.ui.theme.LocalDrops
import app.mynotes.ui.theme.LocalGlass
import app.mynotes.ui.theme.Shore
import app.mynotes.ui.theme.glass
import app.mynotes.ui.theme.squeeze
import app.mynotes.ui.theme.water
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt
import androidx.compose.ui.unit.sp

// The parts below carry the names of the Material parts they stand for. Without glass they are exactly those parts.

/** A solid colour gives way to glass; a shade, as of something selected, stays on top of it. */
private fun Color.onGlass() = if (alpha < 1f) this else Color.Transparent

/** A surface: a pane of glass, or the plain surface. */
@Composable
fun Pane(modifier: Modifier = Modifier, shape: Shape = RectangleShape, color: Color = MaterialTheme.colorScheme.surface, contentColor: Color = contentColorFor(color), shadowElevation: Dp = 0.dp, border: BorderStroke? = null, soft: Float = 0.45f, content: @Composable () -> Unit) =
    if (LocalGlass.current == null) Surface(modifier, shape, color, contentColor, shadowElevation = shadowElevation, border = border, content = content)
    else Surface(modifier.glass(shape, soft), shape, color.onGlass(), contentColor, content = content)

/** For a card that handles more than a tap: put this before the touches, and [clear] instead of the colour of the card. */
@Composable fun Modifier.pane(shape: Shape, soft: Float = 0.45f) = if (LocalGlass.current == null) this else glass(shape, soft).clip(shape)
val Color.clear: Color @Composable get() = if (LocalGlass.current == null) this else onGlass()

/** Lets a row that scrolls sideways reach the edges of the screen, where shadows would otherwise be cut. */
fun Modifier.bleed(by: Dp) = layout { m, k -> val b = by.roundToPx(); val p = m.measure(k.copy(minWidth = k.minWidth + 2 * b, maxWidth = k.maxWidth + 2 * b)); layout(p.width - 2 * b, p.height) { p.place(-b, 0) } }

/** The shape of one row of a pane that is built from several. */
@Composable fun ends(first: Boolean, last: Boolean): Shape { val s = MaterialTheme.shapes.medium; val none = androidx.compose.foundation.shape.CornerSize(0.dp); return s.copy(if (first) s.topStart else none, if (first) s.topEnd else none, if (last) s.bottomEnd else none, if (last) s.bottomStart else none) }

/** A field to write in that lies on a pane and has no frame of its own. */
@Composable fun clearField() = androidx.compose.material3.TextFieldDefaults.colors(focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent, focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent)

/** What a button that floats above the page shows through its glass. */
val LocalBelow = androidx.compose.runtime.staticCompositionLocalOf<Backdrop?> { null }

/** The same for something that can be tapped. */
@Composable
fun Pane(onClick: () -> Unit, modifier: Modifier = Modifier, shape: Shape = RectangleShape, color: Color = MaterialTheme.colorScheme.surface, contentColor: Color = contentColorFor(color), shadowElevation: Dp = 0.dp, border: BorderStroke? = null, soft: Float = 0.45f, spot: Boolean = false, below: Backdrop? = null, content: @Composable () -> Unit) {
    if (LocalGlass.current == null) return Surface(onClick, modifier, shape = shape, color = color, contentColor = contentColor, shadowElevation = shadowElevation, border = border, content = content)
    val source = remember { MutableInteractionSource() }
    CompositionLocalProvider(LocalContentColor provides contentColor) {
        Box(modifier.minimumInteractiveComponentSize().squeeze(source).glass(shape, soft, spot, below = below).clip(shape).background(color.onGlass()).clickable(source, LocalIndication.current, onClick = onClick), propagateMinConstraints = true) { content() }
    }
}

/** A sign on a drop of water. */
@Composable
fun Drop(modifier: Modifier = Modifier, size: Dp = 42.dp, below: Backdrop? = null, content: @Composable () -> Unit) =
    Box(modifier.size(size).glass(RoundedCornerShape(percent = 36), if (below == null) 0f else 0.1f, true, below = below), Alignment.Center) { content() }

/** The bar on top of a screen. What scrolls fades into the water below it, and its buttons are drops. */
@Composable
fun TopAppBar(title: @Composable () -> Unit, modifier: Modifier = Modifier, navigationIcon: @Composable () -> Unit = {}, actions: @Composable RowScope.() -> Unit = {}, colors: TopAppBarColors = TopAppBarDefaults.topAppBarColors()) {
    if (LocalGlass.current == null) return androidx.compose.material3.TopAppBar(title, modifier, navigationIcon, actions, colors = colors)
    androidx.compose.material3.TopAppBar(
        title, modifier.water(Shore.BELOW), { CompositionLocalProvider(LocalDrops provides true) { Box(Modifier.padding(start = 6.dp)) { navigationIcon() } } },
        { CompositionLocalProvider(LocalDrops provides true) { actions() }; Box(Modifier.size(6.dp)) }, colors = colors.copy(containerColor = Color.Transparent, scrolledContainerColor = Color.Transparent),
    )
}

@Composable
fun AlertDialog(onDismissRequest: () -> Unit, confirmButton: @Composable () -> Unit, modifier: Modifier = Modifier, dismissButton: @Composable (() -> Unit)? = null, icon: @Composable (() -> Unit)? = null, title: @Composable (() -> Unit)? = null, text: @Composable (() -> Unit)? = null) {
    if (LocalGlass.current == null) return androidx.compose.material3.AlertDialog(onDismissRequest, confirmButton, modifier, dismissButton, icon, title, text)
    val shape = MaterialTheme.shapes.extraLarge; val c = MaterialTheme.colorScheme
    androidx.compose.material3.AlertDialog(onDismissRequest, confirmButton, modifier.glass(shape, 1f), dismissButton, icon, title, text, shape, Color.Transparent, c.onSurface, c.onSurface, c.onSurfaceVariant, 0.dp)
}

@Composable
fun DropdownMenu(expanded: Boolean, onDismissRequest: () -> Unit, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    if (LocalGlass.current == null) return androidx.compose.material3.DropdownMenu(expanded, onDismissRequest, modifier, content = content)
    val shape = MaterialTheme.shapes.medium
    // A menu opens from a drop in the bar, but its own rows are not drops.
    CompositionLocalProvider(LocalDrops provides false) { androidx.compose.material3.DropdownMenu(expanded, onDismissRequest, modifier.glass(shape, 1f), shape = shape, shadowElevation = 10.dp, content = content) }
}

@Composable
fun FilterChip(selected: Boolean, onClick: () -> Unit, label: @Composable () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, leadingIcon: @Composable (() -> Unit)? = null, colors: androidx.compose.material3.SelectableChipColors = androidx.compose.material3.FilterChipDefaults.filterChipColors()) {
    if (LocalGlass.current == null) return androidx.compose.material3.FilterChip(selected, onClick, label, modifier, enabled, leadingIcon, colors = colors)
    val source = remember { MutableInteractionSource() }; val c = MaterialTheme.colorScheme
    val look = if (selected) Modifier.glass(CircleShape, 0.2f) else Modifier.border(1.dp, c.outline.copy(alpha = 0.45f), CircleShape)
    Row(
        modifier.minimumInteractiveComponentSize().squeeze(source).then(look).clip(CircleShape).selectable(selected, source, LocalIndication.current, enabled, Role.Checkbox, onClick).defaultMinSize(minHeight = 36.dp).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leadingIcon != null) Box(Modifier.padding(end = 6.dp)) { leadingIcon() }
        else AnimatedVisibility(selected, enter = expandHorizontally(spring(0.7f, 500f)) + fadeIn(), exit = shrinkHorizontally() + fadeOut()) { AppIcon(R.drawable.ic_done, null, Modifier.padding(end = 6.dp).size(16.dp)) }
        CompositionLocalProvider(LocalContentColor provides if (selected) c.onSurface else c.onSurfaceVariant) { ProvideTextStyle(MaterialTheme.typography.labelLarge, label) }
    }
}

/** A drop that slides along a groove. */
@Composable
fun Switch(checked: Boolean, onCheckedChange: ((Boolean) -> Unit)?, modifier: Modifier = Modifier, enabled: Boolean = true) {
    if (LocalGlass.current == null) return androidx.compose.material3.Switch(checked, onCheckedChange, modifier, enabled = enabled)
    val c = MaterialTheme.colorScheme; val at by animateFloatAsState(if (checked) 1f else 0f, spring(0.62f, 420f), label = "switch")
    val groove by animateColorAsState(if (checked) c.primary.copy(alpha = 0.82f) else c.onSurface.copy(alpha = 0.13f), tween(220), label = "groove")
    val tap = if (onCheckedChange == null) Modifier else { val s = remember { MutableInteractionSource() }; Modifier.minimumInteractiveComponentSize().toggleable(checked, s, null, enabled, Role.Switch, onCheckedChange) }
    Box(modifier.then(tap).size(52.dp, 31.dp).graphicsLayer { alpha = if (enabled) 1f else 0.45f }.background(groove, CircleShape).border(1.dp, c.onSurface.copy(alpha = 0.10f), CircleShape)) {
        // The drop is longest in the middle of its way.
        Box(Modifier.layout { m, k ->
            val pad = 2.dp.roundToPx(); val t = at.coerceIn(0f, 1f); val d = 27.dp.toPx(); val w = d * (1 + 0.34f * (1 - abs(2 * t - 1))); val p = m.measure(Constraints.fixed(w.roundToInt(), d.roundToInt()))
            layout(k.maxWidth, k.maxHeight) { p.placeRelative((pad + (k.maxWidth - 2 * pad - w) * at).roundToInt(), pad) }
        }.glass(CircleShape, 0.6f, true))
    }
}

/** A small drop; the tick is drawn into it as with a pen. */
@Composable
fun Checkbox(checked: Boolean, onCheckedChange: ((Boolean) -> Unit)?, modifier: Modifier = Modifier) {
    if (LocalGlass.current == null) return androidx.compose.material3.Checkbox(checked, onCheckedChange, modifier)
    val ink = MaterialTheme.colorScheme.onSurface; val tick by animateFloatAsState(if (checked) 1f else 0f, tween(if (checked) 260 else 120), label = "tick")
    val pop = remember { Animatable(1f) }; val first = remember { booleanArrayOf(true) }
    LaunchedEffect(checked) { if (first[0]) first[0] = false else { pop.snapTo(0.8f); pop.animateTo(1f, spring(0.36f, 460f)) } }
    val path = remember { Path() }; val part = remember { Path() }; val measure = remember { PathMeasure() }
    Box(modifier.size(26.dp).graphicsLayer { scaleX = pop.value; scaleY = pop.value }.glass(RoundedCornerShape(percent = 36), 0.1f, true)) {
        Canvas(Modifier.fillMaxSize()) {
            if (tick <= 0f) return@Canvas
            path.reset(); path.moveTo(size.width * 0.29f, size.height * 0.52f); path.lineTo(size.width * 0.44f, size.height * 0.67f); path.lineTo(size.width * 0.72f, size.height * 0.36f)
            measure.setPath(path, false); part.reset(); measure.getSegment(0f, measure.length * tick, part, true)
            drawPath(part, ink, style = Stroke(2.3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

/** One of the places in the bar below. */
class BarPlace(val icon: Int, val label: Int)

/** The space the floating bar takes from the bottom of a screen, or nothing where there is none. */
val LocalBarSpace = androidx.compose.runtime.compositionLocalOf { 0.dp }
val BAR_SPACE = 84.dp

/** The bar below: a pane that floats above the page, with a drop that flows to the chosen place. */
@Composable
fun FloatingBar(places: List<BarPlace>, chosen: Int, below: Backdrop?, modifier: Modifier = Modifier, go: (Int) -> Unit) {
    // Both ends of the drop move on their own; the one in front is faster, so the drop grows long on its way.
    val start = remember { Animatable(chosen.toFloat()) }; val end = remember { Animatable(chosen.toFloat()) }
    LaunchedEffect(chosen) {
        val right = chosen >= end.targetValue; val fast = spring<Float>(0.78f, 560f); val slow = spring<Float>(0.74f, 210f)
        launch { start.animateTo(chosen.toFloat(), if (right) slow else fast) }; launch { end.animateTo(chosen.toFloat(), if (right) fast else slow) }
    }
    Box(modifier.navigationBarsPadding().padding(14.dp, 0.dp, 14.dp, 8.dp).widthIn(max = 520.dp).fillMaxWidth().height(68.dp).glass(CircleShape, 0.5f, below = below)) {
        Box(Modifier.fillMaxSize().padding(6.dp)) {
            Box(Modifier.layout { m, k ->
                val cell = k.maxWidth / places.size.toFloat(); val long = abs(end.value - start.value)
                val w = (cell * (1 + end.value - start.value)).coerceAtLeast(cell * 0.8f); val h = k.maxHeight * (1 - 0.16f * long.coerceAtMost(1f))
                val p = m.measure(Constraints.fixed(w.roundToInt(), h.roundToInt())); layout(k.maxWidth, k.maxHeight) { p.placeRelative((cell * start.value).roundToInt(), ((k.maxHeight - h) / 2).roundToInt()) }
            }.glass(CircleShape, 0.25f))
            Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) { places.forEachIndexed { i, p -> Place(p, i == chosen, Modifier.weight(1f)) { go(i) } } }
        }
    }
}

@Composable
private fun Place(p: BarPlace, on: Boolean, modifier: Modifier, go: () -> Unit) {
    val source = remember { MutableInteractionSource() }; val c = MaterialTheme.colorScheme; val ink by animateColorAsState(if (on) c.onSurface else c.onSurfaceVariant, label = "place")
    androidx.compose.foundation.layout.Column(
        modifier.fillMaxSize().squeeze(source, 0.9f).clip(CircleShape).selectable(on, source, null, true, Role.Tab, go), Arrangement.spacedBy(2.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
    ) {
        Icon(painterResource(p.icon), null, Modifier.size(24.dp), ink)
        Text(androidx.compose.ui.res.stringResource(p.label), Modifier.padding(horizontal = 2.dp), ink, maxLines = 1, softWrap = false, autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(8.sp, MaterialTheme.typography.labelSmall.fontSize, 0.5.sp), style = MaterialTheme.typography.labelSmall.copy(fontWeight = if (on) FontWeight.Bold else FontWeight.Medium))
    }
}

/** Lets the cards of a screen rise one after the other, once, when the screen is first shown. */
@Composable
fun rememberEntrance(ready: Boolean): (Int) -> Modifier {
    val on = LocalGlass.current != null; var done by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    LaunchedEffect(ready, on) { if (ready && on && !done) { delay(900); done = true } }
    val running = on && !done
    return { i -> if (running) Modifier.rise(i) else Modifier }
}

private fun Modifier.rise(i: Int) = composed {
    val t = remember { Animatable(0f) }
    LaunchedEffect(Unit) { delay(minOf(i, 9) * 38L); t.animateTo(1f, spring(0.82f, 170f)) }
    graphicsLayer { val v = t.value; alpha = (v * 1.6f).coerceIn(0f, 1f); translationY = (1 - v) * 34.dp.toPx(); val k = 0.95f + 0.05f * v; scaleX = k; scaleY = k }
}
