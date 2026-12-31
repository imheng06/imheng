package app.mynotes.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.ButtonDefaults
import androidx.compose.ui.semantics.heading
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Surface
import app.mynotes.ui.common.Sheet
import app.mynotes.cloud.AiRequest
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.mynotes.BuildConfig
import app.mynotes.R
import app.mynotes.cloud.AiAction
import app.mynotes.cloud.AiCode
import app.mynotes.cloud.AiConnection
import app.mynotes.cloud.AiInfo
import app.mynotes.cloud.CloudApi
import app.mynotes.cloud.CloudDevice
import app.mynotes.cloud.CloudException
import app.mynotes.cloud.CloudInfo
import app.mynotes.cloud.CloudState
import app.mynotes.cloud.CloudStatus
import app.mynotes.container
import app.mynotes.data.CloudAccount
import app.mynotes.data.FolderTree
import app.mynotes.ui.common.Body
import app.mynotes.ui.common.ConfirmDialog
import app.mynotes.ui.common.FoldersDialog
import app.mynotes.ui.common.Group
import app.mynotes.ui.common.LocalSnackbar
import app.mynotes.ui.common.PasswordField
import app.mynotes.ui.common.ScrollPage
import app.mynotes.ui.common.SectionTitle
import app.mynotes.ui.common.SettingRow
import app.mynotes.ui.common.SwitchRow
import app.mynotes.ui.common.longDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.IOException

private const val MIN_CLOUD_PASSWORD = 10

@Composable
internal fun cloudLine(a: CloudAccount?, s: CloudState): String = when {
    a == null -> stringResource(if (s.status == CloudStatus.SIGNED_OUT) R.string.cloud_signed_out else R.string.cloud_off)
    s.status == CloudStatus.SYNCING -> stringResource(R.string.cloud_syncing)
    s.status == CloudStatus.OFFLINE -> stringResource(R.string.cloud_offline)
    s.status == CloudStatus.FULL -> stringResource(R.string.cloud_full)
    s.status == CloudStatus.PHONE_FULL -> stringResource(R.string.err_storage)
    s.status == CloudStatus.FAILED -> stringResource(R.string.cloud_failed)
    a.lastSync == 0L || s.toSend > 0 -> stringResource(R.string.cloud_waiting)
    else -> stringResource(R.string.cloud_done, longDate(a.lastSync))
}

internal fun cloudError(e: Exception): Int = when ((e as? CloudException)?.code) {
    null -> R.string.cloud_offline
    "password" -> R.string.password_wrong
    "setup" -> R.string.cloud_wrong_setup
    "not_mynotes" -> R.string.cloud_not_mynotes
    "busy" -> R.string.cloud_too_many
    "signed_out" -> R.string.cloud_signed_out
    "full" -> R.string.cloud_full
    else -> R.string.cloud_failed
}

/** Turns the own cloud copy on and off and shows what it is doing. */
@Composable
fun CloudScreen(back: () -> Unit) {
    val c = LocalContext.current.container
    val account by c.settings.cloud.collectAsStateWithLifecycle(null)
    ScrollPage(stringResource(R.string.cloud_title), back) {
        Column(Modifier.padding(vertical = 12.dp), Arrangement.spacedBy(14.dp)) {
            val a = account
            if (a == null) SignIn() else Account(a)
        }
    }
}

@Composable
private fun SignIn() {
    val c = LocalContext.current.container
    val scope = rememberCoroutineScope()
    var address by rememberSaveable { mutableStateOf("") }
    // Null until the server was asked whether it has an account.
    var has by rememberSaveable { mutableStateOf<Boolean?>(null) }
    var setup by remember { mutableStateOf("") }
    var pw by remember { mutableStateOf("") }
    var pw2 by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableIntStateOf(0) }
    val url = CloudApi.address(address, BuildConfig.DEBUG || BuildConfig.BUILD_TYPE == "emulator")
    fun work(f: suspend () -> Unit) = scope.launch { busy = true; error = 0; try { f() } catch (e: CancellationException) { throw e } catch (e: IOException) { error = cloudError(e) } finally { busy = false } }

    Body(stringResource(R.string.cloud_intro), color = MaterialTheme.colorScheme.onSurface)
    Body(stringResource(R.string.cloud_private))
    OutlinedTextField(
        address, { address = it; has = null; error = 0 }, Modifier.fillMaxWidth(), enabled = !busy, singleLine = true, label = { Text(stringResource(R.string.cloud_address)) }, placeholder = { Text(stringResource(R.string.cloud_address_hint)) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
    )
    if (has == null) Button({ work { has = c.cloud.hasAccount(url!!) } }, Modifier.fillMaxWidth(), enabled = !busy && url != null) { Text(stringResource(R.string.cloud_next)) }
    else {
        if (has == false) {
            Body(stringResource(R.string.cloud_new_body))
            PasswordField(setup, stringResource(R.string.cloud_setup)) { setup = it }
        }
        PasswordField(pw, stringResource(R.string.cloud_password), if (has == false && pw.isNotEmpty() && pw.length < MIN_CLOUD_PASSWORD) stringResource(R.string.cloud_password_short, MIN_CLOUD_PASSWORD) else null) { pw = it }
        if (has == false) PasswordField(pw2, stringResource(R.string.password_repeat), if (pw2.isNotEmpty() && pw2 != pw) stringResource(R.string.password_mismatch) else null) { pw2 = it }
        val ready = if (has == true) pw.isNotEmpty() else pw.length >= MIN_CLOUD_PASSWORD && pw == pw2 && setup.isNotBlank()
        Button({ work { c.cloud.signIn(url!!, pw, setup.takeIf { has == false }) } }, Modifier.fillMaxWidth(), enabled = !busy && url != null && ready) { Text(stringResource(if (has == false) R.string.cloud_create else R.string.cloud_sign_in)) }
    }
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (error != 0) Body(stringResource(error), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, MaterialTheme.colorScheme.error)
}

@Composable
private fun Account(a: CloudAccount) {
    val context = LocalContext.current; val c = context.container
    val scope = rememberCoroutineScope(); val snackbar = LocalSnackbar.current; val res = LocalResources.current
    val s by c.cloud.state.collectAsStateWithLifecycle()
    var info by remember { mutableStateOf<CloudInfo?>(null) }
    var dialog by remember { mutableStateOf<String?>(null) }
    var device by remember { mutableStateOf<CloudDevice?>(null) }
    val api = remember(a.url, a.token) { c.cloud.api(a) }
    suspend fun attempt(f: suspend () -> Unit): Boolean = try { f(); true } catch (e: IOException) { snackbar.showSnackbar(res.getString(cloudError(e))); false }
    LaunchedEffect(a.lastSync) { try { info = api.info() } catch (e: IOException) { /* the status line already says it */ } }

    Group {
        SettingRow(cloudLine(a, s), R.drawable.ic_cloud, a.url.removePrefix("https://"), modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        if (s.status == CloudStatus.SYNCING && s.total > 0) LinearProgressIndicator({ (s.done.toFloat() / s.total).coerceIn(0f, 1f) }, Modifier.fillMaxWidth().padding(16.dp, 4.dp))
    }
    val r = s.report
    val notes = buildList {
        if (s.toSend > 0) add(pluralStringResource(R.plurals.cloud_dirty, s.toSend, s.toSend))
        if (r.waiting > 0) add(pluralStringResource(R.plurals.cloud_wifi_waiting, r.waiting, r.waiting))
        if (r.copies > 0) add(pluralStringResource(R.plurals.cloud_copies, r.copies, r.copies))
        if (r.filesFull) add(stringResource(R.string.cloud_files_full))
        else if (r.failed > 0) add(pluralStringResource(R.plurals.cloud_not_sent, r.failed, r.failed))
        if (r.otherVault) add(stringResource(R.string.cloud_other_vault))
    }
    if (notes.isNotEmpty()) Body(notes.joinToString("\n"))
    Button({ scope.launch { c.cloud.sync() } }, Modifier.fillMaxWidth(), enabled = s.status != CloudStatus.SYNCING) { Text(stringResource(R.string.cloud_now)) }
    Group { SwitchRow(stringResource(R.string.cloud_wifi), a.wifiOnly, body = stringResource(R.string.cloud_wifi_body)) { v -> scope.launch { c.settings.setCloudWifi(v); c.cloud.syncSoon() } } }

    info?.let { i ->
        Body(stringResource(R.string.cloud_stored, pluralStringResource(R.plurals.n_notes, i.notes, i.notes), pluralStringResource(R.plurals.n_files, i.files.toInt(), i.files.toInt()), android.text.format.Formatter.formatShortFileSize(context, i.fileBytes), android.text.format.Formatter.formatShortFileSize(context, i.fileSpace)))
        SectionTitle(stringResource(R.string.cloud_devices))
        Group { i.devices.forEach { d -> SettingRow(d.name, R.drawable.ic_phone, if (d.current) stringResource(R.string.cloud_this_phone) else stringResource(R.string.cloud_seen, longDate(d.seen))) { if (!d.current) device = d } } }
    }
    SectionTitle(stringResource(R.string.cloud_account))
    Group {
        SettingRow(stringResource(R.string.cloud_change_password)) { dialog = "password" }
        SettingRow(stringResource(R.string.cloud_sign_out), body = stringResource(R.string.cloud_sign_out_body)) { dialog = "out" }
        SettingRow(stringResource(R.string.cloud_erase), body = stringResource(R.string.cloud_erase_body), danger = true) { dialog = "erase" }
    }
    device?.let { d -> ConfirmDialog(d.name, stringResource(R.string.cloud_device_remove), stringResource(R.string.cloud_sign_out), true, { device = null }) { scope.launch { attempt { api.signOut(d.id); info = api.info() } } } }
    when (dialog) {
        "out" -> ConfirmDialog(stringResource(R.string.cloud_sign_out), stringResource(R.string.cloud_sign_out_body), stringResource(R.string.cloud_sign_out), false, { dialog = null }) { c.scope.launch { c.cloud.signOut() } }
        "password", "erase" -> {
            val erase = dialog == "erase"; var p by remember { mutableStateOf("") }; var p2 by remember { mutableStateOf("") }; var busy by remember { mutableStateOf(false) }; var wrong by remember { mutableIntStateOf(0) }
            AlertDialog(
                { if (!busy) dialog = null }, title = { Text(stringResource(if (erase) R.string.cloud_erase else R.string.cloud_change_password)) },
                text = { Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(if (erase) R.string.cloud_erase_warn else R.string.cloud_change_body))
                    PasswordField(p, stringResource(R.string.cloud_password), if (wrong != 0) stringResource(wrong) else if (!erase && p.isNotEmpty() && p.length < MIN_CLOUD_PASSWORD) stringResource(R.string.cloud_password_short, MIN_CLOUD_PASSWORD) else null) { p = it; wrong = 0 }
                    if (!erase) PasswordField(p2, stringResource(R.string.password_repeat), if (p2.isNotEmpty() && p2 != p) stringResource(R.string.password_mismatch) else null) { p2 = it }
                } },
                confirmButton = { TextButton({ scope.launch { busy = true; try { if (erase) c.cloud.erase(p) else api.changePassword(p); dialog = null } catch (e: IOException) { wrong = cloudError(e) } finally { busy = false } } }, enabled = !busy && if (erase) p.isNotEmpty() else p.length >= MIN_CLOUD_PASSWORD && p == p2) { Text(stringResource(if (erase) R.string.cloud_erase else R.string.save), color = if (erase) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary) } },
                dismissButton = { TextButton({ dialog = null }, enabled = !busy) { Text(stringResource(R.string.cancel)) } },
            )
        }
    }
}

/** What ChatGPT and Claude may do, who is connected, and everything they did. */
@Composable
fun AiScreen(back: () -> Unit, openCloud: () -> Unit, note: (String) -> Unit) {
    val c = LocalContext.current.container
    val a by c.settings.cloud.collectAsStateWithLifecycle(null)
    val state by c.cloud.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope(); val snackbar = LocalSnackbar.current; val res = LocalResources.current
    var info by remember { mutableStateOf<AiInfo?>(null) }
    var failed by remember { mutableIntStateOf(0) }
    var code by remember { mutableStateOf<AiCode?>(null) }
    var left by remember { mutableIntStateOf(0) }
    var folders by remember { mutableStateOf<AiConnection?>(null) }
    var undo by remember { mutableStateOf<AiAction?>(null) }
    var clear by remember { mutableStateOf(false) }
    val api = remember(a?.url, a?.token) { a?.let { c.cloud.api(it) } }
    suspend fun load() { if (api != null) try { val i = api.ai(); if (code != null && i.grants.size > (info?.grants?.size ?: 0)) code = null; info = i; failed = 0 } catch (e: IOException) { failed = cloudError(e) } }
    fun act(f: suspend (CloudApi) -> Unit) = scope.launch { try { f(api!!); load() } catch (e: IOException) { snackbar.showSnackbar(res.getString(if ((e as? CloudException)?.code in setOf("gone", "missing")) R.string.undo_failed else cloudError(e))) } }
    LaunchedEffect(api, a?.lastSync, state.report.asks) { load() }
    LaunchedEffect(code) { left = code?.seconds ?: 0; while (left > 0) { delay(1_000); left--; if (left % 3 == 0) load() }; code = null }

    ScrollPage(stringResource(R.string.ai_title), back) {
        Column(Modifier.padding(vertical = 12.dp), Arrangement.spacedBy(14.dp)) {
            Body(stringResource(R.string.ai_intro), color = MaterialTheme.colorScheme.onSurface)
            val i = info; val account = a
            if (account == null) { Body(stringResource(R.string.ai_needs_cloud)); Button(openCloud, Modifier.fillMaxWidth()) { Text(stringResource(R.string.cloud_title)) }; return@Column }
            if (failed != 0) Body(stringResource(failed), color = MaterialTheme.colorScheme.error)
            if (i == null) { if (failed == 0) LinearProgressIndicator(Modifier.fillMaxWidth()); return@Column }
            i.held.forEach { h -> Request(h) { allow, free -> act { val r = it.decide(h.id, allow, free); c.cloud.syncSoon(); if (allow && !r.done) scope.launch { snackbar.showSnackbar(res.getString(R.string.ai_not_done)) } } } }
            Group { SwitchRow(stringResource(R.string.ai_on), i.on, R.drawable.ic_spark, stringResource(if (i.on) R.string.ai_on_body else R.string.ai_off_body)) { v -> act { it.setAi(v) } } }
            if (i.on) {
                SectionTitle(stringResource(R.string.ai_connect))
                Body(stringResource(R.string.ai_steps))
                Group { SelectionContainer { Text("${account.url}/mcp", Modifier.padding(16.dp, 12.dp), style = MaterialTheme.typography.bodyLarge) } }
                val now = code
                if (now == null) Button({ act { code = it.aiCode() } }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.ai_code)) }
                else Group { Column(Modifier.fillMaxWidth().padding(16.dp).semantics { liveRegion = LiveRegionMode.Polite }, horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(now.code.chunked(4).joinToString(" "), style = MaterialTheme.typography.headlineMedium)
                    Body(stringResource(R.string.ai_code_left, left / 60, left % 60))
                } }
            }
            SectionTitle(stringResource(R.string.ai_connections))
            if (i.grants.isEmpty()) Body(stringResource(R.string.ai_none))
            i.grants.forEach { g -> Group {
                SettingRow(g.client, body = stringResource(R.string.cloud_seen, longDate(maxOf(g.seen, g.created))))
                SwitchRow(stringResource(R.string.ai_write), g.write, body = stringResource(if (g.write) R.string.ai_write_on else R.string.ai_write_off)) { v -> act { it.allow(g.id, v, g.folders) } }
                SettingRow(stringResource(R.string.ai_folders), body = g.folders?.let { pluralStringResource(R.plurals.ai_some_folders, it.size, it.size) } ?: stringResource(R.string.ai_all_folders)) { folders = g }
                SettingRow(stringResource(R.string.ai_disconnect), danger = true) { act { it.revoke(g.id) } }
            } }
            Body(stringResource(R.string.ai_never))
            SectionTitle(stringResource(R.string.activity))
            if (i.log.isEmpty()) Body(stringResource(R.string.activity_empty))
            else {
                Group { i.log.forEach { l -> Entry(l, l.note?.let { n -> { note(n) } }) { undo = l } } }
                OutlinedButton({ clear = true }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.ai_clear)) }
            }
        }
    }
    undo?.let { l -> ConfirmDialog(stringResource(R.string.undo), stringResource(R.string.ai_undo_body, toolLabel(l.tool)), stringResource(R.string.undo), false, { undo = null }) { act { val n = it.undo(l.id); c.cloud.syncSoon(); if (n > 0) scope.launch { snackbar.showSnackbar(res.getString(R.string.ai_undo_copy)) } } } }
    if (clear) ConfirmDialog(stringResource(R.string.ai_clear), stringResource(R.string.ai_clear_body), stringResource(R.string.ai_clear), true, { clear = false }) { act { it.clearLog() } }
    folders?.let { g -> FolderAccess(g, { folders = null }) { l -> act { it.allow(g.id, g.write, l) } } }
}

/** One thing ChatGPT or Claude did. */
@Composable
private fun Entry(l: AiAction, open: (() -> Unit)?, undo: (() -> Unit)?) {
    val status = when { !l.ok -> stringResource(R.string.activity_denied); l.undone -> stringResource(R.string.undone); else -> null }
    SettingRow(toolLabel(l.tool), body = listOfNotNull(l.summary.ifBlank { null }, "${l.client} · ${longDate(l.at)}", status).joinToString("\n"), trailing = if (undo != null && l.undoable && !l.undone) { { TextButton(undo) { Text(stringResource(R.string.undo)) } } } else null, onClick = open)
}

/** A change to many notes at once, which happens only after a yes. */
@Composable
private fun Request(h: AiRequest, answer: (allow: Boolean, free: Boolean) -> Unit) = Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.primaryContainer, contentColor = MaterialTheme.colorScheme.onPrimaryContainer) {
    Column(Modifier.padding(16.dp).semantics { liveRegion = LiveRegionMode.Polite }, Arrangement.spacedBy(8.dp)) {
        Text(pluralStringResource(R.plurals.ai_wants, h.count, h.client, h.count), style = MaterialTheme.typography.titleMedium)
        Text(listOf(stringResource(when (h.tool) { "move_notes" -> R.string.move; "trash_notes" -> R.string.move_to_trash; "archive_notes" -> R.string.archive; "change_tags" -> R.string.tags; else -> R.string.edit }), h.summary).filter { it.isNotBlank() }.joinToString(": "), maxLines = 8, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
            OutlinedButton({ answer(false, false) }, Modifier.weight(1f), colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onPrimaryContainer), border = BorderStroke(1.dp, MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.5f))) { Text(stringResource(R.string.ai_refuse)) }
            Button({ answer(true, false) }, Modifier.weight(1f)) { Text(stringResource(R.string.ai_allow)) }
        }
        TextButton({ answer(true, true) }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.ai_allow_ten)) }
    }
}

/** What ChatGPT and Claude read or changed in this note. */
@Composable
fun NoteHistory(noteId: String, close: () -> Unit) = Sheet(close) {
    val c = LocalContext.current.container
    var log by remember { mutableStateOf<List<AiAction>?>(null) }; var failed by remember { mutableIntStateOf(0) }
    LaunchedEffect(noteId) { try { log = c.settings.cloudNow()?.let { c.cloud.api(it).history(noteId) }.orEmpty() } catch (e: IOException) { failed = cloudError(e) } }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 4.dp, end = 4.dp, bottom = 24.dp)) {
        Text(stringResource(R.string.ai_title), Modifier.padding(16.dp, 4.dp).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
        val l = log
        if (failed != 0) Body(stringResource(failed), Modifier.padding(16.dp, 8.dp), MaterialTheme.colorScheme.error)
        else if (l == null) LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp))
        else if (l.isEmpty()) Body(stringResource(R.string.ai_note_none), Modifier.padding(16.dp, 8.dp))
        else l.forEach { Entry(it, null, null) }
    }
}

@Composable
private fun FolderAccess(g: AiConnection, dismiss: () -> Unit, save: (List<String>?) -> Unit) {
    val c = LocalContext.current.container
    val tree by c.folders.tree.collectAsStateWithLifecycle(FolderTree(emptyList()))
    FoldersDialog(stringResource(R.string.ai_folders), stringResource(R.string.ai_all_folders), stringResource(R.string.ai_choose_folders), stringResource(R.string.ai_folders_body), tree, g.folders?.toSet(), false, { !it.aiHidden }, dismiss) { save(it?.toList()) }
}

@Composable
private fun toolLabel(t: String): String = stringResource(when (t) {
    "search_notes" -> R.string.tool_search_notes; "list_folders" -> R.string.tool_list_folders; "list_tags" -> R.string.tool_list_tags; "list_notes" -> R.string.tool_list_notes
    "read_note" -> R.string.tool_read_note; "read_folder" -> R.string.tool_read_folder; "find_similar_notes" -> R.string.tool_similar; "create_note" -> R.string.tool_create_note
    "read_attachment" -> R.string.tool_read_file; "list_tasks" -> R.string.tool_tasks; "append_to_note" -> R.string.tool_append_to_note; "replace_in_note", "edit_note" -> R.string.tool_edit_note; "update_checklist" -> R.string.tool_checklist; "change_tags" -> R.string.tool_tags
    "move_notes" -> R.string.tool_move_notes; "pin_note" -> R.string.tool_pin_note; "archive_notes" -> R.string.tool_archive; "create_folder" -> R.string.tool_create_folder
    "update_folder" -> R.string.tool_update_folder; "trash_notes" -> R.string.tool_trash_notes; else -> R.string.tool_other
})
