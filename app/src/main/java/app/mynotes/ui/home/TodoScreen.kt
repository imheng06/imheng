package app.mynotes.ui.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.mynotes.AppContainer
import app.mynotes.R
import app.mynotes.data.Todo
import app.mynotes.data.TodoList
import app.mynotes.domain.Block
import app.mynotes.domain.BlockType
import app.mynotes.domain.RichDoc
import app.mynotes.ui.common.AppIcon
import app.mynotes.ui.common.BarButton
import app.mynotes.ui.common.EmptyState
import app.mynotes.ui.common.LocalSnackbar
import app.mynotes.ui.common.Page
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class TodoViewModel(private val c: AppContainer) : ViewModel() {
    val lists = c.notes.todos().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    private val one = Mutex()

    suspend fun tick(l: TodoList, t: Todo, done: Boolean) = c.notes.tick(l.note.id, t, done)

    /** New items go to one note, which is made when it is first needed. */
    fun add(text: String, title: String) = c.scope.launch {
        one.withLock {
            val line = Block.line(text.trim(), BlockType.CHECK); val id = c.settings.now().todoNote
            val old = c.notes.item(id)?.takeIf { !it.isPrivate && !it.archived }
            if (old != null) c.notes.edit(id) { n -> n.copy(doc = n.doc.copy(blocks = listOf(line) + n.doc.blocks.filterNot { it.text.isBlank() && it.type == BlockType.PARAGRAPH })) }
            else c.settings.setTodoNote(c.notes.create(title, RichDoc(blocks = listOf(line))).id)
        }
    }
}

/** Everything that still has to be done, collected from the checklists of all notes. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun TodoScreen(vm: TodoViewModel, open: (String) -> Unit) {
    val lists by vm.lists.collectAsStateWithLifecycle()
    var text by rememberSaveable { mutableStateOf("") }; var done by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope(); val snackbar = LocalSnackbar.current; val res = LocalResources.current; val title = stringResource(R.string.todo)
    fun add() { if (text.isNotBlank()) { vm.add(text, title); text = "" } }
    fun tick(l: TodoList, t: Todo) = scope.launch {
        val on = !t.done
        if (!vm.tick(l, t, on)) return@launch
        if (on && !done && snackbar.showSnackbar(res.getString(R.string.done_item), res.getString(R.string.undo)) == SnackbarResult.ActionPerformed) vm.tick(l, t, false)
    }
    Page(title, null) { pad ->
        val all = lists ?: return@Page
        val shown = all.mapNotNull { l -> l.items.filter { it.done == done }.takeIf { it.isNotEmpty() }?.let { l to it } }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, pad.calculateTopPadding(), 16.dp, pad.calculateBottomPadding() + 24.dp)) {
            item(key = "add") {
                OutlinedTextField(text, { text = it.take(500).replace('\n', ' ') }, Modifier.fillMaxWidth(), placeholder = { Text(stringResource(R.string.add_todo)) }, singleLine = true, shape = MaterialTheme.shapes.medium,
                    trailingIcon = { BarButton(R.drawable.ic_add, R.string.add, text.isNotBlank(), onClick = ::add) },
                    keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Done), keyboardActions = KeyboardActions { add() })
            }
            item(key = "f") { androidx.compose.foundation.layout.FlowRow(Modifier.padding(vertical = 6.dp), Arrangement.spacedBy(8.dp)) {
                FilterChip(!done, { done = false }, { Text("${stringResource(R.string.unfinished)} ${all.sumOf { l -> l.items.count { !it.done } }}") }); FilterChip(done, { done = true }, { Text("${stringResource(R.string.all_done)} ${all.sumOf { l -> l.items.count { it.done } }}") })
            } }
            if (shown.isEmpty()) item(key = "e") { EmptyState(R.drawable.ic_check, stringResource(if (done) R.string.nothing_here else R.string.todo_empty), if (done) null else stringResource(R.string.todo_empty_body), Modifier.padding(top = 32.dp)) }
            shown.forEach { (l, items) ->
                item(key = l.note.id) {
                    Row(Modifier.animateItem().fillMaxWidth().clip(MaterialTheme.shapes.small).clickable { open(l.note.id) }.heightIn(min = 48.dp).padding(top = 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                        if (l.note.icon.isNotEmpty()) Text(l.note.icon, style = MaterialTheme.typography.titleSmall)
                        Text(l.note.heading.ifBlank { stringResource(R.string.untitled) }, Modifier.weight(1f, false), MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                        AppIcon(R.drawable.ic_chevron, null, Modifier.size(16.dp), MaterialTheme.colorScheme.outline)
                    }
                }
                items(items, { l.note.id + it.index }) { t ->
                    Row(Modifier.animateItem().fillMaxWidth().clip(MaterialTheme.shapes.small).clickable { tick(l, t) }.heightIn(min = 48.dp).padding(start = (minOf(t.indent, 5) * 18).dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                        Checkbox(t.done, null, Modifier.padding(start = 4.dp))
                        Text(t.text, Modifier.weight(1f).padding(vertical = 8.dp), if (t.done) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface, textDecoration = if (t.done) TextDecoration.LineThrough else null, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        }
    }
}
