package app.mynotes

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStoreFile
import app.mynotes.ai.AiTools
import app.mynotes.ai.ClaudeLinkService
import app.mynotes.ai.RelayClient
import app.mynotes.backup.BackupManager
import app.mynotes.data.FolderRepository
import app.mynotes.data.NoteRepository
import app.mynotes.data.SettingsStore
import app.mynotes.data.db.AppDatabase
import app.mynotes.data.files.AttachmentStore
import app.mynotes.importer.ImportManager
import app.mynotes.security.KeystoreBox
import app.mynotes.security.LockController
import app.mynotes.security.SecretBox
import app.mynotes.security.Vault
import app.mynotes.ui.common.Thumbnails
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

open class MyNotesApp : Application() {
    open val container by lazy { AppContainer(this) }

    override fun onCreate() {
        super.onCreate()
        container.start()
    }
}

/** Everything the app is made of, wired by hand. */
class AppContainer(val app: Context, val db: AppDatabase = AppDatabase.open(app), box: SecretBox = KeystoreBox()) {
    /** For work that must finish even if its screen is closed, such as saving a note. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val settings = SettingsStore(
        PreferenceDataStoreFactory.create(ReplaceFileCorruptionHandler { emptyPreferences() }) { app.preferencesDataStoreFile("settings") }, box,
    )
    val vault = Vault(db.misc())
    val files = AttachmentStore(app, vault)
    val notes = NoteRepository(db, files, vault)
    val folders = FolderRepository(db)
    val backup = BackupManager(db, notes, files, vault, BuildConfig.VERSION_NAME)
    val importer = ImportManager(app.contentResolver, notes, files)
    val aiTools = AiTools(notes, folders, settings, db.misc())
    val relay = RelayClient(settings, aiTools, app.getSystemService(ConnectivityManager::class.java))
    val lock = LockController(settings, vault, scope)
    val thumbnails = Thumbnails(app, notes, vault, scope)

    fun start() {
        lock.attach()
        scope.launch(Dispatchers.IO) {
            vault.load()
            notes.purgeExpired()
            notes.sweepFiles()
            app.cacheDir.resolve("shared").deleteRecursively()
        }
    }

    /** Called when the app is visible, the only time Android lets it start the connection service. */
    suspend fun resumeClaude() {
        val ai = settings.aiNow()
        if (ai.enabled && ai.configured) ClaudeLinkService.start(app)
    }
}

val Context.container: AppContainer get() = (applicationContext as MyNotesApp).container
