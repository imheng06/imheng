package app.mynotes.ui.home

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import app.mynotes.ui.common.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import app.mynotes.ui.common.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.mynotes.R
import app.mynotes.container
import app.mynotes.data.AttachmentItem
import app.mynotes.domain.FileInfo
import app.mynotes.domain.FileKind
import app.mynotes.domain.clock
import app.mynotes.ui.common.AppIcon
import app.mynotes.ui.common.Body
import app.mynotes.ui.common.EmptyState
import app.mynotes.ui.common.LocalSnackbar
import app.mynotes.ui.common.Page
import app.mynotes.ui.common.Thumbnail
import app.mynotes.ui.common.fileSize
import app.mynotes.ui.editor.icon
import kotlinx.coroutines.launch
import app.mynotes.ui.common.pane
import app.mynotes.ui.common.clear

/** All files of all notes in one place. Files of private notes are left out. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FilesScreen(back: () -> Unit, largest: Boolean, open: (AttachmentItem) -> Unit, note: (String) -> Unit) {
    val context = LocalContext.current; val c = context.container; val scope = rememberCoroutineScope(); val snackbar = LocalSnackbar.current; val res = LocalResources.current
    val all by c.notes.allFiles.collectAsStateWithLifecycle(null); var kind by rememberSaveable { mutableStateOf<FileKind?>(null) }; var large by rememberSaveable { mutableStateOf(largest) }
    val l = all
    Page(stringResource(R.string.attachments), back) { pad ->
        if (l == null) return@Page
        val shown = remember(l, kind, large) { l.filter { kind == null || it.kind == kind }.let { x -> if (large) x.sortedByDescending { it.size } else x } }
        LazyVerticalGrid(GridCells.Adaptive(108.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, pad.calculateTopPadding(), 16.dp, pad.calculateBottomPadding() + 24.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item(key = "f", span = { GridItemSpan(maxLineSpan) }) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                    FilterChip(large, { large = !large }, { Text(stringResource(R.string.largest_first)) }); val have = remember(l) { l.map { it.kind }.toSet() }
                    kindNames.filter { it.first in have }.forEach { (k, n) -> FilterChip(kind == k, { kind = if (kind == k) null else k }, { Text(stringResource(n)) }) }
                }
            }
            if (shown.isEmpty()) item(key = "e", span = { GridItemSpan(maxLineSpan) }) { EmptyState(R.drawable.ic_attach, stringResource(R.string.no_files), modifier = Modifier.padding(top = 48.dp)) }
            items(shown, { it.id }) { a ->
                var menu by remember { mutableStateOf(false) }
                Box {
                    Surface(Modifier.pane(MaterialTheme.shapes.small, 0.2f).combinedClickable(onLongClick = { menu = true }, onLongClickLabel = stringResource(R.string.more)) { open(a) }, shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.surfaceContainerLow.clear, contentColor = MaterialTheme.colorScheme.onSurface) {
                        Column {
                            Box(Modifier.fillMaxWidth().aspectRatio(1f), Alignment.Center) { if (a.kind == FileKind.AUDIO || a.kind == FileKind.FILE) AppIcon(a.kind.icon(), null, Modifier.size(34.dp), MaterialTheme.colorScheme.onSurfaceVariant) else Thumbnail(a.id, 320, a.name, Modifier.fillMaxSize(), key = a.version) }
                            Text(a.name, Modifier.padding(8.dp, 6.dp, 8.dp, 0.dp), maxLines = 1, overflow = TextOverflow.MiddleEllipsis, style = MaterialTheme.typography.labelMedium)
                            val t = remember(a.extra) { FileInfo.of(a.extra).duration }
                            Text((if (t > 0) clock(t) + " · " else "") + fileSize(a.size), Modifier.padding(8.dp, 0.dp, 8.dp, 8.dp), MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem({ Text(stringResource(R.string.show_in_note)) }, { menu = false; note(a.noteId) }, leadingIcon = { AppIcon(R.drawable.ic_note, null) })
                        DropdownMenuItem({ Text(stringResource(R.string.share)) }, { menu = false; scope.launch { runCatching { c.exports.shareFile(context, a) }.onFailure { snackbar.showSnackbar(res.getString(R.string.export_failed)) } } }, leadingIcon = { AppIcon(R.drawable.ic_share, null) })
                    }
                }
            }
            item(key = "p", span = { GridItemSpan(maxLineSpan) }) { Body(stringResource(R.string.files_private), Modifier.padding(top = 8.dp)) }
        }
    }
}
