package app.mynotes.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.mynotes.R
import app.mynotes.container
import app.mynotes.security.Fingerprint
import app.mynotes.security.Vault
import app.mynotes.security.VaultState
import app.mynotes.ui.common.Body
import app.mynotes.ui.common.Group
import app.mynotes.ui.common.LocalSnackbar
import app.mynotes.ui.common.PasswordField
import app.mynotes.ui.common.ScrollPage
import app.mynotes.ui.common.SettingRow
import app.mynotes.ui.common.SwitchRow
import app.mynotes.ui.common.activity
import kotlinx.coroutines.launch

/** Sets up or opens the vault. With [auto] the fingerprint dialog appears at once if it is enabled. */
@Composable
fun UnlockVaultPanel(auto: Boolean = false, unlocked: () -> Unit = {}) {
    val context = LocalContext.current
    val c = context.container
    val state by c.vault.state.collectAsStateWithLifecycle()
    val bio by c.vault.biometricEnabled.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val res = LocalResources.current
    var pw by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    if (state == VaultState.NOT_SET_UP) { NewPassword(R.string.private_setup, intro = true) { c.vault.create(it); unlocked() }; return }

    suspend fun fingerprint() {
        val a = context.activity() ?: return
        val cipher = c.vault.cipherToUnlock() ?: return
        val ok = Fingerprint.use(a, res.getString(R.string.unlock_private), res.getString(R.string.use_password), cipher) ?: return
        if (c.vault.unlock(ok)) unlocked()
    }
    LaunchedEffect(auto, bio) { if (auto && bio && !c.vault.isUnlocked) fingerprint() }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        PasswordField(pw, stringResource(R.string.password), error) { pw = it; error = null }
        Button({
            busy = true
            scope.launch { if (c.vault.unlock(pw)) unlocked() else error = res.getString(R.string.password_wrong); busy = false }
        }, Modifier.fillMaxWidth(), enabled = pw.isNotEmpty() && !busy) { Text(stringResource(R.string.unlock)) }
        if (bio) OutlinedButton({ scope.launch { fingerprint() } }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.use_fingerprint)) }
    }
}

/** Asks for a new password twice. [intro] adds the warning that it cannot be recovered. */
@Composable
private fun NewPassword(action: Int, intro: Boolean, done: suspend (String) -> Unit) {
    var a by remember { mutableStateOf("") }
    var b by remember { mutableStateOf("") }
    var understood by remember { mutableStateOf(!intro) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (intro) {
            Body(stringResource(R.string.private_intro))
            Surface(color = MaterialTheme.colorScheme.tertiaryContainer, shape = MaterialTheme.shapes.medium) { Text(stringResource(R.string.private_warning), Modifier.padding(14.dp), MaterialTheme.colorScheme.onTertiaryContainer, style = MaterialTheme.typography.bodyMedium) }
        }
        PasswordField(a, stringResource(R.string.password_new), if (a.isNotEmpty() && a.length < Vault.MIN_PASSWORD) stringResource(R.string.password_short) else null) { a = it }
        PasswordField(b, stringResource(R.string.password_repeat), if (b.isNotEmpty() && b != a) stringResource(R.string.password_mismatch) else null) { b = it }
        if (intro) Row(Modifier.fillMaxWidth().toggleable(understood, role = Role.Checkbox) { understood = it }.heightIn(min = 48.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) { Checkbox(understood, null); Text(stringResource(R.string.password_understood), style = MaterialTheme.typography.bodyMedium) }
        Button({ busy = true; scope.launch { done(a); busy = false } }, Modifier.fillMaxWidth(), enabled = !busy && understood && a.length >= Vault.MIN_PASSWORD && a == b) { Text(stringResource(action)) }
    }
}

@Composable
fun PrivateScreen(back: () -> Unit) {
    val context = LocalContext.current
    val c = context.container
    val state by c.vault.state.collectAsStateWithLifecycle()
    val bio by c.vault.biometricEnabled.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val snackbar = LocalSnackbar.current
    val res = LocalResources.current
    var change by remember { mutableStateOf(false) }
    ScrollPage(stringResource(R.string.private_notes), back) {
        if (state != VaultState.UNLOCKED) { Column(Modifier.padding(vertical = 12.dp)) { UnlockVaultPanel(auto = true) }; return@ScrollPage }
        Body(stringResource(R.string.private_how), Modifier.padding(vertical = 12.dp))
        Group {
            SwitchRow(stringResource(R.string.fingerprint_unlock), bio, R.drawable.ic_finger, stringResource(R.string.fingerprint_body)) { on ->
                val a = context.activity() ?: return@SwitchRow
                scope.launch {
                    if (!on) c.vault.disableBiometric()
                    else if (!Fingerprint.available(a)) snackbar.showSnackbar(res.getString(R.string.fingerprint_none))
                    else Fingerprint.use(a, res.getString(R.string.fingerprint_confirm), res.getString(R.string.cancel), c.vault.cipherToEnableBiometric())?.let { c.vault.enableBiometric(it) }
                }
            }
            SettingRow(stringResource(R.string.password_change), R.drawable.ic_edit) { change = !change }
            SettingRow(stringResource(R.string.lock_private), R.drawable.ic_lock) { c.vault.lock() }
        }
        if (change) Column(Modifier.padding(vertical = 16.dp)) {
            NewPassword(R.string.password_change, intro = false) { c.vault.changePassword(it); change = false; scope.launch { snackbar.showSnackbar(res.getString(R.string.password_changed)) } }
        }
        Surface(Modifier.padding(vertical = 16.dp), color = MaterialTheme.colorScheme.tertiaryContainer, shape = MaterialTheme.shapes.medium) { Text(stringResource(R.string.private_warning), Modifier.padding(14.dp), MaterialTheme.colorScheme.onTertiaryContainer, style = MaterialTheme.typography.bodyMedium) }
    }
}
