package app.mynotes.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.viewinterop.AndroidView
import androidx.emoji2.emojipicker.EmojiPickerView
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.text.style.TextOverflow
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import app.mynotes.R
import app.mynotes.data.FolderDeletion
import app.mynotes.data.FolderRepository
import app.mynotes.data.FolderTree
import app.mynotes.data.db.FolderEntity
import app.mynotes.ui.theme.FOLDER_COLORS
import app.mynotes.ui.theme.folderColor
import androidx.compose.material3.BottomSheetDefaults
import app.mynotes.ui.theme.glass
import app.mynotes.ui.theme.folderPaint
import app.mynotes.ui.theme.folderTint
import app.mynotes.ui.theme.chosenColor
import app.mynotes.ui.theme.LocalGlass
import app.mynotes.ui.theme.danger
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.windowInsetsPadding

/** The emoji of a folder or, without one, the folder symbol in its colour. */
@Composable
fun FolderIcon(icon: String, color: Int, smart: Boolean, modifier: Modifier = Modifier) = Box(modifier.size(26.dp), Alignment.Center) {
    if (icon.isEmpty()) AppIcon(if (smart) R.drawable.ic_smart else R.drawable.ic_folder, null, tint = folderColor(color, smart)) else Text(icon, maxLines = 1, softWrap = false, style = MaterialTheme.typography.titleMedium)
}
@Composable fun FolderIcon(f: FolderEntity, modifier: Modifier = Modifier) = FolderIcon(f.icon, f.color, f.rule != null, modifier)

/** All emoji of the phone, with those used lately first. [pick] gets an empty text to remove the icon. */
@Composable
fun EmojiDialog(now: String, dismiss: () -> Unit, pick: (String) -> Unit) = Sheet(dismiss) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Text(stringResource(R.string.icon), style = MaterialTheme.typography.titleMedium)
        if (now.isNotEmpty()) TextButton({ pick("") }) { Text(stringResource(R.string.remove_icon)) }
    }
    AndroidView({ c -> EmojiPickerView(c).apply { emojiGridColumns = 8; setOnEmojiPickedListener { pick(it.emoji) } } }, Modifier.fillMaxWidth().height(400.dp).padding(horizontal = 8.dp))
}

/** Creates a folder, or edits [folder]. */
@Composable
fun FolderDialog(folder: FolderEntity?, dismiss: () -> Unit, save: (name: String, color: Int, icon: String) -> Unit) {
    var name by rememberSaveable { mutableStateOf(folder?.name.orEmpty()) }
    var color by rememberSaveable { mutableIntStateOf(folder?.color ?: 0) }
    var icon by rememberSaveable { mutableStateOf(folder?.icon.orEmpty()) }; var picking by remember { mutableStateOf(false) }
    if (picking) EmojiDialog(icon, { picking = false }) { icon = it; picking = false }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val done = { if (name.isNotBlank()) { save(name, color, icon); dismiss() } }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(if (folder == null) R.string.new_folder else R.string.edit_folder)) },
        confirmButton = { TextButton(done, enabled = name.isNotBlank()) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton(dismiss) { Text(stringResource(R.string.cancel)) } },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(16.dp)) {
                OutlinedTextField(
                    name, { name = it.take(FolderRepository.MAX_NAME) }, Modifier.fillMaxWidth().focusRequester(focus), label = { Text(stringResource(R.string.folder_name)) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Done), keyboardActions = KeyboardActions { done() },
                )
                Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).clickable { picking = true }.heightIn(min = 48.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    FolderIcon(icon, color, false); Text(stringResource(if (icon.isEmpty()) R.string.add_icon else R.string.change_icon), style = MaterialTheme.typography.bodyLarge)
                }
                FolderColors(color, folder?.rule != null) { color = it }
            }
        },
    )
}

/** The palette. In glass it starts with a clear one, for a folder without a colour. */
@Composable
private fun FolderColors(color: Int, smart: Boolean, pick: (Int) -> Unit) = FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
    val label = stringResource(R.string.color); val none = stringResource(R.string.color_none); val glass = LocalGlass.current != null
    val now = if (glass && folderTint(color, smart, false) == null) null else color.mod(FOLDER_COLORS)
    (if (glass) listOf(null) else emptyList<Int?>()).plus(0 until FOLDER_COLORS).forEach { i ->
        Box(Modifier.size(48.dp).clip(CircleShape).selectable(i == now, role = Role.RadioButton) { pick(chosenColor(i, smart)) }.semantics { contentDescription = if (i == null) none else "$label ${i + 1}" }, Alignment.Center) {
            Box(Modifier.size(if (i == now) 38.dp else 0.dp).border(2.dp, MaterialTheme.colorScheme.onSurface, CircleShape))
            if (i == null) Box(Modifier.size(28.dp).border(1.5.dp, MaterialTheme.colorScheme.outline, CircleShape), Alignment.Center) { AppIcon(R.drawable.ic_close, null, Modifier.size(16.dp), MaterialTheme.colorScheme.onSurfaceVariant) }
            else Box(Modifier.size(28.dp).background(folderPaint(i), CircleShape))
        }
    }
}

/** Only the colour, one tap. */
@Composable
fun FolderColorDialog(f: FolderEntity, dismiss: () -> Unit, save: (Int) -> Unit) = AlertDialog(
    onDismissRequest = dismiss,
    title = { Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) { FolderIcon(f); Text(f.name, maxLines = 2, overflow = TextOverflow.Ellipsis) } },
    confirmButton = { TextButton(dismiss) { Text(stringResource(R.string.cancel)) } },
    text = {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            FolderColors(f.color, f.rule != null) { save(it); dismiss() }
            if (f.icon.isNotEmpty()) Text(stringResource(R.string.color_below_icon), style = MaterialTheme.typography.bodyMedium)
        }
    },
)

/** Never deletes notes without asking what should happen to them. */
@Composable
fun DeleteFolderDialog(folder: FolderEntity, tree: FolderTree, notes: Int, dismiss: () -> Unit, delete: (FolderDeletion) -> Unit) {
    var target by remember { mutableStateOf<FolderDeletion>(FolderDeletion.MoveNotes(folder.parentId)) }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(R.string.delete_folder_title, folder.name)) },
        confirmButton = { TextButton({ dismiss(); delete(target) }, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.danger)) { Text(stringResource(R.string.delete)) } },
        dismissButton = { TextButton(dismiss) { Text(stringResource(R.string.cancel)) } },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (notes == 0 && tree.childrenOf(folder.id).isEmpty()) Text(stringResource(R.string.delete_folder_empty))
                else {
                    Text(stringResource(R.string.delete_folder_body))
                    Text(stringResource(R.string.delete_folder_move), Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleSmall)
                    RadioRow(stringResource(R.string.no_folder), target == FolderDeletion.MoveNotes(null)) { target = FolderDeletion.MoveNotes(null) }
                    tree.flattened().filter { it.first.id != folder.id && it.first.rule == null }.forEach { (f, _) ->
                        RadioRow(tree.pathName(f.id), target == FolderDeletion.MoveNotes(f.id)) { target = FolderDeletion.MoveNotes(f.id) }
                    }
                    RadioRow(stringResource(R.string.delete_folder_trash), target == FolderDeletion.TrashNotes) { target = FolderDeletion.TrashNotes }
                }
            }
        },
    )
}


@Composable
fun Sheet(close: () -> Unit, full: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    // The glass belongs to what moves, not to the window around it: one pane behind the handle and one behind the rest, without a seam.
    val shape = BottomSheetDefaults.ExpandedShape; val edges = WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)
    ModalBottomSheet(close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = full), containerColor = MaterialTheme.colorScheme.surfaceContainerLow.clear, contentWindowInsets = { WindowInsets(0) },
        dragHandle = { Box(Modifier.fillMaxWidth().glass(shape, 1f, last = false), Alignment.Center) { BottomSheetDefaults.DragHandle() } }) {
        Column(Modifier.fillMaxWidth().glass(shape, 1f, first = false, last = false).windowInsetsPadding(edges).padding(bottom = 12.dp)) { content() }
    }
}

/** All folders, or a choice of them. The answer is null for all; "" stands for notes without a folder. */
@Composable
fun FoldersDialog(title: String, all: String, some: String, hint: String, tree: FolderTree, chosen: Set<String>?, loose: Boolean, show: (FolderEntity) -> Boolean, dismiss: () -> Unit, save: (Set<String>?) -> Unit) {
    var part by remember { mutableStateOf(chosen != null) }
    var set by remember { mutableStateOf(chosen.orEmpty()) }
    @Composable fun line(id: String, name: String, depth: Int, icon: @Composable () -> Unit) = Row(
        Modifier.fillMaxWidth().toggleable(id in set, role = Role.Checkbox) { set = if (it) set + id else set - id }.heightIn(min = 48.dp).padding(start = (minOf(depth, 5) * 18).dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) { Checkbox(id in set, null); icon(); Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    AlertDialog(dismiss, title = { Text(title) }, text = {
        LazyColumn(Modifier.heightIn(max = 420.dp)) {
            item { RadioRow(all, !part) { part = false } }
            item { RadioRow(some, part) { part = true } }
            if (part && loose) item { line("", stringResource(R.string.loose_notes), 0) { AppIcon(R.drawable.ic_note, null) } }
            if (part) items(tree.flattened().filter { it.first.rule == null && show(it.first) }, { it.first.id }) { (f, depth) -> line(f.id, f.name, depth) { FolderIcon(f) } }
            if (part) item { Body(hint, Modifier.padding(top = 8.dp)) }
        }
    }, confirmButton = { TextButton({ save(if (part) set else null); dismiss() }, enabled = !part || set.isNotEmpty()) { Text(stringResource(R.string.save)) } }, dismissButton = { TextButton(dismiss) { Text(stringResource(R.string.cancel)) } })
}
