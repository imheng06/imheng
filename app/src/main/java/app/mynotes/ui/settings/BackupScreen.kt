package app.mynotes.ui.settings

import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.mynotes.AppContainer
import app.mynotes.R
import app.mynotes.backup.BackupException
import app.mynotes.backup.BackupProblem
import app.mynotes.backup.ConflictPolicy
import app.mynotes.backup.ExportReport
import app.mynotes.backup.NoteStatus
import app.mynotes.backup.RestorePreview
import app.mynotes.backup.RestoreReport
import app.mynotes.container
import app.mynotes.data.AppSettings
import app.mynotes.data.files.LowStorageException
import app.mynotes.security.Vault
import app.mynotes.security.VaultLockedException
import app.mynotes.security.VaultState
import app.mynotes.ui.common.Body
import app.mynotes.data.FolderTree
import app.mynotes.ui.common.FoldersDialog
import app.mynotes.ui.common.SettingRow
import app.mynotes.ui.common.Group
import androidx.compose.ui.platform.LocalResources
import app.mynotes.ui.common.PasswordField
import app.mynotes.ui.common.RadioRow
import app.mynotes.ui.common.ScrollPage
import app.mynotes.ui.common.SectionTitle
import app.mynotes.ui.common.SwitchRow
import app.mynotes.ui.common.longDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.LocalDate

sealed interface BackupUi {
    data object Idle : BackupUi
    data class Working(val label: Int) : BackupUi
    data class Exported(val r: ExportReport) : BackupUi
    data class Failed(val text: Int, val export: Boolean) : BackupUi
    data class NeedsPassword(val uri: Uri, val wrong: Boolean) : BackupUi
    data class Preview(val uri: Uri, val password: String?, val p: RestorePreview, val error: Int? = null) : BackupUi
    data class Restored(val r: RestoreReport) : BackupUi
}

class BackupViewModel(private val c: AppContainer) : ViewModel() {
    var ui: BackupUi by mutableStateOf(BackupUi.Idle)
    var progress by mutableFloatStateOf(0f); private set

    fun export(uri: Uri, password: String?, only: Set<String>?) = viewModelScope.launch {
        ui = BackupUi.Working(R.string.backup_running); progress = 0f
        ui = try {
            val r = withContext(Dispatchers.IO) { c.backup.export(c.app.contentResolver.openOutputStream(uri, "wt") ?: throw IOException(), password, only) { progress = it } }
            // A backup counts only after it was read back completely from where it was saved.
            ui = BackupUi.Working(R.string.backup_checking)
            open(uri).use { c.backup.inspect(it, password) }
            // Part of the notes is no reason to stop reminding of a complete backup.
            if (only == null) c.settings.setLastBackup(System.currentTimeMillis())
            BackupUi.Exported(r)
        } catch (e: CancellationException) { discard(uri); throw e } catch (e: Exception) { discard(uri); BackupUi.Failed(text(e), true) }
    }

    /** Half a backup is worse than none, because it looks like one. */
    private fun discard(uri: Uri) { runCatching { DocumentsContract.deleteDocument(c.app.contentResolver, uri) } }

    private fun open(uri: Uri) = c.app.contentResolver.openInputStream(uri) ?: throw IOException()

    fun inspect(uri: Uri, password: String?) = viewModelScope.launch {
        ui = BackupUi.Working(R.string.backup_checking); progress = 0f
        ui = try { BackupUi.Preview(uri, password, withContext(Dispatchers.IO) { open(uri) }.use { c.backup.inspect(it, password) })
        } catch (e: CancellationException) { throw e
        } catch (e: BackupException) {
            if (e.problem == BackupProblem.NEEDS_PASSWORD || e.problem == BackupProblem.WRONG_PASSWORD) BackupUi.NeedsPassword(uri, e.problem == BackupProblem.WRONG_PASSWORD) else BackupUi.Failed(text(e), false)
        } catch (e: Exception) { BackupUi.Failed(text(e), false) }
    }

    fun restore(p: BackupUi.Preview, policy: ConflictPolicy, vaultPassword: String?) = viewModelScope.launch {
        ui = BackupUi.Working(R.string.restore_running); progress = 0f
        ui = try { BackupUi.Restored(withContext(Dispatchers.IO) { open(p.uri) }.use { c.backup.restore(it, p.password, p.p, policy, vaultPassword?.ifEmpty { null }) { f -> progress = f } })
        } catch (e: CancellationException) { throw e
        } catch (e: BackupException) { if (e.problem == BackupProblem.WRONG_PASSWORD) p.copy(error = R.string.password_wrong) else BackupUi.Failed(text(e), false)
        } catch (e: VaultLockedException) { p.copy(error = R.string.restore_unlock_first)
        } catch (e: Exception) { BackupUi.Failed(text(e), false) }
    }

    private fun text(e: Exception) = when {
        e is LowStorageException || e.message?.contains("ENOSPC") == true -> R.string.err_storage
        e is BackupException -> when (e.problem) { BackupProblem.NOT_A_BACKUP -> R.string.err_not_backup; BackupProblem.NEWER_VERSION -> R.string.err_newer; else -> R.string.err_damaged }
        else -> R.string.err_general
    }
}

@Composable
fun BackupScreen(vm: BackupViewModel, back: () -> Unit) {
    val c = LocalContext.current.container
    val s by c.settings.settings.collectAsStateWithLifecycle(AppSettings())
    val vault by c.vault.state.collectAsStateWithLifecycle()
    val tree by c.folders.tree.collectAsStateWithLifecycle(FolderTree(emptyList()))
    var only by remember { mutableStateOf<Set<String>?>(null) }
    var choose by remember { mutableStateOf(false) }
    var protect by remember { mutableStateOf(true) }
    var pw by remember { mutableStateOf("") }
    var pw2 by remember { mutableStateOf("") }
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { if (it != null) vm.export(it, pw.takeIf { protect }, only?.let(tree::withInner)) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { if (it != null) vm.inspect(it, null) }

    val res = LocalResources.current
    if (choose) FoldersDialog(stringResource(R.string.backup), stringResource(R.string.backup_some_off), stringResource(R.string.ai_choose_folders), stringResource(R.string.backup_some_hint), tree, only, true, { true }, { choose = false }) { only = it }
    ScrollPage(stringResource(R.string.backup), back) {
        when (val u = vm.ui) {
            is BackupUi.Working -> Column(Modifier.padding(vertical = 32.dp).semantics { liveRegion = LiveRegionMode.Polite }, Arrangement.spacedBy(16.dp)) {
                Text(stringResource(u.label), style = MaterialTheme.typography.titleMedium)
                LinearProgressIndicator({ vm.progress }, Modifier.fillMaxWidth())
            }
            is BackupUi.NeedsPassword -> {
                var p by remember { mutableStateOf("") }
                Column(Modifier.padding(vertical = 16.dp), Arrangement.spacedBy(12.dp)) {
                    Body(stringResource(R.string.restore_password))
                    PasswordField(p, stringResource(R.string.password), if (u.wrong && p.isEmpty()) stringResource(R.string.password_wrong) else null) { p = it }
                    Button({ vm.inspect(u.uri, p) }, Modifier.fillMaxWidth(), enabled = p.isNotEmpty()) { Text(stringResource(R.string.ok)) }
                    OutlinedButton({ vm.ui = BackupUi.Idle }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.cancel)) }
                }
            }
            is BackupUi.Preview -> PreviewPart(u, vault, vm)
            else -> {
                when (u) {
                    is BackupUi.Exported -> Notice(stringResource(R.string.backup_done, pluralStringResource(R.plurals.n_notes, u.r.notes, u.r.notes), u.r.folders, pluralStringResource(R.plurals.n_files, u.r.files, u.r.files)) + (if (u.r.missingFiles > 0) "\n" + stringResource(R.string.backup_missing, u.r.missingFiles) else "") + (if (u.r.money > 0) "\n" + stringResource(R.string.money_backed_up, u.r.money) else ""))
                    is BackupUi.Restored -> Notice(
                        stringResource(R.string.restore_done, (u.r.added + u.r.copied + u.r.replaced).let { n -> pluralStringResource(R.plurals.n_notes, n, n) }, u.r.skipped) +
                            (if (u.r.money > 0) "\n" + stringResource(R.string.money_restored, u.r.money) else "") + (if (u.r.adoptedVault) "\n" + stringResource(R.string.restore_vault) else "") + (if (u.r.privateSkipped > 0) "\n" + stringResource(R.string.restore_private_skipped, u.r.privateSkipped) else ""),
                    )
                    is BackupUi.Failed -> Notice(if (u.export) stringResource(R.string.backup_failed, stringResource(u.text)) else stringResource(u.text), true)
                    else -> {}
                }
                SectionTitle(stringResource(R.string.backup_create))
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Body(stringResource(R.string.backup_create_body))
                    Body(if (s.lastBackupAt == 0L) stringResource(R.string.backup_never) else stringResource(R.string.backup_last, longDate(s.lastBackupAt)), color = if (s.lastBackupAt == 0L) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant)
                    Group { SettingRow(stringResource(R.string.backup_some), R.drawable.ic_folder, only?.let { o -> o.joinToString { id -> if (id.isEmpty()) res.getString(R.string.loose_notes) else tree.pathName(id) } } ?: stringResource(R.string.backup_some_off)) { choose = true } }
                    Group { SwitchRow(stringResource(R.string.backup_encrypt), protect, R.drawable.ic_shield, if (protect) null else stringResource(R.string.backup_encrypt_off)) { protect = it } }
                    if (protect) {
                        PasswordField(pw, stringResource(R.string.password), if (pw.isNotEmpty() && pw.length < Vault.MIN_PASSWORD) stringResource(R.string.password_short) else null) { pw = it }
                        PasswordField(pw2, stringResource(R.string.password_repeat), if (pw2.isNotEmpty() && pw2 != pw) stringResource(R.string.password_mismatch) else null) { pw2 = it }
                    }
                    Button({ c.lock.expectResult(); create.launch("MyNotes-${LocalDate.now()}.mynotes") }, Modifier.fillMaxWidth(), enabled = !protect || (pw.length >= Vault.MIN_PASSWORD && pw == pw2)) { Text(stringResource(R.string.backup_choose)) }
                }
                SectionTitle(stringResource(R.string.restore_title), Modifier.padding(top = 12.dp))
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Body(stringResource(R.string.restore_body))
                    OutlinedButton({ c.lock.expectResult(); pick.launch(arrayOf("*/*")) }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.restore_choose)) }
                }
                Text("", Modifier.padding(12.dp))
            }
        }
    }
}

@Composable
private fun PreviewPart(u: BackupUi.Preview, vault: VaultState, vm: BackupViewModel) = Column(Modifier.padding(vertical = 12.dp), Arrangement.spacedBy(14.dp)) {
    var policy by remember { mutableStateOf(ConflictPolicy.KEEP_BOTH) }
    var pw by remember { mutableStateOf("") }
    Text(stringResource(R.string.restore_from, longDate(u.p.manifest.createdAt)), style = MaterialTheme.typography.titleMedium)
    Group {
        @Composable fun line(label: Int, n: Int) = Row(Modifier.fillMaxWidth().padding(16.dp, 8.dp)) { Text(stringResource(label), Modifier.weight(1f)); Text("$n", style = MaterialTheme.typography.titleMedium) }
        line(R.string.restore_total, u.p.status.size)
        line(R.string.restore_new, u.p.count(NoteStatus.NEW) + u.p.count(NoteStatus.IN_TRASH))
        line(R.string.restore_same, u.p.count(NoteStatus.SAME))
        line(R.string.restore_different, u.p.count(NoteStatus.DIFFERENT))
        line(R.string.folders, u.p.manifest.folders)
        line(R.string.storage_files, u.p.manifest.files)
        if (u.p.hasMoney) line(R.string.money_restore, u.p.manifest.money)
    }
    if (u.p.count(NoteStatus.DIFFERENT) > 0) Column {
        Text(stringResource(R.string.restore_conflict), style = MaterialTheme.typography.titleSmall)
        RadioRow(stringResource(R.string.restore_both), policy == ConflictPolicy.KEEP_BOTH) { policy = ConflictPolicy.KEEP_BOTH }
        RadioRow(stringResource(R.string.restore_phone), policy == ConflictPolicy.KEEP_PHONE) { policy = ConflictPolicy.KEEP_PHONE }
        RadioRow(stringResource(R.string.restore_backup), policy == ConflictPolicy.USE_BACKUP) { policy = ConflictPolicy.USE_BACKUP }
    }
    if (u.p.foreignVault) {
        Body(stringResource(R.string.restore_foreign, u.p.manifest.privateNotes))
        PasswordField(pw, stringResource(R.string.password), u.error?.let { stringResource(it) }) { pw = it }
        if (pw.isNotEmpty() && vault == VaultState.LOCKED) { Body(stringResource(R.string.restore_unlock_first)); UnlockVaultPanel() }
    }
    Button({ vm.restore(u, policy, pw) }, Modifier.fillMaxWidth(), enabled = !(u.p.foreignVault && pw.isNotEmpty() && vault == VaultState.LOCKED)) { Text(stringResource(R.string.restore_start)) }
    OutlinedButton({ vm.ui = BackupUi.Idle }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.cancel)) }
}

@Composable
private fun Notice(text: String, bad: Boolean = false) = Surface(
    Modifier.fillMaxWidth().padding(top = 12.dp).semantics { liveRegion = LiveRegionMode.Polite }, shape = MaterialTheme.shapes.medium,
    color = if (bad) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer,
) { Text(text, Modifier.padding(16.dp), if (bad) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onPrimaryContainer) }
