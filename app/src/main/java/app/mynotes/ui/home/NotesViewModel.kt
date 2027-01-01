package app.mynotes.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.mynotes.AppContainer
import app.mynotes.R
import app.mynotes.data.AppSettings
import app.mynotes.data.FolderDeletion
import app.mynotes.data.FolderTree
import app.mynotes.data.NoteItem
import app.mynotes.data.SortOrder
import app.mynotes.data.ViewMode
import app.mynotes.data.db.FolderEntity
import app.mynotes.domain.SmartRule
import app.mynotes.domain.Tags
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.text.Collator
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale

/** Which notes a list shows. */
sealed interface Place {
    data object Home : Place
    data class Folder(val id: String) : Place
    data object Loose : Place
    data object Tagged : Place
    data object Private : Place
    data object Viewed : Place
    data object Archive : Place
    data class Tag(val name: String) : Place
}

/** [title] is a string resource; [name] is used instead for months and years. */
class NoteSection(val key: String, val title: Int?, val name: String?, val notes: List<NoteItem>)

data class TagFilter(val names: List<String> = emptyList(), val all: Boolean = false)
data class NotesUi(
    val sections: List<NoteSection>, val tree: FolderTree, val counts: Map<String, Int>, val settings: AppSettings, val total: Int,
    val tags: List<Pair<String, Int>> = emptyList(), val filter: TagFilter = TagFilter(), val archived: Int = 0,
    val all: Int = 0, val loose: Int = 0, val private: Int = 0,
)

class NotesViewModel(private val c: AppContainer, val place: Place) : ViewModel() {
    val filter = MutableStateFlow(TagFilter(if (place is Place.Tag) listOf(place.name) else emptyList()))

    val ui = combine(c.notes.active, c.folders.tree, c.settings.settings, filter) { list, tree, s, f ->
        val (archived, all) = list.partition { it.archived }
        val now = System.currentTimeMillis()
        val here = when (place) {
            Place.Home -> all
            is Place.Folder -> SmartRule.fromJson(tree.byId[place.id]?.rule)?.let { r -> matching(all, r, tree, now) } ?: all.filter { it.folderId == place.id }
            Place.Tagged -> all.filter { it.tags.isNotEmpty() }
            Place.Loose -> all.filter { it.folderId == null || it.folderId !in tree.byId }
            Place.Private -> list.filter { it.isPrivate }
            Place.Viewed -> all.filter { it.viewedAt > 0 }.sortedByDescending { it.viewedAt }.take(50)
            Place.Archive -> archived
            is Place.Tag -> { val want = f.names.map(Tags::key); all.filter { n -> val have = n.tags.mapTo(HashSet(), Tags::key); if (f.all) have.containsAll(want) else want.any { it in have } } }
        }
        val sections = if (place == Place.Viewed) (if (here.isEmpty()) emptyList() else listOf(NoteSection("viewed", R.string.recently_viewed, null, here))) else sections(here, s)
        NotesUi(sections, tree, countsIn(all, tree, now), s, here.size, tags(all), f, archived.size, all.size, all.count { it.folderId == null || it.folderId !in tree.byId }, list.count { it.isPrivate })
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private fun tags(all: List<NoteItem>): List<Pair<String, Int>> {
        val names = HashMap<String, String>(); val n = HashMap<String, Int>()
        for (x in all) for (t in x.tags) { val k = Tags.key(t); names.putIfAbsent(k, t); n.merge(k, 1, Int::plus) }
        return names.map { (k, v) -> v to n.getValue(k) }.sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first })
    }

    private fun sections(l: List<NoteItem>, s: AppSettings): List<NoteSection> {
        val order: Comparator<NoteItem> = when (s.sort) {
            SortOrder.EDITED -> compareByDescending { it.updatedAt }
            SortOrder.CREATED -> compareByDescending { it.createdAt }
            SortOrder.MANUAL -> compareBy<NoteItem> { it.position }.thenByDescending { it.createdAt }
            // Collator knows the Khmer alphabet; untitled notes come last.
            SortOrder.TITLE -> Collator.getInstance(Locale.getDefault()).let { c -> compareBy<NoteItem> { it.title.isBlank() }.thenComparing({ it.title }, c) }
        }
        val (pinned, rest) = l.sortedWith(order).partition { it.pinned }
        val out = ArrayList<NoteSection>()
        if (pinned.isNotEmpty()) out.add(NoteSection("pinned", R.string.pinned, null, pinned))
        if (rest.isEmpty()) return out
        if (s.groupByDate && (s.sort == SortOrder.EDITED || s.sort == SortOrder.CREATED)) out.addAll(byDate(rest) { if (s.sort == SortOrder.EDITED) it.updatedAt else it.createdAt })
        else out.add(NoteSection("all", R.string.all_notes, null, rest))
        return out
    }

    private fun byDate(l: List<NoteItem>, at: (NoteItem) -> Long): List<NoteSection> {
        val zone = ZoneId.systemDefault(); val today = LocalDate.now(zone); val out = LinkedHashMap<String, Pair<Any, MutableList<NoteItem>>>()
        for (n in l) {
            val d = Instant.ofEpochMilli(at(n)).atZone(zone).toLocalDate()
            val (key, title) = when {
                d >= today -> "today" to R.string.today
                d == today.minusDays(1) -> "yesterday" to R.string.yesterday
                d >= today.minusDays(7) -> "week" to R.string.last_7_days
                d >= today.minusDays(30) -> "month" to R.string.last_30_days
                d.year == today.year -> "m${d.monthValue}" to d.month.getDisplayName(TextStyle.FULL_STANDALONE, Locale.getDefault()).replaceFirstChar { it.titlecase() }
                else -> "y${d.year}" to d.year.toString()
            }
            out.getOrPut(key) { title to ArrayList() }.second.add(n)
        }
        return out.map { (k, v) -> NoteSection(k, v.first as? Int, v.first as? String, v.second) }
    }

    fun setSort(s: SortOrder) = viewModelScope.launch { c.settings.setSort(s) }
    fun setView(v: ViewMode) = viewModelScope.launch { c.settings.setView(v) }
    fun setSimple(v: Boolean) = viewModelScope.launch { c.settings.setSimpleList(v) }
    fun openFolder(id: String, open: Boolean) = viewModelScope.launch { c.settings.openFolder(id, open) }
    fun setGroup(v: Boolean) = viewModelScope.launch { c.settings.setGroupByDate(v) }
    fun pin(ids: Set<String>, v: Boolean) = c.scope.launch { c.notes.setPinned(ids, v) }
    fun move(ids: Set<String>, to: String?) = c.scope.launch { c.notes.move(ids, to) }
    fun archive(ids: Set<String>, v: Boolean) = c.scope.launch { c.notes.archive(ids, v) }
    fun trash(ids: Set<String>) = c.scope.launch { c.notes.trash(ids) }
    fun restore(ids: Set<String>) = c.scope.launch { c.notes.restore(ids) }
    fun duplicate(ids: Set<String>) = c.scope.launch { ids.forEach { c.notes.duplicate(it) } }
    fun tag(ids: Set<String>, add: List<String>, remove: List<String>) = c.scope.launch { c.notes.changeTags(ids, add, remove) }
    fun renameTag(from: String, to: String?) = c.scope.launch { c.notes.renameTag(from, to); if (to != null) filter.value = filter.value.copy(names = filter.value.names.map { if (Tags.key(it) == Tags.key(from)) to else it }) }
    /** Puts notes in front of [before] in the hand-made order, or at the end. */
    fun place(ids: Set<String>, before: String?) = c.scope.launch {
        val l = ui.value?.sections.orEmpty().flatMap { it.notes }; val rest = l.filter { it.id !in ids }
        val i = rest.indexOfFirst { it.id == before }.let { if (it < 0) rest.size else it }
        var prev = rest.getOrNull(i - 1); val next = rest.getOrNull(i)
        for (n in l.filter { it.id in ids }) { c.notes.place(n.id, prev, next); prev = c.notes.item(n.id) ?: prev }
    }
    fun saveFolder(id: String?, parent: String?, name: String, color: Int, icon: String) = c.scope.launch {
        val f = id ?: c.folders.create(name, parent, color).id
        c.folders.update(f) { it.copy(name = name, color = color, icon = icon) }
        if (parent != null) c.settings.openFolder(parent, true)
    }
    fun updateFolder(id: String, f: (FolderEntity) -> FolderEntity) = c.scope.launch { c.folders.update(id, f) }
    fun moveFolder(id: String, to: String?) = c.scope.launch { c.folders.move(id, to) }
    /** Swaps a folder with its neighbour. */
    fun shiftFolder(id: String, by: Int) = c.scope.launch { c.folders.shift(id, by) }
    fun deleteFolder(id: String, how: FolderDeletion) = c.scope.launch { c.folders.delete(id, how) }
}

private fun matching(all: List<NoteItem>, r: SmartRule, tree: FolderTree, now: Long): List<NoteItem> {
    val day = LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
    val under = HashMap<String, Set<String>>()
    return all.filter { n -> r.matches(n, now, day) { at, folder -> at != null && at in under.getOrPut(folder) { tree.subtree(folder) } } }
}

/** The notes that lie directly in [f], or those that a smart folder collects. */
internal fun notesIn(all: List<NoteItem>, tree: FolderTree, f: FolderEntity, now: Long = System.currentTimeMillis()): List<NoteItem> =
    SmartRule.fromJson(f.rule)?.let { matching(all, it, tree, now) } ?: all.filter { it.folderId == f.id }

/** Notes per folder, including the folders inside it. */
internal fun countsIn(all: List<NoteItem>, tree: FolderTree, now: Long = System.currentTimeMillis()): Map<String, Int> {
    val direct = all.groupingBy { it.folderId }.eachCount()
    return tree.folders.associate { f -> f.id to (SmartRule.fromJson(f.rule)?.let { matching(all, it, tree, now).size } ?: tree.subtree(f.id).sumOf { direct[it] ?: 0 }) }
}
