package app.mynotes.ui.editor

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import app.mynotes.ui.common.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.height
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import app.mynotes.R
import app.mynotes.ui.theme.LocalFill
import app.mynotes.domain.Align
import app.mynotes.domain.BlockType
import app.mynotes.ui.common.AppIcon
import app.mynotes.ui.common.BarButton
import app.mynotes.ui.theme.LocalDark
import app.mynotes.ui.theme.markColors
import app.mynotes.ui.theme.page
import app.mynotes.ui.theme.textColors
import app.mynotes.ui.theme.LocalGlass
import app.mynotes.ui.theme.glass
import androidx.compose.foundation.shape.RoundedCornerShape

enum class Add { PHOTOS, CAMERA, SCAN, TEXT, AUDIO, DRAWING, FILE, TABLE, DIVIDER, LINK, NOTE, PAGE }

/** In glass the bar floats a little above the lower edge. */
@Composable
private fun barSpace() = if (LocalGlass.current == null) Modifier else Modifier.navigationBarsPadding().padding(12.dp, 6.dp, 12.dp, 8.dp).glass(RoundedCornerShape(28.dp), 0.5f)

@Composable
private fun Toggle(icon: Int, label: Int, on: Boolean, enabled: Boolean = true, click: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val name = stringResource(label)
    Box(Modifier.size(46.dp, 44.dp).clip(MaterialTheme.shapes.small).background(if (on) c.primaryContainer else Color.Transparent).clickable(enabled, role = Role.Button, onClick = click).semantics { selected = on; contentDescription = name }, Alignment.Center) {
        AppIcon(icon, null, tint = (if (on) c.onPrimaryContainer else c.onSurface).copy(alpha = if (enabled) 1f else 0.35f))
    }
}

/** The bar below the text. It shows what fits the moment: things to add, or formatting for selected text. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun EditorBar(s: EditorStatus, e: RichEditText, add: (Add) -> Unit) = Surface(barSpace(), if (LocalGlass.current != null) RoundedCornerShape(28.dp) else androidx.compose.ui.graphics.RectangleShape, MaterialTheme.colorScheme.page, MaterialTheme.colorScheme.onBackground) {
    var format by rememberSaveable { mutableStateOf(false) }
    var more by remember { mutableStateOf(false) }
    // The panel takes the place of the keyboard, so the text stays visible above it. The selection stays.
    fun show(on: Boolean) { format = on; val m = e.context.getSystemService(android.view.inputmethod.InputMethodManager::class.java); if (on) m.hideSoftInputFromWindow(e.windowToken, 0) else if (e.isFocused) m.showSoftInput(e, 0) }
    val keyboard = WindowInsets.isImeVisible; var was by remember { mutableStateOf(keyboard) }
    // Tapping the text brings the keyboard back and closes the panel.
    LaunchedEffect(keyboard) { if (keyboard && !was) format = false; was = keyboard }
    val glass = LocalGlass.current != null
    Column(if (glass) Modifier else Modifier.navigationBarsPadding()) {
        if (!glass) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        AnimatedVisibility(format) { FormatPanel(s, e, { show(false) }) { add(Add.LINK) } }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = if (glass) 12.dp else 8.dp, vertical = if (glass) 6.dp else 3.dp), Arrangement.spacedBy(2.dp), Alignment.CenterVertically) {
            Toggle(R.drawable.ic_text, R.string.format, format) { show(!format) }
            if (s.selecting && !format) {
                Toggle(R.drawable.ic_bold, R.string.bold, Inline.BOLD in s.inline) { e.toggleInline(Inline.BOLD) }
                Toggle(R.drawable.ic_italic, R.string.italic, Inline.ITALIC in s.inline) { e.toggleInline(Inline.ITALIC) }
                Toggle(R.drawable.ic_underline, R.string.underline, Inline.UNDERLINE in s.inline) { e.toggleInline(Inline.UNDERLINE) }
                Toggle(R.drawable.ic_strike, R.string.strike, Inline.STRIKE in s.inline) { e.toggleInline(Inline.STRIKE) }
                Toggle(R.drawable.ic_marker, R.string.highlight, s.highlight > 0) { e.highlight(if (s.highlight > 0) 0 else 1) }
                Toggle(R.drawable.ic_link, R.string.link, s.link != null) { add(Add.LINK) }
            } else {
                Toggle(R.drawable.ic_check, R.string.checklist, s.type == BlockType.CHECK) { e.toggleLine(BlockType.CHECK) }
                Toggle(R.drawable.ic_table, R.string.table, false) { add(Add.TABLE) }
                Toggle(R.drawable.ic_camera, R.string.camera, false) { add(Add.CAMERA) }
                Toggle(R.drawable.ic_mic, R.string.record_audio, false) { add(Add.AUDIO) }
                Toggle(R.drawable.ic_pen, R.string.draw, false) { add(Add.DRAWING) }
                Box {
                    Toggle(R.drawable.ic_add, R.string.attach, more) { more = true }
                    DropdownMenu(more, { more = false }) {
                        @Composable fun row(icon: Int, label: Int, a: Add) = DropdownMenuItem({ Text(stringResource(label)) }, { more = false; add(a) }, leadingIcon = { AppIcon(icon, null) })
                        row(R.drawable.ic_image, R.string.attach_photos, Add.PHOTOS); row(R.drawable.ic_scan, R.string.scan_document, Add.SCAN); row(R.drawable.ic_textscan, R.string.scan_text, Add.TEXT)
                        row(R.drawable.ic_attach, R.string.attach_file, Add.FILE); HorizontalDivider()
                        row(R.drawable.ic_note, R.string.new_page, Add.PAGE)
                        row(R.drawable.ic_link, R.string.link, Add.LINK); row(R.drawable.ic_link, R.string.link_note, Add.NOTE); row(R.drawable.ic_divider, R.string.divider, Add.DIVIDER)
                    }
                }
            }
        }
    }
}

@Composable
private fun RowScope.Segments(n: Int, content: @Composable RowScope.() -> Unit) = Row(Modifier.weight(n.toFloat()).clip(MaterialTheme.shapes.medium), Arrangement.spacedBy(1.dp), content = content)

@Composable
private fun RowScope.Seg(icon: Int, label: Int, on: Boolean, enabled: Boolean = true, click: () -> Unit) {
    val c = MaterialTheme.colorScheme; val name = stringResource(label)
    Box(Modifier.weight(1f).height(46.dp).background(if (on) LocalFill.current.first else c.surfaceVariant).clickable(enabled, role = Role.Button, onClick = click).semantics { selected = on; contentDescription = name }, Alignment.Center) {
        AppIcon(icon, null, tint = (if (on) LocalFill.current.second else c.onSurface).copy(alpha = if (enabled) 1f else 0.35f))
    }
}

@Composable
private fun FormatPanel(s: EditorStatus, e: RichEditText, close: () -> Unit, link: () -> Unit) = Column(Modifier.heightIn(max = 330.dp).verticalScroll(rememberScrollState()).padding(top = 6.dp, bottom = 8.dp), Arrangement.spacedBy(8.dp)) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) { Text(stringResource(R.string.format), style = MaterialTheme.typography.titleMedium); IconButton(close) { AppIcon(R.drawable.ic_close, stringResource(R.string.close)) } }
    val row = Modifier.fillMaxWidth()
    Row(row.horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp), Arrangement.spacedBy(6.dp)) {
        @Composable fun style(t: BlockType, label: Int) {
            val on = s.type == t; val c = MaterialTheme.colorScheme
            Box(Modifier.heightIn(min = 44.dp).clip(MaterialTheme.shapes.small).background(if (on) c.primaryContainer else c.surfaceVariant).clickable(role = Role.Button) { if (t == BlockType.PARAGRAPH) { if (s.type != t) e.toggleLine(s.type) } else e.toggleLine(t) }.semantics { selected = on }.padding(horizontal = 14.dp), Alignment.Center) {
                val ty = MaterialTheme.typography
                Text(stringResource(label), color = if (on) c.onPrimaryContainer else c.onSurface, maxLines = 1, fontFamily = if (t == BlockType.MONO) FontFamily.Monospace else null, style = when (t) { BlockType.TITLE -> ty.titleLarge; BlockType.HEADING -> ty.titleMedium; BlockType.SUBHEADING -> ty.titleSmall; else -> ty.bodyMedium })
            }
        }
        style(BlockType.TITLE, R.string.style_title); style(BlockType.HEADING, R.string.heading); style(BlockType.SUBHEADING, R.string.style_subheading); style(BlockType.PARAGRAPH, R.string.style_body); style(BlockType.MONO, R.string.style_mono)
    }
    val line = row.padding(horizontal = 10.dp)
    Row(line, Arrangement.spacedBy(8.dp)) {
        Segments(4) {
            Seg(R.drawable.ic_bold, R.string.bold, Inline.BOLD in s.inline) { e.toggleInline(Inline.BOLD) }
            Seg(R.drawable.ic_italic, R.string.italic, Inline.ITALIC in s.inline) { e.toggleInline(Inline.ITALIC) }
            Seg(R.drawable.ic_underline, R.string.underline, Inline.UNDERLINE in s.inline) { e.toggleInline(Inline.UNDERLINE) }
            Seg(R.drawable.ic_strike, R.string.strike, Inline.STRIKE in s.inline) { e.toggleInline(Inline.STRIKE) }
        }
        Segments(2) { Seg(R.drawable.ic_marker, R.string.highlight, s.highlight > 0) { e.highlight(if (s.highlight > 0) 0 else 1) }; Seg(R.drawable.ic_link, R.string.link, s.link != null, click = link) }
    }
    Row(line, Arrangement.spacedBy(8.dp)) {
        Segments(3) {
            Seg(R.drawable.ic_bullets, R.string.bullets, s.type == BlockType.BULLET) { e.toggleLine(BlockType.BULLET) }
            Seg(R.drawable.ic_dash, R.string.dashes, s.type == BlockType.DASH) { e.toggleLine(BlockType.DASH) }
            Seg(R.drawable.ic_numbers, R.string.numbers, s.type == BlockType.NUMBERED) { e.toggleLine(BlockType.NUMBERED) }
        }
        Segments(2) { Seg(R.drawable.ic_outdent, R.string.outdent, false, s.indent > 0) { e.indent(-1) }; Seg(R.drawable.ic_indent, R.string.indent, false) { e.indent(1) } }
        Segments(1) { Seg(R.drawable.ic_quote, R.string.style_quote, s.type == BlockType.QUOTE) { e.toggleLine(BlockType.QUOTE) } }
    }
    Row(line, Arrangement.spacedBy(8.dp)) {
        Segments(3) {
            Seg(R.drawable.ic_align_left, R.string.align_start, s.align == Align.START) { e.align(Align.START) }
            Seg(R.drawable.ic_align_center, R.string.align_center, s.align == Align.CENTER) { e.align(Align.CENTER) }
            Seg(R.drawable.ic_align_right, R.string.align_end, s.align == Align.END) { e.align(Align.END) }
        }
        Segments(2) { Seg(R.drawable.ic_up, R.string.move_line_up, false) { e.moveLine(-1) }; Seg(R.drawable.ic_down, R.string.move_line_down, false) { e.moveLine(1) } }
        Segments(1) { Seg(R.drawable.ic_eraser, R.string.clear_format, false) { e.clearFormat() } }
    }
    val dark = LocalDark.current
    Row(row.horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp, vertical = 2.dp), Arrangement.spacedBy(2.dp), Alignment.CenterVertically) {
        AppIcon(R.drawable.ic_colour, null, Modifier.padding(end = 4.dp).size(20.dp), MaterialTheme.colorScheme.onSurfaceVariant)
        val names = listOf(R.string.color_none, R.string.color_red, R.string.color_orange, R.string.color_green, R.string.color_blue, R.string.color_purple, R.string.color_grey)
        textColors(dark).forEachIndexed { i, c -> Dot(if (i == 0) MaterialTheme.colorScheme.onSurface else Color(c), s.color == i, stringResource(R.string.text_color, stringResource(names[i]))) { e.colour(i) } }
        AppIcon(R.drawable.ic_marker, null, Modifier.padding(start = 14.dp, end = 4.dp).size(20.dp), MaterialTheme.colorScheme.onSurfaceVariant)
        val marks = listOf(R.string.color_none, R.string.color_yellow, R.string.color_pink, R.string.color_green, R.string.color_blue, R.string.color_purple)
        markColors(dark).forEachIndexed { i, c -> Dot(if (i == 0) MaterialTheme.colorScheme.page else Color(c), s.highlight == i, stringResource(R.string.highlight_color, stringResource(marks[i]))) { e.highlight(i) } }
    }
}

@Composable
fun Dot(c: Color, on: Boolean, label: String, click: () -> Unit) = Box(Modifier.size(40.dp).clip(CircleShape).clickable(role = Role.RadioButton, onClick = click).semantics { selected = on; contentDescription = label }, Alignment.Center) {
    Box(Modifier.size(if (on) 32.dp else 26.dp).border(if (on) 2.dp else 1.dp, if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.5f), CircleShape).padding(if (on) 5.dp else 0.dp).background(c, CircleShape))
}

/** Finds and replaces text inside the note. */
@Composable
fun FindBar(e: RichEditText, close: () -> Unit) = Surface(color = MaterialTheme.colorScheme.page) {
    var q by rememberSaveable { mutableStateOf("") }; var with by rememberSaveable { mutableStateOf("") }; var replacing by rememberSaveable { mutableStateOf(false) }
    var total by remember { mutableIntStateOf(0) }; var at by remember { mutableIntStateOf(0) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(q) { total = e.find(q); at = if (total > 0) e.findStep(1) else 0 }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Column(Modifier.statusBarsPadding().padding(horizontal = 4.dp, vertical = 6.dp)) {
        @Composable fun field(v: String, hint: Int, m: Modifier, action: () -> Unit, change: (String) -> Unit) = Box(m.background(MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.shapes.small).padding(12.dp, 9.dp)) {
            if (v.isEmpty()) Text(stringResource(hint), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
            BasicTextField(v, change, Modifier.fillMaxWidth(), textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface), singleLine = true, cursorBrush = SolidColor(MaterialTheme.colorScheme.primary), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions { action() })
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            BarButton(R.drawable.ic_close, R.string.close, onClick = close)
            field(q, R.string.find_in_note, Modifier.weight(1f).focusRequester(focus), { at = e.findStep(1) }) { q = it }
            Text("$at/$total", Modifier.padding(horizontal = 8.dp).widthIn(min = 34.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
            BarButton(R.drawable.ic_up, R.string.find_previous, total > 0) { at = e.findStep(-1) }
            BarButton(R.drawable.ic_down, R.string.find_next, total > 0) { at = e.findStep(1) }
            BarButton(R.drawable.ic_edit, R.string.replace) { replacing = !replacing }
        }
        if (replacing) Row(Modifier.padding(start = 48.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            field(with, R.string.replace_with, Modifier.weight(1f), {}) { with = it }
            TextButton({ e.replaceFound(q, with); total = e.find(q); at = if (total > 0) e.findStep(1) else 0 }, enabled = at > 0) { Text(stringResource(R.string.replace)) }
            TextButton({ e.replaceAll(q, with); total = e.find(q); at = 0 }, enabled = total > 0) { Text(stringResource(R.string.replace_all)) }
        }
    }
}
