package app.mynotes.ui.settings

import android.app.LocaleManager
import android.os.LocaleList
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.mynotes.BuildConfig
import app.mynotes.R
import app.mynotes.ai.label
import app.mynotes.container
import app.mynotes.data.AiSettings
import app.mynotes.data.AppSettings
import app.mynotes.data.SettingsStore
import app.mynotes.data.SortOrder
import app.mynotes.data.ThemeMode
import app.mynotes.data.ViewMode
import app.mynotes.security.Fingerprint
import app.mynotes.security.VaultState
import app.mynotes.ui.common.Body
import app.mynotes.ui.common.ChoiceDialog
import app.mynotes.ui.common.Group
import app.mynotes.ui.common.LocalSnackbar
import app.mynotes.ui.common.ScrollPage
import app.mynotes.ui.common.SectionTitle
import app.mynotes.ui.common.SettingRow
import app.mynotes.ui.common.SwitchRow
import app.mynotes.ui.common.activity
import app.mynotes.ui.common.fileSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(back: () -> Unit, go: (String) -> Unit) {
    val context = LocalContext.current
    val c = context.container
    val s by c.settings.settings.collectAsStateWithLifecycle(AppSettings())
    val ai by c.settings.ai.collectAsStateWithLifecycle(AiSettings())
    val vault by c.vault.state.collectAsStateWithLifecycle()
    val link by c.relay.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val snackbar = LocalSnackbar.current
    val res = LocalResources.current
    var dialog by remember { mutableStateOf<String?>(null) }
    val locales = remember { context.getSystemService(LocaleManager::class.java) }
    val language = locales.applicationLocales.let { if (it.isEmpty) "" else it[0].language }

    val themes = listOf(ThemeMode.SYSTEM to stringResource(R.string.theme_system), ThemeMode.LIGHT to stringResource(R.string.theme_light), ThemeMode.DARK to stringResource(R.string.theme_dark))
    // Every language is shown in its own script, so it can be found again after a wrong choice.
    val languages = listOf("" to stringResource(R.string.language_system), "en" to "English", "km" to "ខ្មែរ")
    val sorts = listOf(SortOrder.EDITED to stringResource(R.string.sort_edited), SortOrder.CREATED to stringResource(R.string.sort_created), SortOrder.TITLE to stringResource(R.string.sort_title))
    val views = listOf(ViewMode.LIST to stringResource(R.string.list), ViewMode.GRID to stringResource(R.string.grid))
    val delays = listOf(0L to stringResource(R.string.lock_now), 30_000L to stringResource(R.string.lock_30s), 60_000L to stringResource(R.string.lock_1m), 300_000L to stringResource(R.string.lock_5m))

    ScrollPage(stringResource(R.string.settings), back) {
        SectionTitle(stringResource(R.string.appearance))
        Group {
            SettingRow(stringResource(R.string.theme), R.drawable.ic_theme, themes.first { it.first == s.theme }.second) { dialog = "theme" }
            SettingRow(stringResource(R.string.language), R.drawable.ic_globe, languages.firstOrNull { it.first == language }?.second ?: language) { dialog = "language" }
            SettingRow(stringResource(R.string.font_size), R.drawable.ic_text, "${(s.fontScale * 100).roundToInt()}%") { dialog = "font" }
        }
        SectionTitle(stringResource(R.string.notes_section))
        Group {
            SettingRow(stringResource(R.string.default_sort), R.drawable.ic_sort, sorts.first { it.first == s.sort }.second) { dialog = "sort" }
            SettingRow(stringResource(R.string.default_view), R.drawable.ic_grid, views.first { it.first == s.view }.second) { dialog = "view" }
            SettingRow(stringResource(R.string.trash), R.drawable.ic_trash) { go("trash") }
        }
        SectionTitle(stringResource(R.string.security))
        Group {
            SwitchRow(stringResource(R.string.app_lock), s.appLock, R.drawable.ic_finger, stringResource(R.string.app_lock_body)) { on ->
                val a = context.activity() ?: return@SwitchRow
                scope.launch {
                    if (!Fingerprint.lockAvailable(a)) { if (on) snackbar.showSnackbar(res.getString(R.string.app_lock_none)) else c.settings.setAppLock(false) }
                    // Confirm in both directions: nobody else may switch it off, and it must work before it is on.
                    else if (Fingerprint.confirm(a, res.getString(R.string.app_lock))) c.settings.setAppLock(on)
                }
            }
            SettingRow(stringResource(R.string.private_notes), R.drawable.ic_lock, stringResource(when (vault) { VaultState.NOT_SET_UP -> R.string.private_none; VaultState.LOCKED -> R.string.private_locked; VaultState.UNLOCKED -> R.string.private_unlocked })) { go("private") }
            SettingRow(stringResource(R.string.lock_after), R.drawable.ic_clock, delays.firstOrNull { it.first == s.lockAfterMs }?.second) { dialog = "delay" }
        }
        SectionTitle(stringResource(R.string.data))
        Group {
            SettingRow(stringResource(R.string.backup), R.drawable.ic_upload, if (s.lastBackupAt == 0L) stringResource(R.string.backup_never) else stringResource(R.string.backup_last, app.mynotes.ui.common.longDate(s.lastBackupAt))) { go("backup") }
            SettingRow(stringResource(R.string.import_title), R.drawable.ic_download, "Vivo Notes, ${stringResource(R.string.import_files_body)}") { go("import") }
            Storage()
        }
        SectionTitle("Claude")
        Group { SettingRow(stringResource(R.string.claude_title), R.drawable.ic_spark, stringResource(if (!ai.enabled) R.string.link_off else link.label())) { go("claude") } }
        SectionTitle(stringResource(R.string.about))
        Group {
            SettingRow(stringResource(R.string.privacy), R.drawable.ic_shield) { go("privacy") }
            SettingRow(stringResource(R.string.version), R.drawable.ic_info, "MyNotes ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})\n${stringResource(R.string.font_credit)}")
        }
        Text("", Modifier.padding(16.dp))
    }

    val close = { dialog = null }
    when (dialog) {
        "theme" -> ChoiceDialog(stringResource(R.string.theme), themes, s.theme, close) { scope.launch { c.settings.setTheme(it) } }
        "language" -> ChoiceDialog(stringResource(R.string.language), languages, language, close) { locales.applicationLocales = if (it.isEmpty()) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(it) }
        "sort" -> ChoiceDialog(stringResource(R.string.default_sort), sorts, s.sort, close) { scope.launch { c.settings.setSort(it) } }
        "view" -> ChoiceDialog(stringResource(R.string.default_view), views, s.view, close) { scope.launch { c.settings.setView(it) } }
        "delay" -> ChoiceDialog(stringResource(R.string.lock_after), delays, s.lockAfterMs, close) { scope.launch { c.settings.setLockAfter(it) } }
        "font" -> FontDialog(s.fontScale, close) { scope.launch { c.settings.setFontScale(it) } }
    }
}

@Composable
private fun FontDialog(current: Float, dismiss: () -> Unit, save: (Float) -> Unit) {
    var v by remember { mutableFloatStateOf(current) }
    val label = stringResource(R.string.font_size)
    AlertDialog(
        dismiss, title = { Text(label) }, confirmButton = { TextButton({ save(v); dismiss() }) { Text(stringResource(R.string.save)) } }, dismissButton = { TextButton(dismiss) { Text(stringResource(R.string.cancel)) } },
        text = {
            Column {
                // The dialog already uses the saved size, so only the difference is applied to the sample.
                Text(stringResource(R.string.font_sample), fontSize = (18 * v / current).sp, lineHeight = (30 * v / current).sp)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Slider(v, { v = (it * 20).roundToInt() / 20f }, Modifier.weight(1f).semantics { contentDescription = label }, valueRange = SettingsStore.MIN_FONT..SettingsStore.MAX_FONT, steps = 15)
                    Text("${(v * 100).roundToInt()}%", Modifier.padding(start = 12.dp), style = MaterialTheme.typography.labelLarge)
                }
            }
        },
    )
}

@Composable
private fun Storage() {
    val c = LocalContext.current.container
    val sizes by produceState(Triple(0L, 0L, 0L)) {
        value = withContext(Dispatchers.IO) { Triple(c.app.getDatabasePath("mynotes.db").parentFile?.listFiles()?.filter { it.name.startsWith("mynotes.db") }?.sumOf { it.length() } ?: 0L, c.files.usedBytes(), c.app.filesDir.usableSpace) }
    }
    SettingRow(stringResource(R.string.storage), R.drawable.ic_storage, "${stringResource(R.string.storage_notes)}: ${fileSize(sizes.first)}\n${stringResource(R.string.storage_files)}: ${fileSize(sizes.second)}\n${stringResource(R.string.storage_free)}: ${fileSize(sizes.third)}")
}

@Composable
fun PrivacyScreen(back: () -> Unit) = ScrollPage(stringResource(R.string.privacy), back) { Body(stringResource(R.string.privacy_text), Modifier.padding(vertical = 12.dp), MaterialTheme.colorScheme.onSurface) }
