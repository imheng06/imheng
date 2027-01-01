package app.mynotes.ui.trash

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.mynotes.R
import app.mynotes.container
import app.mynotes.data.NoteRepository
import app.mynotes.ui.common.BarButton
import app.mynotes.ui.common.Body
import app.mynotes.ui.common.ConfirmDialog
import app.mynotes.ui.common.EmptyState
import app.mynotes.ui.common.LocalSnackbar
import app.mynotes.ui.common.Page
import kotlinx.coroutines.launch
import app.mynotes.ui.theme.danger
import app.mynotes.ui.common.Pane

@Composable
fun TrashScreen(back: () -> Unit) {
    val c = LocalContext.current.container
    val notes by c.notes.trash.collectAsStateWithLifecycle(null)
    var confirm by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val snackbar = LocalSnackbar.current
    val res = LocalResources.current
    val l = notes
    Page(stringResource(R.string.trash), back, { if (!l.isNullOrEmpty()) BarButton(R.drawable.ic_trash, R.string.empty_trash, tint = MaterialTheme.colorScheme.danger) { confirm = "" } }) { pad ->
        if (l == null) return@Page
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, pad.calculateTopPadding(), 16.dp, pad.calculateBottomPadding() + 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item { Body(stringResource(R.string.trash_info), Modifier.padding(4.dp)) }
            if (l.isEmpty()) item { EmptyState(R.drawable.ic_trash, stringResource(R.string.trash_empty), modifier = Modifier.padding(top = 48.dp)) }
            items(l, { it.id }) { n ->
                Pane(Modifier.animateItem().fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerLow) {
                    Column(Modifier.padding(16.dp, 12.dp, 8.dp, 4.dp)) {
                        Text(n.heading.ifBlank { stringResource(if (n.locked) R.string.locked_note else R.string.untitled) }, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                        if (n.preview.isNotBlank()) Text(n.preview.replace('\n', ' '), color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            val left = (NoteRepository.TRASH_DAYS - (System.currentTimeMillis() - (n.deletedAt ?: 0)) / NoteRepository.DAY).toInt().coerceAtLeast(0)
                            Text(pluralStringResource(R.plurals.days_left, left, left), Modifier.weight(1f), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
                            TextButton({ confirm = n.id }) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.danger) }
                            TextButton({ scope.launch { c.notes.restore(listOf(n.id)); snackbar.showSnackbar(res.getString(R.string.restored)) } }) { Text(stringResource(R.string.restore)) }
                        }
                    }
                }
            }
        }
    }
    when (val x = confirm) {
        null -> {}
        "" -> ConfirmDialog(stringResource(R.string.empty_trash), stringResource(R.string.empty_trash_body), stringResource(R.string.delete_forever), dismiss = { confirm = null }) { c.scope.launch { c.notes.emptyTrash() } }
        else -> ConfirmDialog(stringResource(R.string.delete_forever), stringResource(R.string.delete_forever_body), stringResource(R.string.delete_forever), dismiss = { confirm = null }) { c.scope.launch { c.notes.deleteForever(listOf(x)) } }
    }
}
