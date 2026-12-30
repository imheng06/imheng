package app.mynotes.ui.settings

import android.Manifest
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.PersistableBundle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.mynotes.BuildConfig
import app.mynotes.R
import app.mynotes.ai.ClaudeLinkService
import app.mynotes.ai.LinkState
import app.mynotes.ai.RelayClient
import app.mynotes.ai.label
import app.mynotes.container
import app.mynotes.data.AiSettings
import app.mynotes.ui.common.Body
import app.mynotes.ui.common.EmptyState
import app.mynotes.ui.common.Group
import app.mynotes.ui.common.LocalSnackbar
import app.mynotes.ui.common.Page
import app.mynotes.ui.common.ScrollPage
import app.mynotes.ui.common.SectionTitle
import app.mynotes.ui.common.SettingRow
import app.mynotes.ui.common.SwitchRow
import app.mynotes.ui.common.longDate
import app.mynotes.ui.common.shortDate
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun ClaudeScreen(back: () -> Unit, log: () -> Unit) {
    val context = LocalContext.current
    val c = context.container
    val ai by c.settings.ai.collectAsStateWithLifecycle(AiSettings())
    val link by c.relay.state.collectAsStateWithLifecycle()
    val pairing by c.relay.pairing.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val snackbar = LocalSnackbar.current
    val res = LocalResources.current
    // The connection also works without the notification permission; the notification is then only hidden.
    val notify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    val grants = remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(ai.grants.size) { val old = grants.value; if (old != null && ai.grants.size > old) snackbar.showSnackbar(res.getString(R.string.claude_connected)); if (ai.configured) grants.value = ai.grants.size }

    fun copy(text: String, secret: Boolean = false) {
        val clip = ClipData.newPlainText("MyNotes", text)
        if (secret) clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
    }

    ScrollPage(stringResource(R.string.claude_title), back) {
        Body(stringResource(R.string.claude_intro), Modifier.padding(vertical = 12.dp))
        if (!ai.configured) { Setup { u, k -> scope.launch { c.settings.setRelay(u, k) } }; return@ScrollPage }
        Group {
            SwitchRow(stringResource(R.string.claude_title), ai.enabled, R.drawable.ic_spark, stringResource(if (ai.enabled) link.label() else R.string.claude_off_body)) { on ->
                scope.launch {
                    c.settings.setAi(on)
                    if (on) { notify.launch(Manifest.permission.POST_NOTIFICATIONS); ClaudeLinkService.start(context.applicationContext) } else c.relay.cancelPairing()
                }
            }
            SwitchRow(stringResource(R.string.claude_read), ai.canRead, R.drawable.ic_eye, stringResource(R.string.claude_read_body), ai.enabled) { scope.launch { c.settings.setAiRead(it) } }
            SwitchRow(stringResource(R.string.claude_write), ai.canWrite, R.drawable.ic_edit, stringResource(R.string.claude_write_body), ai.enabled) { scope.launch { c.settings.setAiWrite(it) } }
        }
        if (ai.enabled) {
            SectionTitle(stringResource(R.string.claude_connect))
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val address = ai.relayUrl + "/mcp"
                Body(stringResource(R.string.claude_connect_steps), color = MaterialTheme.colorScheme.onSurface)
                Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        SelectionContainer(Modifier.weight(1f)) { Text(address, Modifier.padding(vertical = 10.dp), style = MaterialTheme.typography.bodyMedium) }
                        TextButton({ copy(address) }) { Text(stringResource(R.string.copy)) }
                    }
                }
                Body(stringResource(R.string.claude_connect_code), color = MaterialTheme.colorScheme.onSurface)
                val p = pairing
                LaunchedEffect(p?.code) { if (p != null) { delay((p.expiresAt - System.currentTimeMillis()).coerceAtLeast(0)); c.relay.cancelPairing() } }
                if (p != null) Text(p.code.chunked(4).joinToString(" "), Modifier.fillMaxWidth(), MaterialTheme.colorScheme.primary, textAlign = androidx.compose.ui.text.style.TextAlign.Center, style = MaterialTheme.typography.headlineLarge)
                Button({ c.relay.startPairing() }, Modifier.fillMaxWidth(), enabled = link == LinkState.ONLINE) { Text(stringResource(R.string.claude_code_new)) }
                if (link != LinkState.ONLINE) Body(stringResource(link.label()))
                Body(stringResource(R.string.claude_battery))
            }
        }
        SectionTitle(stringResource(R.string.claude_connections))
        if (ai.grants.isEmpty()) Body(stringResource(R.string.claude_none))
        else Group {
            ai.grants.forEach { g -> SettingRow(g.client, R.drawable.ic_spark, stringResource(R.string.claude_since, longDate(g.createdAt)), trailing = { TextButton({ scope.launch { c.settings.removeGrant(g.id) } }) { Text(stringResource(R.string.revoke), color = MaterialTheme.colorScheme.error) } }) }
            if (ai.grants.size > 1) SettingRow(stringResource(R.string.revoke_all), danger = true) { scope.launch { c.settings.clearGrants() } }
        }
        SectionTitle(stringResource(R.string.activity))
        Group {
            SettingRow(stringResource(R.string.activity), R.drawable.ic_history, stringResource(R.string.activity_body), onClick = log)
            SettingRow(stringResource(R.string.claude_forget), R.drawable.ic_trash, danger = true) { scope.launch { c.settings.clearRelay() } }
        }
        Text("", Modifier.padding(12.dp))
    }
}

@Composable
private fun Setup(save: (String, String) -> Unit) {
    val context = LocalContext.current
    var text by remember { mutableStateOf("") }
    var bad by remember { mutableStateOf(false) }
    SectionTitle(stringResource(R.string.claude_setup))
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Body(stringResource(R.string.claude_setup_body))
        OutlinedTextField(text, { text = it; bad = false }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.claude_setup)) }, singleLine = true, isError = bad, supportingText = if (bad) ({ Text(stringResource(R.string.claude_setup_bad)) }) else null, visualTransformation = PasswordVisualTransformation())
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton({ text = context.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty().trim(); bad = false }, Modifier.weight(1f)) { Text(stringResource(R.string.claude_paste)) }
            // Plain http is accepted in debug builds only, for tests against a relay on the same computer.
            Button({ RelayClient.parseConnection(text, BuildConfig.DEBUG)?.let { save(it.first, it.second) } ?: run { bad = true } }, Modifier.weight(1f), enabled = text.isNotBlank()) { Text(stringResource(R.string.save)) }
        }
    }
}

@Composable
fun ActivityLogScreen(back: () -> Unit, openNote: (String) -> Unit) {
    val c = LocalContext.current.container
    val log by c.db.misc().observeLog().collectAsStateWithLifecycle(null)
    val scope = rememberCoroutineScope()
    val snackbar = LocalSnackbar.current
    val res = LocalResources.current
    val l = log
    Page(stringResource(R.string.activity), back, { if (!l.isNullOrEmpty()) TextButton({ scope.launch { c.db.misc().clearLog() } }) { Text(stringResource(R.string.clear)) } }) { pad ->
        if (l == null) return@Page
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, pad.calculateTopPadding(), 16.dp, pad.calculateBottomPadding() + 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (l.isEmpty()) item { EmptyState(R.drawable.ic_history, stringResource(R.string.activity_empty), modifier = Modifier.padding(top = 48.dp)) }
            items(l, { it.id }) { e ->
                Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerLow) {
                    val label = toolLabels[e.tool]?.let { stringResource(it) } ?: e.tool
                    SettingRow(
                        if (e.ok) label else stringResource(R.string.activity_denied) + ": " + label, null,
                        listOf(e.summary, shortDate(e.at) + " · " + e.client + if (e.undone) " · " + stringResource(R.string.undone) else "").filter { it.isNotBlank() }.joinToString("\n"), danger = !e.ok,
                        trailing = if (e.undo != null && !e.undone) ({ TextButton({ scope.launch { if (!c.aiTools.undo(e.id)) snackbar.showSnackbar(res.getString(R.string.undo_failed)) } }) { Text(stringResource(R.string.undo)) } }) else null,
                        onClick = e.noteId?.let { id -> { openNote(id) } },
                    )
                }
            }
        }
    }
}

private val toolLabels = mapOf(
    "list_folders" to R.string.tool_list_folders, "list_notes" to R.string.tool_list_notes, "search_notes" to R.string.tool_search_notes, "read_note" to R.string.tool_read_note,
    "create_folder" to R.string.tool_create_folder, "update_folder" to R.string.tool_update_folder, "create_note" to R.string.tool_create_note, "append_to_note" to R.string.tool_append_to_note,
    "edit_note" to R.string.tool_edit_note, "move_notes" to R.string.tool_move_notes, "pin_note" to R.string.tool_pin_note, "trash_notes" to R.string.tool_trash_notes,
)
