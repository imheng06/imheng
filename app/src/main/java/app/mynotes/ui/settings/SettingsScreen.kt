package app.mynotes.ui.settings

import android.app.LocaleManager
import android.os.LocaleList
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import app.mynotes.ui.common.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.Arrangement
import app.mynotes.ui.editor.Dot
import app.mynotes.ui.theme.Accents
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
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
import app.mynotes.container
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
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import app.mynotes.quick.AppWidget
import app.mynotes.quick.TodoWidget
import app.mynotes.quick.NotesWidget
import app.mynotes.quick.FolderWidget
import app.mynotes.quick.FoldersWidget
import app.mynotes.ui.common.WidgetHelp
import app.mynotes.ui.common.AppIcon

@Composable
fun SettingsScreen(back: (() -> Unit)?, go: (String) -> Unit) {
    val context = LocalContext.current
    val c = context.container
    val s by c.settings.settings.collectAsStateWithLifecycle(AppSettings())
    val account by c.settings.cloud.collectAsStateWithLifecycle(null)
    val vault by c.vault.state.collectAsStateWithLifecycle()
    val cloud by c.cloud.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val snackbar = LocalSnackbar.current
    val res = LocalResources.current
    var dialog by remember { mutableStateOf<String?>(null) }
    val locales = remember { context.getSystemService(LocaleManager::class.java) }
    val language = locales.applicationLocales.let { if (it.isEmpty) "" else it[0].language }

    val themes = listOf(ThemeMode.SYSTEM to stringResource(R.string.theme_system), ThemeMode.LIGHT to stringResource(R.string.theme_light), ThemeMode.DARK to stringResource(R.string.theme_dark))
    // Every language is shown in its own script, so it can be found again after a wrong choice.
    val languages = listOf("" to stringResource(R.string.language_system), "en" to "English", "km" to "ខ្មែរ")
    val sorts = listOf(SortOrder.EDITED to stringResource(R.string.sort_edited), SortOrder.CREATED to stringResource(R.string.sort_created), SortOrder.TITLE to stringResource(R.string.sort_title), SortOrder.MANUAL to stringResource(R.string.sort_manual))
    val papers = listOf(0 to stringResource(R.string.paper_plain), 1 to stringResource(R.string.paper_lines), 2 to stringResource(R.string.paper_grid))
    val speech = listOf("en" to "English", "km" to "ខ្មែរ")
    val views = listOf(ViewMode.LIST to stringResource(R.string.list), ViewMode.GRID to stringResource(R.string.grid))
    val delays = listOf(0L to stringResource(R.string.lock_now), 30_000L to stringResource(R.string.lock_30s), 60_000L to stringResource(R.string.lock_1m), 300_000L to stringResource(R.string.lock_5m))

    ScrollPage(stringResource(R.string.settings), back) {
        SectionTitle(stringResource(R.string.online_section))
        Group {
            SettingRow(stringResource(R.string.cloud_title), R.drawable.ic_cloud, cloudLine(account, cloud)) { go("cloud") }
            val on = s.assistant && account != null
            SwitchRow(stringResource(R.string.ask_setting), on, R.drawable.ic_spark, stringResource(if (on) R.string.ask_setting_on else R.string.ask_setting_off)) { v -> if (v) dialog = "assistant" else scope.launch { c.settings.setAssistant(false) } }
            SettingRow(stringResource(R.string.ai_title), R.drawable.ic_link, stringResource(R.string.ai_short)) { go("ai") }
        }
        SectionTitle(stringResource(R.string.appearance))
        Group {
            SettingRow(stringResource(R.string.theme), R.drawable.ic_theme, themes.first { it.first == s.theme }.second) { dialog = "theme" }
            SwitchRow(stringResource(R.string.glass), s.glass, R.drawable.ic_drop, stringResource(R.string.glass_body)) { scope.launch { c.settings.setGlass(it) } }
            // Glass is clear, so a colour can only be chosen without it.
            if (!s.glass) Colors(s.accent) { scope.launch { c.settings.setAccent(it) } }
            SwitchRow(stringResource(R.string.black_theme), s.black, null, stringResource(R.string.black_theme_body), enabled = s.theme != ThemeMode.LIGHT && !s.glass) { scope.launch { c.settings.setBlack(it) } }
            SettingRow(stringResource(R.string.language), R.drawable.ic_globe, languages.firstOrNull { it.first == language }?.second ?: language) { dialog = "language" }
            SettingRow(stringResource(R.string.font_size), R.drawable.ic_text, "${(s.fontScale * 100).roundToInt()}%") { dialog = "font" }
            SwitchRow(stringResource(R.string.phone_font), s.phoneFont, null, stringResource(R.string.phone_font_body)) { scope.launch { c.settings.setPhoneFont(it) } }
        }
        var how by remember { mutableStateOf(false) }; if (how) WidgetHelp { how = false }
        SectionTitle(stringResource(R.string.home_screen))
        Group {
            listOf(Triple(R.drawable.ic_check, R.string.todo, R.string.widget_todo_body) to TodoWidget::class.java, Triple(R.drawable.ic_note, R.string.notes_tab, R.string.widget_body) to NotesWidget::class.java,
                Triple(R.drawable.ic_folder, R.string.widget_folder_name, R.string.widget_folder_body) to FolderWidget::class.java, Triple(R.drawable.ic_folder, R.string.folders, R.string.widget_folders_body) to FoldersWidget::class.java).forEach { (t, widget) ->
                SettingRow(stringResource(t.second), t.first, stringResource(t.third), trailing = { AppIcon(R.drawable.ic_widget, stringResource(R.string.add_widget)) }) { if (!AppWidget.place(context, widget)) how = true }
            }
        }
        SectionTitle(stringResource(R.string.notes_section))
        Group {
            SettingRow(stringResource(R.string.default_sort), R.drawable.ic_sort, sorts.first { it.first == s.sort }.second) { dialog = "sort" }
            SettingRow(stringResource(R.string.default_view), R.drawable.ic_grid, views.first { it.first == s.view }.second) { dialog = "view" }
            SwitchRow(stringResource(R.string.simple_list), s.simpleList, null, stringResource(R.string.simple_list_body), enabled = s.view == ViewMode.LIST) { scope.launch { c.settings.setSimpleList(it) } }
            SwitchRow(stringResource(R.string.group_by_date), s.groupByDate, null, enabled = s.sort == SortOrder.EDITED || s.sort == SortOrder.CREATED) { scope.launch { c.settings.setGroupByDate(it) } }
            SettingRow(stringResource(R.string.paper_default), R.drawable.ic_paper, papers.first { it.first == s.paper }.second) { dialog = "paper" }
            SwitchRow(stringResource(R.string.open_editing), s.openEditing, R.drawable.ic_edit, stringResource(R.string.open_editing_body)) { scope.launch { c.settings.setOpenEditing(it) } }
            SwitchRow(stringResource(R.string.sort_ticked_auto), s.sortChecked, R.drawable.ic_check) { scope.launch { c.settings.setSortChecked(it) } }
        }
        SectionTitle(stringResource(R.string.photos_sound))
        Group {
            SwitchRow(stringResource(R.string.shrink_photos), s.shrinkPhotos, R.drawable.ic_image, stringResource(R.string.shrink_photos_body)) { scope.launch { c.settings.setShrinkPhotos(it) } }
            SwitchRow(stringResource(R.string.save_gallery), s.savePhotos, R.drawable.ic_camera, stringResource(R.string.save_gallery_body)) { scope.launch { c.settings.setSavePhotos(it) } }
            SwitchRow(stringResource(R.string.read_pictures), s.readPictures, R.drawable.ic_textscan, stringResource(R.string.read_pictures_body)) { scope.launch { c.settings.setReadPictures(it) } }
            SettingRow(stringResource(R.string.speech_language), R.drawable.ic_mic, speech.first { it.first == s.speech }.second) { dialog = "speech" }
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
            SettingRow(stringResource(R.string.backup), R.drawable.ic_upload, if (s.lastBackupAt == 0L) stringResource(if ((account?.lastSync ?: 0) > 0) R.string.backup_never_cloud else R.string.backup_never) else stringResource(R.string.backup_last, app.mynotes.ui.common.longDate(s.lastBackupAt))) { go("backup") }
            SettingRow(stringResource(R.string.import_title), R.drawable.ic_download, "Vivo Notes, ${stringResource(R.string.import_files_body)}") { go("import") }
            SettingRow(stringResource(R.string.storage), R.drawable.ic_storage) { go("storage") }
            SettingRow(stringResource(R.string.trash), R.drawable.ic_trash) { go("trash") }
        }
        SectionTitle(stringResource(R.string.about))
        Group {
            SettingRow(stringResource(R.string.privacy), R.drawable.ic_shield) { go("privacy") }
            SettingRow(stringResource(R.string.version), R.drawable.ic_info, "${stringResource(R.string.app_name)} ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})\n${stringResource(R.string.font_credit)}")
        }
        Text("", Modifier.padding(16.dp))
    }

    val close = { dialog = null }
    when (dialog) {
        "theme" -> ChoiceDialog(stringResource(R.string.theme), themes, s.theme, close) { scope.launch { c.settings.setTheme(it) } }
        "language" -> ChoiceDialog(stringResource(R.string.language), languages, language, close) { locales.applicationLocales = if (it.isEmpty()) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(it) }
        "sort" -> ChoiceDialog(stringResource(R.string.default_sort), sorts, s.sort, close) { scope.launch { c.settings.setSort(it) } }
        "view" -> ChoiceDialog(stringResource(R.string.default_view), views, s.view, close) { scope.launch { c.settings.setView(it) } }
        "paper" -> ChoiceDialog(stringResource(R.string.paper_default), papers, s.paper, close) { scope.launch { c.settings.setPaper(it) } }
        "speech" -> ChoiceDialog(stringResource(R.string.speech_language), speech, s.speech, close) { scope.launch { c.settings.setSpeech(it) } }
        "delay" -> ChoiceDialog(stringResource(R.string.lock_after), delays, s.lockAfterMs, close) { scope.launch { c.settings.setLockAfter(it) } }
        "assistant" -> app.mynotes.ui.ask.AssistantConsent(close) {}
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

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun Colors(now: Int, pick: (Int) -> Unit) = Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
    Text(stringResource(R.string.accent), style = MaterialTheme.typography.bodyLarge)
    androidx.compose.foundation.layout.FlowRow(Modifier.fillMaxWidth().padding(top = 4.dp), Arrangement.SpaceBetween) { Accents.forEachIndexed { i, a -> Dot(a.dot, i == now, stringResource(a.name)) { pick(i) } } }
}

@Composable
fun PrivacyScreen(back: () -> Unit) = ScrollPage(stringResource(R.string.privacy), back) { Body(stringResource(R.string.privacy_text), Modifier.padding(vertical = 12.dp), MaterialTheme.colorScheme.onSurface) }
