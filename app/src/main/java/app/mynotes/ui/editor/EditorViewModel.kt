package app.mynotes.ui.editor

import java.io.File
import app.mynotes.domain.FileKind
import app.mynotes.domain.Ink
import app.mynotes.domain.Embed
import app.mynotes.domain.Block
import app.mynotes.data.FilesOnTheirWayException
import app.mynotes.data.Inbox
import app.mynotes.data.NoteRepository
import app.mynotes.cloud.CloudException
import app.mynotes.media.Speech
import app.mynotes.domain.FileInfo
import app.mynotes.ui.ask.assistError
import app.mynotes.data.AppSettings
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
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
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
                n != null -> { isNew = false; c.notes.viewed(noteId); show(n) }
                isNew -> EditorPhase.Ready("", RichDoc.EMPTY, ++version)
                else -> EditorPhase.Gone
            }
        } catch (e: VaultLockedException) { EditorPhase.Locked } catch (e: DamagedDataException) { messageChannel.send(UiMessage(R.string.open_failed)); EditorPhase.Gone }
    }

    private suspend fun show(n: NoteContent): EditorPhase {
        meta = n; rev = n.rev
        // A file that the text does not mention, for example one added by the assistant, is shown at the end.
        val known = n.doc.fileIds.toSet()
        val loose = c.notes.attachmentsNow(noteId).filter { it.parentId == null && it.ref !in known }
        val doc = if (loose.isEmpty()) n.doc else n.doc.copy(blocks = n.doc.blocks + loose.map { Block.of(Embed(file = it.ref, name = it.name, small = it.kind == FileKind.FILE)) } + Block())
        seen += doc.fileIds
        return EditorPhase.Ready(n.title, doc, ++version)
    }

    /** Files that were part of the text while this screen was open. Those taken out are deleted when it closes, so undo can bring them back. */
    private val seen = HashSet<String>()
    private val box = c.inbox.open(noteId)
    /** Files and text that belong at the cursor. */
    val inserts = box.receiveAsFlow().onEach { i -> i.files.forEach { e -> e.file?.let(seen::add) } }
    private fun insert(e: Embed) { box.trySend(Inbox.Item(listOf(e))) }
    val noteItems = c.notes.active.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    /** Notes that this one can show as pages. */
    val pages = c.notes.active.map { l -> l.associateBy { it.id } }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())
    val settings = c.settings.settings.stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())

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

    private var lastSave: Job? = null

    /** Stores the current content now. Runs outside the screen's lifetime so that leaving cannot cancel it. */
    fun flush(): Job? {
        val s = source
        if (!dirty || s == null) return lastSave?.takeIf { it.isActive }
        val title = s.title(); val doc = s.doc()
        dirty = false
        return c.scope.launch { write(title, doc) }.also { lastSave = it }
    }

    private suspend fun write(title: String, doc: RichDoc) = writing.withLock {
        val result: SaveState = try {
            if (isNew) {
                if (title.isNotBlank() || !doc.isBlank) { val n = c.notes.create(title, doc, newInFolder, noteId); if (settings.value.paper != 0) c.notes.setPaper(noteId, settings.value.paper); onMain { isNew = false; rev = n.rev; meta = n } }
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
        } catch (e: FilesOnTheirWayException) { messageChannel.send(UiMessage(R.string.err_files_coming))
        } catch (e: CloudException) { messageChannel.send(UiMessage(assistError(e)))
        } catch (e: IOException) { messageChannel.send(UiMessage(R.string.err_general)) }
    }

    /** Summary and things to do from a recording, at the cursor. The user asked for it, so the text may be sent. */
    fun summarize(f: AttachmentItem) = act {
        busy = true
        try {
            val d = c.assistant.meeting(noteId, f.text.ifBlank { Speech.text(FileInfo.of(f.extra).spoken) })
            box.trySend(Inbox.Item(doc = d, below = f.ref)); c.notes.describe(f.id, extra = FileInfo.of(f.extra).copy(summed = true).toJson())
        } finally { busy = false }
    }

    fun addFiles(uris: List<Uri>) = act {
        if (uris.isEmpty()) return@act
        val bad = ArrayList<String>()
        add(uris.size) { i ->
            val u = uris[i]
            val f = try { c.importer.stageAttachment(u, meta?.isPrivate == true, settings.value.shrinkPhotos) } catch (e: LowStorageException) { throw e } catch (e: IOException) { null } catch (e: SecurityException) { null }
            if (f == null) bad.add(u.lastPathSegment?.substringAfterLast('/') ?: "?")
            f
        }
        if (bad.isNotEmpty()) messageChannel.send(UiMessage(R.string.attach_unsupported, bad.joinToString()))
    }

    /** Stores files made by the app: photos, scans, recordings, drawings. */
    fun addFile(file: File, name: String, mime: String, extra: String = "", text: String = "") = act { add(1) { c.importer.stageFile(file, name, mime, meta?.isPrivate == true, false, extra, text) } }

    private suspend fun add(n: Int, stage: suspend (Int) -> NoteRepository.NewFile?) {
        busy = true
        try {
            ensure()
            for (i in 0 until n) {
                val f = stage(i) ?: continue
                val a = c.notes.attach(noteId, f.staged, f.name, f.mime, f.width, f.height, text = f.text, extra = f.extra)
                seen.add(a.ref)
                val kind = FileKind.of(f.mime)
                insert(Embed(file = a.ref, name = a.name, small = kind == FileKind.FILE))
            }
        } finally { busy = false }
    }

    /** An empty sheet is part of the note at once; one that stays empty is still a drawing the user can open again. */
    fun newDrawing(name: String, open: (String) -> Unit) = act {
        ensure()
        val i = Ink(); val s = c.files.stage(i.toJson().byteInputStream(), meta?.isPrivate == true)
        val a = c.notes.attach(noteId, s, name, FileKind.INK, Ink.WIDTH.toInt(), i.height.toInt())
        seen.add(a.ref); insert(Embed(file = a.ref, name = a.name)); open(a.id)
    }

    fun rename(id: String, name: String) = act { c.notes.describe(id, name = name) }
    fun setText(id: String, text: String) = act { c.notes.describe(id, text = text) }
    /** Runs [f] with a note that surely exists. */
    fun withNote(f: () -> Unit) = act { ensure(); f() }
    fun setPaper(p: Int) = act { ensure(); c.notes.setPaper(noteId, p); meta = meta?.copy(paper = p) }
    fun archive(v: Boolean) = act { ensure(); c.notes.archive(listOf(noteId), v); meta = meta?.copy(archived = v); messageChannel.send(UiMessage(if (v) R.string.archived_done else R.string.unarchived_done)) }
    fun duplicate(done: (String) -> Unit) = act { ensure(); c.notes.duplicate(noteId)?.let(done) }
    fun setPinned(v: Boolean) = act { ensure(); c.notes.setPinned(listOf(noteId), v); meta = meta?.copy(pinned = v) }
    fun setIcon(icon: String) = act { ensure(); writing.withLock { c.notes.setIcon(noteId, icon) }; meta = meta?.copy(icon = icon) }
    /** A new note that is reached from this one. It keeps the folder and the protection of this note. */
    fun newPage(open: (String) -> Unit) = act {
        ensure()
        val n = c.notes.create("", RichDoc.EMPTY, meta?.folderId, isPrivate = meta?.isPrivate == true)
        insert(Embed(url = NOTE_LINK + n.id)); open(n.id)
    }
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
        c.inbox.close(box)
        val last = (phase as? EditorPhase.Ready)?.doc?.fileIds
        val saving = flush()
        if (last != null) { val gone = seen - last.toSet(); if (gone.isNotEmpty()) c.scope.launch { saving?.join(); writing.withLock { if (!dirty) c.notes.removeRefs(noteId, gone) } } }
        // A new note that was left empty is not worth keeping. An older one stays, even if it was emptied.
        if (startedNew) c.scope.launch { saving?.join(); writing.withLock { if (!isNew && c.notes.isEmpty(noteId)) c.notes.deleteForever(listOf(noteId)) } }
    }
}
