package app.mynotes.ui.ask

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import app.mynotes.ui.common.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import app.mynotes.ui.common.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.mynotes.AppContainer
import app.mynotes.R
import app.mynotes.cloud.Assistant
import app.mynotes.cloud.CloudException
import app.mynotes.container
import app.mynotes.domain.Block
import app.mynotes.domain.BlockType
import app.mynotes.domain.RichDoc
import app.mynotes.domain.Run
import app.mynotes.ui.common.AppIcon
import app.mynotes.ui.common.BarButton
import app.mynotes.ui.common.Body
import app.mynotes.ui.common.LocalSnackbar
import app.mynotes.ui.editor.copyText
import app.mynotes.ui.settings.cloudError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.IOException
import app.mynotes.ui.common.Pane
import app.mynotes.ui.theme.LocalGlass
import app.mynotes.ui.theme.water
import app.mynotes.ui.theme.Shore

/** What to tell the user when the assistant could not do something. */
internal fun assistError(e: Exception): Int = when ((e as? CloudException)?.code) {
    "ai_off" -> R.string.ask_is_off
    "ai_limit" -> R.string.ask_limit
    "ai_busy" -> R.string.ask_busy
    "ai_failed" -> R.string.ask_failed
    "ai_long" -> R.string.ask_long
    "ai_private" -> R.string.ask_private
    "ai_hidden" -> R.string.ask_hidden
    "no_ai", "missing" -> R.string.ask_old_server
    else -> cloudError(e)
}

/** The talk lives only as long as this screen. Nothing of it is stored, so a note that is locked later leaves no trace here. */
class AskViewModel(private val c: AppContainer, first: String?) : ViewModel() {
    val turns = mutableStateListOf<Assistant.Turn>()
    var text by mutableStateOf(first.orEmpty())
    var waiting by mutableStateOf<String?>(null); private set
    var problem by mutableStateOf<Int?>(null); private set
    val state = c.assistant.state.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    private var job: Job? = null
    private var auto = !first.isNullOrBlank()

    /** A question that came along from the search field is asked at once, but only when the assistant is on. */
    fun begin() { if (auto && state.value == Assistant.State.ON) { auto = false; send(text) } }

    fun send(q: String) {
        if (q.isBlank() || waiting != null) return
        text = ""; problem = null; waiting = q.trim()
        job = viewModelScope.launch {
            try { turns.add(c.assistant.ask(q, turns.toList())) } catch (e: CancellationException) { throw e } catch (e: IOException) { problem = assistError(e); if (text.isEmpty()) text = q } finally { waiting = null }
        }
    }
    fun stop() { val q = waiting; job?.cancel(); waiting = null; if (text.isEmpty()) text = q.orEmpty() }
    fun clear() { job?.cancel(); waiting = null; problem = null; turns.clear() }

    fun save(t: Assistant.Turn, done: (String) -> Unit) = viewModelScope.launch {
        val sources = t.sources.flatMap { s -> listOf(Block(BlockType.BULLET, runs = listOf(Run(s.title.ifBlank { "…" }, link = Assistant.LINK + s.id)))) }
        done(c.notes.create(t.question.take(200), RichDoc(blocks = t.doc.blocks + (if (sources.isEmpty()) emptyList() else listOf(Block()) + sources)), null).id)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AskScreen(vm: AskViewModel, back: () -> Unit, note: (String) -> Unit, go: (String) -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle(); val scheme = MaterialTheme.colorScheme; val snackbar = LocalSnackbar.current
    val res = LocalResources.current; val scope = rememberCoroutineScope(); val context = LocalContext.current; val list = rememberLazyListState()
    var asking by remember { mutableStateOf(false) }
    LaunchedEffect(state) { vm.begin() }
    LaunchedEffect(vm.turns.size, vm.waiting) { if (vm.turns.isNotEmpty() || vm.waiting != null) list.animateScrollToItem((vm.turns.size - if (vm.waiting == null) 1 else 0).coerceAtLeast(0)) }
    Scaffold(
        Modifier.imePadding(), contentWindowInsets = WindowInsets.safeDrawing, containerColor = scheme.background, snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar({ Text(stringResource(R.string.ask), style = MaterialTheme.typography.titleLarge) }, navigationIcon = { BarButton(R.drawable.ic_back, R.string.back, onClick = back) }, colors = TopAppBarDefaults.topAppBarColors(containerColor = scheme.background),
                actions = { if (vm.turns.isNotEmpty() || vm.waiting != null) TextButton({ vm.clear() }) { Text(stringResource(R.string.ask_new)) } })
        },
        bottomBar = {
            if (state == Assistant.State.ON) Column((if (LocalGlass.current == null) Modifier.background(scheme.background) else Modifier.water(Shore.ABOVE)).navigationBarsPadding().padding(12.dp, 4.dp, 12.dp, 10.dp), Arrangement.spacedBy(4.dp)) {
                Pane(shape = RoundedCornerShape(26.dp), color = scheme.surfaceContainerHigh) { Row(Modifier.fillMaxWidth().padding(start = 6.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextField(
                        vm.text, { vm.text = it.take(2000) }, Modifier.weight(1f), placeholder = { Text(stringResource(R.string.ask_hint)) }, maxLines = 5, textStyle = MaterialTheme.typography.bodyLarge,
                        colors = TextFieldDefaults.colors(focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent, focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent),
                        keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Send), keyboardActions = KeyboardActions { vm.send(vm.text) },
                    )
                    if (vm.waiting != null) FilledIconButton({ vm.stop() }) { AppIcon(R.drawable.ic_stop, stringResource(R.string.cancel), tint = scheme.onPrimary) }
                    else FilledIconButton({ vm.send(vm.text) }, enabled = vm.text.isNotBlank()) { AppIcon(R.drawable.ic_up, stringResource(R.string.ask_send), tint = if (vm.text.isNotBlank()) scheme.onPrimary else scheme.onSurfaceVariant) }
                } }
            }
        },
    ) { pad ->
        when (state) {
            null -> {}
            Assistant.State.ON -> LazyColumn(Modifier.fillMaxSize(), list, contentPadding = PaddingValues(16.dp, pad.calculateTopPadding() + 4.dp, 16.dp, pad.calculateBottomPadding() + 12.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                if (vm.turns.isEmpty() && vm.waiting == null) {
                    item { Text(stringResource(R.string.ask_start), Modifier.padding(top = 16.dp, bottom = 4.dp), style = MaterialTheme.typography.headlineSmall) }
                    items(listOf(R.string.ask_example1, R.string.ask_example2, R.string.ask_example3, R.string.ask_example4)) { e -> val q = stringResource(e)
                        Pane({ vm.send(q) }, Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = scheme.surfaceContainerLow) { Text(q, Modifier.padding(16.dp, 14.dp), style = MaterialTheme.typography.bodyLarge) }
                    }
                    item { Body(stringResource(R.string.ask_about)) }
                }
                itemsIndexed(vm.turns) { _, t -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Question(t.question)
                    SelectionContainer { RichText(t.doc) { note(it) } }
                    if (t.cut) Body(stringResource(R.string.ask_cut))
                    if (t.sources.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { t.sources.forEach { s ->
                        Pane({ note(s.id) }, Modifier.widthIn(max = 300.dp), shape = CircleShape, color = scheme.surfaceContainerHigh) { Row(Modifier.padding(12.dp, 8.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) { AppIcon(R.drawable.ic_note, null, Modifier.size(16.dp), scheme.onSurfaceVariant); Text(s.title.ifBlank { stringResource(R.string.untitled) }, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge) } }
                    } }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        BarButton(R.drawable.ic_copy, R.string.copy, tint = scheme.onSurfaceVariant) { copyText(context, t.doc.plainText.replace(Regex(" ?\\[\\d+]"), "")); scope.launch { snackbar.showSnackbar(res.getString(R.string.copied)) } }
                        TextButton({ vm.save(t, note) }) { Text(stringResource(R.string.ask_save)) }
                        if (t.limit > 0 && t.used * 10 > t.limit * 7) Text(stringResource(R.string.ask_used, (t.used * 100 / t.limit).coerceAtMost(100)), color = scheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
                    }
                } }
                vm.waiting?.let { q -> item { Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { Question(q); Row(Modifier.semantics { liveRegion = LiveRegionMode.Polite }, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp); Body(stringResource(R.string.ask_working)) } } } }
                vm.problem?.let { p -> item { Body(stringResource(p), Modifier.semantics { liveRegion = LiveRegionMode.Assertive }, scheme.error) } }
            }
            else -> Column(Modifier.fillMaxSize().padding(pad).padding(24.dp), Arrangement.spacedBy(16.dp)) {
                AppIcon(R.drawable.ic_spark, null, Modifier.size(40.dp), scheme.primary)
                Text(stringResource(R.string.ask_start), style = MaterialTheme.typography.headlineSmall)
                Body(stringResource(R.string.ask_intro), color = scheme.onSurface)
                if (state == Assistant.State.NO_CLOUD) { Body(stringResource(R.string.ask_needs_cloud)); Button({ go("cloud") }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.cloud_title)) } }
                else Button({ asking = true }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.ask_turn_on)) }
            }
        }
    }
    if (asking) AssistantConsent({ asking = false }) {}
}

@Composable
private fun Question(q: String) = Row(Modifier.fillMaxWidth(), Arrangement.End) {
    Surface(Modifier.padding(start = 48.dp), shape = RoundedCornerShape(20.dp, 20.dp, 6.dp, 20.dp), color = MaterialTheme.colorScheme.primaryContainer) { SelectionContainer { Text(q, Modifier.padding(16.dp, 10.dp), MaterialTheme.colorScheme.onPrimaryContainer, style = MaterialTheme.typography.bodyLarge) } }
}

/** Says exactly what will be sent and where, before the assistant is turned on for the first time. */
@Composable
fun AssistantConsent(close: () -> Unit, then: () -> Unit) {
    val c = LocalContext.current.container; val state by c.assistant.state.collectAsStateWithLifecycle(null)
    val none = state == Assistant.State.NO_CLOUD
    AlertDialog(close, { if (none) TextButton(close) { Text(stringResource(R.string.close)) } else TextButton({ close(); c.scope.launch { c.settings.setAssistant(true); then() } }) { Text(stringResource(R.string.ask_turn_on)) } },
        title = { Text(stringResource(R.string.ask_setting)) }, text = { Text(stringResource(if (none) R.string.ask_needs_cloud else R.string.ask_consent)) },
        dismissButton = { if (!none) TextButton(close) { Text(stringResource(R.string.cancel)) } })
}

/** An answer with its headings, lists and links. A link to a note calls [open]. */
@Composable
fun RichText(d: RichDoc, open: (String) -> Unit) = Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(5.dp)) {
    val numbers = remember(d) { d.numbers() }; val scheme = MaterialTheme.colorScheme; val type = MaterialTheme.typography
    d.blocks.forEachIndexed { i, b ->
        val table = b.embed?.table
        if (table != null) Column(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).background(scheme.surfaceContainerLow).padding(10.dp), Arrangement.spacedBy(6.dp)) { table.rows.forEachIndexed { n, r -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { r.forEach { Text(it, Modifier.weight(1f), fontWeight = if (n == 0) FontWeight.SemiBold else null, style = type.bodyMedium) } } } }
        else if (b.type.hasText && b.text.isNotBlank()) Row(Modifier.padding(start = (b.indent * 18).dp)) {
            when (b.type) { BlockType.BULLET, BlockType.DASH -> Text("•", Modifier.widthIn(min = 18.dp), style = type.bodyLarge); BlockType.NUMBERED -> Text("${numbers[i]}.", Modifier.widthIn(min = 24.dp), style = type.bodyLarge); BlockType.CHECK -> Text(if (b.checked) "☑" else "☐", Modifier.widthIn(min = 26.dp), style = type.bodyLarge); else -> {} }
            Text(buildAnnotatedString {
                for (r in b.runs) {
                    val id = r.link?.takeIf { it.startsWith(Assistant.LINK) }?.removePrefix(Assistant.LINK)
                    if (id != null) withLink(LinkAnnotation.Clickable(id, TextLinkStyles(SpanStyle(scheme.primary, fontWeight = FontWeight.SemiBold))) { open(id) }) { append(r.text) }
                    else withStyle(SpanStyle(fontWeight = if (r.bold) FontWeight.Bold else null, fontStyle = if (r.italic) FontStyle.Italic else null, textDecoration = if (r.strike) TextDecoration.LineThrough else if (r.underline) TextDecoration.Underline else null, fontFamily = if (b.type == BlockType.MONO) FontFamily.Monospace else null)) { append(r.text) }
                }
            }, style = when (b.type.level) { 1 -> type.titleLarge; 2, 3 -> type.titleMedium; else -> type.bodyLarge })
        }
    }
}
