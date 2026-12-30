package app.mynotes

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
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
import app.mynotes.importer.ImportScreen
import app.mynotes.importer.ImportViewModel
import app.mynotes.ui.AppFrame
import app.mynotes.ui.camera.CameraScreen
import app.mynotes.ui.camera.CameraUse
import app.mynotes.ui.editor.EditorNav
import app.mynotes.ui.editor.EditorScreen
import app.mynotes.ui.editor.EditorViewModel
import app.mynotes.ui.home.NotesScreen
import app.mynotes.ui.home.NotesViewModel
import app.mynotes.ui.ink.InkScreen
import app.mynotes.ui.ink.InkViewModel
import app.mynotes.ui.search.SearchScreen
import app.mynotes.ui.search.SearchViewModel
import app.mynotes.ui.settings.ActivityLogScreen
import app.mynotes.ui.settings.BackupScreen
import app.mynotes.ui.settings.BackupViewModel
import app.mynotes.ui.settings.ClaudeScreen
import app.mynotes.ui.settings.PrivacyScreen
import app.mynotes.ui.settings.PrivateScreen
import app.mynotes.ui.settings.SettingsScreen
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
        target = note?.let { "note/$it" } ?: if (i.getStringExtra(EXTRA_OPEN) == "claude") "claude" else null
    }

    companion object { const val EXTRA_NOTE = "note"; const val EXTRA_OPEN = "open" }
}

@Composable
private fun Navigation(target: String?, consumed: () -> Unit) {
    val nav = rememberNavController()
    val c = LocalContext.current.container
    LaunchedEffect(target) { if (target != null) { nav.navigate(target) { launchSingleTop = true }; consumed() } }
    // A connection the user left switched on is resumed when the app is opened.
    LaunchedEffect(Unit) { c.resumeClaude() }

    val back: () -> Unit = { nav.navigateUp() }
    fun go(route: String) = nav.navigate(route) { launchSingleTop = true }
    val note = { id: String -> go("note/$id") }
    val new = { folder: String? -> go("note/${UUID.randomUUID()}?new=true" + (folder?.let { "&folder=$it" } ?: "")) }
    val folder = { id: String -> nav.navigate("folder/$id") }

    NavHost(
        nav, "home",
        enterTransition = { slideInHorizontally(tween(220)) { it / 8 } + fadeIn(tween(180)) }, exitTransition = { fadeOut(tween(120)) },
        popEnterTransition = { fadeIn(tween(180)) }, popExitTransition = { slideOutHorizontally(tween(200)) { it / 8 } + fadeOut(tween(140)) },
    ) {
        composable("home") { NotesScreen(viewModel { NotesViewModel(c, null) }, null, note, { new(null) }, folder, { go("search") }, { go("settings") }, back) }
        composable("folder/{id}") { e -> val id = e.arguments!!.getString("id")!!; NotesScreen(viewModel { NotesViewModel(c, id) }, id, note, { new(id) }, folder, { go("search") }, { go("settings") }, back) }
        composable("note/{id}?new={new}&folder={folder}&start={start}") { e ->
            val a = e.arguments!!; val isNew = a.getString("new") == "true"
            EditorScreen(viewModel { EditorViewModel(c, a.getString("id")!!, a.getString("folder"), isNew) }, isNew, EditorNav(back, { go("file/$it") }, note, { }, { go("camera/$it/PHOTO") }, { go("camera/$it/SCAN") }, { go("camera/$it/TEXT") }, { go("ink/$it") }), a.getString("start"))
        }
        composable("file/{id}") { e -> ViewerScreen(e.arguments!!.getString("id")!!, back) { go("ink/$it") } }
        composable("ink/{id}") { e -> InkScreen(viewModel { InkViewModel(c, e.arguments!!.getString("id")!!) }, back) }
        composable("camera/{note}/{use}") { e -> CameraScreen(e.arguments!!.getString("note")!!, CameraUse.valueOf(e.arguments!!.getString("use")!!), back) }
        composable("search") { SearchScreen(viewModel { SearchViewModel(c, createSavedStateHandle()) }, back, note, folder) }
        composable("trash") { TrashScreen(back) }
        composable("settings") { SettingsScreen(back, ::go) }
        composable("private") { PrivateScreen(back) }
        composable("backup") { BackupScreen(viewModel { BackupViewModel(c) }, back) }
        composable("import") { ImportScreen(viewModel { ImportViewModel(c) }, false, back) { id -> back(); note(id) } }
        composable("claude") { ClaudeScreen(back) { go("log") } }
        composable("log") { ActivityLogScreen(back, note) }
        composable("privacy") { PrivacyScreen(back) }
    }
}
