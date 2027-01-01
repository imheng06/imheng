package app.mynotes.ui.search

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import app.mynotes.ui.common.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.mynotes.AppContainer
import app.mynotes.R
import app.mynotes.data.FolderTree
import app.mynotes.data.NoteItem
import app.mynotes.domain.FileKind
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import app.mynotes.ui.common.FilterChip
import app.mynotes.data.SearchResult
import app.mynotes.data.db.FolderEntity
import app.mynotes.domain.SearchText
import app.mynotes.security.VaultState
import app.mynotes.ui.common.AppIcon
import app.mynotes.ui.common.BarButton
import app.mynotes.ui.common.Body
import app.mynotes.ui.common.EmptyState
import app.mynotes.ui.common.SectionTitle
import app.mynotes.ui.home.NoteCard
import app.mynotes.ui.theme.folderColor
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import androidx.compose.foundation.shape.CircleShape
import app.mynotes.ui.theme.glass

data class SearchUi(val query: String = "", val results: List<SearchResult> = emptyList(), val folders: List<FolderEntity> = emptyList(), val tree: FolderTree = FolderTree(emptyList()), val recent: List<String> = emptyList(), val titles: List<String> = emptyList(), val hiddenPrivate: Boolean = false, val filter: SearchFilter? = null)

enum class SearchFilter(val label: Int, val fits: (NoteItem) -> Boolean) {
    CHECKLIST(R.string.checklists, { it.checkTotal > 0 }), PHOTO(R.string.photos, { FileKind.IMAGE in it.kinds }), PDF(R.string.pdfs, { FileKind.PDF in it.kinds }), AUDIO(R.string.recordings, { FileKind.AUDIO in it.kinds }),
    DRAWING(R.string.drawings, { FileKind.DRAWING in it.kinds }), VIDEO(R.string.videos, { FileKind.VIDEO in it.kinds }), TABLE(R.string.table, { it.hasTable }), TAGGED(R.string.tags, { it.tags.isNotEmpty() }), ARCHIVED(R.string.archive, { it.archived }),
}

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class SearchViewModel(private val c: AppContainer, private val state: SavedStateHandle) : ViewModel() {
    val query = state.getStateFlow("q", "")
    val filter = state.getStateFlow<String?>("f", null)
    fun set(q: String) { state["q"] = q }
    fun set(f: SearchFilter?) { state["f"] = f?.name }

    private val asked = combine(query, filter) { q, f -> q to f?.let(SearchFilter::valueOf) }
    val ui = combine(asked, c.notes.active, c.folders.tree, c.settings.settings, c.vault.state) { (q, f), notes, tree, s, v ->
        val only = if (f != null && SearchText.terms(q).isEmpty()) notes.filter(f.fits).map { SearchResult(it, "") } else emptyList()
        Triple(q, SearchUi(q, only, filter = f, tree = tree, recent = s.recentSearches, titles = notes.filter { it.title.isNotBlank() && !it.locked }.take(5).map { it.title }), v == VaultState.LOCKED && notes.any { it.isPrivate })
    }.mapLatest { (q, base, hidden) ->
        if (SearchText.terms(q).isEmpty()) return@mapLatest base
        // Wait for a pause in typing before searching.
        delay(120)
        val terms = SearchText.terms(q)
        base.copy(results = c.notes.search(q, base.tree, limit = if (base.filter == null) 200 else 2000).filter { base.filter?.fits?.invoke(it.note) ?: true }, folders = if (base.filter != null) emptyList() else base.tree.folders.filter { f -> SearchText.normalize(f.name).let { n -> terms.all { it in n } } }.take(8), hiddenPrivate = hidden)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SearchUi())

    fun remember() = c.scope.launch { c.settings.addRecentSearch(query.value) }
    fun clearRecent() = viewModelScope.launch { c.settings.clearRecentSearches() }
}

@Composable
fun SearchScreen(vm: SearchViewModel, back: () -> Unit, openNote: (String) -> Unit, openFolder: (String) -> Unit, ask: (String) -> Unit) {
    val u by vm.ui.collectAsStateWithLifecycle()
    val q by vm.query.collectAsStateWithLifecycle()
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) { if (q.isEmpty()) focus.requestFocus() }
    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing, containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                navigationIcon = { BarButton(R.drawable.ic_back, R.string.back, onClick = back) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                title = {
                    TextField(
                        q, vm::set, Modifier.fillMaxWidth().glass(CircleShape, 0.3f).focusRequester(focus), singleLine = true, placeholder = { Text(stringResource(R.string.search_hint)) }, textStyle = MaterialTheme.typography.bodyLarge,
                        colors = TextFieldDefaults.colors(focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent, focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions { vm.remember(); keyboard?.hide() },
                    )
                },
                actions = { if (q.isNotEmpty()) BarButton(R.drawable.ic_close, R.string.clear) { vm.set("") } },
            )
        },
    ) { pad ->
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, pad.calculateTopPadding(), 16.dp, pad.calculateBottomPadding() + 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item(key = "filters") { Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) { SearchFilter.entries.forEach { f -> FilterChip(u.filter == f, { vm.set(if (u.filter == f) null else f) }, { Text(stringResource(f.label)) }) } } }
            if (q.isBlank() && u.filter == null) {
                if (u.recent.isNotEmpty()) {
                    item { Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) { SectionTitle(stringResource(R.string.recent_searches)); TextButton({ vm.clearRecent() }) { Text(stringResource(R.string.clear)) } } }
                    items(u.recent, { "r$it" }) { Suggestion(R.drawable.ic_history, it) { vm.set(it) } }
                }
                if (u.titles.isNotEmpty()) {
                    item { SectionTitle(stringResource(R.string.suggestions)) }
                    items(u.titles.distinct(), { "t$it" }) { Suggestion(R.drawable.ic_search, it) { vm.set(it) } }
                }
            } else if (u.query == q) {
                items(u.folders, { "f${it.id}" }) { f -> Suggestion(R.drawable.ic_folder, u.tree.pathName(f.id), folderColor(f.color, f.rule != null)) { vm.remember(); openFolder(f.id) } }
                if (q.isNotBlank() && u.filter == null) item(key = "ask") { Suggestion(R.drawable.ic_spark, stringResource(R.string.ask_search, q.trim()), MaterialTheme.colorScheme.primary) { vm.remember(); ask(q.trim()) } }
                items(u.results, { it.note.id }) { r -> NoteCard(r.note, false, false, u.tree.byId[r.note.folderId], snippet = r.snippet.ifBlank { null }, find = remember(u.query) { SearchText.terms(u.query) }, hit = r.file) { vm.remember(); openNote(r.note.id) } }
                if (u.results.isEmpty() && u.folders.isEmpty()) item { EmptyState(R.drawable.ic_search, if (q.isBlank()) stringResource(R.string.nothing_here) else stringResource(R.string.no_results, q)) }
                if (u.hiddenPrivate) item { Body(stringResource(R.string.search_locked), Modifier.padding(8.dp)) }
            }
        }
    }
}

@Composable
private fun Suggestion(icon: Int, text: String, tint: Color = MaterialTheme.colorScheme.onSurfaceVariant, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 4.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
) { AppIcon(icon, null, tint = tint); Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge) }
