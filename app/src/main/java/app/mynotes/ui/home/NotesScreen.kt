package app.mynotes.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridItemScope
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.lazy.staggeredgrid.itemsIndexed
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.mynotes.R
import app.mynotes.container
import app.mynotes.data.AppSettings
import app.mynotes.data.NoteItem
import app.mynotes.data.SortOrder
import app.mynotes.data.ViewMode
import app.mynotes.data.db.FolderEntity
import app.mynotes.domain.Tags
import app.mynotes.domain.Titles
import app.mynotes.ui.common.AppIcon
import app.mynotes.ui.common.BarButton
import app.mynotes.ui.common.ConfirmDialog
import app.mynotes.ui.common.DeleteFolderDialog
import app.mynotes.ui.common.EmptyState
import app.mynotes.ui.common.FolderDialog
import app.mynotes.ui.common.FolderIcon
import app.mynotes.ui.common.FolderPicker
import app.mynotes.ui.common.LocalSnackbar
import app.mynotes.ui.theme.LocalFill
import app.mynotes.ui.theme.folderColor
import app.mynotes.ui.theme.pin
import kotlinx.coroutines.launch

/** Where the home screen can lead. */
class HomeNav(val note: (String) -> Unit, val new: (String?) -> Unit, val folder: (String) -> Unit, val go: (String) -> Unit, val back: () -> Unit)

/** What the finger is carrying, and what lies below it. Positions are those of the whole window. */
internal class Carry {
    var ids by mutableStateOf(emptySet<String>()); var at by mutableStateOf(Offset.Zero); var over by mutableStateOf<String?>(null); var before by mutableStateOf<String?>(null)
    val folders = HashMap<String, Rect>(); val notes = HashMap<String, Rect>(); var root = Offset.Zero; var list = Rect.Zero
    /** The note that this press has just selected: letting go must not count as a tap on it. */
    var held: String? = null
    val active get() = ids.isNotEmpty()
    fun aim(sorting: Boolean) {
        over = folders.entries.firstOrNull { it.value.contains(at) }?.key
        before = if (over == null && sorting) notes.entries.firstOrNull { it.key !in ids && it.value.contains(at) }?.key else null
    }
}

/** The home screen, the content of a folder, or another list of notes. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun NotesScreen(vm: NotesViewModel, nav: HomeNav) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    var picked by rememberSaveable { mutableStateOf(emptySet<String>()) }
    var dialog by remember { mutableStateOf<String?>(null) }
    var menuFor by remember { mutableStateOf<String?>(null) }
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val res = LocalResources.current
    val haptic = LocalHapticFeedback.current
    val place = vm.place; val home = place == Place.Home
    val folderId = (place as? Place.Folder)?.id
    val u = ui
    val folder = u?.tree?.byId?.get(folderId)
    val smart = folder?.rule != null
    // A folder that holds folders is there to find the way, so it starts as a plain list of titles.
    val titles = u != null && folderId != null && (u.settings.titleFolders[folderId] ?: (!smart && u.tree.childrenOf(folderId).isNotEmpty()))
    val selecting = picked.isNotEmpty()
    val state = rememberLazyStaggeredGridState()
    val carry = remember { Carry() }
    // Another view starts at its top. Without this the list would stay at the same note and hide the folders above it.
    var shown by rememberSaveable { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(titles, u == null) { if (u != null) { if (shown != null && shown != titles) state.scrollToItem(0); shown = titles } }
    BackHandler(selecting) { picked = emptySet() }

    fun undoable(text: Int, undo: () -> Unit) { picked = emptySet(); scope.launch { if (snackbar.showSnackbar(res.getString(text), res.getString(R.string.undo)) == SnackbarResult.ActionPerformed) undo() } }
    fun trash(ids: Set<String>) { vm.trash(ids); undoable(R.string.moved_to_trash) { vm.restore(ids) } }
    fun moveTo(ids: Set<String>, to: String?) {
        val old = u?.sections.orEmpty().flatMap { it.notes }.filter { it.id in ids }.groupBy({ it.folderId }, { it.id })
        vm.move(ids, to); undoable(R.string.moved) { old.forEach { (f, l) -> vm.move(l.toSet(), f) } }
    }
    fun drop() {
        val ids = carry.ids; val over = carry.over; val before = carry.before; carry.ids = emptySet()
        if (over != null) { haptic.performHapticFeedback(HapticFeedbackType.Confirm); moveTo(ids, over) }
        else if (before != null) { haptic.performHapticFeedback(HapticFeedbackType.Confirm); vm.place(ids, before); picked = emptySet() }
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing, containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
        floatingActionButton = {
            if (!selecting && u != null && (home || folder != null || place == Place.Loose)) CreateButton(nav.new)
        },
        topBar = {
            val colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background, scrolledContainerColor = MaterialTheme.colorScheme.background)
            if (selecting) TopAppBar(
                colors = colors, title = { Text(pluralStringResource(R.plurals.n_selected, picked.size, picked.size), style = MaterialTheme.typography.titleMedium) },
                navigationIcon = { BarButton(R.drawable.ic_close, R.string.close) { picked = emptySet() } },
                actions = {
                    val all = u?.sections?.flatMap { it.notes }.orEmpty(); val chosen = all.filter { it.id in picked }
                    val pinned = chosen.isNotEmpty() && chosen.all { it.pinned }
                    BarButton(R.drawable.ic_pin, if (pinned) R.string.unpin else R.string.pin) { vm.pin(picked, !pinned); picked = emptySet() }
                    BarButton(R.drawable.ic_folder, R.string.move) { dialog = "move" }
                    BarButton(R.drawable.ic_trash, R.string.delete) { trash(picked) }
                    Box {
                        BarButton(R.drawable.ic_more, R.string.more) { dialog = "more" }
                        DropdownMenu(dialog == "more", { dialog = null }) {
                            MenuRow(R.drawable.ic_check, R.string.select_all) { dialog = null; picked = all.map { it.id }.toSet() }
                            MenuRow(R.drawable.ic_tag, R.string.edit_tags) { dialog = "tags" }
                            MenuRow(R.drawable.ic_copy, R.string.duplicate) { dialog = null; vm.duplicate(picked); picked = emptySet() }
                            MenuRow(R.drawable.ic_archive, if (place == Place.Archive) R.string.unarchive else R.string.archive_note) { dialog = null; val ids = picked; val on = place != Place.Archive; vm.archive(ids, on); undoable(if (on) R.string.archived_done else R.string.unarchived_done) { vm.archive(ids, !on) } }
                        }
                    }
                },
            ) else TopAppBar(
                colors = colors,
                title = {
                    @Composable fun name(s: String) = Text(s, Modifier.semantics { heading() }, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleLarge)
                    when (place) {
                        Place.Home -> Text(stringResource(R.string.app_name), Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMedium)
                        Place.Viewed -> name(stringResource(R.string.recently_viewed)); Place.Archive -> name(stringResource(R.string.archive)); Place.Loose -> name(stringResource(R.string.uncategorized)); Place.Tagged -> name(stringResource(R.string.all_tags)); Place.Private -> name(stringResource(R.string.locked_place)); is Place.Tag -> name(stringResource(R.string.tags))
                        is Place.Folder -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) { if (folder != null) FolderIcon(folder); Column { name(folder?.name.orEmpty()); if (!titles) Text(pluralStringResource(R.plurals.n_notes, u?.total ?: 0, u?.total ?: 0), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium) } }
                    }
                },
                navigationIcon = { if (!home) BarButton(R.drawable.ic_back, R.string.back, onClick = nav.back) },
                actions = {
                    if (home) BarButton(R.drawable.ic_spark, R.string.ask) { nav.go("ask") }
                    if (titles && folderId != null) ViewButton(true, u!!.settings, folderId, vm)
                    if (folder != null) Box { BarButton(R.drawable.ic_more, R.string.more) { menuFor = folder.id }; FolderMenu(menuFor == folder.id, folder, null, { menuFor = null }, vm) { if (it == "smart") nav.go("smart/${folder.id}") else dialog = it } }
                    else if (place is Place.Tag && u != null && u.filter.names.size == 1) Box {
                        BarButton(R.drawable.ic_more, R.string.more) { dialog = "tagmenu" }
                        DropdownMenu(dialog == "tagmenu", { dialog = null }) { MenuRow(R.drawable.ic_edit, R.string.rename) { dialog = "tagname" }; MenuRow(R.drawable.ic_trash, R.string.delete, true) { dialog = "tagdelete" } }
                    }
                },
            )
        },
    ) { pad ->
        if (u == null) return@Scaffold
        val grid = u.settings.view == ViewMode.GRID; val simple = !grid && u.settings.simpleList; val sorting = !titles && u.settings.sort == SortOrder.MANUAL
        val canSort by rememberUpdatedState(sorting); val pickedNow by rememberUpdatedState(picked)
        // Scrolls by itself while something is carried to the upper or lower edge.
        LaunchedEffect(carry.active) { while (carry.active) { withFrameNanos { }; val r = carry.list; val y = carry.at.y; val zone = 110f; val v = if (y < r.top + zone) (y - r.top - zone) / 6 else if (y > r.bottom - zone) (y - r.bottom + zone) / 6 else 0f; if (v != 0f) { state.scrollBy(v.coerceIn(-24f, 24f)); carry.aim(canSort) } } }
        Box(Modifier.fillMaxSize().onGloballyPositioned { carry.list = it.boundsInRoot(); carry.root = carry.list.topLeft }) {
            LazyVerticalStaggeredGrid(
                StaggeredGridCells.Adaptive(if (grid) 156.dp else 340.dp), Modifier.fillMaxSize(), state,
                contentPadding = PaddingValues(16.dp, pad.calculateTopPadding(), 16.dp, pad.calculateBottomPadding() + 88.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalItemSpacing = if (simple || titles) 0.dp else 10.dp,
            ) {
                fun full(key: String, content: @Composable () -> Unit) = item(key = key, span = StaggeredGridItemSpan.FullLine) { content() }
                if (home) full("search") { SearchButton { nav.go("search") } }
                val inside = if (home || place is Place.Folder && !smart) u.tree.childrenOf(folderId) else emptyList()
                if (home) full("low") {
                    val c = LocalContext.current.container; val low by androidx.compose.runtime.produceState(false, u.all) { value = c.app.filesDir.usableSpace < app.mynotes.data.StorageUse.LOW }
                    if (low) Surface({ nav.go("storage") }, Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.errorContainer) { Text(stringResource(R.string.storage_low), Modifier.padding(14.dp, 10.dp), MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodyMedium) }
                }
                if (home) full("asks") {
                    val asks = LocalContext.current.container.cloud.state.collectAsStateWithLifecycle().value.report.asks
                    if (asks > 0) Surface({ nav.go("ai") }, Modifier.padding(top = 8.dp).fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.primaryContainer) { Text(stringResource(R.string.ai_asks), Modifier.padding(14.dp), MaterialTheme.colorScheme.onPrimaryContainer, style = MaterialTheme.typography.bodyMedium) }
                }
                if (!titles && (home || inside.isNotEmpty())) full("folders") {
                    val pick = { d: String? -> dialog = if (d == "smart") null.also { nav.go("smart/new") } else d }
                    val act = { f: FolderEntity, d: String -> if (d == "smart") nav.go("smart/${f.id}") else dialog = "$d:${f.id}" }
                    if (home) FolderStrip(inside, u.counts, carry, menuFor, { menuFor = it }, vm, nav.folder, { dialog = "add" }, dialog == "add", pick, act)
                    else SubfolderList(inside, u.counts, u.settings.openFolders, carry, menuFor, { menuFor = it }, vm, nav.folder, { dialog = "add" }, dialog == "add", pick, act)
                }
                if (home && u.tags.isNotEmpty()) full("places") {
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                        u.tags.take(20).forEach { (t, n) -> PlaceChip(null, "#$t $n") { nav.go("tag/${android.net.Uri.encode(t)}") } }
                    }
                }
                if (place is Place.Tag) full("tags") {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                            val keys = u.filter.names.map(Tags::key)
                            u.tags.sortedByDescending { Tags.key(it.first) in keys }.forEach { (t, n) -> val on = Tags.key(t) in keys; FilterChip(on, { val f = vm.filter.value; val names = if (on) f.names.filter { Tags.key(it) != Tags.key(t) } else f.names + t; if (names.isNotEmpty()) vm.filter.value = f.copy(names = names) }, { Text("#$t $n") }) }
                        }
                        if (u.filter.names.size > 1) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { FilterChip(!u.filter.all, { vm.filter.value = u.filter.copy(all = false) }, { Text(stringResource(R.string.any_tag)) }); FilterChip(u.filter.all, { vm.filter.value = u.filter.copy(all = true) }, { Text(stringResource(R.string.every_tag)) }) }
                    }
                }
                if (u.total == 0 && !(titles && inside.isNotEmpty())) full("empty") {
                    val m = Modifier.padding(top = 32.dp)
                    when {
                        home -> EmptyState(R.drawable.ic_edit, stringResource(R.string.empty_home_title), stringResource(R.string.empty_home_body), m)
                        smart -> EmptyState(R.drawable.ic_smart, stringResource(R.string.empty_smart), modifier = m)
                        place is Place.Folder -> EmptyState(R.drawable.ic_folder, stringResource(R.string.empty_folder), modifier = m)
                        else -> EmptyState(R.drawable.ic_note, stringResource(R.string.nothing_here), modifier = m)
                    }
                }
                /** Holding selects a note; moving the finger after that carries everything selected. */
                fun LazyStaggeredGridItemScope.look(n: NoteItem) = Modifier.animateItem()
                    .onGloballyPositioned { carry.notes[n.id] = it.boundsInRoot() }
                    .pointerInput(n.id) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false); carry.held = null
                            val long = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            val was = pickedNow; picked = was + n.id; carry.held = n.id; var far = 0f
                            fun window(p: Offset) = p + (carry.notes[n.id]?.topLeft ?: Offset.Zero)
                            val ended = drag(long.id) { p -> far += p.positionChange().getDistance(); if (far > viewConfiguration.touchSlop * 1.5f || carry.active) { if (!carry.active) carry.ids = was + n.id; carry.at = window(p.position); carry.aim(canSort); p.consume() } }
                            if (carry.active) { if (ended) drop() else carry.ids = emptySet() }
                        }
                    }
                fun tap(n: NoteItem) = if (carry.held == n.id) carry.held = null else if (selecting) picked = if (n.id in picked) picked - n.id else picked + n.id else nav.note(n.id)
                if (titles) items(titleRows(folder, inside, u), { if (it.folder != null) "f:${it.folder.id}" else it.note!!.id }, { if (it.folder != null) "folder" else "title" }, { StaggeredGridItemSpan.FullLine }) { r ->
                    val f = r.folder; val n = r.note
                    if (f != null) Box(Modifier.animateItem().onGloballyPositioned { if (f.rule == null) carry.folders[f.id] = it.boundsInRoot() }) {
                        DisposableEffect(f.id) { onDispose { carry.folders.remove(f.id) } }
                        TitleRow(f.icon.ifEmpty { "📁" }, f.name, carry.over == f.id && carry.active, Modifier.combinedClickable(onLongClickLabel = stringResource(R.string.more), onLongClick = { menuFor = f.id }) { nav.folder(f.id) })
                        FolderMenu(menuFor == f.id, f, null, { menuFor = null }, vm, true) { if (it == "smart") nav.go("smart/${f.id}") else dialog = "$it:${f.id}" }
                    } else if (n != null) TitleRow(
                        if (n.locked) "🔒" else n.icon.ifEmpty { Titles.icon(n.heading) }, n.heading.ifBlank { stringResource(if (n.locked) R.string.locked_note else R.string.untitled) }, n.id in picked,
                        (if (n.id in carry.ids) look(n).zIndex(1f) else look(n)).clickable { tap(n) }.semantics { selected = n.id in picked },
                    )
                } else u.sections.forEachIndexed { i, s ->
                    item(key = "h${s.key}", span = StaggeredGridItemSpan.FullLine) {
                        Row(Modifier.fillMaxWidth().padding(top = 6.dp).heightIn(min = if (i == 0) 48.dp else 36.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(s.name ?: stringResource(s.title!!), Modifier.weight(1f).semantics { heading() }, MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.titleSmall)
                            if (i == 0) SortAndView(u.settings, vm, folderId)
                        }
                    }
                    itemsIndexed(s.notes, { _, it -> it.id }, contentType = { _, _ -> "note" }) { i2, n ->
                        val carried = n.id in carry.ids
                        val look = look(n)
                        val card = @Composable { NoteCard(n, grid, n.id in picked || carry.before == n.id, if (folderId == null || smart) u.tree.byId[n.folderId] else null, if (carried) look.zIndex(1f) else look, longClick = null, simple = simple, last = i2 == s.notes.lastIndex) { tap(n) } }
                        if (grid || selecting) card() else SwipeCard(n, { vm.pin(setOf(n.id), !n.pinned) }, { trash(setOf(n.id)) }, card)
                    }
                }
            }
            if (carry.active) Surface(Modifier.offset { val p = carry.at - carry.root; IntOffset((p.x - 60.dp.toPx()).toInt(), (p.y - 64.dp.toPx()).toInt()) }, shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.primary, shadowElevation = 6.dp) {
                Text(pluralStringResource(R.plurals.n_notes, carry.ids.size, carry.ids.size), Modifier.padding(16.dp, 10.dp), MaterialTheme.colorScheme.onPrimary, style = MaterialTheme.typography.labelLarge)
            }
        }
    }

    val d = dialog; val done = { dialog = null }
    if (u != null && d != null) {
        if (!FolderDialogs(d, folderId, u, vm, done, nav.back)) when (d) {
            "move" -> FolderPicker(u.tree, stringResource(R.string.move), folderId, emptySet(), done) { moveTo(picked, it) }
            "tags" -> TagDialog(u.sections.flatMap { it.notes }.filter { it.id in picked }, u.tags.map { it.first }, done) { add, remove -> vm.tag(picked, add, remove); picked = emptySet() }
            "tagname" -> TagNameDialog(u.filter.names.single(), done) { vm.renameTag(u.filter.names.single(), it) }
            "tagdelete" -> ConfirmDialog(stringResource(R.string.delete_tag, u.filter.names.single()), stringResource(R.string.delete_tag_body), stringResource(R.string.delete), dismiss = done) { vm.renameTag(u.filter.names.single(), null); nav.back() }
        }
    }
}

/** One line of the list of titles: a folder or a note. */
private class TitleEntry(val folder: FolderEntity?, val note: NoteItem?) { val name get() = folder?.name ?: note!!.heading; val pinned get() = folder?.pinned ?: note!!.pinned }

/** Folders and notes together by name. A note called like the folder is its front page and comes first, then what is pinned. */
private fun titleRows(here: FolderEntity?, folders: List<FolderEntity>, u: NotesUi): List<TitleEntry> = (folders.map { TitleEntry(it, null) } + u.sections.flatMap { it.notes }.map { TitleEntry(null, it) })
    .sortedWith(compareBy<TitleEntry> { !(it.note != null && here != null && it.name.trim().equals(here.name.trim(), true)) }.thenBy { !it.pinned }.thenComparing({ it.name }, Titles.order()))

@Composable
private fun TitleRow(icon: String, name: String, marked: Boolean, modifier: Modifier) = Row(
    Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).background(if (marked) MaterialTheme.colorScheme.primaryContainer else Color.Transparent).then(modifier).heightIn(min = 38.dp).padding(horizontal = 4.dp),
    Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
) {
    Box(Modifier.width(22.dp), Alignment.Center) { Text(icon, Modifier.clearAndSetSemantics { }, maxLines = 1, softWrap = false, style = MaterialTheme.typography.bodyMedium) }
    Text(name, Modifier.weight(1f), if (marked) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
}

/** Right pins, left moves to the trash with a way back. */
@Composable
private fun SwipeCard(n: NoteItem, pin: () -> Unit, trash: () -> Unit, card: @Composable () -> Unit) {
    val s = rememberSwipeToDismissBoxState(positionalThreshold = { it * 0.35f }); val scope = rememberCoroutineScope(); val haptic = LocalHapticFeedback.current
    SwipeToDismissBox(s, {
        val right = s.dismissDirection == SwipeToDismissBoxValue.StartToEnd; if (s.dismissDirection == SwipeToDismissBoxValue.Settled) return@SwipeToDismissBox
        val c = MaterialTheme.colorScheme
        Box(Modifier.fillMaxSize().background(if (right) c.primaryContainer else c.errorContainer, MaterialTheme.shapes.medium).padding(horizontal = 22.dp), if (right) Alignment.CenterStart else Alignment.CenterEnd) {
            AppIcon(if (right) R.drawable.ic_pin else R.drawable.ic_trash, stringResource(if (!right) R.string.delete else if (n.pinned) R.string.unpin else R.string.pin), tint = if (right) c.onPrimaryContainer else c.onErrorContainer)
        }
    }, onDismiss = { v -> haptic.performHapticFeedback(HapticFeedbackType.Confirm); if (v == SwipeToDismissBoxValue.EndToStart) trash() else if (v == SwipeToDismissBoxValue.StartToEnd) pin(); scope.launch { s.reset() } }) { card() }
}

@Composable
private fun SearchButton(onClick: () -> Unit) = Surface(onClick, Modifier.fillMaxWidth().padding(vertical = 2.dp), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
    Row(Modifier.heightIn(min = 46.dp).padding(horizontal = 14.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        AppIcon(R.drawable.ic_search, null, Modifier.size(20.dp), MaterialTheme.colorScheme.onSurfaceVariant)
        Text(stringResource(R.string.search_hint), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
internal fun PlaceChip(icon: Int?, text: String, go: () -> Unit) = Surface(go, shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerLow) {
    Row(Modifier.heightIn(min = 44.dp).padding(horizontal = 14.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) { if (icon != null) AppIcon(icon, null, Modifier.size(18.dp), MaterialTheme.colorScheme.onSurfaceVariant); Text(text, maxLines = 1, style = MaterialTheme.typography.labelLarge) }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FolderStrip(folders: List<FolderEntity>, counts: Map<String, Int>, carry: Carry, menuFor: String?, menu: (String?) -> Unit, vm: NotesViewModel, open: (String) -> Unit, create: () -> Unit, creating: Boolean, pick: (String?) -> Unit, act: (FolderEntity, String) -> Unit) = Column {
    Text(stringResource(R.string.folders), Modifier.padding(top = 10.dp, bottom = 8.dp).semantics { heading() }, MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.titleSmall)
    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        items(folders, { it.id }) { f ->
            androidx.compose.runtime.DisposableEffect(f.id) { onDispose { carry.folders.remove(f.id) } }
            Box(Modifier.animateItem()) {
                val aimed = carry.over == f.id && carry.active
                Surface(
                    Modifier.width(136.dp).onGloballyPositioned { if (f.rule == null) carry.folders[f.id] = it.boundsInRoot() }.combinedClickable(onLongClickLabel = stringResource(R.string.more), onLongClick = { menu(f.id) }) { open(f.id) },
                    shape = MaterialTheme.shapes.medium, color = if (aimed) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow, border = if (aimed) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
                ) {
                    Column(Modifier.padding(14.dp, 12.dp)) {
                        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                            FolderIcon(f)
                            if (f.pinned) AppIcon(R.drawable.ic_pin, stringResource(R.string.pinned), Modifier.size(16.dp), MaterialTheme.colorScheme.pin)
                        }
                        Text(f.name, Modifier.padding(top = 6.dp), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                        val n = counts[f.id] ?: 0
                        Text(pluralStringResource(R.plurals.n_notes, n, n), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                    }
                }
                val i = folders.indexOf(f)
                FolderMenu(menuFor == f.id, f, (i > 0 && folders[i - 1].pinned == f.pinned) to (i < folders.lastIndex && folders[i + 1].pinned == f.pinned), { menu(null) }, vm) { act(f, it) }
            }
        }
        item {
            Box {
                Surface(create, Modifier.width(120.dp), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.background, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
                    Column(Modifier.padding(14.dp, 12.dp)) {
                        AppIcon(R.drawable.ic_add, null, tint = MaterialTheme.colorScheme.primary)
                        Text(stringResource(R.string.new_folder), Modifier.padding(top = 6.dp), MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                        Text("", style = MaterialTheme.typography.bodySmall)
                    }
                }
                DropdownMenu(creating, { pick(null) }) { MenuRow(R.drawable.ic_folder, R.string.new_folder) { pick("new") }; MenuRow(R.drawable.ic_smart, R.string.new_smart_folder) { pick("smart") } }
            }
        }
    }
}

@Composable
internal fun MenuRow(icon: Int, label: Int, danger: Boolean = false, f: () -> Unit) {
    val c = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    DropdownMenuItem({ Text(stringResource(label), color = c) }, f, leadingIcon = { AppIcon(icon, null, tint = c) })
}

@Composable
private fun SortAndView(s: AppSettings, vm: NotesViewModel, folder: String?) = Row {
    var open by remember { mutableStateOf(false) }
    Box {
        BarButton(R.drawable.ic_sort, R.string.sort, tint = MaterialTheme.colorScheme.onSurfaceVariant) { open = true }
        DropdownMenu(open, { open = false }) {
            listOf(SortOrder.EDITED to R.string.sort_edited, SortOrder.CREATED to R.string.sort_created, SortOrder.TITLE to R.string.sort_title, SortOrder.MANUAL to R.string.sort_manual).forEach { (o, l) ->
                DropdownMenuItem({ Text(stringResource(l)) }, { vm.setSort(o); open = false }, Modifier.semantics { selected = o == s.sort }, leadingIcon = { RadioButton(o == s.sort, null) })
            }
            HorizontalDivider(); DropdownMenuItem({ Text(stringResource(R.string.simple_list)) }, { vm.setSimple(!s.simpleList); open = false }, enabled = s.view == ViewMode.LIST, leadingIcon = { androidx.compose.material3.Checkbox(s.simpleList, null) })
            if (s.sort == SortOrder.EDITED || s.sort == SortOrder.CREATED) { DropdownMenuItem({ Text(stringResource(R.string.group_by_date)) }, { vm.setGroup(!s.groupByDate); open = false }, leadingIcon = { androidx.compose.material3.Checkbox(s.groupByDate, null) }) }
        }
    }
    val grid = s.view == ViewMode.GRID
    if (folder != null) ViewButton(false, s, folder, vm) else BarButton(if (grid) R.drawable.ic_list else R.drawable.ic_grid, if (grid) R.string.view_list else R.string.view_grid, tint = MaterialTheme.colorScheme.onSurfaceVariant) { vm.setView(if (grid) ViewMode.LIST else ViewMode.GRID) }
}

/** The three ways to show a folder. Only titles is remembered for each folder, list and grid count for all. */
@Composable
private fun ViewButton(titles: Boolean, s: AppSettings, folder: String, vm: NotesViewModel) = Box {
    var open by remember { mutableStateOf(false) }; val grid = s.view == ViewMode.GRID
    BarButton(if (titles) R.drawable.ic_align_left else if (grid) R.drawable.ic_grid else R.drawable.ic_list, R.string.view_change, tint = MaterialTheme.colorScheme.onSurfaceVariant) { open = true }
    DropdownMenu(open, { open = false }) {
        @Composable fun way(label: Int, on: Boolean, choose: () -> Unit) = DropdownMenuItem({ Text(stringResource(label)) }, { open = false; choose() }, Modifier.semantics { selected = on }, leadingIcon = { RadioButton(on, null) })
        way(R.string.view_titles, titles) { vm.setTitles(folder, true) }
        way(R.string.view_list, !titles && !grid) { vm.setView(ViewMode.LIST); vm.setTitles(folder, false) }
        way(R.string.view_grid, !titles && grid) { vm.setView(ViewMode.GRID); vm.setTitles(folder, false) }
    }
}

/** [shift] says whether the folder can move left and right in its row; null inside the folder itself. */
@Composable
internal fun FolderMenu(open: Boolean, f: FolderEntity, shift: Pair<Boolean, Boolean>?, close: () -> Unit, vm: NotesViewModel, tree: Boolean = false, dialog: (String) -> Unit) = DropdownMenu(open, close) {
    @Composable fun row(icon: Int, label: Int, danger: Boolean = false, g: () -> Unit) = MenuRow(icon, label, danger) { close(); g() }
    if (f.rule != null) row(R.drawable.ic_smart, R.string.edit_folder) { dialog("smart") } else row(R.drawable.ic_edit, R.string.edit_folder) { dialog("edit") }
    row(R.drawable.ic_pin, if (f.pinned) R.string.unpin else R.string.pin) { vm.updateFolder(f.id) { it.copy(pinned = !it.pinned) } }
    if (shift?.first == true) row(if (tree) R.drawable.ic_up else R.drawable.ic_back, if (tree) R.string.move_up else R.string.move_left) { vm.shiftFolder(f.id, -1) }
    if (shift?.second == true) row(if (tree) R.drawable.ic_down else R.drawable.ic_chevron, if (tree) R.string.move_down else R.string.move_right) { vm.shiftFolder(f.id, 1) }
    if (f.rule == null) {
        row(R.drawable.ic_add, R.string.new_subfolder) { dialog("sub") }
        row(R.drawable.ic_folder, R.string.parent_folder) { dialog("parent") }
        row(if (f.aiHidden) R.drawable.ic_eye else R.drawable.ic_eye_off, if (f.aiHidden) R.string.show_to_claude else R.string.hide_from_claude) { vm.updateFolder(f.id) { it.copy(aiHidden = !it.aiHidden) } }
    }
    HorizontalDivider()
    row(R.drawable.ic_trash, R.string.delete_folder, danger = true) { dialog("delete") }
}

/** Tags that all chosen notes have are ticked. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun TagDialog(notes: List<NoteItem>, known: List<String>, close: () -> Unit, save: (List<String>, List<String>) -> Unit) {
    val open = notes.filter { !it.isPrivate }
    val start = remember { open.map { n -> n.tags.map(Tags::key).toSet() }.reduceOrNull { a, b -> a intersect b }.orEmpty() }
    var on by remember { mutableStateOf(start) }; var extra by remember { mutableStateOf(emptyList<String>()) }; var text by remember { mutableStateOf("") }
    val all = extra + known; val focus = remember { FocusRequester() }; LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(close, title = { Text(stringResource(R.string.edit_tags)) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(10.dp)) {
            if (open.size < notes.size) app.mynotes.ui.common.Body(stringResource(R.string.tags_not_private))
            OutlinedTextField(text, { text = it.take(50) }, Modifier.fillMaxWidth().focusRequester(focus), label = { Text(stringResource(R.string.new_tag)) }, singleLine = true, trailingIcon = { BarButton(R.drawable.ic_add, R.string.add, Tags.clean(text) != null) { val t = Tags.clean(text)!!; if (all.none { Tags.key(it) == Tags.key(t) }) extra = listOf(t) + extra; on = on + Tags.key(t); text = "" } })
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { all.take(40).forEach { t -> val k = Tags.key(t); FilterChip(k in on, { on = if (k in on) on - k else on + k }, { Text("#$t", Modifier.widthIn(max = 200.dp), maxLines = 1, overflow = TextOverflow.Ellipsis) }) } }
        }
    }, confirmButton = { TextButton({ val typed = Tags.clean(text); save(all.filter { Tags.key(it) in on - start } + listOfNotNull(typed), all.filter { Tags.key(it) in start - on }); close() }, enabled = open.isNotEmpty()) { Text(stringResource(R.string.save)) } }, dismissButton = { TextButton(close) { Text(stringResource(R.string.cancel)) } })
}

@Composable
private fun TagNameDialog(old: String, close: () -> Unit, save: (String) -> Unit) {
    var text by remember { mutableStateOf(old) }; val n = Tags.clean(text); val focus = remember { FocusRequester() }; LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(close, title = { Text(stringResource(R.string.rename)) }, text = { OutlinedTextField(text, { text = it.take(50) }, Modifier.focusRequester(focus), singleLine = true, label = { Text(stringResource(R.string.tag)) }) }, confirmButton = { TextButton({ save(n!!); close() }, enabled = n != null) { Text(stringResource(R.string.save)) } }, dismissButton = { TextButton(close) { Text(stringResource(R.string.cancel)) } })
}

/** Shows the dialog called [d] if it is about folders. The folder stands after a colon; without one it is [here]. */
@Composable
internal fun FolderDialogs(d: String, here: String?, u: NotesUi, vm: NotesViewModel, done: () -> Unit, back: () -> Unit): Boolean {
    val f = u.tree.byId[d.substringAfter(':', here.orEmpty())]; val inOwn = f != null && f.id == here
    when (d.substringBefore(':')) {
        "new" -> FolderDialog(null, done) { n, col, i -> vm.saveFolder(null, here, n, col, i) }
        "sub" -> if (f != null) FolderDialog(null, done) { n, col, i -> vm.saveFolder(null, f.id, n, col, i) }
        "edit" -> if (f != null) FolderDialog(f, done) { n, col, i -> vm.saveFolder(f.id, null, n, col, i) }
        "delete" -> if (f?.rule != null) ConfirmDialog(stringResource(R.string.delete_folder_title, f.name), stringResource(R.string.delete_smart_body), stringResource(R.string.delete), dismiss = done) { vm.deleteFolder(f.id, app.mynotes.data.FolderDeletion.MoveNotes(null)); if (inOwn) back() }
            else if (f != null) DeleteFolderDialog(f, u.tree, u.counts[f.id] ?: 0, done) { vm.deleteFolder(f.id, it); if (inOwn) back() }
        "parent" -> if (f != null) FolderPicker(u.tree, stringResource(R.string.parent_folder), f.parentId, u.tree.subtree(f.id), done) { vm.moveFolder(f.id, it) }
        else -> return false
    }
    return true
}
