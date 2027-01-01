package app.mynotes.ui.editor

import app.mynotes.cloud.Assistant
import app.mynotes.domain.BlockType
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Text
import app.mynotes.ui.common.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCompositionContext
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.mynotes.R
import app.mynotes.container
import app.mynotes.data.AttachmentItem
import app.mynotes.domain.Block
import app.mynotes.domain.Embed
import app.mynotes.domain.FileKind
import app.mynotes.domain.RichDoc
import app.mynotes.domain.Run
import app.mynotes.security.VaultState
import app.mynotes.ui.common.AppIcon
import app.mynotes.ui.common.BarButton
import app.mynotes.ui.common.EmptyState
import app.mynotes.ui.common.LocalSnackbar
import app.mynotes.ui.common.Page
import app.mynotes.ui.common.longDate
import app.mynotes.ui.settings.UnlockVaultPanel
import app.mynotes.ui.theme.LocalDark
import app.mynotes.ui.theme.LocalPhoneFont
import androidx.compose.ui.res.pluralStringResource
import app.mynotes.ui.theme.markColors
import app.mynotes.ui.theme.page
import app.mynotes.ui.theme.pin
import app.mynotes.ui.theme.textColors
import kotlinx.coroutines.launch
import app.mynotes.ui.theme.LocalGlass
import app.mynotes.ui.common.pane
import androidx.compose.ui.graphics.Color

/** Where a note can lead to. */
class EditorNav(val back: () -> Unit, val file: (String) -> Unit, val note: (String) -> Unit, val page: (String) -> Unit, val tag: (String) -> Unit, val camera: (String) -> Unit, val scan: (String) -> Unit, val textScan: (String) -> Unit, val picture: (String) -> Unit, val markup: (String) -> Unit)

@Composable
fun EditorScreen(vm: EditorViewModel, isNew: Boolean, nav: EditorNav, start: String? = null) {
    val phase = vm.phase
    val snackbar = LocalSnackbar.current
    val res = LocalResources.current
    LaunchedEffect(vm) { vm.messages.collect { snackbar.showSnackbar(if (it.arg == null) res.getString(it.text) else res.getString(it.text, it.arg)) } }
    // Leaving the screen or the app saves at once instead of waiting for the timer.
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { vm.flush() }

    when (phase) {
        EditorPhase.Loading -> Page("", nav.back) {}
        EditorPhase.Gone -> Page("", nav.back) { EmptyState(R.drawable.ic_note, stringResource(R.string.note_gone), modifier = Modifier.padding(it)) }
        EditorPhase.Locked -> Page(stringResource(R.string.locked_note), nav.back) { p -> Box(Modifier.padding(p).padding(24.dp)) { UnlockVaultPanel(auto = true) } }
        is EditorPhase.Ready -> Ready(vm, phase, isNew, nav, start)
    }
}

internal sealed interface EditorDialog {
    data class Consent(val then: () -> Unit) : EditorDialog
    data object Dictate : EditorDialog
    data object Move : EditorDialog; data object Vault : EditorDialog; data object Menu : EditorDialog; data object Share : EditorDialog; data object History : EditorDialog; data object Attachments : EditorDialog; data object PickNote : EditorDialog; data object Record : EditorDialog; data object Icon : EditorDialog
    data class Link(val text: String, val url: String) : EditorDialog
    data class Remove(val f: AttachmentItem, val done: () -> Unit) : EditorDialog
    data class Rename(val f: AttachmentItem) : EditorDialog
    data class Maths(val t: EditorTap.Maths) : EditorDialog
    data class Transcript(val id: String) : EditorDialog
    data class FileText(val id: String) : EditorDialog
    data class Graph(val view: android.view.View) : EditorDialog
}

@Composable
private fun Ready(vm: EditorViewModel, phase: EditorPhase.Ready, isNew: Boolean, nav: EditorNav, start: String?) {
    val context = LocalContext.current
    val res = LocalResources.current
    val snackbar = LocalSnackbar.current
    val app = context.container
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf(EditorStatus()) }
    var dialog by remember { mutableStateOf<EditorDialog?>(null) }
    var finding by remember { mutableStateOf(false) }
    val tree by vm.folders.collectAsStateWithLifecycle()
    val files by vm.attachments.collectAsStateWithLifecycle()
    val vault by vm.vaultState.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val fields = LocalPhoneFont.current.let { font -> remember(vm, font) { EditorFields(context, vm, font) } }
    val assistant by app.assistant.state.collectAsStateWithLifecycle(null)
    var limit by remember { mutableIntStateOf(0) }
    val limitText = stringResource(R.string.too_long)
    LaunchedEffect(limit) { if (limit > 0) snackbar.showSnackbar(limitText) }
    LaunchedEffect(files) { fields.files = files.associateBy { it.ref } }
    LaunchedEffect(settings.sortChecked) { fields.body.sortChecked = settings.sortChecked }

    fun fileAction(f: AttachmentItem?, a: FileAction, e: Embed, update: (Embed) -> Unit, remove: () -> Unit) {
        if (f == null) { remove(); return }
        when (a) {
            FileAction.OPEN -> if (f.kind == FileKind.AUDIO) dialog = EditorDialog.Transcript(f.id) else { fields.keyboard(false); if (f.kind == FileKind.DRAWING) nav.markup(f.id) else nav.file(f.id) }
            FileAction.SIZE -> update(e.copy(small = !e.small))
            FileAction.ALL_SMALL, FileAction.ALL_LARGE -> Unit
            FileAction.RENAME -> dialog = EditorDialog.Rename(f)
            FileAction.SHARE -> scope.launch { runCatching { app.exports.shareFile(context, f) }.onFailure { snackbar.showSnackbar(res.getString(R.string.export_failed)) } }
            FileAction.SAVE -> { fields.keyboard(false); nav.file(f.id) }
            FileAction.TEXT -> dialog = if (f.kind == FileKind.AUDIO) EditorDialog.Transcript(f.id) else EditorDialog.FileText(f.id)
            FileAction.SUMMARY -> if (assistant == Assistant.State.ON) vm.summarize(f) else dialog = EditorDialog.Consent { vm.summarize(f) }
            FileAction.MARKUP -> { fields.keyboard(false); nav.markup(f.id) }
            FileAction.DELETE -> dialog = EditorDialog.Remove(f, remove)
        }
    }

    fun openLink(url: String) {
        val note = url.removePrefix(NOTE_LINK).takeIf { it != url }
        if (note != null) { nav.note(note); return }
        val u = Uri.parse(if ("://" in url || url.startsWith("mailto:") || url.startsWith("tel:")) url else "https://$url")
        // Other kinds of links could start parts of other apps without the user expecting it.
        if (u.scheme !in setOf("http", "https", "mailto", "tel") || runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, u)) }.isFailure) scope.launch { snackbar.showSnackbar(res.getString(R.string.link_failed)) }
    }

    DisposableEffect(fields) {
        fields.body.onStatus = { status = it }
        fields.body.onLimit = { limit++ }
        fields.body.onContent = { vm.addFiles(it) }
        fields.body.onLinkWanted = { dialog = EditorDialog.PickNote }
        fields.body.onTap = { t -> when (t) { is EditorTap.Link -> openLink(t.url); is EditorTap.Tag -> nav.tag(t.name); is EditorTap.Maths -> dialog = EditorDialog.Maths(t) } }
        fields.onGraphMenu = { dialog = EditorDialog.Graph(it) }
        fields.fill(phase)
        vm.attach(fields)
        if (isNew && phase.title.isEmpty() && phase.doc.isBlank && start == null || settings.openEditing && start == null) fields.focusBody()
        onDispose { vm.detach(fields) }
    }
    LaunchedEffect(phase.version) { fields.fill(phase) }
    LaunchedEffect(vm) { vm.inserts.collect { i ->
        fields.body.endIfUntouched(); i.below?.let(fields.body::goBelow)
        val name = i.title.isNotBlank() && fields.title().isBlank(); if (name) fields.title.setText(i.title)
        val d = if (name) i.all else i.titled
        // Structured text does not run into the line that follows it.
        fields.body.insert(if (i.doc.blocks.size > 1) d.copy(blocks = d.blocks + Block()) else d)
    } }
    LaunchedEffect(vm.meta?.icon, fields) { fields.showIcon(vm.meta?.icon.orEmpty()); fields.icon.setOnClickListener { dialog = EditorDialog.Icon } }
    LaunchedEffect(vm.meta?.paper, settings.paper) { fields.content.paper = vm.meta?.paper ?: if (isNew) settings.paper else 0 }

    LaunchedEffect(app) { app.recorder.failures.collect { snackbar.showSnackbar(res.getString(it.message)) } }
    val photos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(20)) { vm.addFiles(it) }
    val documents = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { vm.addFiles(it) }
    fun go(f: (String) -> Unit) { fields.keyboard(false); vm.withNote { f(vm.noteId) } }
    fun add(what: Add) {
        when (what) {
            Add.PHOTOS -> { app.lock.expectResult(); photos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) }
            Add.FILE -> { app.lock.expectResult(); documents.launch(arrayOf("*/*")) }
            Add.CAMERA -> go(nav.camera); Add.SCAN -> go(nav.scan); Add.TEXT -> go(nav.textScan)
            Add.AUDIO -> { fields.keyboard(false); vm.withNote { dialog = EditorDialog.Record } }
            Add.DRAWING -> { fields.keyboard(false); vm.newDrawing(res.getString(R.string.drawing), nav.markup) }
            Add.TABLE -> fields.insertTable()
            Add.DIVIDER -> fields.body.insertDivider()
            Add.LINK -> dialog = EditorDialog.Link(fields.body.linkText(), status.link.orEmpty())
            Add.NOTE -> dialog = EditorDialog.PickNote
            Add.PAGE -> { fields.keyboard(false); vm.newPage { id -> nav.page(id) } }
        }
    }
    // Once only: coming back from the camera must not open it again.
    var begun by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(start) { if (!begun) { begun = true; when (start) { "audio" -> add(Add.AUDIO); "dictate" -> { fields.keyboard(false); vm.withNote { dialog = EditorDialog.Dictate } }; "picture" -> go(nav.picture); "camera" -> add(Add.CAMERA); "scan" -> add(Add.SCAN); "drawing" -> add(Add.DRAWING); "checklist" -> { fields.body.toggleLine(BlockType.CHECK); fields.focusBody() } } } }
    BackHandler(finding) { finding = false; fields.body.find("") }

    val private = vm.meta?.isPrivate == true
    val pinned = vm.meta?.pinned == true
    val scheme = MaterialTheme.colorScheme
    val page = scheme.page

    Scaffold(
        Modifier.imePadding(), contentWindowInsets = WindowInsets.safeDrawing, containerColor = page, snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            if (finding) FindBar(fields.body) { finding = false; fields.body.find("") }
            else TopAppBar(
                title = {}, navigationIcon = { BarButton(R.drawable.ic_back, R.string.back, onClick = nav.back) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = page),
                actions = {
                    BarButton(R.drawable.ic_undo, R.string.undo, status.canUndo) { fields.body.undo() }
                    BarButton(R.drawable.ic_redo, R.string.redo, status.canRedo) { fields.body.redo() }
                    BarButton(R.drawable.ic_pin, if (pinned) R.string.unpin else R.string.pin, tint = if (pinned) scheme.pin else scheme.onSurface) { vm.setPinned(!pinned) }
                    BarButton(R.drawable.ic_more, R.string.more) { fields.keyboard(false); dialog = EditorDialog.Menu }
                },
            )
        },
        bottomBar = { androidx.compose.foundation.layout.Column { RecordingBar { dialog = EditorDialog.Record }; EditorBar(status, fields.body, ::add) } },
    ) { pad ->
        val sp = with(LocalDensity.current) { 1.sp.toPx() }
        val parent = rememberCompositionContext()
        val header by rememberUpdatedState<@Composable () -> Unit> { Header(vm, tree.byId[vm.meta?.folderId]?.let { (it.icon + " " + it.name).trim() }.orEmpty(), status.characters) { dialog = EditorDialog.Move } }
        val card by rememberUpdatedState<@Composable (Embed, (Embed) -> Unit, () -> Unit) -> Unit> { e, update, remove ->
            if (e.url?.startsWith(NOTE_LINK) == true) PageRow(e, vm, { openLink(e.url) }, remove)
            else if (e.url != null) LinkCard(e, { openLink(e.url) }, remove)
            else FileCard(e, fields.files[e.file]) { f, a -> fileAction(f, a, e, update, remove) }
        }
        val dark = LocalDark.current
        val look = remember(scheme, dark, page) { EditorFields.Look(scheme.onBackground.toArgb(), scheme.onSurfaceVariant.toArgb(), scheme.primary.toArgb(), scheme.primary.copy(alpha = 0.28f).toArgb(), scheme.outlineVariant.toArgb(), (if (page == Color.Transparent) scheme.surfaceVariant else if (dark) scheme.surfaceContainerLow else scheme.background).toArgb(), scheme.error.toArgb(), page.toArgb(), textColors(dark), markColors(dark), dark, page == Color.Transparent) }
        AndroidView(
            { fields.also { f -> f.parentContext = parent; f.card = { e, u, r -> card(e, u, r) }; f.header.setParentCompositionContext(parent); f.header.setContent { header() } } },
            (if (LocalGlass.current == null) Modifier.fillMaxSize().padding(pad) else Modifier.fillMaxSize().padding(pad).padding(12.dp, 2.dp, 12.dp, 6.dp).pane(MaterialTheme.shapes.extraLarge, 1f)), update = { it.look(look, sp) },
        )
    }
    EditorDialogs(vm, fields, tree, files, dialog, private, vault == VaultState.UNLOCKED, settings, nav, { finding = true }) { dialog = it }
}

const val NOTE_LINK = "note:"

/** Inserts a link to another note at the cursor. */
internal fun RichEditText.insertNoteLink(id: String, title: String) = insert(RichDoc(blocks = listOf(Block(runs = listOf(Run(title, link = NOTE_LINK + id), Run(" "))))))

internal fun copyText(c: android.content.Context, s: String) = c.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Jarvis Note", s))

@Composable
private fun Header(vm: EditorViewModel, folder: String, characters: Int, move: () -> Unit) = Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 6.dp)) {
    val small = MaterialTheme.typography.labelMedium
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Row(Modifier.fillMaxWidth().heightIn(min = 40.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        val s = vm.save
        val m = vm.meta
        Text(
            when { s is SaveState.Failed -> stringResource(R.string.save_failed, stringResource(s.message)); s == SaveState.Pending -> stringResource(R.string.saving); m != null -> longDate(m.updatedAt); else -> "" } + if (s is SaveState.Failed || characters == 0) "" else "  ·  " + pluralStringResource(R.plurals.n_characters, characters, characters),
            Modifier.weight(1f), if (s is SaveState.Failed) MaterialTheme.colorScheme.error else muted, style = small,
        )
        if (m?.archived == true) AppIcon(R.drawable.ic_archive, stringResource(R.string.archive), Modifier.size(16.dp), muted)
        if (m?.isPrivate == true) AppIcon(R.drawable.ic_lock, stringResource(R.string.locked_note), Modifier.size(16.dp), muted)
        Row(Modifier.clip(MaterialTheme.shapes.small).clickable(onClick = move).heightIn(min = 40.dp).padding(horizontal = 8.dp).widthIn(max = 160.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            AppIcon(R.drawable.ic_folder, null, Modifier.size(16.dp), MaterialTheme.colorScheme.primary)
            Text(folder.ifEmpty { stringResource(R.string.uncategorized) }, color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis, style = small)
        }
    }
    if (vm.busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 8.dp))
}
