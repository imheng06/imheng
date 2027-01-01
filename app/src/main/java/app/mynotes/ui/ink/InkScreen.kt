package app.mynotes.ui.ink

import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.util.Base64
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import app.mynotes.ui.common.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import app.mynotes.ui.common.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import app.mynotes.ui.common.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import app.mynotes.ui.common.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewModelScope
import app.mynotes.AppContainer
import app.mynotes.R
import app.mynotes.container
import app.mynotes.data.db.AttachmentEntity
import app.mynotes.data.files.LowStorageException
import app.mynotes.domain.FileKind
import app.mynotes.domain.Ink
import app.mynotes.domain.Label
import app.mynotes.domain.Markup
import app.mynotes.domain.Picture
import app.mynotes.domain.Tool
import app.mynotes.ui.common.AppIcon
import app.mynotes.ui.common.BarButton
import app.mynotes.ui.common.ConfirmDialog
import app.mynotes.ui.common.EmptyState
import app.mynotes.ui.common.LocalSnackbar
import app.mynotes.ui.common.Thumbnails
import app.mynotes.ui.editor.Dot
import app.mynotes.ui.editor.TextDialog
import app.mynotes.ui.theme.LocalDark
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import app.mynotes.ui.theme.danger

/** Loads and stores a drawing, or the layer on top of a picture or PDF. */
class InkViewModel(private val c: AppContainer, val id: String) : ViewModel() {
    class Sheet(val ink: Ink, val under: Bitmap?, val version: Int)
    var sheet: Sheet? by mutableStateOf(null); private set
    var failed by mutableStateOf(false); private set
    var page by mutableIntStateOf(0); private set
    var pages by mutableIntStateOf(1); private set
    var layer by mutableStateOf(false); private set
    private val messages = Channel<Int>(Channel.BUFFERED); val problems = messages.receiveAsFlow()
    private var entity: AttachmentEntity? = null
    private var markup = Markup(); private var layerId: String? = null; private var pdf: PdfRenderer? = null
    private var version = 0; private var dirty = false; private var job: Job? = null; private val writing = Mutex()
    var source: (() -> Ink)? = null

    init { viewModelScope.launch { load() } }

    private suspend fun load() {
        try {
            withContext(Dispatchers.IO) {
                val a = c.notes.attachmentEntity(id)!!; entity = a
                if (FileKind.of(a.mime) == FileKind.DRAWING) { val i = c.notes.ink(a); withContext(Dispatchers.Main) { sheet = Sheet(i, null, ++version) } }
                else {
                    c.notes.layersOf(a).firstOrNull()?.let { layerId = it.id; markup = c.notes.markup(it) }
                    if (a.isPdf) pdf = PdfRenderer(c.files.openSeekable(a))
                    withContext(Dispatchers.Main) { layer = true; pages = pdf?.pageCount ?: 1 }
                    open(0)
                }
            }
        } catch (e: Exception) { failed = true }
    }

    private suspend fun open(i: Int) {
        val b = withContext(Dispatchers.IO) { pdf?.openPage(i)?.use { Thumbnails.render(it, 2000) } ?: c.thumbnails.image(entity!!, 2200) }
        withContext(Dispatchers.Main) { page = i; sheet = Sheet((markup.pages[i] ?: Ink()).copy(height = Ink.WIDTH * b.height / b.width, paper = 0), b, ++version) }
    }

    fun turn(by: Int) { val to = page + by; if (to !in 0 until pages) return; viewModelScope.launch { flush()?.join(); try { open(to) } catch (e: Exception) { messages.send(R.string.open_failed) } } }

    fun edited() { dirty = true; if (job?.isActive != true) job = viewModelScope.launch { delay(1200); flush() } }

    /** Also finishes when the screen is left meanwhile. */
    fun flush(): Job? {
        val i = source?.invoke() ?: return null
        if (!dirty) return null
        dirty = false; val p = page
        return c.scope.launch(Dispatchers.IO) { writing.withLock {
            try {
                val a = entity!!
                if (!layer) {
                    c.notes.replaceFile(id, c.files.stage(i.toJson().byteInputStream(), a.isPrivate), Ink.WIDTH.toInt(), i.height.toInt(), text = i.marks.filterIsInstance<Label>().joinToString("\n") { it.text })
                } else {
                    markup = Markup(if (i.isEmpty) markup.pages - p else markup.pages + (p to i))
                    val l = layerId
                    if (markup.isEmpty) { if (l != null) { c.notes.removeAttachment(l); layerId = null } }
                    else { val s = c.files.stage(markup.toJson().byteInputStream(), a.isPrivate); if (l != null) c.notes.replaceFile(l, s) else layerId = c.notes.attach(a.noteId, s, "markup", FileKind.MARKUP, parentId = a.ref).id }
                }
            } catch (e: LowStorageException) { dirty = true; messages.send(R.string.err_storage) } catch (e: Exception) { dirty = true; messages.send(R.string.err_general) }
        } }
    }

    override fun onCleared() { val j = flush(); c.scope.launch { j?.join(); withContext(Dispatchers.IO) { runCatching { pdf?.close() } } } }

    suspend fun picture(u: Uri): Picture? = withContext(Dispatchers.IO) { runCatching {
        val b = android.graphics.ImageDecoder.decodeBitmap(android.graphics.ImageDecoder.createSource(c.app.contentResolver, u)) { d, i, _ -> d.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE; val s = 1100f / maxOf(i.size.width, i.size.height); if (s < 1) d.setTargetSize((i.size.width * s).toInt().coerceAtLeast(1), (i.size.height * s).toInt().coerceAtLeast(1)) }
        val o = ByteArrayOutputStream(); b.compress(if (b.hasAlpha()) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.JPEG, 85, o)
        val w = 520f; Picture(Base64.encodeToString(o.toByteArray(), Base64.NO_WRAP), 0f, 0f, w, w * b.height / b.width)
    }.getOrNull() }
}

private val INKS = listOf(0, 0xFFD23B34.toInt(), 0xFFE08600.toInt(), 0xFFF2C200.toInt(), 0xFF2E9E4F.toInt(), 0xFF2470D8.toInt(), 0xFF7B4BC4.toInt(), 0xFF8A8F96.toInt())

private class Pen(var color: Int, size: Float, alpha: Float) { var size by mutableFloatStateOf(size); var alpha by mutableFloatStateOf(alpha) }

@Composable
fun InkScreen(vm: InkViewModel, back: () -> Unit) {
    val context = LocalContext.current; val res = LocalResources.current; val snackbar = LocalSnackbar.current; val scope = rememberCoroutineScope(); val app = context.container
    val dark = LocalDark.current && !vm.layer
    val view = remember(vm) { InkView(context) }
    var tick by remember { mutableIntStateOf(0) }; var mode by remember { mutableStateOf(InkMode.DRAW) }; var tool by remember { mutableStateOf(Tool.PEN) }; var picked by remember { mutableIntStateOf(0) }
    val pens = remember { mapOf(Tool.PEN to Pen(0, 5f, 1f), Tool.PENCIL to Pen(0, 6f, 1f), Tool.MARKER to Pen(0xFF2470D8.toInt(), 16f, 1f), Tool.HIGHLIGHTER to Pen(0xFFF2C200.toInt(), 34f, 1f)) }
    var color by remember { mutableIntStateOf(0) }
    var adjust by remember { mutableStateOf(false) }; var menu by remember { mutableStateOf(false) }; var text by remember { mutableStateOf(false) }; var clear by remember { mutableStateOf(false) }; var sign by remember { mutableStateOf(false) }; var ruler by remember { mutableStateOf(false) }; var whole by remember { mutableStateOf(false) }
    LaunchedEffect(vm) { vm.problems.collect { snackbar.showSnackbar(res.getString(it)) } }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { vm.flush() }
    val leave = { vm.flush(); back() }; BackHandler(onBack = leave)
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { u -> if (u != null) scope.launch { val p = vm.picture(u); if (p != null) view.insert(listOf(p)) else snackbar.showSnackbar(res.getString(R.string.open_failed)) } }
    fun use(t: Tool) { mode = InkMode.DRAW; tool = t; color = pens.getValue(t).color }

    Scaffold(containerColor = MaterialTheme.colorScheme.background, snackbarHost = { SnackbarHost(snackbar) }, topBar = {
        TopAppBar({ if (vm.pages > 1) Row(verticalAlignment = Alignment.CenterVertically) { BarButton(R.drawable.ic_up, R.string.previous_page, vm.page > 0) { vm.turn(-1) }; Text("${vm.page + 1}/${vm.pages}", style = MaterialTheme.typography.labelLarge); BarButton(R.drawable.ic_down, R.string.next_page, vm.page < vm.pages - 1) { vm.turn(1) } } },
            navigationIcon = { BarButton(R.drawable.ic_back, R.string.back, onClick = leave) }, colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            actions = {
                tick.let { BarButton(R.drawable.ic_undo, R.string.undo, view.canUndo) { view.undo() }; BarButton(R.drawable.ic_redo, R.string.redo, view.canRedo) { view.redo() } }
                Box { BarButton(R.drawable.ic_more, R.string.more) { menu = true }
                    DropdownMenu(menu, { menu = false }) {
                        @Composable fun row(icon: Int, label: Int, f: () -> Unit) = DropdownMenuItem({ Text(stringResource(label)) }, { menu = false; f() }, leadingIcon = { AppIcon(icon, null) })
                        row(R.drawable.ic_image, R.string.insert_picture) { app.lock.expectResult(); pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
                        row(R.drawable.ic_text, R.string.insert_text) { text = true }
                        row(R.drawable.ic_sign, R.string.signature) { sign = true }
                        if (!vm.layer) row(R.drawable.ic_paper, R.string.paper) { view.setPaper((view.content().paper + 1) % 4) }
                        row(R.drawable.ic_lasso, R.string.select_all) { mode = InkMode.LASSO; view.selectAll() }
                        row(R.drawable.ic_trash, R.string.clear_sheet) { clear = true }
                    } }
            })
    }, bottomBar = {
        Surface(color = MaterialTheme.colorScheme.surface) { Column(Modifier.navigationBarsPadding()) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            if (picked > 0) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.selected, picked), Modifier.padding(horizontal = 8.dp), style = MaterialTheme.typography.labelLarge)
                BarButton(R.drawable.ic_copy, R.string.duplicate) { view.duplicateSelection() }; BarButton(R.drawable.ic_trash, R.string.delete, tint = MaterialTheme.colorScheme.danger) { view.deleteSelection() }
            }
            if (adjust && mode == InkMode.DRAW) Column(Modifier.padding(horizontal = 20.dp, vertical = 6.dp)) {
                val p = pens.getValue(tool)
                Row(verticalAlignment = Alignment.CenterVertically) { Text(stringResource(R.string.thickness), Modifier.size(96.dp, 24.dp), style = MaterialTheme.typography.labelLarge); Slider(p.size, { p.size = it }, Modifier.weight(1f), valueRange = if (tool == Tool.HIGHLIGHTER || tool == Tool.MARKER) 8f..70f else 1.5f..24f) }
                Row(verticalAlignment = Alignment.CenterVertically) { Text(stringResource(R.string.opacity), Modifier.size(96.dp, 24.dp), style = MaterialTheme.typography.labelLarge); Slider(p.alpha, { p.alpha = it }, Modifier.weight(1f), valueRange = 0.15f..1f) }
            }
            if (mode == InkMode.ERASE) Row(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp)) { FilterChip(!whole, { whole = false }, { Text(stringResource(R.string.erase_part)) }); FilterChip(whole, { whole = true }, { Text(stringResource(R.string.erase_line)) }) }
            else Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                INKS.forEachIndexed { i, x -> Dot(if (x == 0) (if (dark) Color.White else Color.Black) else Color(x), color == x, stringResource(R.string.ink_color, i + 1)) { color = x; if (picked > 0) view.colorSelection(x) else pens.getValue(tool).color = x } }
            }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(6.dp, 4.dp), Arrangement.spacedBy(2.dp), Alignment.CenterVertically) {
                @Composable fun key(icon: Int, label: Int, on: Boolean, click: () -> Unit) { val n = stringResource(label); val s = MaterialTheme.colorScheme; Box(Modifier.size(46.dp).clip(MaterialTheme.shapes.small).background(if (on) s.primaryContainer else Color.Transparent).clickable(role = Role.Button, onClick = click).semantics { selected = on; contentDescription = n }, Alignment.Center) { AppIcon(icon, null, tint = if (on) s.onPrimaryContainer else s.onSurface) } }
                val d = mode == InkMode.DRAW
                fun tap(t: Tool) { if (d && tool == t) adjust = !adjust else use(t) }
                key(R.drawable.ic_pen, R.string.pen, d && tool == Tool.PEN) { tap(Tool.PEN) }; key(R.drawable.ic_edit, R.string.pencil, d && tool == Tool.PENCIL) { tap(Tool.PENCIL) }
                key(R.drawable.ic_marker, R.string.marker, d && tool == Tool.MARKER) { tap(Tool.MARKER) }; key(R.drawable.ic_highlighter, R.string.highlighter, d && tool == Tool.HIGHLIGHTER) { tap(Tool.HIGHLIGHTER) }
                key(R.drawable.ic_eraser, R.string.eraser, mode == InkMode.ERASE) { mode = InkMode.ERASE }; key(R.drawable.ic_lasso, R.string.lasso, mode == InkMode.LASSO) { mode = InkMode.LASSO }
                key(R.drawable.ic_ruler, R.string.ruler, ruler) { ruler = !ruler; view.ruler = ruler }
            }
        } }
    }) { pad ->
        Box(Modifier.fillMaxSize().padding(pad), Alignment.Center) {
            val s = vm.sheet
            if (vm.failed) EmptyState(R.drawable.ic_pen, stringResource(R.string.open_failed)) else if (s == null) CircularProgressIndicator()
            else {
                val label = stringResource(R.string.drawing_area); val accent = MaterialTheme.colorScheme.primary.toArgb()
                AndroidView({ view.apply { contentDescription = label; onChange = { tick++; vm.edited() }; onSelect = { picked = it }; vm.source = { content() } } }, Modifier.fillMaxSize()) { v ->
                    v.dark = dark; v.sheet = if (dark) 0xFF1D1E20.toInt() else -1; v.auto = if (dark) -1 else 0xFF1B1C1E.toInt(); v.accent = accent
                    val p = pens.getValue(tool); v.tool = tool; v.color = color; v.size = p.size; v.alphaValue = p.alpha; if (v.mode != mode) v.mode = mode; v.eraseWhole = whole
                }
                LaunchedEffect(s.version) { view.under = s.under; view.show(s.ink); tick++ }
            }
        }
    }
    // Inserting something switches the sheet to selecting; the tools must show that.
    LaunchedEffect(picked) { if (view.mode != mode) mode = view.mode }
    if (text) TextDialog(R.string.insert_text, "", { text = false }) { text = false; view.insert(listOf(Label(it, 0f, 0f, 44f, color))) }
    if (clear) ConfirmDialog(stringResource(R.string.clear_sheet), stringResource(R.string.clear_sheet_text), stringResource(R.string.clear), dismiss = { clear = false }) { clear = false; view.clear() }
    if (sign) SignatureDialog({ sign = false }) { sign = false; val b = it.marks.map { m -> m.bounds }.reduce { a, c -> a + c }; val k = 320f / b.w.coerceAtLeast(40f); view.insert(it.marks.map { m -> m.moved(k, 0f, 0f) }) }
}

/** The signature is stored encrypted with a key that never leaves this phone, and in no backup. */
@Composable
private fun SignatureDialog(close: () -> Unit, use: (Ink) -> Unit) {
    val context = LocalContext.current; val app = context.container; val scope = rememberCoroutineScope()
    var saved by remember { mutableStateOf<Ink?>(null) }; var fresh by remember { mutableStateOf(false) }; var ready by remember { mutableStateOf(false) }; var some by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { saved = app.settings.signature()?.let { runCatching { Ink.fromJson(it) }.getOrNull() }; ready = true }
    val pad = remember { InkView(context).apply { size = 7f; show(Ink(420f)); onChange = { some = !content().isEmpty } } }
    val s = saved
    AlertDialog(close, title = { Text(stringResource(R.string.signature)) }, text = { if (ready) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (s != null && !fresh) { val b = remember(s) { InkRenderer.bitmap(s, 900, false) }; Image(b.asImageBitmap(), stringResource(R.string.signature), Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small)); TextButton({ fresh = true }) { Text(stringResource(R.string.new_signature)) }; TextButton({ scope.launch { app.settings.setSignature(null); saved = null } }) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) } }
        else { Text(stringResource(R.string.sign_here)); AndroidView({ pad }, Modifier.fillMaxWidth().aspectRatio(1000f / 420f).border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.small).clip(MaterialTheme.shapes.small)) }
    } }, confirmButton = { TextButton({ if (s != null && !fresh) use(s) else { val i = pad.content(); scope.launch { app.settings.setSignature(i.toJson()); use(i) } } }, enabled = s != null && !fresh || some) { Text(stringResource(R.string.insert)) } }, dismissButton = { TextButton(close) { Text(stringResource(R.string.cancel)) } })
}
