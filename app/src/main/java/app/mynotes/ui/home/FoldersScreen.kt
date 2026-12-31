package app.mynotes.ui.home

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.mynotes.R
import app.mynotes.data.db.FolderEntity
import app.mynotes.ui.common.AppIcon
import app.mynotes.ui.common.BarButton
import app.mynotes.ui.common.Body
import app.mynotes.ui.common.FolderIcon
import app.mynotes.ui.common.ScrollPage
import app.mynotes.ui.theme.LocalFill

/** All places where notes can be, with the folders as a tree that opens and closes. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FoldersScreen(vm: NotesViewModel, open: (String) -> Unit, go: (String) -> Unit, new: (String?) -> Unit) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    var dialog by remember { mutableStateOf<String?>(null) }; var menuFor by remember { mutableStateOf<String?>(null) }
    var editing by rememberSaveable { mutableStateOf(false) }
    ScrollPage(stringResource(R.string.folders), null, {
        BarButton(R.drawable.ic_search, R.string.search) { go("search") }
        if (ui?.tree?.folders?.isNotEmpty() == true) TextButton({ editing = !editing }) { Text(stringResource(if (editing) R.string.done else R.string.edit)) }
    }, { CreateButton(new) }) {
        val u = ui ?: return@ScrollPage
        Panel {
            PlaceRow(R.drawable.ic_note, R.string.all_notes, u.all) { go("home") }; Line()
            PlaceRow(R.drawable.ic_file, R.string.uncategorized, u.loose) { go("loose") }; Line()
            PlaceRow(R.drawable.ic_lock, R.string.locked_place, u.private) { go("locked") }; Line()
            PlaceRow(R.drawable.ic_history, R.string.recently_viewed, null) { go("viewed") }; Line()
            PlaceRow(R.drawable.ic_attach, R.string.attachments, null) { go("files") }; Line()
            PlaceRow(R.drawable.ic_archive, R.string.archive, u.archived) { go("archive") }; Line()
            PlaceRow(R.drawable.ic_trash, R.string.trash, null) { go("trash") }
        }
        Spacer(Modifier.height(12.dp))
        Panel { PlaceRow(R.drawable.ic_money, R.string.money, null, R.string.money_only_here) { go("money") } }
        val shut = u.settings.openFolders
        Section(R.string.my_folders, FOLDERS !in shut, { vm.openFolder(FOLDERS, FOLDERS !in shut) }) {
            Box {
                BarButton(R.drawable.ic_add, R.string.new_folder) { dialog = "add" }
                DropdownMenu(dialog == "add", { dialog = null }) { MenuRow(R.drawable.ic_folder, R.string.new_folder) { dialog = "new" }; MenuRow(R.drawable.ic_smart, R.string.new_smart_folder) { dialog = null; go("smart/new") } }
            }
        }
        if (FOLDERS in shut) {} else if (u.tree.folders.isEmpty()) Body(stringResource(R.string.no_folders_yet)) else Panel {
            var first = true
            @Composable fun branch(parent: String?, depth: Int, seen: Set<String>) {
                val l = u.tree.childrenOf(parent)
                l.forEachIndexed { i, f ->
                    if (f.id in seen) return@forEachIndexed
                    if (!first) Line(); first = false
                    val inside = u.tree.childrenOf(f.id).isNotEmpty(); val opened = f.id in u.settings.openFolders
                    FolderRow(f, depth, u.counts[f.id] ?: 0, if (inside) opened else null, { vm.openFolder(f.id, !opened) }, { menuFor = f.id }, editing) { open(f.id) }
                    Box { FolderMenu(menuFor == f.id, f, (i > 0 && l[i - 1].pinned == f.pinned) to (i < l.lastIndex && l[i + 1].pinned == f.pinned), { menuFor = null }, vm, true) { if (it == "smart") go("smart/${f.id}") else dialog = "$it:${f.id}" } }
                    if (opened) branch(f.id, depth + 1, seen + f.id)
                }
            }
            branch(null, 0, emptySet())
        }
        if (u.tags.isNotEmpty()) {
            Section(R.string.tags, TAGS !in shut, { vm.openFolder(TAGS, TAGS !in shut) }) {}
            if (TAGS !in shut) Panel { FlowRow(Modifier.padding(14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { TagChip(stringResource(R.string.all_tags)) { go("tagged") }; u.tags.forEach { (t, _) -> TagChip("#$t") { go("tag/${android.net.Uri.encode(t)}") } } } }
        }
        Spacer(Modifier.height(80.dp))
    }
    val u = ui; val d = dialog
    if (u != null && d != null) FolderDialogs(d, null, u, vm, { dialog = null }) {}
}

// Kept in the same list as the open folders; the names cannot be those of a folder.
private const val FOLDERS = "-folders"; private const val TAGS = "-tags"; private const val INSIDE = "-inside"

/** The folders inside a folder, one below the other. The list closes, so that many folders never hide the notes. */
@Composable
internal fun SubfolderList(folders: List<FolderEntity>, counts: Map<String, Int>, shut: Set<String>, carry: Carry, menuFor: String?, menu: (String?) -> Unit, vm: NotesViewModel, open: (String) -> Unit, create: () -> Unit, creating: Boolean, pick: (String?) -> Unit, act: (FolderEntity, String) -> Unit) = Column {
    Section(R.string.folders, INSIDE !in shut, { vm.openFolder(INSIDE, INSIDE !in shut) }, 2.dp) {
        Box {
            BarButton(R.drawable.ic_add, R.string.new_folder, onClick = create)
            DropdownMenu(creating, { pick(null) }) { MenuRow(R.drawable.ic_folder, R.string.new_folder) { pick("new") }; MenuRow(R.drawable.ic_smart, R.string.new_smart_folder) { pick("smart") } }
        }
    }
    if (INSIDE !in shut) Panel {
        folders.forEachIndexed { i, f ->
            key(f.id) {
                DisposableEffect(f.id) { onDispose { carry.folders.remove(f.id) } }
                if (i > 0) Line()
                // Notes that are carried here with the finger light the row up.
                Box(Modifier.onGloballyPositioned { if (f.rule == null) carry.folders[f.id] = it.boundsInRoot() }.background(if (carry.over == f.id && carry.active) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)) {
                    FolderRow(f, 0, counts[f.id] ?: 0, null, {}, { menu(f.id) }, false) { open(f.id) }
                    FolderMenu(menuFor == f.id, f, (i > 0 && folders[i - 1].pinned == f.pinned) to (i < folders.lastIndex && folders[i + 1].pinned == f.pinned), { menu(null) }, vm, true) { act(f, it) }
                }
            }
        }
    }
}

@Composable
private fun Section(name: Int, open: Boolean, toggle: () -> Unit, above: Dp = 22.dp, extra: @Composable () -> Unit) = Row(Modifier.fillMaxWidth().padding(top = above, bottom = 6.dp).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
    Text(stringResource(name), Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
    extra(); IconButton(toggle) { AppIcon(if (open) R.drawable.ic_chevron_down else R.drawable.ic_chevron, stringResource(if (open) R.string.collapse else R.string.expand), Modifier.size(20.dp), MaterialTheme.colorScheme.primary) }
}

@Composable
private fun TagChip(text: String, click: () -> Unit) = Surface(click, shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.surfaceVariant) { Text(text, Modifier.padding(14.dp, 8.dp), MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall) }

@Composable private fun Panel(content: @Composable ColumnScope.() -> Unit) = Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) { Column(content = content) }
@Composable private fun Line() = HorizontalDivider(Modifier.padding(start = 56.dp), color = MaterialTheme.colorScheme.outlineVariant)

@Composable
private fun Count(n: Int) = Text(n.toString(), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)

@Composable
private fun PlaceRow(icon: Int, label: Int, count: Int?, hint: Int? = null, click: () -> Unit) = Surface(click, color = MaterialTheme.colorScheme.surfaceContainerLow) {
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 16.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        AppIcon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.weight(1f).padding(vertical = if (hint != null) 10.dp else 0.dp)) { Text(stringResource(label), style = MaterialTheme.typography.bodyLarge); if (hint != null) Text(stringResource(hint), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall) }
        if (count != null) Count(count)
        AppIcon(R.drawable.ic_chevron, null, Modifier.size(18.dp), MaterialTheme.colorScheme.outline)
    }
}

/** [opened] is null for a folder without subfolders. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FolderRow(f: FolderEntity, depth: Int, count: Int, opened: Boolean?, toggle: () -> Unit, menu: () -> Unit, editing: Boolean, click: () -> Unit) = Row(
    Modifier.fillMaxWidth().combinedClickable(onLongClick = menu, onLongClickLabel = stringResource(R.string.more), onClick = click).heightIn(min = 52.dp).padding(start = (16 + minOf(depth, 6) * 20).dp),
    Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
) {
    FolderIcon(f)
    Text(f.name, Modifier.weight(1f).padding(vertical = 10.dp), maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
    if (f.pinned) AppIcon(R.drawable.ic_pin, stringResource(R.string.pinned), Modifier.size(15.dp), MaterialTheme.colorScheme.onSurfaceVariant)
    if (!editing) Count(count)
    if (editing) BarButton(R.drawable.ic_more, R.string.more, onClick = menu)
    if (editing && opened == null) {} else if (opened == null) Box(Modifier.size(48.dp), Alignment.Center) { AppIcon(R.drawable.ic_chevron, null, Modifier.size(18.dp), MaterialTheme.colorScheme.outline) }
    else IconButton(toggle) { AppIcon(if (opened) R.drawable.ic_chevron_up else R.drawable.ic_chevron_down, stringResource(if (opened) R.string.hide_subfolders else R.string.show_subfolders), Modifier.size(20.dp), MaterialTheme.colorScheme.primary) }
}
