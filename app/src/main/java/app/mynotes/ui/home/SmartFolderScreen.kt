package app.mynotes.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.mynotes.R
import app.mynotes.container
import app.mynotes.data.FolderTree
import app.mynotes.domain.CheckRule
import app.mynotes.domain.DateFilter
import app.mynotes.domain.DateRule
import app.mynotes.domain.FileKind
import app.mynotes.domain.SmartRule
import app.mynotes.domain.TagRule
import app.mynotes.domain.Tags
import app.mynotes.ui.common.Body
import app.mynotes.ui.common.FolderPicker
import app.mynotes.ui.common.ScrollPage
import app.mynotes.ui.common.SectionTitle
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Date

/** A Smart Folder shows all notes that fit its filters. It never moves them. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SmartFolderScreen(id: String?, back: () -> Unit) {
    val c = LocalContext.current.container
    val notes by c.notes.active.collectAsStateWithLifecycle(emptyList()); val tree by c.folders.tree.collectAsStateWithLifecycle(FolderTree(emptyList()))
    var name by rememberSaveable { mutableStateOf("") }; var color by rememberSaveable { mutableIntStateOf(6) }
    // The filters are kept as text, so that they survive the screen being rebuilt.
    var saved by rememberSaveable { mutableStateOf(SmartRule().toJson()) }; var loaded by rememberSaveable { mutableStateOf(id == null) }
    LaunchedEffect(id) { if (!loaded) { c.folders.get(id!!)?.let { name = it.name; color = it.color; saved = it.rule ?: saved }; loaded = true } }
    val r = remember(saved) { SmartRule.fromJson(saved)!! }; fun set(n: SmartRule) { saved = n.toJson() }
    var date by remember { mutableStateOf<String?>(null) }; var folder by remember { mutableStateOf(false) }

    ScrollPage(stringResource(if (id == null) R.string.new_smart_folder else R.string.smart_folder), back) {
        OutlinedTextField(name, { name = it.take(80) }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.folder_name)) }, singleLine = true)
        Body(stringResource(R.string.smart_body), Modifier.padding(vertical = 8.dp))
        @Composable fun <T> choice(title: Int, options: List<Pair<T, Int>>, on: T?, pick: (T?) -> Unit) { SectionTitle(stringResource(title)); FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { options.forEach { (v, l) -> FilterChip(on == v, { pick(if (on == v) null else v) }, { Text(stringResource(l)) }) } } }
        choice(R.string.match, listOf(true to R.string.match_all, false to R.string.match_any), r.matchAll) { set(r.copy(matchAll = it ?: r.matchAll)) }
        choice(R.string.tags, listOf(TagRule.ANY_OF to R.string.any_tag, TagRule.ALL_OF to R.string.every_tag, TagRule.ANY_TAG to R.string.has_tag, TagRule.NO_TAG to R.string.no_tag), r.tagRule) { set(r.copy(tagRule = it)) }
        if (r.tagRule == TagRule.ANY_OF || r.tagRule == TagRule.ALL_OF) {
            val known = remember(notes, saved) { (r.tags + notes.flatMap { it.tags }).distinctBy(Tags::key) }; val on = r.tags.map(Tags::key)
            if (known.isEmpty()) Body(stringResource(R.string.no_tags_yet)) else FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { known.take(60).forEach { t -> val k = Tags.key(t); FilterChip(k in on, { set(r.copy(tags = if (k in on) r.tags.filter { Tags.key(it) != k } else r.tags + t)) }, { Text("#$t") }) } }
        }
        @Composable fun dates(title: Int, key: String, f: DateFilter?, pick: (DateFilter?) -> Unit) {
            choice(title, listOf(DateRule.TODAY to R.string.today, DateRule.LAST_7 to R.string.last_7_days, DateRule.LAST_30 to R.string.last_30_days, DateRule.LAST_90 to R.string.last_90_days, DateRule.LAST_365 to R.string.last_year, DateRule.BEFORE to R.string.before_date, DateRule.AFTER to R.string.after_date), f?.rule) { pick(it?.let { x -> DateFilter(x, f?.at ?: 0) }); if (it == DateRule.BEFORE || it == DateRule.AFTER) date = key }
            if (f != null && f.at > 0 && (f.rule == DateRule.BEFORE || f.rule == DateRule.AFTER)) TextButton({ date = key }) { Text(DateFormat.getDateInstance().format(Date(f.at))) }
        }
        dates(R.string.sort_edited, "edited", r.edited) { set(r.copy(edited = it)) }
        dates(R.string.sort_created, "created", r.created) { set(r.copy(created = it)) }
        SectionTitle(stringResource(R.string.attachments))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            kindNames.forEach { (k, l) -> FilterChip(k in r.kinds, { set(r.copy(kinds = if (k in r.kinds) r.kinds - k else r.kinds + k)) }, { Text(stringResource(l)) }) }
            FilterChip(r.table, { set(r.copy(table = !r.table)) }, { Text(stringResource(R.string.table)) })
        }
        choice(R.string.checklists, listOf(CheckRule.ANY to R.string.with_checklist, CheckRule.UNFINISHED to R.string.unfinished, CheckRule.DONE to R.string.all_done), r.checklist) { set(r.copy(checklist = it)) }
        choice(R.string.other, listOf(true to R.string.pinned, false to R.string.not_pinned), r.pinned) { set(r.copy(pinned = it)) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { FilterChip(r.locked == true, { set(r.copy(locked = if (r.locked == true) null else true)) }, { Text(stringResource(R.string.private_notes)) }); FilterChip(r.locked == false, { set(r.copy(locked = if (r.locked == false) null else false)) }, { Text(stringResource(R.string.not_private)) }) }
        SectionTitle(stringResource(R.string.in_folder)); Row { TextButton({ folder = true }) { Text(r.folder?.let { tree.pathName(it) }?.ifBlank { null } ?: stringResource(R.string.any_folder)) }; if (r.folder != null) TextButton({ set(r.copy(folder = null)) }) { Text(stringResource(R.string.clear)) } }
        val fits = remember(notes, saved, tree) { val now = System.currentTimeMillis(); val day = LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli(); notes.count { n -> !n.archived && r.matches(n, now, day) { a, b -> a != null && a in tree.subtree(b) } } }
        val ready = name.isNotBlank() && !r.isEmpty && !((r.tagRule == TagRule.ANY_OF || r.tagRule == TagRule.ALL_OF) && r.tags.isEmpty()) && listOfNotNull(r.edited, r.created).none { it.at == 0L && (it.rule == DateRule.BEFORE || it.rule == DateRule.AFTER) }
        Column(Modifier.padding(vertical = 20.dp)) {
            Body(androidx.compose.ui.res.pluralStringResource(R.plurals.n_notes, fits, fits))
            Button({ c.scope.launch { if (id == null) { val f = c.folders.create(name, null, color); c.folders.update(f.id) { it.copy(rule = saved) } } else c.folders.update(id) { it.copy(name = name, rule = saved) } }; back() }, Modifier.fillMaxWidth(), enabled = ready) { Text(stringResource(R.string.save)) }
        }
    }
    date?.let { key ->
        val s = rememberDatePickerState()
        DatePickerDialog({ date = null }, { TextButton({ s.selectedDateMillis?.let { ms -> val at = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli(); if (key == "edited") set(r.copy(edited = r.edited?.copy(at = at))) else set(r.copy(created = r.created?.copy(at = at))) }; date = null }, enabled = s.selectedDateMillis != null) { Text(stringResource(R.string.ok)) } }) { DatePicker(s) }
    }
    if (folder) FolderPicker(FolderTree(tree.folders.filter { it.rule == null }), stringResource(R.string.in_folder), r.folder, dismiss = { folder = false }) { set(r.copy(folder = it)); folder = false }
}

internal val kindNames = listOf(FileKind.IMAGE to R.string.photos, FileKind.VIDEO to R.string.videos, FileKind.AUDIO to R.string.recordings, FileKind.PDF to R.string.pdfs, FileKind.DRAWING to R.string.drawings, FileKind.FILE to R.string.other_files)
