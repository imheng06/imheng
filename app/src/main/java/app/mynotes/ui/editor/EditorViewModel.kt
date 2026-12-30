package app.mynotes.ui.editor

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.mynotes.AppContainer
import app.mynotes.R
import app.mynotes.data.AttachmentItem
import app.mynotes.data.FolderTree
import app.mynotes.data.NoteContent
import app.mynotes.data.files.LowStorageException
import app.mynotes.domain.RichDoc
import app.mynotes.security.DamagedDataException
import app.mynotes.security.VaultLockedException
import app.mynotes.security.VaultState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException

/** The text fields on screen. The view model reads them when it is time to save. */
interface EditorSource { fun title(): String; fun doc(): RichDoc }

sealed interface EditorPhase {
    data object Loading : EditorPhase
    data object Locked : EditorPhase
    data object Gone : EditorPhase
    /** [version] changes when the fields must be filled again. */
    data class Ready(val title: String, val doc: RichDoc, val version: Int) : EditorPhase
}

sealed interface SaveState { data object Clean : SaveState; data object Pending : SaveState; data class Failed(val message: Int) : SaveState }

data class UiMessage(val text: Int, val arg: String? = null)

class EditorViewModel(private val c: AppContainer, val noteId: String, private val newInFolder: String?, isNew: Boolean) : ViewModel() {
    var phase: EditorPhase by mutableStateOf(EditorPhase.Loading); private set
    var save: SaveState by mutableStateOf(SaveState.Clean); private set
    var meta: NoteContent? by mutableStateOf(null); private set
    var busy by mutableStateOf(false); private set

    val attachments = c.notes.attachments(noteId).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList<AttachmentItem>())
    val folders = c.folders.tree.stateIn(viewModelScope, SharingStarted.Eagerly, FolderTree(emptyList()))
    val vaultState = c.vault.state
    private val messageChannel = Channel<UiMessage>(Channel.BUFFERED)
    val messages = messageChannel.receiveAsFlow()

    private var source: EditorSource? = null
    private var isNew = isNew
    private val startedNew = isNew
    private var dirty = false
    private var rev = 0
    private var version = 0
    private var job: Job? = null
    private val writing = Mutex()

    init {
        viewModelScope.launch { load() }
        viewModelScope.launch { c.notes.revisions(noteId).collect { r -> if (r != null && rev != 0 && r > rev && !dirty) writing.withLock { if (r > rev && !dirty) reload() } } }
        viewModelScope.launch {
            c.vault.state.collect { s ->
                val private = meta?.isPrivate == true
                if (s != VaultState.UNLOCKED && private && phase is EditorPhase.Ready) { source = null; meta = meta?.copy(title = "", doc = RichDoc.EMPTY); phase = EditorPhase.Locked }
                else if (s == VaultState.UNLOCKED && phase is EditorPhase.Locked) load()
            }
        }
    }

    private suspend fun load() {
        phase = try {
            val n = c.notes.load(noteId)
            when {
                n != null -> { isNew = false; show(n) }
                isNew -> EditorPhase.Ready("", RichDoc.EMPTY, ++version)
                else -> EditorPhase.Gone
            }
        } catch (e: VaultLockedException) { EditorPhase.Locked } catch (e: DamagedDataException) { messageChannel.send(UiMessage(R.string.open_failed)); EditorPhase.Gone }
    }

    private fun show(n: NoteContent): EditorPhase { meta = n; rev = n.rev; return EditorPhase.Ready(n.title, n.doc, ++version) }

    private suspend fun reload() {
        val old = meta
        load()
        if (old != null && phase is EditorPhase.Ready && old.isPrivate == meta?.isPrivate) messageChannel.send(UiMessage(R.string.note_updated))
    }

    fun attach(s: EditorSource) { source = s }

    /** The fields are about to disappear: take their content along and store it. */
    fun detach(s: EditorSource) {
        if (source !== s) return
        flush()
        val p = phase
        if (p is EditorPhase.Ready) phase = p.copy(title = s.title(), doc = s.doc())
        source = null
    }

    fun edited() {
        dirty = true
        save = SaveState.Pending
        if (job?.isActive != true) job = viewModelScope.launch { delay(400); flush() }
    }

    /** Stores the current content now. Runs outside the screen's lifetime so that leaving cannot cancel it. */
    fun flush(): Job? {
        val s = source
        if (!dirty || s == null) return null
        val title = s.title(); val doc = s.doc()
        dirty = false
        return c.scope.launch { write(title, doc) }
    }

    private suspend fun write(title: String, doc: RichDoc) = writing.withLock {
        val result: SaveState = try {
            if (isNew) {
                if (title.isNotBlank() || !doc.isBlank) { val n = c.notes.create(title, doc, newInFolder, noteId); onMain { isNew = false; rev = n.rev; meta = n } }
                SaveState.Clean
            } else {
                val r = c.notes.save(noteId, rev, title, doc)
                if (r != null) onMain { rev = r.rev; meta = meta?.copy(updatedAt = r.updatedAt, rev = r.rev) }
                if (r?.conflictCopyId != null) messageChannel.send(UiMessage(R.string.conflict_copy))
                SaveState.Clean
            }
        } catch (e: CancellationException) { throw e
        } catch (e: VaultLockedException) { SaveState.Failed(R.string.private_locked)
        } catch (e: Exception) { SaveState.Failed(if (c.files.dir.usableSpace < 5L shl 20) R.string.err_storage else R.string.err_general) }
        onMain {
            // Keep a failed change marked as unsaved so that the next edit or exit tries again.
            if (result is SaveState.Failed) dirty = true
            if (!dirty || result is SaveState.Failed) save = result
        }
    }

    private suspend fun onMain(f: () -> Unit) = withContext(Dispatchers.Main.immediate) { f() }

    /** Makes sure the note exists, for actions that need it. */
    private suspend fun ensure() {
        flush()?.join()
        if (isNew) writing.withLock { if (isNew) { val s = source; val n = c.notes.create(s?.title().orEmpty(), s?.doc() ?: RichDoc.EMPTY, newInFolder, noteId); isNew = false; rev = n.rev; meta = n } }
    }

    private fun act(block: suspend () -> Unit) = viewModelScope.launch {
        try { block() } catch (e: CancellationException) { throw e
        } catch (e: LowStorageException) { messageChannel.send(UiMessage(R.string.err_storage))
        } catch (e: VaultLockedException) { messageChannel.send(UiMessage(R.string.private_locked))
        } catch (e: IOException) { messageChannel.send(UiMessage(R.string.err_general)) }
    }

    fun addFiles(uris: List<Uri>) = act {
        if (uris.isEmpty()) return@act
        busy = true
        try {
            ensure()
            val bad = ArrayList<String>()
            for (u in uris) {
                val f = try { c.importer.stageAttachment(u, meta?.isPrivate == true) } catch (e: LowStorageException) { throw e } catch (e: IOException) { null } catch (e: SecurityException) { null }
                if (f == null) bad.add(u.lastPathSegment?.substringAfterLast('/') ?: "?") else c.notes.attach(noteId, f.staged, f.name, f.mime, f.width, f.height)
            }
            if (bad.isNotEmpty()) messageChannel.send(UiMessage(R.string.attach_unsupported, bad.joinToString()))
        } finally { busy = false }
    }

    fun removeAttachment(id: String) = act { c.notes.removeAttachment(id) }
    fun setPinned(v: Boolean) = act { ensure(); c.notes.setPinned(listOf(noteId), v); meta = meta?.copy(pinned = v) }
    fun move(folder: String?) = act { ensure(); c.notes.move(listOf(noteId), folder); meta = meta?.copy(folderId = folder) }

    fun setPrivate(v: Boolean) = act {
        busy = true
        try {
            ensure()
            writing.withLock { c.notes.setPrivate(noteId, v); load() }
            messageChannel.send(UiMessage(if (v) R.string.now_private else R.string.now_normal))
        } finally { busy = false }
    }

    fun trash(done: () -> Unit) = act { flush()?.join(); if (!isNew) c.notes.trash(listOf(noteId)); done() }

    override fun onCleared() {
        flush()
        // A new note that was left empty is not worth keeping. An older one stays, even if it was emptied.
        if (startedNew) c.scope.launch { writing.withLock { if (!isNew && c.notes.isEmpty(noteId)) c.notes.deleteForever(listOf(noteId)) } }
    }
}
