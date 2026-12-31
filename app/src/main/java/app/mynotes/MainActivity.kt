package app.mynotes

import app.mynotes.ui.money.rememberEntryForm
import app.mynotes.ui.money.InEnglish
import app.mynotes.ui.money.MoneyViewModel
import app.mynotes.ui.money.MoneyEntryScreen
import app.mynotes.ui.money.MoneySetupScreen
import app.mynotes.ui.money.MoneyScreen
import app.mynotes.ui.ask.AskViewModel
import app.mynotes.ui.ask.AskScreen
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.compose.currentBackStackEntryAsState
import app.mynotes.ui.common.AppIcon
import app.mynotes.ui.home.FoldersScreen
import app.mynotes.ui.home.TodoScreen
import app.mynotes.ui.home.TodoViewModel
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import app.mynotes.domain.FileKind
import app.mynotes.importer.ImportScreen
import app.mynotes.importer.ImportViewModel
import app.mynotes.ui.AppFrame
import app.mynotes.ui.camera.CameraScreen
import app.mynotes.ui.camera.CameraUse
import app.mynotes.ui.editor.EditorNav
import app.mynotes.ui.editor.EditorScreen
import app.mynotes.ui.editor.EditorViewModel
import app.mynotes.ui.home.FilesScreen
import app.mynotes.ui.home.HomeNav
import app.mynotes.ui.home.NotesScreen
import app.mynotes.ui.home.NotesViewModel
import app.mynotes.ui.home.Place
import app.mynotes.ui.home.SmartFolderScreen
import app.mynotes.ui.ink.InkScreen
import app.mynotes.ui.ink.InkViewModel
import app.mynotes.ui.search.SearchScreen
import app.mynotes.ui.search.SearchViewModel
import app.mynotes.ui.settings.AiScreen
import app.mynotes.ui.settings.BackupScreen
import app.mynotes.ui.settings.BackupViewModel
import app.mynotes.ui.settings.CloudScreen
import app.mynotes.ui.settings.PrivacyScreen
import app.mynotes.ui.settings.PrivateScreen
import app.mynotes.ui.settings.SettingsScreen
import app.mynotes.ui.settings.StorageScreen
import app.mynotes.ui.trash.TrashScreen
import app.mynotes.ui.viewer.ViewerScreen
import java.util.UUID

class MainActivity : ComponentActivity() {
    private var target by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) read(intent)
        setContent { AppFrame { Navigation(target) { target = null } } }
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); read(intent) }

    private fun read(i: Intent) {
        val note = i.getStringExtra(EXTRA_NOTE)?.takeIf { id -> runCatching { UUID.fromString(id) }.isSuccess }
        val open = i.getStringExtra(EXTRA_OPEN)
        target = when {
            open == "new" -> "note/${UUID.randomUUID()}?new=true"
            note != null -> "note/$note"
            // Widget and shortcuts: a new note that starts with this.
            open in setOf("checklist", "audio", "scan", "camera", "dictate", "picture", "drawing") -> "note/${UUID.randomUUID()}?new=true&start=$open"
            else -> null
        }
    }

    companion object { const val EXTRA_NOTE = "note"; const val EXTRA_OPEN = "open" }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun Navigation(target: String?, consumed: () -> Unit) {
    val nav = rememberNavController()
    val c = LocalContext.current.container

    val back: () -> Unit = { nav.navigateUp() }
    fun go(route: String) = nav.navigate(route) { launchSingleTop = true }
    // From one note to another both screens are the same destination, so only the id tells a second tap from a new note.
    fun goNote(id: String, rest: String = "") { val e = nav.currentBackStackEntry; if (e?.destination?.route?.startsWith("note/") != true || e.arguments?.getString("id") != id) nav.navigate("note/$id$rest") }
    LaunchedEffect(target) { if (target != null) { goNote(target.removePrefix("note/").substringBefore('?'), target.dropWhile { it != '?' }); consumed() } }
    val note = { id: String -> goNote(id) }
    val new = { folder: String?, start: String? -> if (start == "money") go("money/entry/new") else go("note/${UUID.randomUUID()}?new=true" + (folder?.let { "&folder=$it" } ?: "") + (start?.let { "&start=$it" } ?: "")) }
    val folder = { id: String -> nav.navigate("folder/$id") }

    val at by nav.currentBackStackEntryAsState()
    val bar = at?.destination?.route in Tab.entries.map { it.route } && !WindowInsets.isImeVisible
    Column(Modifier.fillMaxSize()) { Box(Modifier.weight(1f).then(if (bar) Modifier.consumeWindowInsets(WindowInsets.navigationBars) else Modifier)) { NavHost(
        nav, "home",
        enterTransition = { slideInHorizontally(tween(220)) { it / 8 } + fadeIn(tween(180)) }, exitTransition = { fadeOut(tween(120)) },
        popEnterTransition = { fadeIn(tween(180)) }, popExitTransition = { slideOutHorizontally(tween(200)) { it / 8 } + fadeOut(tween(140)) },
    ) {
        @Composable fun list(p: Place) { val smart = (p as? Place.Folder)?.id; NotesScreen(viewModel { NotesViewModel(c, p) }, HomeNav(note, { new(smart, it) }, folder, ::go, back)) }
        composable("home") { list(Place.Home) }
        composable("folder/{id}") { e -> list(Place.Folder(e.arguments!!.getString("id")!!)) }
        composable("tag/{name}") { e -> list(Place.Tag(e.arguments!!.getString("name")!!)) }
        composable("storage") { StorageScreen(back, ::go) }
        composable("tagged") { list(Place.Tagged) }
        composable("loose") { list(Place.Loose) }
        composable("locked") { list(Place.Private) }
        composable("folders") { FoldersScreen(viewModel { NotesViewModel(c, Place.Home) }, folder, ::go) { new(null, it) } }
        composable("todo") { TodoScreen(viewModel { TodoViewModel(c) }, note) }
        composable("viewed") { list(Place.Viewed) }
        composable("archive") { list(Place.Archive) }
        composable("files?large={large}") { FilesScreen(back, it.arguments?.getString("large") == "true", { a -> if (a.kind == FileKind.AUDIO) note(a.noteId) else go(if (a.kind == FileKind.DRAWING) "ink/${a.id}" else "file/${a.id}") }, note) }
        composable("smart/{id}") { e -> SmartFolderScreen(e.arguments!!.getString("id")!!.takeIf { it != "new" }, back) }
        composable("note/{id}?new={new}&folder={folder}&start={start}") { e ->
            // A page exists already when it opens, and it stays even if nothing is written in it.
            val a = e.arguments!!; val isNew = a.getString("new") != null
            EditorScreen(viewModel { EditorViewModel(c, a.getString("id")!!, a.getString("folder"), a.getString("new") == "true") }, isNew, EditorNav(back, { go("file/$it") }, note, { id -> goNote(id, "?new=page") }, { go("tag/${Uri.encode(it)}") }, { go("camera/$it/PHOTO") }, { go("camera/$it/SCAN") }, { go("camera/$it/TEXT") }, { go("camera/$it/NOTE") }, { go("ink/$it") }), a.getString("start"))
        }
        composable("file/{id}") { e -> ViewerScreen(e.arguments!!.getString("id")!!, back) { go("ink/$it") } }
        composable("ink/{id}") { e -> InkScreen(viewModel { InkViewModel(c, e.arguments!!.getString("id")!!) }, back) }
        composable("camera/{note}/{use}") { e -> val use = CameraUse.valueOf(e.arguments!!.getString("use")!!); val note = e.arguments!!.getString("note")!!
            if (use == CameraUse.RECEIPT) InEnglish { CameraScreen(note, use, back) } else CameraScreen(note, use, back) }
        composable("search") { SearchScreen(viewModel { SearchViewModel(c, createSavedStateHandle()) }, back, note, folder) { go("ask?q=${Uri.encode(it)}") } }
        composable("ask?q={q}") { e -> AskScreen(viewModel { AskViewModel(c, e.arguments?.getString("q")) }, back, note, ::go) }
        composable("money") { val vm = viewModel { MoneyViewModel(c) }; InEnglish { MoneyScreen(vm, back, ::go) } }
        composable("money/setup") { val vm = viewModel { MoneyViewModel(c) }; InEnglish { MoneySetupScreen(vm, back, ::go) } }
        composable("money/entry/{id}?day={day}") { e -> val form = rememberEntryForm(); InEnglish { MoneyEntryScreen(e.arguments!!.getString("id")!!, e.arguments!!.getString("day")?.toIntOrNull(), form, back, { go("camera/money/${CameraUse.RECEIPT}") }) { go("money/setup") } } }
        composable("trash") { TrashScreen(back) }
        composable("settings") { SettingsScreen(null, ::go) }
        composable("private") { PrivateScreen(back) }
        composable("backup") { BackupScreen(viewModel { BackupViewModel(c) }, back) }
        composable("import") { ImportScreen(viewModel { ImportViewModel(c) }, false, back) { id -> back(); note(id) } }
        composable("cloud") { CloudScreen(back) }
        composable("ai") { AiScreen(back, { go("cloud") }, note) }
        composable("privacy") { PrivacyScreen(back) }
    } }
    if (bar) NavigationBar(containerColor = MaterialTheme.colorScheme.background, tonalElevation = 0.dp) {
        Tab.entries.forEach { t ->
            NavigationBarItem(at?.destination?.route == t.route, { nav.navigate(t.route) { popUpTo("home") { saveState = true }; launchSingleTop = true; restoreState = true } }, { AppIcon(t.icon, null, tint = LocalContentColor.current) }, label = { Text(stringResource(t.label), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                colors = NavigationBarItemDefaults.colors(indicatorColor = MaterialTheme.colorScheme.primaryContainer, selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer, selectedTextColor = MaterialTheme.colorScheme.primary))
        }
    } }
}

private enum class Tab(val route: String, val icon: Int, val label: Int) { NOTES("home", R.drawable.ic_note, R.string.notes_tab), FOLDERS("folders", R.drawable.ic_folder, R.string.folders), TODO("todo", R.drawable.ic_check, R.string.todo), SETTINGS("settings", R.drawable.ic_settings, R.string.settings) }
