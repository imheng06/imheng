package app.mynotes.ui.editor

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import app.mynotes.ui.common.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.mynotes.R
import app.mynotes.container
import app.mynotes.data.AttachmentItem
import app.mynotes.domain.Embed
import app.mynotes.domain.FileInfo
import app.mynotes.domain.FileKind
import app.mynotes.domain.clock
import app.mynotes.ui.common.AppIcon
import app.mynotes.ui.common.BarButton
import app.mynotes.ui.common.Thumbnail
import app.mynotes.ui.common.fileSize
import app.mynotes.ui.theme.danger

enum class FileAction { SUMMARY, OPEN, SIZE, RENAME, SHARE, SAVE, TEXT, MARKUP, DELETE, ALL_SMALL, ALL_LARGE }

fun FileKind.icon() = when (this) { FileKind.IMAGE -> R.drawable.ic_image; FileKind.VIDEO -> R.drawable.ic_video; FileKind.AUDIO -> R.drawable.ic_mic; FileKind.PDF -> R.drawable.ic_pdf; FileKind.DRAWING -> R.drawable.ic_pen; FileKind.FILE -> R.drawable.ic_file }

/** How a file looks inside a note. [version] changes when its content was replaced. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FileCard(e: Embed, f: AttachmentItem?, act: (AttachmentItem?, FileAction) -> Unit) = Box(Modifier.padding(vertical = 5.dp).fillMaxWidth()) {
    var menu by remember { mutableStateOf(false) }
    val shape = MaterialTheme.shapes.medium
    val border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    val click = Modifier.clip(shape).combinedClickable(onLongClickLabel = stringResource(R.string.more), onLongClick = { menu = true }) { act(f, FileAction.OPEN) }
    val info = remember(f?.extra) { FileInfo.of(f?.extra.orEmpty()) }
    when {
        f == null -> Surface(Modifier.fillMaxWidth(), shape, MaterialTheme.colorScheme.surfaceVariant) {
            Row(Modifier.padding(14.dp, 10.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                AppIcon(R.drawable.ic_file, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(stringResource(R.string.file_missing), Modifier.weight(1f), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                BarButton(R.drawable.ic_close, R.string.delete) { act(null, FileAction.DELETE) }
            }
        }
        f.kind == FileKind.AUDIO -> Surface(Modifier.fillMaxWidth(), shape, MaterialTheme.colorScheme.surfaceContainerLow, border = border) { AudioCard(f, info, { act(f, FileAction.OPEN) }, { act(f, FileAction.SUMMARY) }) { menu = true } }
        e.small || f.kind == FileKind.FILE -> Surface(Modifier.fillMaxWidth().then(click), shape, MaterialTheme.colorScheme.surfaceContainerLow, border = border) {
            Row(Modifier.heightIn(min = 60.dp).padding(8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                if (f.kind == FileKind.FILE) Box(Modifier.size(44.dp).background(MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.shapes.small), Alignment.Center) { AppIcon(f.kind.icon(), null, tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                else Thumbnail(f.id, 240, null, Modifier.size(44.dp).clip(MaterialTheme.shapes.small), key = f.version)
                Names(f, info, Modifier.weight(1f))
            }
        }
        else -> {
            val ratio = if (f.width > 0 && f.height > 0) f.width.toFloat() / f.height else if (f.kind == FileKind.DRAWING) 1.6f else 0.75f
            // Tall pictures are limited, so that one photo never fills more than about a screen.
            val m = if (ratio < 0.8f) Modifier.widthIn(max = (420 * ratio).dp) else Modifier.widthIn(max = 520.dp)
            Surface(m.then(click), shape, if (f.kind == FileKind.IMAGE) Color.Transparent else MaterialTheme.colorScheme.surfaceContainerLow, border = if (f.kind == FileKind.IMAGE) null else border) {
                Column {
                    Box(Modifier.fillMaxWidth().aspectRatio(ratio.coerceIn(0.3f, 6f)), Alignment.Center) {
                        Thumbnail(f.id, 1080, f.text.take(200).ifBlank { f.name }, Modifier.matchParentSize(), if (f.kind == FileKind.PDF) ContentScale.Fit else ContentScale.Crop, f.version)
                        if (f.kind == FileKind.VIDEO) Box(Modifier.size(56.dp).background(Color(0x99000000), CircleShape), Alignment.Center) { AppIcon(R.drawable.ic_play, stringResource(R.string.play), tint = Color.White) }
                    }
                    if (f.kind == FileKind.PDF || f.kind == FileKind.VIDEO) { HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant); Names(f, info, Modifier.padding(12.dp, 8.dp)) }
                }
            }
        }
    }
    if (f != null) DropdownMenu(menu, { menu = false }) {
        @Composable fun row(icon: Int, label: Int, a: FileAction, danger: Boolean = false) { val c = if (danger) MaterialTheme.colorScheme.danger else MaterialTheme.colorScheme.onSurface; DropdownMenuItem({ Text(stringResource(label), color = c) }, { menu = false; act(f, a) }, leadingIcon = { AppIcon(icon, null, tint = c) }) }
        row(f.kind.icon(), R.string.open, FileAction.OPEN)
        if (f.kind == FileKind.IMAGE || f.kind == FileKind.PDF) row(R.drawable.ic_pen, R.string.markup, FileAction.MARKUP)
        if (f.kind == FileKind.IMAGE || f.kind == FileKind.PDF || f.kind == FileKind.DRAWING) row(R.drawable.ic_textscan, R.string.extract_text, FileAction.TEXT)
        if (f.kind == FileKind.AUDIO) { row(R.drawable.ic_text, R.string.transcript, FileAction.TEXT); if (f.text.isNotBlank() && !f.isPrivate) row(R.drawable.ic_spark, R.string.summarize, FileAction.SUMMARY) }
        if (f.kind != FileKind.AUDIO && f.kind != FileKind.FILE) row(if (e.small) R.drawable.ic_image else R.drawable.ic_list, if (e.small) R.string.view_large else R.string.view_small, FileAction.SIZE)
        row(R.drawable.ic_edit, R.string.rename, FileAction.RENAME)
        row(R.drawable.ic_share, R.string.share, FileAction.SHARE)
        row(R.drawable.ic_download, R.string.save_copy, FileAction.SAVE)
        HorizontalDivider()
        row(R.drawable.ic_trash, R.string.delete, FileAction.DELETE, true)
    }
}

@Composable
private fun Names(f: AttachmentItem, info: FileInfo, m: Modifier) = Column(m) {
    Text(f.name.ifBlank { stringResource(R.string.untitled) }, maxLines = 1, overflow = TextOverflow.MiddleEllipsis, style = MaterialTheme.typography.titleSmall)
    val extra = when { info.pages > 0 -> stringResource(R.string.n_pages, info.pages); info.duration > 0 -> clock(info.duration); else -> null }
    Text(listOfNotNull(extra, fileSize(f.size)).joinToString(" · "), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
}

@Composable
private fun AudioCard(f: AttachmentItem, info: FileInfo, open: () -> Unit, sum: () -> Unit, menu: () -> Unit) {
    val player = LocalContext.current.container.player
    val s by player.state.collectAsStateWithLifecycle()
    val mine = s.id == f.id
    val total = if (mine && s.duration > 0) s.duration else info.duration
    Column(Modifier.padding(start = 8.dp, end = 4.dp, top = 4.dp, bottom = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Surface({ player.toggle(f.id) }, Modifier.padding(4.dp).size(44.dp), shape = CircleShape, color = MaterialTheme.colorScheme.primary) { Box(contentAlignment = Alignment.Center) { AppIcon(if (mine && s.playing) R.drawable.ic_pause else R.drawable.ic_play, stringResource(if (mine && s.playing) R.string.pause else R.string.play), tint = MaterialTheme.colorScheme.onPrimary) } }
            Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                Text(f.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                Text(if (mine && s.failed) stringResource(R.string.open_failed) else if (mine) "${clock(s.position)} / ${clock(total)}" else clock(total), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
            }
            if (mine) TextButton({ player.speed(when (s.speed) { 1f -> 1.5f; 1.5f -> 2f; 2f -> 0.75f; else -> 1f }) }) { Text("${if (s.speed % 1f == 0f) s.speed.toInt().toString() else s.speed.toString()}×") }
            BarButton(R.drawable.ic_text, R.string.transcript, onClick = open)
            BarButton(R.drawable.ic_more, R.string.more, onClick = menu)
        }
        Wave(info.wave, if (mine && total > 0) s.position.toFloat() / total else 0f, Modifier.fillMaxWidth().padding(horizontal = 8.dp).height(34.dp)) { player.seek(f.id, (it * total).toLong()) }
        // Offered once there are words to work with. Locked notes never go to an AI.
        if (f.text.length > 40 && !info.summed && !f.isPrivate) TextButton(sum, Modifier.padding(start = 4.dp)) { AppIcon(R.drawable.ic_spark, null, Modifier.size(18.dp), MaterialTheme.colorScheme.primary); Text(stringResource(R.string.summarize), Modifier.padding(start = 8.dp)) }
    }
}

/** The loudness of a recording. Tapping or dragging moves the playing position. */
@Composable
fun Wave(levels: List<Int>, progress: Float, modifier: Modifier, seek: (Float) -> Unit) {
    val on = MaterialTheme.colorScheme.primary; val off = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
    val label = stringResource(R.string.position)
    Canvas(modifier
        .semantics { contentDescription = label; progressBarRangeInfo = ProgressBarRangeInfo(progress.coerceIn(0f, 1f), 0f..1f); setProgress { seek(it.coerceIn(0f, 1f)); true } }
        .pointerInput(seek) { detectTapGestures { seek((it.x / size.width).coerceIn(0f, 1f)) } }
        .pointerInput(seek) { detectHorizontalDragGestures { c, _ -> c.consume(); seek((c.position.x / size.width).coerceIn(0f, 1f)) } }) {
        val step = 4.dp.toPx(); val w = 2.4.dp.toPx(); val n = (size.width / step).toInt().coerceAtLeast(1)
        for (i in 0 until n) {
            val a = i * levels.size / n; val b = ((i + 1) * levels.size / n).coerceIn(a + 1, maxOf(a + 1, levels.size))
            val v = if (levels.isEmpty()) 8 else (a until b).maxOf { levels.getOrElse(it) { 0 } }
            val h = (size.height * v / 100f).coerceAtLeast(w)
            drawRoundRect(if ((i + 0.5f) / n <= progress) on else off, Offset(i * step, (size.height - h) / 2), Size(w, h), CornerRadius(w / 2))
        }
    }
}

/** A web address on its own line. Nothing is loaded from the internet to show it. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LinkCard(e: Embed, open: () -> Unit, remove: () -> Unit) = Box(Modifier.padding(vertical = 5.dp)) {
    var menu by remember { mutableStateOf(false) }
    Surface(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).combinedClickable(onLongClick = { menu = true }, onClick = open), MaterialTheme.shapes.medium, MaterialTheme.colorScheme.surfaceContainerLow, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Row(Modifier.padding(14.dp, 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            AppIcon(R.drawable.ic_link, null, tint = MaterialTheme.colorScheme.primary)
            Column { Text(e.name.ifBlank { e.url.orEmpty() }, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall); if (e.name.isNotBlank()) Text(e.url.orEmpty(), color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium) }
        }
    }
    DropdownMenu(menu, { menu = false }) { DropdownMenuItem({ Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.danger) }, { menu = false; remove() }) }
}

/** A page inside this note: its icon and its present title. Taking the row away does not delete the page. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PageRow(e: Embed, vm: EditorViewModel, open: () -> Unit, remove: () -> Unit) = Box {
    val notes by vm.pages.collectAsStateWithLifecycle(); val n = notes[e.url.orEmpty().removePrefix(NOTE_LINK)]; val c = MaterialTheme.colorScheme
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).combinedClickable(onLongClick = { menu = true }, onClick = open).heightIn(min = 44.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        if (n?.icon.isNullOrEmpty()) AppIcon(if (n?.locked == true) R.drawable.ic_lock else R.drawable.ic_note, null, Modifier.size(22.dp), c.onSurfaceVariant) else Text(n!!.icon, style = MaterialTheme.typography.titleMedium)
        Text(when { n == null -> e.name.ifBlank { stringResource(R.string.page_gone) }; n.locked -> stringResource(R.string.locked_note); else -> n.title.ifBlank { n.preview.lineSequence().first().ifBlank { stringResource(R.string.untitled) } } },
            Modifier.weight(1f), if (n == null) c.onSurfaceVariant else c.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis, textDecoration = if (n == null) null else androidx.compose.ui.text.style.TextDecoration.Underline, style = MaterialTheme.typography.titleMedium)
    }
    DropdownMenu(menu, { menu = false }) { DropdownMenuItem({ Text(stringResource(R.string.remove_from_note)) }, { menu = false; remove() }) }
}
