package app.mynotes.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.mynotes.AppContainer
import app.mynotes.R
import app.mynotes.container
import app.mynotes.data.AppSettings
import app.mynotes.data.FolderDeletion
import app.mynotes.data.FolderTree
import app.mynotes.data.NoteItem
import app.mynotes.data.SortOrder
import app.mynotes.data.ViewMode
import app.mynotes.data.db.FolderEntity
import app.mynotes.ui.common.AppIcon
import app.mynotes.ui.common.BarButton
import app.mynotes.ui.common.DeleteFolderDialog
import app.mynotes.ui.common.EmptyState
import app.mynotes.ui.common.FolderDialog
import app.mynotes.ui.common.FolderPicker
import app.mynotes.ui.common.LocalSnackbar
import app.mynotes.ui.common.Thumbnail
import app.mynotes.ui.common.shortDate
import app.mynotes.ui.theme.folderColor
import app.mynotes.ui.theme.pin
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.text.Collator
import java.util.Locale

class NoteSection(val title: Int?, val notes: List<NoteItem>)

data class NotesUi(val sections: List<NoteSection>, val tree: FolderTree, val counts: Map<String, Int>, val settings: AppSettings, val total: Int)

class NotesViewModel(private val c: AppContainer, private val folderId: String?) : ViewModel() {
    val ui = combine(c.notes.active, c.folders.tree, c.settings.settings) { all, tree, s ->
        val here = if (folderId == null) all else all.filter { it.folderId == folderId }
        NotesUi(sections(here, s.sort), tree, counts(all, tree), s, here.size)
    }.flowOn(kotlinx.coroutines.Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private fun sections(l: List<NoteItem>, sort: SortOrder): List<NoteSection> {
        val order: Comparator<NoteItem> = when (sort) {
            SortOrder.EDITED -> compareByDescending { it.updatedAt }
            SortOrder.CREATED -> compareByDescending { it.createdAt }
            SortOrder.MANUAL -> compareBy<NoteItem> { it.position }.thenByDescending { it.createdAt }
            // Collator knows the Khmer alphabet; untitled notes come last.
            SortOrder.TITLE -> Collator.getInstance(Locale.getDefault()).let { c -> compareBy<NoteItem> { it.title.isBlank() }.thenComparing({ it.title }, c) }
        }
        val (pinned, rest) = l.sortedWith(order).partition { it.pinned }
        val out = ArrayList<NoteSection>()
        if (pinned.isNotEmpty()) out.add(NoteSection(R.string.pinned, pinned))
        if (sort == SortOrder.EDITED) {
            val week = System.currentTimeMillis() - 7 * 86_400_000L
            val (recent, older) = rest.partition { it.updatedAt >= week }
            if (recent.isNotEmpty()) out.add(NoteSection(R.string.recent, recent))
            if (older.isNotEmpty()) out.add(NoteSection(R.string.older, older))
        } else if (rest.isNotEmpty()) out.add(NoteSection(R.string.all_notes, rest))
        return out
    }

    /** Notes per folder, including the folders inside it. */
    private fun counts(all: List<NoteItem>, tree: FolderTree): Map<String, Int> {
        val direct = all.groupingBy { it.folderId }.eachCount()
        return tree.folders.associate { f -> f.id to tree.subtree(f.id).sumOf { direct[it] ?: 0 } }
    }

    fun setSort(s: SortOrder) = viewModelScope.launch { c.settings.setSort(s) }
    fun setView(v: ViewMode) = viewModelScope.launch { c.settings.setView(v) }
    fun pin(ids: Set<String>, v: Boolean) = viewModelScope.launch { c.notes.setPinned(ids, v) }
    fun move(ids: Set<String>, to: String?) = viewModelScope.launch { c.notes.move(ids, to) }
    fun trash(ids: Set<String>) = viewModelScope.launch { c.notes.trash(ids) }
    fun restore(ids: Set<String>) = viewModelScope.launch { c.notes.restore(ids) }
    fun saveFolder(id: String?, parent: String?, name: String, color: Int) = viewModelScope.launch {
        if (id == null) c.folders.create(name, parent, color) else c.folders.update(id) { it.copy(name = name, color = color) }
    }
    fun updateFolder(id: String, f: (FolderEntity) -> FolderEntity) = viewModelScope.launch { c.folders.update(id, f) }
    fun moveFolder(id: String, to: String?) = viewModelScope.launch { c.folders.move(id, to) }
    fun deleteFolder(id: String, how: FolderDeletion) = c.scope.launch { c.folders.delete(id, how) }
}

/** The home screen, or the content of one folder. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun NotesScreen(vm: NotesViewModel, folderId: String?, openNote: (String) -> Unit, newNote: () -> Unit, openFolder: (String) -> Unit, search: () -> Unit, settings: () -> Unit, back: () -> Unit) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    var picked by rememberSaveable { mutableStateOf(emptySet<String>()) }
    var dialog by remember { mutableStateOf<String?>(null) }
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val res = LocalResources.current
    val u = ui
    val folder = u?.tree?.byId?.get(folderId)
    val selecting = picked.isNotEmpty()
    BackHandler(selecting) { picked = emptySet() }

    fun trash(ids: Set<String>) {
        vm.trash(ids); picked = emptySet()
        scope.launch { if (snackbar.showSnackbar(res.getString(R.string.moved_to_trash), res.getString(R.string.undo)) == SnackbarResult.ActionPerformed) vm.restore(ids) }
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing, containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
        floatingActionButton = {
            if (!selecting && u != null) FloatingActionButton(newNote, containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary, shape = MaterialTheme.shapes.large) {
                AppIcon(R.drawable.ic_add, stringResource(R.string.new_note), tint = MaterialTheme.colorScheme.onPrimary)
            }
        },
        topBar = {
            val colors = TopAppBarDefaults.topAppBarColors(containerColor = if (selecting) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.background)
            if (selecting) TopAppBar(
                colors = colors, title = { Text(pluralStringResource(R.plurals.n_selected, picked.size, picked.size), style = MaterialTheme.typography.titleMedium) },
                navigationIcon = { BarButton(R.drawable.ic_close, R.string.close) { picked = emptySet() } },
                actions = {
                    val all = u?.sections?.flatMap { it.notes }.orEmpty().filter { it.id in picked }
                    val pinned = all.isNotEmpty() && all.all { it.pinned }
                    BarButton(R.drawable.ic_pin, if (pinned) R.string.unpin else R.string.pin) { vm.pin(picked, !pinned); picked = emptySet() }
                    BarButton(R.drawable.ic_folder, R.string.move) { dialog = "move" }
                    BarButton(R.drawable.ic_trash, R.string.delete) { trash(picked) }
                },
            ) else TopAppBar(
                colors = colors,
                title = {
                    if (folderId == null) Text(stringResource(R.string.app_name), Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMedium)
                    else Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (folder != null) AppIcon(R.drawable.ic_folder, null, tint = folderColor(folder.color))
                        Text(folder?.name.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleLarge)
                    }
                },
                navigationIcon = { if (folderId != null) BarButton(R.drawable.ic_back, R.string.back, onClick = back) },
                actions = {
                    if (folderId == null) BarButton(R.drawable.ic_settings, R.string.settings, onClick = settings)
                    else if (folder != null) FolderMenu(folder, { vm.updateFolder(folder.id, it) }, { dialog = it })
                },
            )
        },
    ) { pad ->
        if (u == null) return@Scaffold
        val grid = u.settings.view == ViewMode.GRID
        LazyVerticalStaggeredGrid(
            StaggeredGridCells.Adaptive(if (grid) 156.dp else 340.dp), Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp, pad.calculateTopPadding(), 16.dp, pad.calculateBottomPadding() + 88.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalItemSpacing = 10.dp,
        ) {
            if (folderId == null) item(key = "search", span = StaggeredGridItemSpan.FullLine) { SearchButton(search) }
            val inside = u.tree.childrenOf(folderId)
            if (folderId == null || inside.isNotEmpty()) item(key = "folders", span = StaggeredGridItemSpan.FullLine) {
                FolderStrip(inside, u.counts, openFolder) { dialog = "new" }
            }
            if (u.total == 0) item(key = "empty", span = StaggeredGridItemSpan.FullLine) {
                if (folderId == null) EmptyState(R.drawable.ic_edit, stringResource(R.string.empty_home_title), stringResource(R.string.empty_home_body), Modifier.padding(top = 32.dp))
                else EmptyState(R.drawable.ic_folder, stringResource(R.string.empty_folder), modifier = Modifier.padding(top = 32.dp))
            }
            u.sections.forEachIndexed { i, s ->
                item(key = "h${s.title}", span = StaggeredGridItemSpan.FullLine) {
                    Row(Modifier.fillMaxWidth().padding(top = 6.dp).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(s.title!!), Modifier.weight(1f).semantics { heading() }, MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.titleSmall)
                        if (i == 0) SortAndView(u.settings, vm::setSort, vm::setView)
                    }
                }
                items(s.notes, { it.id }) { n ->
                    NoteCard(
                        n, grid, n.id in picked, if (folderId == null) u.tree.byId[n.folderId] else null, Modifier.animateItem(),
                        click = { if (selecting) picked = if (n.id in picked) picked - n.id else picked + n.id else openNote(n.id) },
                        longClick = { picked = if (n.id in picked) picked - n.id else picked + n.id },
                    )
                }
            }
        }
    }

    if (u != null) when (dialog) {
        "new" -> FolderDialog(null, { dialog = null }) { n, col -> vm.saveFolder(null, folderId, n, col) }
        "edit" -> if (folder != null) FolderDialog(folder, { dialog = null }) { n, col -> vm.saveFolder(folder.id, null, n, col) }
        "delete" -> if (folder != null) DeleteFolderDialog(folder, u.tree, u.counts[folder.id] ?: 0, { dialog = null }) { vm.deleteFolder(folder.id, it); back() }
        "parent" -> if (folder != null) FolderPicker(u.tree, stringResource(R.string.parent_folder), folder.parentId, u.tree.subtree(folder.id), { dialog = null }) { vm.moveFolder(folder.id, it) }
        "move" -> FolderPicker(u.tree, stringResource(R.string.move), folderId, emptySet(), { dialog = null }) { vm.move(picked, it); picked = emptySet() }
    }
}

@Composable
private fun SearchButton(onClick: () -> Unit) = Surface(onClick, Modifier.fillMaxWidth().padding(vertical = 4.dp), shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
    Row(Modifier.heightIn(min = 52.dp).padding(horizontal = 18.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        AppIcon(R.drawable.ic_search, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(stringResource(R.string.search_hint), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun FolderStrip(folders: List<FolderEntity>, counts: Map<String, Int>, open: (String) -> Unit, create: () -> Unit) = Column {
    Text(stringResource(R.string.folders), Modifier.padding(top = 10.dp, bottom = 8.dp).semantics { heading() }, MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.titleSmall)
    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        items(folders, { it.id }) { f ->
            Surface({ open(f.id) }, Modifier.width(136.dp), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerLow) {
                Column(Modifier.padding(14.dp, 12.dp)) {
                    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                        AppIcon(R.drawable.ic_folder, null, tint = folderColor(f.color))
                        if (f.pinned) AppIcon(R.drawable.ic_pin, stringResource(R.string.pinned), Modifier.size(16.dp), MaterialTheme.colorScheme.pin)
                    }
                    Text(f.name, Modifier.padding(top = 6.dp), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                    val n = counts[f.id] ?: 0
                    Text(pluralStringResource(R.plurals.n_notes, n, n), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        item(key = "new") {
            Surface(create, Modifier.width(120.dp), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.background, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
                Column(Modifier.padding(14.dp, 12.dp)) {
                    AppIcon(R.drawable.ic_add, null, tint = MaterialTheme.colorScheme.primary)
                    Text(stringResource(R.string.new_folder), Modifier.padding(top = 6.dp), MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                    Text("", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun SortAndView(s: AppSettings, sort: (SortOrder) -> Unit, view: (ViewMode) -> Unit) = Row {
    var open by remember { mutableStateOf(false) }
    Box {
        BarButton(R.drawable.ic_sort, R.string.sort, tint = MaterialTheme.colorScheme.onSurfaceVariant) { open = true }
        DropdownMenu(open, { open = false }) {
            listOf(SortOrder.EDITED to R.string.sort_edited, SortOrder.CREATED to R.string.sort_created, SortOrder.TITLE to R.string.sort_title).forEach { (o, l) ->
                DropdownMenuItem({ Text(stringResource(l)) }, { sort(o); open = false }, Modifier.semantics { selected = o == s.sort }, leadingIcon = { RadioButton(o == s.sort, null) })
            }
        }
    }
    val grid = s.view == ViewMode.GRID
    BarButton(if (grid) R.drawable.ic_list else R.drawable.ic_grid, if (grid) R.string.view_list else R.string.view_grid, tint = MaterialTheme.colorScheme.onSurfaceVariant) { view(if (grid) ViewMode.LIST else ViewMode.GRID) }
}

@Composable
private fun FolderMenu(f: FolderEntity, update: ((FolderEntity) -> FolderEntity) -> Unit, dialog: (String) -> Unit) = Box {
    var open by remember { mutableStateOf(false) }
    BarButton(R.drawable.ic_more, R.string.more) { open = true }
    DropdownMenu(open, { open = false }) {
        @Composable fun row(icon: Int, label: Int, danger: Boolean = false, f: () -> Unit) {
            val c = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
            DropdownMenuItem({ Text(stringResource(label), color = c) }, { open = false; f() }, leadingIcon = { AppIcon(icon, null, tint = c) })
        }
        row(R.drawable.ic_edit, R.string.edit_folder) { dialog("edit") }
        row(R.drawable.ic_pin, if (f.pinned) R.string.unpin else R.string.pin) { update { it.copy(pinned = !it.pinned) } }
        row(R.drawable.ic_add, R.string.new_subfolder) { dialog("new") }
        row(R.drawable.ic_folder, R.string.parent_folder) { dialog("parent") }
        row(if (f.aiHidden) R.drawable.ic_eye else R.drawable.ic_eye_off, if (f.aiHidden) R.string.show_to_claude else R.string.hide_from_claude) { update { it.copy(aiHidden = !it.aiHidden) } }
        HorizontalDivider()
        row(R.drawable.ic_trash, R.string.delete_folder, danger = true) { dialog("delete") }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun NoteCard(n: NoteItem, grid: Boolean, picked: Boolean, folder: FolderEntity?, modifier: Modifier = Modifier, snippet: String? = null, longClick: (() -> Unit)? = null, click: () -> Unit) = Surface(
    modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).combinedClickable(onLongClick = longClick, onClick = click).semantics { selected = picked },
    shape = MaterialTheme.shapes.medium, color = if (picked) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
    border = if (picked) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
) {
    Column {
        if (grid && n.firstImageId != null && !n.locked) Thumbnail(n.firstImageId, 480, null, Modifier.fillMaxWidth().height(110.dp))
        Row(Modifier.padding(16.dp, 13.dp)) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val untitled = stringResource(if (n.locked) R.string.locked_note else R.string.untitled)
                    Text(n.title.ifBlank { untitled }, Modifier.weight(1f), if (n.title.isBlank()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface, maxLines = if (grid) 2 else 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                    if (n.isPrivate) AppIcon(if (n.locked) R.drawable.ic_lock else R.drawable.ic_unlock, stringResource(R.string.locked_note), Modifier.padding(start = 6.dp).size(17.dp), MaterialTheme.colorScheme.onSurfaceVariant)
                    if (n.pinned) AppIcon(R.drawable.ic_pin, stringResource(R.string.pinned), Modifier.padding(start = 6.dp).size(17.dp), MaterialTheme.colorScheme.pin)
                }
                val text = if (n.locked) stringResource(R.string.locked_hint) else snippet ?: n.preview
                if (text.isNotBlank()) Text(if (grid) text else text.replace('\n', ' '), Modifier.padding(top = 2.dp), MaterialTheme.colorScheme.onSurfaceVariant, maxLines = if (grid) 6 else 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                Row(Modifier.padding(top = 6.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                    @Composable fun small(t: String, m: Modifier = Modifier) = Text(t, m, MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
                    small(shortDate(n.updatedAt))
                    if (n.checkTotal > 0) small("✓ ${n.checkDone}/${n.checkTotal}")
                    if (n.attachmentCount > 0) Row(verticalAlignment = Alignment.CenterVertically) { AppIcon(R.drawable.ic_attach, pluralStringResource(R.plurals.n_files, n.attachmentCount, n.attachmentCount), Modifier.size(14.dp), MaterialTheme.colorScheme.onSurfaceVariant); small(" ${n.attachmentCount}") }
                    if (folder != null) Row(Modifier.weight(1f, false), verticalAlignment = Alignment.CenterVertically) { AppIcon(R.drawable.ic_folder, null, Modifier.size(14.dp), folderColor(folder.color)); Spacer(Modifier.width(4.dp)); small(folder.name) }
                }
            }
            if (!grid && n.firstImageId != null && !n.locked) Thumbnail(n.firstImageId, 240, null, Modifier.padding(start = 12.dp).size(64.dp).clip(MaterialTheme.shapes.small))
        }
    }
}
