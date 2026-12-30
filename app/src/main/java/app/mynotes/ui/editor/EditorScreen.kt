package app.mynotes.ui.editor

import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.graphics.Typeface
import android.text.InputFilter
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.IconToggleButtonColors
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCompositionContext
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.doOnLayout
import androidx.core.content.res.ResourcesCompat
import androidx.core.widget.addTextChangedListener
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.mynotes.R
import app.mynotes.container
import app.mynotes.data.AttachmentItem
import app.mynotes.data.NoteRepository
import app.mynotes.domain.BlockType
import app.mynotes.domain.Markdown
import app.mynotes.domain.RichDoc
import app.mynotes.security.VaultState
import app.mynotes.ui.common.AppIcon
import app.mynotes.ui.common.BarButton
import app.mynotes.ui.common.ConfirmDialog
import app.mynotes.ui.common.EmptyState
import app.mynotes.ui.common.FolderPicker
import app.mynotes.ui.common.LocalSnackbar
import app.mynotes.ui.common.Page
import app.mynotes.ui.common.Thumbnail
import app.mynotes.ui.common.fileSize
import app.mynotes.ui.common.longDate
import app.mynotes.ui.settings.UnlockVaultPanel
import app.mynotes.ui.theme.pin

/** Title and body as native views in one scroll view, which keeps the cursor visible above the keyboard. */
class EditorFields(context: Context, private val vm: EditorViewModel) : ScrollView(context), EditorSource {
    private val face: Typeface = ResourcesCompat.getFont(context, R.font.note_font)!!
    private var filling = false
    val title = EditText(context).apply {
        background = null; setPadding(0, 0, 0, 0); typeface = Typeface.create(face, Typeface.BOLD); isFallbackLineSpacing = true
        setText(""); setHint(R.string.title_hint)
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT
        // Long titles wrap, but Enter goes on to the text.
        setHorizontallyScrolling(false); maxLines = 6
        imeOptions = EditorInfo.IME_ACTION_NEXT or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        filters = arrayOf(InputFilter.LengthFilter(NoteRepository.MAX_TITLE))
        addTextChangedListener { if (!filling) vm.edited() }
        setOnEditorActionListener { _, a, _ -> if (a == EditorInfo.IME_ACTION_NEXT) { body.requestFocus(); true } else false }
    }
    val header = ComposeView(context)
    val body: RichEditText = RichEditText(context).apply { typeface = face; setHint(R.string.body_hint); gravity = Gravity.TOP or Gravity.START; setLineSpacing(0f, 1.18f); onEdited = { vm.edited() } }
    private var version = -1
    private val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

    init {
        isFillViewport = true
        clipToPadding = false
        val d = resources.displayMetrics.density
        val side = (20 * d).toInt()
        // On a tablet the text keeps a readable width.
        addOnLayoutChangeListener { _, l, _, r, _, _, _, _, _ -> val p = maxOf(side, ((r - l) - (720 * d).toInt()) / 2); if (column.paddingLeft != p) column.post { column.setPadding(p, (4 * d).toInt(), p, (48 * d).toInt()) } }
        column.setPadding(side, (4 * d).toInt(), side, (48 * d).toInt())
        column.addView(title, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        column.addView(header, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        column.addView(body, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        addView(column, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        // The keyboard opened: keep the line being written in view.
        if (h < oh && body.isFocused) post { showCursor() }
    }

    private fun showCursor() {
        val l = body.layout ?: return
        val line = l.getLineForOffset(body.selectionEnd.coerceAtLeast(0))
        body.requestRectangleOnScreen(Rect(0, l.getLineTop(line), 1, l.getLineBottom(line) + (24 * resources.displayMetrics.density).toInt()), true)
    }

    fun fill(p: EditorPhase.Ready) {
        if (version == p.version) return
        filling = true
        title.setText(p.title)
        if (version == -1) body.setDoc(p.doc) else body.reset(p.doc)
        filling = false
        version = p.version
    }

    fun look(text: Int, muted: Int, accent: Int, select: Int, sp: Float) {
        for (v in listOf(title, body)) { v.setTextColor(text); v.setHintTextColor(muted); v.highlightColor = select; v.textCursorDrawable?.mutate()?.let { it.setTint(accent); v.textCursorDrawable = it } }
        body.look.accent = accent; body.look.muted = muted
        title.setTextSize(TypedValue.COMPLEX_UNIT_PX, 25 * sp); body.setTextSize(TypedValue.COMPLEX_UNIT_PX, 16.5f * sp)
        body.invalidate()
    }

    override fun title() = title.text.toString()
    override fun doc(): RichDoc = body.toDoc()

    /** Works only once the view is on screen, so it waits for the first layout. */
    fun focusBody() = doOnLayout { post { if (body.requestFocus()) body.post { context.getSystemService(InputMethodManager::class.java).showSoftInput(body, 0) } } }
}

@Composable
fun EditorScreen(vm: EditorViewModel, isNew: Boolean, back: () -> Unit, view: (String) -> Unit) {
    val phase = vm.phase
    val snackbar = LocalSnackbar.current
    val res = LocalResources.current
    LaunchedEffect(vm) { vm.messages.collect { snackbar.showSnackbar(if (it.arg == null) res.getString(it.text) else res.getString(it.text, it.arg)) } }
    // Leaving the screen or the app saves at once instead of waiting for the timer.
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { vm.flush() }

    when (phase) {
        EditorPhase.Loading -> Page("", back) {}
        EditorPhase.Gone -> Page("", back) { EmptyState(R.drawable.ic_note, stringResource(R.string.note_gone), modifier = Modifier.padding(it)) }
        EditorPhase.Locked -> Page(stringResource(R.string.locked_note), back) { p -> Box(Modifier.padding(p).padding(24.dp)) { UnlockVaultPanel(auto = true) } }
        is EditorPhase.Ready -> Ready(vm, phase, isNew, back, view)
    }
}

@Composable
private fun Ready(vm: EditorViewModel, phase: EditorPhase.Ready, isNew: Boolean, back: () -> Unit, view: (String) -> Unit) {
    val context = LocalContext.current
    val snackbar = LocalSnackbar.current
    val app = context.container
    var status by remember { mutableStateOf(EditorStatus()) }
    var dialog by remember { mutableStateOf<String?>(null) }
    val tree by vm.folders.collectAsStateWithLifecycle()
    val files by vm.attachments.collectAsStateWithLifecycle()
    val vault by vm.vaultState.collectAsStateWithLifecycle()
    val fields = remember(vm) { EditorFields(context, vm) }
    var limit by remember { mutableStateOf(0) }
    val limitText = stringResource(R.string.too_long)
    LaunchedEffect(limit) { if (limit > 0) snackbar.showSnackbar(limitText) }

    DisposableEffect(fields) {
        fields.body.onStatus = { status = it }
        fields.body.onLimit = { limit++ }
        fields.fill(phase)
        vm.attach(fields)
        if (isNew && phase.title.isEmpty() && phase.doc.isBlank) fields.focusBody()
        onDispose { vm.detach(fields) }
    }
    LaunchedEffect(phase.version) { fields.fill(phase) }

    val photos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(20)) { vm.addFiles(it) }
    val documents = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { vm.addFiles(it) }
    val private = vm.meta?.isPrivate == true
    val pinned = vm.meta?.pinned == true

    Scaffold(
        Modifier.imePadding(), contentWindowInsets = WindowInsets.safeDrawing, containerColor = MaterialTheme.colorScheme.background, snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = {}, navigationIcon = { BarButton(R.drawable.ic_back, R.string.back, onClick = back) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                actions = {
                    BarButton(R.drawable.ic_undo, R.string.undo, status.canUndo) { fields.body.undo() }
                    BarButton(R.drawable.ic_redo, R.string.redo, status.canRedo) { fields.body.redo() }
                    BarButton(R.drawable.ic_pin, if (pinned) R.string.unpin else R.string.pin, tint = if (pinned) MaterialTheme.colorScheme.pin else MaterialTheme.colorScheme.onSurface) { vm.setPinned(!pinned) }
                    Box {
                        var open by remember { mutableStateOf(false) }
                        BarButton(R.drawable.ic_more, R.string.more) { open = true }
                        DropdownMenu(open, { open = false }) {
                            @Composable fun row(icon: Int, label: Int, danger: Boolean = false, f: () -> Unit) {
                                val c = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                                DropdownMenuItem({ Text(stringResource(label), color = c) }, { open = false; f() }, leadingIcon = { AppIcon(icon, null, tint = c) })
                            }
                            row(R.drawable.ic_folder, R.string.move) { dialog = "move" }
                            row(R.drawable.ic_share, R.string.share) { share(context, fields.title(), fields.doc()) }
                            row(if (private) R.drawable.ic_unlock else R.drawable.ic_lock, if (private) R.string.make_normal else R.string.make_private) {
                                if (vault == VaultState.UNLOCKED) vm.setPrivate(!private) else dialog = "vault"
                            }
                            HorizontalDivider()
                            row(R.drawable.ic_trash, R.string.delete, danger = true) { vm.trash(back) }
                        }
                    }
                },
            )
        },
        bottomBar = {
            Toolbar(status, fields.body, attachPhotos = { app.lock.expectResult(); photos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, attachFiles = { app.lock.expectResult(); documents.launch(arrayOf("application/pdf", "image/*")) })
        },
    ) { pad ->
        val scheme = MaterialTheme.colorScheme
        val sp = with(LocalDensity.current) { 1.sp.toPx() }
        val parent = rememberCompositionContext()
        val header by rememberUpdatedState<@Composable () -> Unit> {
            Header(vm, tree.pathName(vm.meta?.folderId), files, { dialog = "move" }, view) { dialog = "remove:$it" }
        }
        AndroidView(
            { fields.also { f -> f.header.setParentCompositionContext(parent); f.header.setContent { header() } } },
            Modifier.fillMaxSize().padding(pad),
            update = { it.look(scheme.onBackground.toArgb(), scheme.onSurfaceVariant.toArgb(), scheme.primary.toArgb(), scheme.primary.copy(alpha = 0.28f).toArgb(), sp) },
        )
    }

    when {
        dialog == "move" -> FolderPicker(tree, stringResource(R.string.move), vm.meta?.folderId, emptySet(), { dialog = null }) { vm.move(it) }
        dialog == "vault" -> androidx.compose.material3.AlertDialog(
            { dialog = null }, confirmButton = {}, dismissButton = { androidx.compose.material3.TextButton({ dialog = null }) { Text(stringResource(R.string.cancel)) } },
            title = { Text(stringResource(R.string.private_notes)) }, text = { UnlockVaultPanel(auto = true) { dialog = null; vm.setPrivate(!private) } },
        )
        dialog?.startsWith("remove:") == true -> ConfirmDialog(stringResource(R.string.remove_attachment), stringResource(R.string.remove_attachment_body), stringResource(R.string.delete), dismiss = { dialog = null }) { vm.removeAttachment(dialog!!.removePrefix("remove:")) }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun Header(vm: EditorViewModel, folder: String, files: List<AttachmentItem>, move: () -> Unit, view: (String) -> Unit, remove: (String) -> Unit) = Column(Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
    val small = MaterialTheme.typography.labelMedium
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Row(Modifier.fillMaxWidth().heightIn(min = 40.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        val s = vm.save
        val m = vm.meta
        Text(
            when { s is SaveState.Failed -> stringResource(R.string.save_failed, stringResource(s.message)); s == SaveState.Pending -> stringResource(R.string.saving); m != null -> stringResource(R.string.edited_at, longDate(m.updatedAt)); else -> "" },
            Modifier.weight(1f), if (s is SaveState.Failed) MaterialTheme.colorScheme.error else muted, style = small,
        )
        if (m?.isPrivate == true) AppIcon(R.drawable.ic_lock, stringResource(R.string.locked_note), Modifier.size(16.dp), muted)
        Row(Modifier.clip(MaterialTheme.shapes.small).clickable(onClick = move).heightIn(min = 40.dp).padding(horizontal = 8.dp).widthIn(max = 160.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            AppIcon(R.drawable.ic_folder, null, Modifier.size(16.dp), MaterialTheme.colorScheme.primary)
            Text(folder.ifEmpty { stringResource(R.string.no_folder) }, color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis, style = small)
        }
    }
    if (vm.busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 8.dp))
    if (files.isNotEmpty()) LazyRow(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        items(files, { it.id }) { f ->
            Box {
                var menu by remember { mutableStateOf(false) }
                Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.clip(MaterialTheme.shapes.medium).combinedClickable(onLongClickLabel = stringResource(R.string.more), onLongClick = { menu = true }) { view(f.id) }) {
                    if (f.isImage) Thumbnail(f.id, 480, f.name, Modifier.size(132.dp))
                    else Column(Modifier.size(132.dp)) {
                        Thumbnail(f.id, 480, f.name, Modifier.fillMaxWidth().height(78.dp))
                        Row(Modifier.padding(8.dp, 6.dp), Arrangement.spacedBy(6.dp)) {
                            AppIcon(R.drawable.ic_pdf, null, Modifier.size(18.dp), MaterialTheme.colorScheme.error)
                            Column { Text(f.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = small); Text(fileSize(f.size), color = muted, style = MaterialTheme.typography.labelSmall) }
                        }
                    }
                }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem({ Text(stringResource(R.string.remove_attachment), color = MaterialTheme.colorScheme.error) }, { menu = false; remove(f.id) }, leadingIcon = { AppIcon(R.drawable.ic_trash, null, tint = MaterialTheme.colorScheme.error) })
                }
            }
        }
    }
}

@Composable
private fun Toolbar(s: EditorStatus, e: RichEditText, attachPhotos: () -> Unit, attachFiles: () -> Unit) = Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp, vertical = 4.dp).navigationBarsPadding(), verticalAlignment = Alignment.CenterVertically) {
        @Composable fun toggle(icon: Int, label: Int, on: Boolean, f: () -> Unit) = IconToggleButton(on, { f() }, colors = IconToggleButtonColors(Color.Transparent, MaterialTheme.colorScheme.onSurfaceVariant, Color.Transparent, Color.Gray, MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer)) {
            AppIcon(icon, stringResource(label), tint = if (on) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant)
        }
        var attach by remember { mutableStateOf(false) }
        Box {
            IconButton({ attach = true }) { AppIcon(R.drawable.ic_attach, stringResource(R.string.attach), tint = MaterialTheme.colorScheme.primary) }
            DropdownMenu(attach, { attach = false }) {
                DropdownMenuItem({ Text(stringResource(R.string.attach_photos)) }, { attach = false; attachPhotos() }, leadingIcon = { AppIcon(R.drawable.ic_image, null) })
                DropdownMenuItem({ Text(stringResource(R.string.attach_pdf)) }, { attach = false; attachFiles() }, leadingIcon = { AppIcon(R.drawable.ic_pdf, null) })
            }
        }
        toggle(R.drawable.ic_check, R.string.checklist, s.type == BlockType.CHECK) { e.toggleLine(BlockType.CHECK) }
        toggle(R.drawable.ic_bullets, R.string.bullets, s.type == BlockType.BULLET) { e.toggleLine(BlockType.BULLET) }
        toggle(R.drawable.ic_numbers, R.string.numbers, s.type == BlockType.NUMBERED) { e.toggleLine(BlockType.NUMBERED) }
        toggle(R.drawable.ic_bold, R.string.bold, Inline.BOLD in s.inline) { e.toggleInline(Inline.BOLD) }
        toggle(R.drawable.ic_italic, R.string.italic, Inline.ITALIC in s.inline) { e.toggleInline(Inline.ITALIC) }
        toggle(R.drawable.ic_underline, R.string.underline, Inline.UNDERLINE in s.inline) { e.toggleInline(Inline.UNDERLINE) }
        toggle(R.drawable.ic_heading, R.string.heading, s.type == BlockType.HEADING) { e.toggleLine(BlockType.HEADING) }
    }
}

private fun share(c: Context, title: String, doc: RichDoc) {
    val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, title)
        .putExtra(Intent.EXTRA_TEXT, listOf(title, Markdown.render(doc)).filter { it.isNotBlank() }.joinToString("\n\n"))
    c.startActivity(Intent.createChooser(i, null))
}
