package app.mynotes.ui.editor

import app.mynotes.ui.settings.NoteHistory
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import app.mynotes.ui.ink.InkRenderer
import app.mynotes.ui.ask.assistError
import app.mynotes.ui.ask.RichText
import app.mynotes.ui.ask.AssistantConsent
import app.mynotes.data.Inbox
import app.mynotes.cloud.Assistant
import app.mynotes.AppContainer
import app.mynotes.ui.common.stamp
import app.mynotes.domain.Export
import android.Manifest
import android.content.pm.PackageManager
import android.view.ViewGroup
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import app.mynotes.ui.common.AlertDialog
import androidx.compose.material3.Button
import app.mynotes.ui.common.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.mynotes.R
import app.mynotes.container
import app.mynotes.data.AppSettings
import app.mynotes.data.AttachmentItem
import app.mynotes.data.FolderTree
import app.mynotes.domain.Block
import app.mynotes.domain.BlockType
import app.mynotes.domain.Embed
import app.mynotes.domain.FileInfo
import app.mynotes.domain.FileKind
import app.mynotes.domain.MathError
import app.mynotes.domain.MathLine
import app.mynotes.domain.RichDoc
import app.mynotes.domain.Run
import app.mynotes.domain.SearchText
import app.mynotes.domain.clock
import app.mynotes.media.Recorder
import app.mynotes.media.Speech
import app.mynotes.ui.common.AppIcon
import app.mynotes.ui.common.BarButton
import app.mynotes.ui.common.Body
import app.mynotes.ui.common.ConfirmDialog
import app.mynotes.ui.common.ExportKind
import app.mynotes.ui.common.EmojiDialog
import app.mynotes.ui.common.Sheet
import app.mynotes.ui.common.FolderPicker
import app.mynotes.ui.common.LocalSnackbar
import app.mynotes.ui.common.Thumbnail
import app.mynotes.ui.common.fileSize
import app.mynotes.ui.settings.UnlockVaultPanel
import kotlinx.coroutines.launch
import app.mynotes.ui.theme.danger
import app.mynotes.ui.common.Pane

/** Everything that opens on top of the note. */
@Composable
internal fun EditorDialogs(
    vm: EditorViewModel, fields: EditorFields, tree: FolderTree, files: List<AttachmentItem>, d: EditorDialog?, private: Boolean, open: Boolean, settings: AppSettings,
    nav: EditorNav, find: () -> Unit, show: (EditorDialog?) -> Unit,
) {
    val close = { show(null) }
    val context = LocalContext.current
    val res = LocalResources.current
    val scope = rememberCoroutineScope()
    val snackbar = LocalSnackbar.current
    val app = context.container
    val body = fields.body
    fun say(t: Int) { scope.launch { snackbar.showSnackbar(res.getString(t)) } }
    fun export(kind: ExportKind) = scope.launch { try { app.exports.share(context, fields.title(), fields.doc(), files, kind, private) } catch (e: java.io.IOException) { say(R.string.export_failed) } }

    when (d) {
        null -> {}
        EditorDialog.Menu -> MenuSheet(vm, fields, private, files.any { it.parentId == null }, close, { show(it) }, { close(); find() }, { close(); if (private && !open || !private && !open) show(EditorDialog.Vault) else vm.setPrivate(!private) }, { close(); vm.trash(nav.back) }, { close(); vm.duplicate { nav.note(it) } })
        EditorDialog.Vault -> AlertDialog(close, {}, title = { Text(stringResource(R.string.private_notes)) }, text = { UnlockVaultPanel { close(); vm.setPrivate(true) } }, dismissButton = { TextButton(close) { Text(stringResource(R.string.cancel)) } })
        EditorDialog.Move -> FolderPicker(tree, stringResource(R.string.move_to), vm.meta?.folderId, dismiss = close) { close(); vm.move(it) }
        EditorDialog.Share -> Sheet(close) {
            if (private) Body(stringResource(R.string.share_private), Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
            SheetRow(R.drawable.ic_text, R.string.share_text) { close(); export(ExportKind.TEXT) }
            SheetRow(R.drawable.ic_note, R.string.share_markdown) { close(); export(ExportKind.MARKDOWN) }
            SheetRow(R.drawable.ic_pdf, R.string.share_pdf) { close(); export(ExportKind.PDF) }
            SheetRow(R.drawable.ic_file, R.string.share_html) { close(); export(ExportKind.HTML) }
            SheetRow(R.drawable.ic_copy, R.string.copy_note) { close(); copyText(context, Export.text(fields.title(), fields.doc())); say(R.string.copied) }
            SheetRow(R.drawable.ic_print, R.string.print) { close(); scope.launch { try { app.exports.print(context, fields.title(), fields.doc(), files) } catch (e: java.io.IOException) { say(R.string.export_failed) } } }
        }
        is EditorDialog.Link -> LinkDialog(d, close, { url, label -> close(); body.link(url, label) }, { show(EditorDialog.PickNote) })
        EditorDialog.Icon -> EmojiDialog(vm.meta?.icon.orEmpty(), close) { close(); vm.setIcon(it) }
        EditorDialog.PickNote -> NotePicker(vm, close) { id, title -> close(); body.insertNoteLink(id, title) }
        is EditorDialog.Remove -> ConfirmDialog(stringResource(R.string.remove_attachment), stringResource(R.string.remove_attachment_text, d.f.name), stringResource(R.string.delete), dismiss = close) { close(); d.done() }
        is EditorDialog.Rename -> TextDialog(R.string.rename, d.f.name, close) { close(); vm.rename(d.f.id, it) }
        is EditorDialog.Maths -> MathsDialog(d.t, body, close) { say(R.string.copied) }
        is EditorDialog.Graph -> AlertDialog(close, { TextButton({ close(); body.updateGraph(fields, d.view) }) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.danger) } }, title = { Text(stringResource(R.string.graph)) }, text = { Text(stringResource(R.string.graph_hint)) }, dismissButton = { TextButton(close) { Text(stringResource(R.string.cancel)) } })
        EditorDialog.Record -> RecordSheet(vm.noteId, private, settings, false, close)
        EditorDialog.Dictate -> RecordSheet(vm.noteId, private, settings, true, close)
        is EditorDialog.Consent -> AssistantConsent(close, d.then)
        is EditorDialog.Transcript -> files.firstOrNull { it.id == d.id }?.let { f -> TranscriptSheet(f, settings, close, { show(EditorDialog.Rename(f)) }) { t -> close(); body.insert(RichDoc(blocks = t.lines().map { Block(runs = listOf(Run(it))) })) } } ?: close()
        EditorDialog.History -> NoteHistory(vm.noteId, close)
        is EditorDialog.FileText -> files.firstOrNull { it.id == d.id }?.let { f -> FileTextSheet(f, close) { t -> close(); body.insert(t) } } ?: close()
        EditorDialog.Attachments -> Sheet(close) {
            Text(stringResource(R.string.attachments), Modifier.padding(horizontal = 20.dp, vertical = 8.dp), style = MaterialTheme.typography.titleMedium)
            Row(Modifier.padding(horizontal = 14.dp), Arrangement.spacedBy(8.dp)) {
                TextButton({ close(); body.resizeAll(true) }) { Text(stringResource(R.string.all_small)) }; TextButton({ close(); body.resizeAll(false) }) { Text(stringResource(R.string.all_large)) }
            }
            LazyColumn(Modifier.heightIn(max = 460.dp)) { items(files.filter { it.parentId == null }, { it.id }) { f ->
                Row(Modifier.fillMaxWidth().clickable { close(); if (f.kind == FileKind.AUDIO) show(EditorDialog.Transcript(f.id)) else nav.file(f.id) }.padding(horizontal = 20.dp, vertical = 8.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                    Box(Modifier.size(46.dp).clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.surfaceVariant), Alignment.Center) { if (f.kind in PICTURED) Thumbnail(f.id, 128, null, Modifier.size(46.dp)) else AppIcon(f.kind.icon(), null) }
                    Column(Modifier.weight(1f)) { Text(f.name, maxLines = 1, overflow = TextOverflow.MiddleEllipsis); Text(fileSize(f.size), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium) }
                }
            } }
        }
    }
}

val PICTURED = setOf(FileKind.IMAGE, FileKind.VIDEO, FileKind.PDF, FileKind.DRAWING)

private fun RichEditText.resizeAll(small: Boolean) { objects().forEach { o -> val e = o.embed!!; if (e.file != null && e.small != small) updateObject(o, e.copy(small = small)) }; onObjects() }
private fun RichEditText.updateGraph(f: EditorFields, v: android.view.View) { f.content.remove(v) }

@Composable
fun SheetRow(icon: Int, label: Int, danger: Boolean = false, value: String? = null, click: () -> Unit) = Row(Modifier.fillMaxWidth().clickable(onClick = click).heightIn(min = 52.dp).padding(horizontal = 20.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
    val c = if (danger) MaterialTheme.colorScheme.danger else MaterialTheme.colorScheme.onSurface
    AppIcon(icon, null, tint = c); Text(stringResource(label), Modifier.weight(1f), c, style = MaterialTheme.typography.bodyLarge)
    if (value != null) Text(value, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun MenuSheet(vm: EditorViewModel, fields: EditorFields, private: Boolean, hasFiles: Boolean, close: () -> Unit, show: (EditorDialog) -> Unit, find: () -> Unit, lock: () -> Unit, trash: () -> Unit, copy: () -> Unit) = Sheet(close, true) {
    val body = fields.body
    val pinned = vm.meta?.pinned == true
    Column(Modifier.verticalScroll(rememberScrollState())) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), Arrangement.spacedBy(8.dp)) {
            @Composable fun quick(icon: Int, label: Int, click: () -> Unit) = Pane(click, Modifier.weight(1f), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceVariant) {
                Column(Modifier.padding(4.dp, 12.dp), Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) { AppIcon(icon, null); Text(stringResource(label), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center) }
            }
            quick(R.drawable.ic_search, R.string.find, find)
            quick(R.drawable.ic_pin, if (pinned) R.string.unpin else R.string.pin) { close(); vm.setPinned(!pinned) }
            quick(if (private) R.drawable.ic_unlock else R.drawable.ic_lock, if (private) R.string.unlock else R.string.lock, lock)
            quick(R.drawable.ic_share, R.string.share) { show(EditorDialog.Share) }
        }
        SheetRow(R.drawable.ic_spark, if (vm.meta?.icon.isNullOrEmpty()) R.string.add_icon else R.string.change_icon) { show(EditorDialog.Icon) }
        SheetRow(R.drawable.ic_folder, R.string.move) { show(EditorDialog.Move) }
        SheetRow(R.drawable.ic_copy, R.string.duplicate, click = copy)
        if (hasFiles) SheetRow(R.drawable.ic_attach, R.string.attachments) { show(EditorDialog.Attachments) }
        val cloud by LocalContext.current.container.settings.cloud.collectAsStateWithLifecycle(null)
        if (cloud != null && !private) SheetRow(R.drawable.ic_history, R.string.ai_history) { show(EditorDialog.History) }
        val done = remember { body.toDoc().blocks.filter { it.type == BlockType.CHECK } }
        if (done.isNotEmpty()) {
            HorizontalDivider(Modifier.padding(vertical = 6.dp), color = MaterialTheme.colorScheme.outlineVariant)
            if (done.any { !it.checked }) SheetRow(R.drawable.ic_check, R.string.tick_all) { close(); body.checkEvery(true) }
            if (done.any { it.checked }) { SheetRow(R.drawable.ic_check, R.string.untick_all) { close(); body.checkEvery(false) }; SheetRow(R.drawable.ic_trash, R.string.delete_ticked) { close(); body.deleteChecked() }; SheetRow(R.drawable.ic_sort, R.string.sort_ticked) { close(); body.sortCheckedNow() } }
        }
        HorizontalDivider(Modifier.padding(vertical = 6.dp), color = MaterialTheme.colorScheme.outlineVariant)
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            AppIcon(R.drawable.ic_paper, null); Text(stringResource(R.string.paper), Modifier.weight(1f).padding(start = 8.dp), style = MaterialTheme.typography.bodyLarge)
            listOf(R.string.paper_plain, R.string.paper_lines, R.string.paper_grid).forEachIndexed { i, l -> FilterChip(fields.content.paper == i, { vm.setPaper(i); fields.content.paper = i }, { Text(stringResource(l)) }) }
        }
        val archived = vm.meta?.archived == true
        SheetRow(R.drawable.ic_archive, if (archived) R.string.unarchive else R.string.archive_note) { close(); vm.archive(!archived) }
        SheetRow(R.drawable.ic_trash, R.string.move_to_trash, true, click = trash)
        val b = remember { fields.doc().blocks }; val words = remember { b.sumOf { it.text.split(Regex("[\\s\u200B]+")).count(String::isNotBlank) } }
        Text(stringResource(R.string.note_counts, words, fields.body.status.characters), Modifier.padding(20.dp, 10.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
fun TextDialog(title: Int, start: String, close: () -> Unit, ok: (String) -> Unit) {
    var v by remember { mutableStateOf(start) }
    AlertDialog(close, { TextButton({ ok(v.trim()) }, enabled = v.isNotBlank()) { Text(stringResource(R.string.save)) } }, title = { Text(stringResource(title)) }, text = { OutlinedTextField(v, { v = it.replace('\n', ' ') }, singleLine = true) }, dismissButton = { TextButton(close) { Text(stringResource(R.string.cancel)) } })
}

@Composable
private fun LinkDialog(d: EditorDialog.Link, close: () -> Unit, ok: (String?, String) -> Unit, note: () -> Unit) {
    var url by remember { mutableStateOf(d.url.takeUnless { it.startsWith(NOTE_LINK) }.orEmpty()) }; var label by remember { mutableStateOf(d.text) }
    AlertDialog(close, { TextButton({ val u = url.trim(); ok(if ("://" in u || u.startsWith("mailto:") || u.startsWith("tel:")) u else if ('@' in u && '/' !in u) "mailto:$u" else "https://$u", label.trim().ifEmpty { u }) }, enabled = url.isNotBlank() && !url.trim().contains(' ')) { Text(stringResource(R.string.save)) } },
        title = { Text(stringResource(R.string.link)) },
        text = { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(url, { url = it }, label = { Text(stringResource(R.string.link_address)) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
            OutlinedTextField(label, { label = it.replace('\n', ' ') }, label = { Text(stringResource(R.string.link_name)) }, singleLine = true)
            TextButton(note) { AppIcon(R.drawable.ic_note, null, tint = MaterialTheme.colorScheme.primary); Text(stringResource(R.string.link_note), Modifier.padding(start = 8.dp)) }
        } },
        dismissButton = { Row { if (d.url.isNotEmpty()) TextButton({ ok(null, "") }) { Text(stringResource(R.string.remove_link), color = MaterialTheme.colorScheme.danger) }; TextButton(close) { Text(stringResource(R.string.cancel)) } } })
}

@Composable
private fun NotePicker(vm: EditorViewModel, close: () -> Unit, pick: (String, String) -> Unit) {
    val notes by vm.noteItems.collectAsStateWithLifecycle(); var q by remember { mutableStateOf("") }
    val untitled = stringResource(R.string.untitled)
    AlertDialog(close, {}, dismissButton = { TextButton(close) { Text(stringResource(R.string.cancel)) } }, title = { Text(stringResource(R.string.link_note)) }, text = { Column {
        OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth(), placeholder = { Text(stringResource(R.string.search)) }, singleLine = true)
        val n = SearchText.normalize(q)
        // Locked titles stay hidden here, too.
        LazyColumn(Modifier.heightIn(max = 320.dp)) { items(notes.filter { it.id != vm.noteId && !it.locked && !it.isPrivate && (n.isEmpty() || n in SearchText.normalize(it.title + " " + it.preview)) }.take(60), { it.id }) { i ->
            val t = i.title.ifBlank { i.preview.take(60).ifBlank { untitled } }
            Column(Modifier.fillMaxWidth().clickable { pick(i.id, t) }.padding(vertical = 10.dp)) { Text(t, maxLines = 1, overflow = TextOverflow.Ellipsis); if (i.title.isNotBlank() && i.preview.isNotBlank()) Text(i.preview, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium) }
        } }
    } })
}

@Composable
private fun MathsDialog(t: EditorTap.Maths, body: RichEditText, close: () -> Unit, copied: () -> Unit) {
    val context = LocalContext.current
    val l = t.line
    val graphs = remember { body.objects().filter { it.embed?.graph != null } }
    AlertDialog(close, confirmButton = {
        when (l) {
            is MathLine.Result -> TextButton({ copyText(context, l.value); copied(); close() }) { Text(stringResource(R.string.copy_result)) }
            is MathLine.Equation -> TextButton({ close(); body.insertObject(Embed(graph = listOf(l.text))) }) { Text(stringResource(R.string.insert_graph)) }
            else -> TextButton(close) { Text(stringResource(R.string.close)) }
        }
    }, dismissButton = {
        if (l is MathLine.Equation && graphs.isNotEmpty()) TextButton({ close(); val g = graphs.last(); body.updateObject(g, g.embed!!.copy(graph = g.embed.graph!! + l.text)); body.onObjects() }) { Text(stringResource(R.string.add_to_graph)) }
        else if (l is MathLine.Result) TextButton({ close(); body.insertAfter(t.text, l.value) }) { Text(stringResource(R.string.insert_result)) }
    }, title = { Text(stringResource(R.string.maths)) }, text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(t.text.trim(), style = MaterialTheme.typography.bodyLarge)
        when (l) {
            is MathLine.Result -> Text("= ${l.value}", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleLarge)
            is MathLine.Failed -> Text(stringResource(l.error.label(), l.detail), color = MaterialTheme.colorScheme.error)
            is MathLine.Equation -> Text(stringResource(R.string.graph_explain))
            is MathLine.Definition -> Text(stringResource(R.string.maths_defined, l.name))
        }
    } })
}

private fun MathError.label() = when (this) { MathError.SYNTAX -> R.string.math_syntax; MathError.UNKNOWN_NAME -> R.string.math_unknown; MathError.DIVIDE_BY_ZERO -> R.string.math_zero; MathError.NOT_REAL -> R.string.math_not_real; MathError.TOO_LARGE -> R.string.math_large; MathError.ARGUMENTS -> R.string.math_arguments; MathError.TOO_DEEP -> R.string.math_deep }

// --- Sound -------------------------------------------------------------------------------------------------

@Composable
private fun RecordSheet(noteId: String, private: Boolean, settings: AppSettings, dictate: Boolean, close: () -> Unit) {
    val context = LocalContext.current; val res = LocalResources.current
    val app = context.container; val rec = app.recorder
    val s by rec.state.collectAsStateWithLifecycle()
    var denied by remember { mutableStateOf(false) }; var write by rememberSaveable { mutableStateOf(settings.speech == "en") }; var language by rememberSaveable { mutableStateOf(settings.speech) }
    fun begin() { app.player.stop(); rec.start(noteId, res.getString(R.string.recording_name, stamp(context, System.currentTimeMillis())), private, if (dictate) language == "en" else write, language.takeIf { dictate }) }
    val scope = rememberCoroutineScope(); val model by app.speech.khmer.collectAsStateWithLifecycle(); var problem by remember { mutableStateOf<Int?>(null) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r -> if (r[Manifest.permission.RECORD_AUDIO] == true) begin() else denied = true }
    Sheet(close) { Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp), Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally) {
        if (s.phase == Recorder.Phase.IDLE) {
            Text(stringResource(if (dictate) R.string.dictate_title else R.string.record_audio), style = MaterialTheme.typography.titleLarge)
            Body(stringResource(if (denied) R.string.record_denied else if (dictate) R.string.dictate_hint else R.string.record_hint))
            if (dictate) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { for ((l, n) in listOf("en" to "English", "km" to "ខ្មែរ")) FilterChip(language == l, { language = l; scope.launch { app.settings.setSpeech(l) } }, { Text(n) }) }
                Body(stringResource(if (language == "km") R.string.speech_note_km else R.string.speech_note_en)); problem?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
            }
            if (dictate && language == "km" && model != Speech.Model.Ready) { KhmerModel(model) { problem = it }; return@Column }
            if (!dictate) Row(verticalAlignment = Alignment.CenterVertically) { Text(stringResource(R.string.write_along), Modifier.weight(1f)); androidx.compose.material3.Switch(write, { write = it }) }
            Surface({ if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) begin() else { app.lock.expectResult(); ask.launch(arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)) } }, Modifier.size(76.dp), shape = CircleShape, color = MaterialTheme.colorScheme.error) { Box(contentAlignment = Alignment.Center) { AppIcon(R.drawable.ic_mic, stringResource(R.string.start_recording), Modifier.size(32.dp), MaterialTheme.colorScheme.onError) } }
        } else {
            RecordPanel(s, rec, true)
            if (s.phase != Recorder.Phase.SAVING) TextButton(close) { Text(stringResource(R.string.keep_writing)) }
        }
    } }
    var was by remember { mutableStateOf(false) }
    LaunchedEffect(s.phase) { if (s.phase == Recorder.Phase.SAVING) was = true; if (was && s.phase == Recorder.Phase.IDLE) close() }
}

@Composable
private fun RecordPanel(s: Recorder.State, rec: Recorder, large: Boolean) = Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterHorizontally) {
    var rename by remember { mutableStateOf(false) }
    Text(stringResource(when { s.waiting -> R.string.record_waiting; s.phase == Recorder.Phase.SAVING -> R.string.saving; s.interrupted -> R.string.record_silenced; s.phase == Recorder.Phase.PAUSED -> R.string.record_paused; else -> R.string.recording }), color = if (s.phase == Recorder.Phase.RECORDING) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
    Text(clock(s.millis), style = MaterialTheme.typography.displaySmall)
    if (large) TextButton({ rename = true }) { Text(s.name) }
    val v = s.levels; Wave(if (v.size < 90) List(90 - v.size) { 2 } + v else v.takeLast(90), 1f, Modifier.fillMaxWidth().heightIn(min = 56.dp, max = 56.dp)) {}
    if (!s.live.isNullOrEmpty()) { val scroll = rememberScrollState(); LaunchedEffect(s.live.size) { scroll.animateScrollTo(scroll.maxValue) }; Text(Speech.text(s.live), Modifier.fillMaxWidth().heightIn(max = 130.dp).verticalScroll(scroll), style = MaterialTheme.typography.bodyMedium) }
    if (s.phase == Recorder.Phase.SAVING) LinearProgressIndicator(Modifier.fillMaxWidth()) else Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedButton({ if (s.phase == Recorder.Phase.PAUSED) rec.resume() else rec.pause() }) { Text(stringResource(if (s.phase == Recorder.Phase.PAUSED) R.string.resume else R.string.pause)) }
        Button({ rec.stop() }) { Text(stringResource(R.string.record_done)) }
    }
    if (rename) TextDialog(R.string.rename, s.name, { rename = false }) { rename = false; rec.rename(it) }
}

/** A thin bar above the tools while something is being recorded, so that writing can go on. */
@Composable
fun RecordingBar(open: () -> Unit) {
    val rec = LocalContext.current.container.recorder; val s by rec.state.collectAsStateWithLifecycle()
    if (s.phase == Recorder.Phase.IDLE) return
    Surface(open, Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.errorContainer) { Row(Modifier.padding(start = 16.dp, end = 4.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        AppIcon(R.drawable.ic_mic, null, Modifier.size(18.dp), MaterialTheme.colorScheme.onErrorContainer)
        Text(stringResource(if (s.phase == Recorder.Phase.PAUSED) R.string.record_paused else if (s.phase == Recorder.Phase.SAVING) R.string.saving else R.string.recording) + "  " + clock(s.millis), Modifier.weight(1f), MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.labelLarge)
        if (s.phase != Recorder.Phase.SAVING) { BarButton(if (s.phase == Recorder.Phase.PAUSED) R.drawable.ic_mic else R.drawable.ic_pause, if (s.phase == Recorder.Phase.PAUSED) R.string.resume else R.string.pause) { if (s.phase == Recorder.Phase.PAUSED) rec.resume() else rec.pause() }; BarButton(R.drawable.ic_stop, R.string.stop) { rec.stop() } }
    } }
}

@Composable
fun TranscriptSheet(f: AttachmentItem, settings: AppSettings, close: () -> Unit, rename: (() -> Unit)?, insert: ((String) -> Unit)?) {
    val context = LocalContext.current; val app = context.container; val res = LocalResources.current; val scope = rememberCoroutineScope()
    val info = remember(f.extra) { FileInfo.of(f.extra) }
    val p by app.player.state.collectAsStateWithLifecycle(); val work by app.speech.work.collectAsStateWithLifecycle(); val model by app.speech.khmer.collectAsStateWithLifecycle()
    var language by rememberSaveable { mutableStateOf(info.language.ifEmpty { settings.speech }) }; var problem by remember { mutableStateOf<Int?>(null) }; var q by rememberSaveable { mutableStateOf("") }; var again by remember { mutableStateOf(false) }
    val mine = p.id == f.id; val total = if (mine && p.duration > 0) p.duration else info.duration; val at = if (mine) p.position else 0L
    Sheet(close, true) { Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp), Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(f.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
            if (rename != null) BarButton(R.drawable.ic_edit, R.string.rename, onClick = rename)
        }
        Wave(info.wave, if (total > 0) at.toFloat() / total else 0f, Modifier.fillMaxWidth().heightIn(min = 52.dp, max = 52.dp)) { app.player.seek(f.id, (it * total).toLong()) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(clock(at), Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
            BarButton(R.drawable.ic_undo, R.string.back_10) { app.player.seek(f.id, (at - 10_000).coerceAtLeast(0)) }
            Surface({ app.player.toggle(f.id) }, Modifier.size(52.dp), shape = CircleShape, color = MaterialTheme.colorScheme.primary) { Box(contentAlignment = Alignment.Center) { AppIcon(if (mine && p.playing) R.drawable.ic_pause else R.drawable.ic_play, stringResource(if (mine && p.playing) R.string.pause else R.string.play), tint = MaterialTheme.colorScheme.onPrimary) } }
            BarButton(R.drawable.ic_redo, R.string.forward_10) { app.player.seek(f.id, (at + 10_000).coerceAtMost(total)) }
            Text(clock(total), Modifier.weight(1f), textAlign = TextAlign.End, style = MaterialTheme.typography.labelMedium)
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        problem?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
        if (work?.id == f.id) { Text(stringResource(R.string.transcribing)); LinearProgressIndicator({ work?.progress ?: 0f }, Modifier.fillMaxWidth()); TextButton({ app.speech.cancel() }) { Text(stringResource(R.string.cancel)) } }
        else if (info.spoken.isEmpty() || again) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { for ((l, n) in listOf("en" to "English", "km" to "ខ្មែរ")) FilterChip(language == l, { language = l; scope.launch { app.settings.setSpeech(l) } }, { Text(n) }) }
            Body(stringResource(if (language == "km") R.string.speech_note_km else R.string.speech_note_en))
            if (language == "km" && model != Speech.Model.Ready) KhmerModel(model) { problem = it }
            else Button({ problem = null; again = false; app.speech.start(f.id, language) { problem = it } }, enabled = work == null) { Text(stringResource(R.string.make_transcript)) }
        } else {
            OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth(), placeholder = { Text(stringResource(R.string.find_in_transcript)) }, singleLine = true)
            val n = SearchText.normalize(q); val rows = if (n.isEmpty()) info.spoken else info.spoken.filter { n in SearchText.normalize(it.text) }
            val now = rows.indexOfLast { it.from <= at }.takeIf { mine && it >= 0 }; val list = rememberLazyListState()
            LaunchedEffect(now) { if (now != null && p.playing) list.animateScrollToItem(maxOf(0, now - 1)) }
            LazyColumn(Modifier.heightIn(max = 330.dp), list) { itemsIndexed(rows) { i, x ->
                Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).background(if (i == now) MaterialTheme.colorScheme.primaryContainer else Color.Transparent).clickable { app.player.play(f.id, x.from) }.padding(8.dp, 7.dp), Arrangement.spacedBy(12.dp)) { Text(clock(x.from), Modifier.padding(top = 2.dp), MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium); Text(marked(x.text, q)) }
            } }
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp)) {
                TextButton({ copyText(context, f.text.ifEmpty { Speech.text(info.spoken) }) }) { Text(stringResource(R.string.copy)) }
                if (insert != null) TextButton({ insert(f.text.ifEmpty { Speech.text(info.spoken) }) }) { Text(stringResource(R.string.add_to_note)) }
                TextButton({ again = true }) { Text(stringResource(R.string.again)) }
            }
        }
    } }
}

@Composable
private fun marked(t: String, q: String) = buildAnnotatedString {
    append(t); if (q.isBlank()) return@buildAnnotatedString
    var i = 0; val style = SpanStyle(background = MaterialTheme.colorScheme.primary.copy(alpha = 0.3f))
    while (true) { val r = SearchText.find(t, q.trim(), i) ?: break; addStyle(style, r.first, r.last + 1); i = r.last + 1 }
}

/** The optional download. Its size and what it can do are said before it starts. */
@Composable
fun KhmerModel(m: Speech.Model, problem: (Int) -> Unit) {
    val speech = LocalContext.current.container.speech
    if (m is Speech.Model.Loading) { Text(stringResource(R.string.downloading, (m.part * 100).toInt())); LinearProgressIndicator({ m.part }, Modifier.fillMaxWidth()); TextButton({ speech.stopDownload() }) { Text(stringResource(R.string.cancel)) } }
    else { if (m is Speech.Model.Failed) Text(stringResource(m.message), color = MaterialTheme.colorScheme.error); Button({ speech.download(problem) }) { Text(stringResource(R.string.download_khmer, fileSize(Speech.BYTES))) } }
}

/** Text found in a picture, scan, drawing or PDF. */
@Composable
fun FileTextSheet(f: AttachmentItem, close: () -> Unit, insert: ((RichDoc) -> Unit)?) {
    val context = LocalContext.current; val app = context.container; val work by app.ocr.work.collectAsStateWithLifecycle(); var problem by remember { mutableStateOf<Int?>(null) }
    val scope = rememberCoroutineScope(); val state by app.assistant.state.collectAsStateWithLifecycle(null)
    // What the assistant read keeps its headings and lists until this sheet closes; search needs only the words.
    var smart by remember(f.id) { mutableStateOf<RichDoc?>(null) }; var asking by remember { mutableStateOf(false) }; var busy by remember { mutableStateOf(false) }
    fun read() { scope.launch { busy = true; problem = null; try { smart = app.readSmart(f) } catch (e: java.io.IOException) { problem = assistError(e) } finally { busy = false } } }
    LaunchedEffect(f.id) { if (f.text.isBlank() && f.kind != FileKind.DRAWING) app.ocr.start(f.id) { problem = it } }
    Sheet(close, true) { Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp), Arrangement.spacedBy(10.dp)) {
        Text(stringResource(R.string.extract_text), style = MaterialTheme.typography.titleMedium)
        if (work?.id == f.id || busy) { LinearProgressIndicator(Modifier.fillMaxWidth()); if (!busy) TextButton({ app.ocr.cancel(); close() }) { Text(stringResource(R.string.cancel)) } }
        else {
            problem?.let { Body(stringResource(it), color = MaterialTheme.colorScheme.error) }
            val d = smart
            if (f.text.isBlank() && d == null) { if (problem == null) Body(stringResource(R.string.ocr_nothing)) }
            else { SelectionContainer(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) { if (d != null) RichText(d) {} else Text(f.text) }; Body(stringResource(if (d != null) R.string.smart_check else R.string.ocr_check)) }
            if (f.text.isNotBlank() || d != null) Row { TextButton({ copyText(context, d?.plainText ?: f.text) }) { Text(stringResource(R.string.copy)) }; if (insert != null) TextButton({ insert(d ?: Inbox.lines(f.text)) }) { Text(stringResource(R.string.add_to_note)) } }
            Row {
                if (!f.isPrivate) TextButton({ if (state == Assistant.State.ON) read() else asking = true }) { AppIcon(R.drawable.ic_spark, null, Modifier.size(18.dp), MaterialTheme.colorScheme.primary); Text(stringResource(R.string.smart_read), Modifier.padding(start = 8.dp)) }
                if (f.kind != FileKind.DRAWING && (work == null)) TextButton({ problem = null; smart = null; app.ocr.start(f.id) { problem = it } }) { Text(stringResource(R.string.again)) }
            }
        }
    } }
    if (asking) AssistantConsent({ asking = false }) { read() }
}

/** Lets the assistant read a picture, a drawing or the first pages of a scan, and keeps the words for search. */
private suspend fun AppContainer.readSmart(f: AttachmentItem): RichDoc {
    val a = notes.attachmentEntity(f.id) ?: throw java.io.IOException("gone")
    val pages = withContext(Dispatchers.Default) { if (f.kind == FileKind.DRAWING) listOf(InkRenderer.bitmap(notes.ink(a), 1600, false)) else ocr.pages(a, 5) }
    var d = RichDoc.EMPTY
    for (p in pages) { val x = assistant.picture(f.noteId, p); d = if (d.isBlank) x else d.copy(blocks = d.blocks + Block() + x.blocks) }
    notes.describe(f.id, text = d.plainText)
    return d
}
