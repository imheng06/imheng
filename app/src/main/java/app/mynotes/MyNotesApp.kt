package app.mynotes

import android.app.Application
import android.content.Context
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import app.mynotes.cloud.Assistant
import app.mynotes.cloud.Cloud
import app.mynotes.cloud.SyncEngine
import app.mynotes.quick.NotesWidget
import app.mynotes.backup.BackupManager
import android.media.AudioManager
import app.mynotes.media.AudioPlayer
import app.mynotes.media.Indexer
import app.mynotes.media.Ocr
import app.mynotes.media.Recorder
import app.mynotes.media.Speech
import app.mynotes.data.FolderRepository
import app.mynotes.data.Inbox
import app.mynotes.data.MoneyRepository
import app.mynotes.data.NoteRepository
import app.mynotes.data.TodoInbox
import app.mynotes.data.SettingsStore
import app.mynotes.data.db.AppDatabase
import app.mynotes.data.db.AttachmentEntity
import app.mynotes.data.files.AttachmentStore
import app.mynotes.importer.ImportManager
import app.mynotes.security.KeystoreBox
import app.mynotes.security.LockController
import app.mynotes.security.SecretBox
import app.mynotes.security.Vault
import app.mynotes.ui.common.Exports
import app.mynotes.ui.common.Thumbnails
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import app.mynotes.quick.AppWidget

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
    val todos = TodoInbox(notes, settings)
    val money = MoneyRepository(db, files)
    val backup = BackupManager(db, notes, files, vault, BuildConfig.VERSION_NAME)
    val importer = ImportManager(app.contentResolver, notes, files)
    val sync = SyncEngine(db, files, vault)
    val cloud = Cloud(app, settings, db, sync, scope)
    val lock = LockController(settings, vault, scope)
    val player = AudioPlayer(notes, app.getSystemService(AudioManager::class.java), scope)
    val speech = Speech(app, notes, scope)
    val inbox = Inbox(notes, scope)
    val recorder = Recorder(app, notes, importer, vault, speech, scope, inbox)
    val assistant = Assistant(notes, folders, settings, cloud)
    val ocr = Ocr(app, notes, scope) { exports.pdfText(it) }
    val thumbnails: Thumbnails = Thumbnails(notes, vault, scope)
    val exports: Exports = Exports(app, notes, thumbnails)
    private val indexer = Indexer(app, db.attachments(), notes, ocr, settings, vault, scope)

    fun start() {
        lock.attach()
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) = cloud.setVisible(true)
            override fun onStop(owner: LifecycleOwner) = cloud.setVisible(false)
        })
        scope.launch(Dispatchers.IO) {
            vault.load()
            cloud.start()
            notes.purgeExpired()
            notes.sweepFiles()
            money.open()
            recorder.recover()
            indexer.start()
            exports.clear()
            // Pictures that were taken but never kept, because the app was closed in between.
            File(app.cacheDir, "camera").listFiles()?.forEach { if (it.lastModified() < System.currentTimeMillis() - 600_000) it.delete() }
            NotesWidget.keepCurrent(this@AppContainer); AppWidget.keepCurrent(this@AppContainer)
        }
    }
}

val Context.container: AppContainer get() = (applicationContext as MyNotesApp).container
