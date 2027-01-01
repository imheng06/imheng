package app.mynotes.ui.home

import app.mynotes.ui.editor.icon
import app.mynotes.data.AttachmentItem
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import app.mynotes.domain.SearchText
import androidx.compose.ui.unit.dp
import app.mynotes.R
import app.mynotes.data.NoteItem
import app.mynotes.data.db.FolderEntity
import app.mynotes.ui.common.AppIcon
import app.mynotes.ui.common.Thumbnail
import app.mynotes.ui.common.shortDate
import app.mynotes.ui.theme.folderColor
import app.mynotes.ui.theme.pin
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.remember
import app.mynotes.ui.common.pane
import app.mynotes.ui.common.clear
import app.mynotes.ui.theme.squeeze

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun NoteCard(n: NoteItem, grid: Boolean, picked: Boolean, folder: FolderEntity?, modifier: Modifier = Modifier, snippet: String? = null, find: List<String> = emptyList(), longClick: (() -> Unit)? = null, simple: Boolean = false, last: Boolean = true, /** The file in which the search words are. */ hit: AttachmentItem? = null, click: () -> Unit) {
    val source = remember { MutableInteractionSource() }; val shape = if (simple) RectangleShape else MaterialTheme.shapes.medium
    Surface(
    modifier.fillMaxWidth().squeeze(source, 0.97f).pane(shape).clip(shape).combinedClickable(source, LocalIndication.current, onLongClick = longClick, onClick = click).semantics { selected = picked },
    shape = shape, color = if (picked) MaterialTheme.colorScheme.primaryContainer else if (simple) MaterialTheme.colorScheme.background else MaterialTheme.colorScheme.surfaceContainerLow.clear, contentColor = MaterialTheme.colorScheme.onSurface,
    border = if (picked && !simple) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
) {
    Column {
        if (grid && n.firstImageId != null && !n.locked) Thumbnail(n.firstImageId, 480, null, Modifier.fillMaxWidth().height(110.dp))
        Row(Modifier.padding(if (simple) 4.dp else 16.dp, 13.dp)) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val untitled = stringResource(if (n.locked) R.string.locked_note else R.string.untitled)
                    if (n.icon.isNotEmpty()) Text(n.icon, Modifier.padding(end = 8.dp), style = MaterialTheme.typography.titleMedium)
                    Text(marked(n.heading.ifBlank { untitled }, find, MaterialTheme.colorScheme.primary.copy(alpha = 0.3f)), Modifier.weight(1f), if (n.heading.isBlank()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface, maxLines = if (grid) 2 else 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                    if (n.isPrivate) AppIcon(if (n.locked) R.drawable.ic_lock else R.drawable.ic_unlock, stringResource(R.string.locked_note), Modifier.padding(start = 6.dp).size(17.dp), MaterialTheme.colorScheme.onSurfaceVariant)
                    if (n.pinned) AppIcon(R.drawable.ic_pin, stringResource(R.string.pinned), Modifier.padding(start = 6.dp).size(17.dp), MaterialTheme.colorScheme.pin)
                }
                val text = if (n.locked) stringResource(R.string.locked_hint) else snippet ?: n.below
                if (text.isNotBlank()) Text(marked(if (grid) text else text.replace('\n', ' '), find, MaterialTheme.colorScheme.primary.copy(alpha = 0.3f)), Modifier.padding(top = 2.dp), MaterialTheme.colorScheme.onSurfaceVariant, maxLines = if (grid) 6 else 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                if (hit != null && !n.locked) Row(Modifier.padding(top = 6.dp).background(MaterialTheme.colorScheme.surfaceContainerHigh, CircleShape).padding(10.dp, 4.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                    AppIcon(hit.kind.icon(), null, Modifier.size(15.dp), MaterialTheme.colorScheme.primary)
                    Text(marked(hit.name, find, MaterialTheme.colorScheme.primary.copy(alpha = 0.3f)), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
                }
                Row(Modifier.padding(top = 6.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                    @Composable fun small(t: String, m: Modifier = Modifier) = Text(t, m, MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
                    small(shortDate(n.updatedAt), if (simple) Modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.shapes.extraSmall).padding(horizontal = 6.dp) else Modifier)
                    if (n.checkTotal > 0) small("✓ ${n.checkDone}/${n.checkTotal}")
                    if (n.attachmentCount > 0) Row(verticalAlignment = Alignment.CenterVertically) { AppIcon(R.drawable.ic_attach, pluralStringResource(R.plurals.n_files, n.attachmentCount, n.attachmentCount), Modifier.size(14.dp), MaterialTheme.colorScheme.onSurfaceVariant); small(" ${n.attachmentCount}") }
                    if (folder != null) Row(Modifier.weight(1f, false), verticalAlignment = Alignment.CenterVertically) { if (folder.icon.isEmpty()) AppIcon(R.drawable.ic_folder, null, Modifier.size(14.dp), folderColor(folder.color)) else Text(folder.icon, style = MaterialTheme.typography.labelSmall); Spacer(Modifier.width(4.dp)); small(folder.name) }
                }
            }
            if (!grid && n.firstImageId != null && !n.locked) Thumbnail(n.firstImageId, 240, null, Modifier.padding(start = 12.dp).size(64.dp).clip(MaterialTheme.shapes.small))
        }
        if (simple && !last) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}
}

/** Puts a colour behind every word that was searched for. */
private fun marked(s: String, find: List<String>, color: Color): AnnotatedString = if (find.isEmpty()) AnnotatedString(s) else buildAnnotatedString {
    append(s)
    for (t in find) { var from = 0; while (true) { val r = SearchText.find(s, t, from) ?: break; addStyle(SpanStyle(background = color), r.first, r.last + 1); from = r.last + 1 } }
}
