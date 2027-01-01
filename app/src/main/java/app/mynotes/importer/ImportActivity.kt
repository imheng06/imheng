package app.mynotes.importer

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.mynotes.AppContainer
import app.mynotes.MainActivity
import app.mynotes.R
import app.mynotes.container
import app.mynotes.data.FolderTree
import app.mynotes.data.files.LowStorageException
import app.mynotes.ui.AppFrame
import app.mynotes.ui.common.AppIcon
import app.mynotes.ui.common.Body
import app.mynotes.ui.common.EmptyState
import app.mynotes.ui.common.FolderDialog
import app.mynotes.ui.common.FolderPicker
import app.mynotes.ui.common.Group
import app.mynotes.ui.common.ScrollPage
import app.mynotes.ui.common.SectionTitle
import app.mynotes.ui.common.SettingRow
import app.mynotes.ui.common.fileSize
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import app.mynotes.ui.common.Pane

sealed interface ImportUi {
    data object Start : ImportUi
    data object Reading : ImportUi
    data class Ready(val plan: ImportPlan) : ImportUi
    data class Failed(val text: Int) : ImportUi
    data class Done(val ids: List<String>) : ImportUi
}

class ImportViewModel(private val c: AppContainer) : ViewModel() {
    var ui: ImportUi by mutableStateOf(ImportUi.Start); private set
    var folder by mutableStateOf<String?>(null)
    var titles by mutableStateOf<List<String>>(emptyList())
    private var started = false

    fun receive(i: Intent) { if (!started) { started = true; read { c.importer.fromIntent(i) } } }
    fun files(u: List<Uri>) { if (u.isNotEmpty()) read { c.importer.prepare(null, null, null, u) } }
    fun clipboard(context: Context) {
        val item = context.getSystemService(ClipboardManager::class.java).primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)
        val text = item?.coerceToText(context)
        if (text.isNullOrBlank()) ui = ImportUi.Failed(R.string.import_clipboard_empty) else read { c.importer.prepare(null, text, item.htmlText, emptyList()) }
    }

    /** Something else was shared while this screen is open. It joins what is not saved yet. */
    fun more(i: Intent) {
        val before = reading; val open = (ui as? ImportUi.Ready)?.plan; val names = titles
        read {
            before?.join(); val old = open ?: (ui as? ImportUi.Ready)?.plan
            val new = c.importer.fromIntent(i)
            if (old == null) new else ImportPlan(old.drafts.mapIndexed { n, d -> d.copy(title = (if (open != null) names else titles).getOrElse(n) { d.title }) } + new.drafts, old.skipped + new.skipped)
        }
    }

    private var reading: kotlinx.coroutines.Job? = null
    private fun read(f: suspend () -> ImportPlan) { reading = viewModelScope.launch {
        ui = ImportUi.Reading
        ui = try { val p = f(); titles = p.drafts.map { it.title }; ImportUi.Ready(p)
        } catch (e: CancellationException) { throw e } catch (e: LowStorageException) { ImportUi.Failed(R.string.err_storage) } catch (e: Exception) { ImportUi.Failed(R.string.import_nothing) }
    } }

    fun commit() {
        val p = (ui as? ImportUi.Ready)?.plan ?: return
        // Leaves the Ready state at once, so that a double tap cannot import twice.
        ui = ImportUi.Reading; val mine = reading
        c.scope.launch {
            val r = try { ImportUi.Done(p.drafts.mapIndexed { i, d -> c.importer.commit(d.copy(title = titles.getOrElse(i) { d.title }), folder) }) } catch (e: LowStorageException) { ImportUi.Failed(R.string.err_storage) } catch (e: Exception) { ImportUi.Failed(R.string.err_general) }
            viewModelScope.launch { if (reading == mine) ui = r }
        }
    }

    fun newFolder(name: String, color: Int, icon: String) = viewModelScope.launch { val f = c.folders.create(name, null, color).id; if (icon.isNotEmpty()) c.folders.update(f) { it.copy(icon = icon) }; folder = f }

    override fun onCleared() { (ui as? ImportUi.Ready)?.plan?.drafts?.forEach(c.importer::discard) }

    companion object { fun factory(c: AppContainer) = viewModelFactory { initializer { ImportViewModel(c) } } }
}

/** Receives content from the Android share sheet, for example from Vivo Notes. */
class ImportActivity : ComponentActivity() {
    private val vm: ImportViewModel by viewModels { ImportViewModel.factory(container) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        vm.receive(intent)
        addOnNewIntentListener { vm.more(it) }
        setContent { AppFrame { ImportScreen(vm, shared = true, ::finish) { startActivity(Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_NOTE, it).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); finish() } } }
    }
}

@Composable
fun ImportScreen(vm: ImportViewModel, shared: Boolean, back: () -> Unit, open: (String) -> Unit) = ScrollPage(stringResource(R.string.import_title), back) {
    val context = LocalContext.current
    val c = context.container
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { vm.files(it) }
    when (val u = vm.ui) {
        ImportUi.Start, is ImportUi.Failed -> {
            if (u is ImportUi.Failed) EmptyState(R.drawable.ic_info, stringResource(u.text))
            if (!shared) {
                Group {
                    SettingRow(stringResource(R.string.import_files), R.drawable.ic_download, stringResource(R.string.import_files_body)) { c.lock.expectResult(); pick.launch(ImportManager.PICKER) }
                    SettingRow(stringResource(R.string.import_clipboard), R.drawable.ic_paste) { vm.clipboard(context) }
                }
                SectionTitle(stringResource(R.string.import_vivo))
                Body(stringResource(R.string.import_vivo_steps), color = MaterialTheme.colorScheme.onSurface)
            } else if (u is ImportUi.Failed) OutlinedButton(back, Modifier.fillMaxWidth()) { Text(stringResource(R.string.close)) }
        }
        ImportUi.Reading -> Column(Modifier.padding(vertical = 32.dp), Arrangement.spacedBy(16.dp)) { Text(stringResource(R.string.import_reading), style = MaterialTheme.typography.titleMedium); LinearProgressIndicator(Modifier.fillMaxWidth()) }
        is ImportUi.Done -> {
            EmptyState(R.drawable.ic_done, stringResource(R.string.import_done))
            Button({ open(u.ids.first()) }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.import_open)) }
            OutlinedButton(back, Modifier.fillMaxWidth().padding(top = 8.dp)) { Text(stringResource(R.string.close)) }
        }
        is ImportUi.Ready -> if (u.plan.drafts.isEmpty()) {
            EmptyState(R.drawable.ic_info, stringResource(R.string.import_nothing), if (u.plan.skipped.isEmpty()) null else stringResource(R.string.import_skipped, u.plan.skipped.joinToString()))
            OutlinedButton(back, Modifier.fillMaxWidth()) { Text(stringResource(R.string.close)) }
        } else Confirm(vm, u.plan)
    }
}

@Composable
private fun Confirm(vm: ImportViewModel, plan: ImportPlan) = Column(Modifier.padding(vertical = 8.dp), Arrangement.spacedBy(12.dp)) {
    val c = LocalContext.current.container
    val tree by c.folders.tree.collectAsStateWithLifecycle(FolderTree(emptyList()))
    var dialog by remember { mutableStateOf<String?>(null) }
    val duplicate = plan.drafts.any { it.duplicate }
    if (duplicate) Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.tertiaryContainer, shape = MaterialTheme.shapes.medium) { Text(stringResource(R.string.import_duplicate), Modifier.padding(14.dp), MaterialTheme.colorScheme.onTertiaryContainer) }
    Group { SettingRow(tree.pathName(vm.folder).ifEmpty { stringResource(R.string.no_folder) }, R.drawable.ic_folder) { dialog = "pick" } }
    plan.drafts.forEachIndexed { i, d ->
        Pane(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) {
            Column(Modifier.padding(16.dp), Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(vm.titles.getOrElse(i) { "" }, { t -> vm.titles = vm.titles.toMutableList().also { it[i] = t.replace('\n', ' ') } }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.title_hint)) }, singleLine = true)
                val text = d.doc.blocks.take(12).joinToString("\n") { it.text }.take(600)
                if (text.isNotBlank()) Text(text, maxLines = 8, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                d.files.forEach { f -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { AppIcon(if (f.mime == "application/pdf") R.drawable.ic_pdf else if (f.mime.startsWith("image/")) R.drawable.ic_image else R.drawable.ic_file, null, tint = MaterialTheme.colorScheme.primary); Text(f.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium); Text(fileSize(f.staged.size), style = MaterialTheme.typography.labelMedium) } }
            }
        }
    }
    if (plan.skipped.isNotEmpty()) Body(stringResource(R.string.import_skipped, plan.skipped.joinToString()), color = MaterialTheme.colorScheme.error)
    Button(vm::commit, Modifier.fillMaxWidth()) { Text(if (duplicate) stringResource(R.string.import_anyway) else if (plan.drafts.size > 1) pluralStringResource(R.plurals.import_n, plan.drafts.size, plan.drafts.size) else stringResource(R.string.import_action)) }
    when (dialog) {
        "pick" -> FolderPicker(tree, stringResource(R.string.move), vm.folder, emptySet(), { if (dialog == "pick") dialog = null }, { dialog = "new" }) { vm.folder = it }
        "new" -> FolderDialog(null, { dialog = null }) { n, col, i -> vm.newFolder(n, col, i) }
    }
}
