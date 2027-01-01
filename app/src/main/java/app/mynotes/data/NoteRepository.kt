package app.mynotes.data

import androidx.room.withTransaction
import androidx.sqlite.db.SimpleSQLiteQuery
import app.mynotes.cloud.SyncEngine
import app.mynotes.data.db.AppDatabase
import app.mynotes.data.db.AttachmentEntity
import app.mynotes.data.db.ImportRecord
import app.mynotes.data.db.NoteEntity
import app.mynotes.data.db.NoteRow
import app.mynotes.data.files.AttachmentStore
import app.mynotes.data.files.StagedFile
import app.mynotes.domain.Block
import app.mynotes.domain.Embed
import app.mynotes.domain.FileKind
import app.mynotes.domain.Ink
import app.mynotes.domain.Markup
import app.mynotes.domain.RichDoc
import app.mynotes.domain.SearchText
import app.mynotes.domain.Tags
import app.mynotes.security.DamagedDataException
import app.mynotes.security.Vault
import app.mynotes.security.VaultLockedException
import app.mynotes.domain.BlockType
import java.io.IOException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import app.mynotes.importer.FileText
import java.util.UUID

/** A note that was found. If the words are in one of its files, [file] tells which, and [snippet] is from there. */
data class SearchResult(val note: NoteItem, val snippet: String, val file: AttachmentItem? = null)

/** A note cannot be locked while some of its files have not arrived yet. */
class FilesOnTheirWayException : IOException()

class NoteRepository(
    private val db: AppDatabase,
    val files: AttachmentStore,
    private val vault: Vault,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val dao = db.notes()
    private val att = db.attachments()

    val active: Flow<List<NoteItem>> = combine(dao.observeActive(), vault.state) { rows, _ -> rows.map(::toItem) }.flowOn(Dispatchers.Default)
    val trash: Flow<List<NoteItem>> = combine(dao.observeTrash(), vault.state) { rows, _ -> rows.map(::toItem) }.flowOn(Dispatchers.Default)

    fun revisions(id: String) = dao.observeRev(id)

    private fun toItem(r: NoteRow): NoteItem {
        val head = if (r.isPrivate && r.cipherHead != null) readHead(r.cipherHead) else null
        return NoteItem(
            r.id, r.folderId, head?.title ?: r.title, head?.preview ?: r.preview, r.checkTotal, r.checkDone, r.pinned,
            r.isPrivate, r.isPrivate && head == null, r.createdAt, r.updatedAt, r.deletedAt, r.attachmentCount, r.firstImageId,
            Tags.split(r.tags), r.archived, r.viewedAt, r.position, r.hasTable, r.mimes?.split(',')?.mapTo(HashSet()) { FileKind.of(it) }.orEmpty(), head?.icon ?: r.icon, r.fileName.orEmpty(),
        )
    }

    private fun readHead(b: ByteArray): PrivateHead? = try {
        json.decodeFromString(PrivateHead.serializer(), vault.decrypt(b).decodeToString())
    } catch (e: VaultLockedException) { null } catch (e: DamagedDataException) { null }

    // --- Reading and writing content ---------------------------------------------------------------------

    /** Throws [VaultLockedException] for a private note while locked. */
    suspend fun item(id: String): NoteItem? = active.first().firstOrNull { it.id == id }
    /** Where a note is and whether it is private, without its content. */
    suspend fun head(id: String): NoteEntity? = withContext(Dispatchers.IO) { dao.get(id) }
    suspend fun load(id: String): NoteContent? = withContext(Dispatchers.IO) { dao.get(id)?.let(::content) }

    private fun content(n: NoteEntity): NoteContent {
        val body = if (n.isPrivate) json.decodeFromString(PrivateBody.serializer(), vault.decrypt(n.cipher!!).decodeToString())
        else PrivateBody(n.title, RichDoc.fromJson(n.doc), n.icon)
        return NoteContent(n.id, n.folderId, body.title, body.doc, n.pinned, n.isPrivate, n.createdAt, n.updatedAt, n.deletedAt, n.rev, n.archived, n.viewedAt, n.position, n.paper, body.icon)
    }

    private fun entity(c: NoteContent): NoteEntity {
        val title = cleanTitle(c.title)
        val doc = c.doc.normalized()
        val text = doc.plainText
        require(text.length <= RichDoc.MAX_CHARS) { "Note is too long" }
        val preview = preview(doc)
        return if (c.isPrivate) NoteEntity(
            c.id, c.folderId, "", "", "", "", "", "", 0, 0, c.pinned, true,
            vault.encrypt(json.encodeToString(PrivateHead.serializer(), PrivateHead(title, preview, c.icon)).encodeToByteArray()),
            vault.encrypt(json.encodeToString(PrivateBody.serializer(), PrivateBody(title, doc, c.icon)).encodeToByteArray()),
            c.createdAt, c.updatedAt, c.deletedAt, "", c.archived, c.viewedAt, c.position, false, c.paper, c.rev,
        ) else NoteEntity(
            c.id, c.folderId, title, doc.toJson(), text, SearchText.normalize(title), SearchText.normalize(text), preview,
            doc.checkTotal, doc.checkDone, c.pinned, false, null, null, c.createdAt, c.updatedAt, c.deletedAt,
            Tags.join(Tags.of(title, doc)), c.archived, c.viewedAt, c.position, doc.blocks.any { it.embed?.table != null }, c.paper, c.rev, c.icon,
        )
    }

    suspend fun create(
        title: String, doc: RichDoc, folderId: String? = null, id: String = UUID.randomUUID().toString(), isPrivate: Boolean = false,
    ): NoteContent = withContext(Dispatchers.IO) {
        val t = now()
        val c = NoteContent(id, folderId?.takeIf { db.folders().get(it) != null }, cleanTitle(title), doc, false, isPrivate, t, t, null, 1)
        dao.insert(entity(c))
        c
    }

    /**
     * Stores an edit. Unchanged content is not written again. If the note changed since [baseRev], the
     * version found in the database is kept as a separate note before this one is written.
     */
    suspend fun save(id: String, baseRev: Int, title: String, doc: RichDoc): SaveResult? = withContext(Dispatchers.IO) {
        db.withTransaction {
            val e = dao.get(id) ?: return@withTransaction null
            val old = content(e)
            val clean = cleanTitle(title)
            if (old.title == clean && old.doc.normalized() == doc.normalized()) return@withTransaction SaveResult(e.rev, e.updatedAt)
            var copy: String? = null
            if (e.rev != baseRev) {
                copy = UUID.randomUUID().toString()
                dao.insert(entity(old.copy(id = copy, title = (old.title + " (2)").trim(), pinned = false, rev = 1)))
                att.forNote(id).forEach { att.insert(it.copyFor(UUID.randomUUID().toString(), copy)) }
            }
            // Collapsing a section is remembered, but it is no change to what the note says.
            fun open(d: RichDoc) = d.normalized().let { x -> x.copy(blocks = x.blocks.map { b -> if (b.folded) b.copy(folded = false) else b }) }
            val same = old.title == clean && open(old.doc) == open(doc)
            val new = old.copy(title = clean, doc = doc, updatedAt = if (same) e.updatedAt else now(), rev = e.rev + 1)
            dao.update(entity(new))
            SaveResult(new.rev, new.updatedAt, copy)
        }
    }

    /** Changes title or content in one step, for example when Claude edits a note. */
    suspend fun edit(id: String, change: (NoteContent) -> NoteContent): NoteContent? = withContext(Dispatchers.IO) {
        db.withTransaction {
            val old = dao.get(id)?.let(::content) ?: return@withTransaction null
            val changed = change(old); if (changed === old) return@withTransaction old
            val new = changed.copy(id = id, isPrivate = old.isPrivate, rev = old.rev + 1, updatedAt = now())
            dao.update(entity(new))
            new
        }
    }

    /** A second, independent copy of a note with all its files. */
    suspend fun duplicate(id: String, suffix: String = " (2)"): String? = withContext(Dispatchers.IO) {
        db.withTransaction {
            val c = dao.get(id)?.let(::content) ?: return@withTransaction null
            val copy = UUID.randomUUID().toString()
            dao.insert(entity(c.copy(id = copy, title = (c.title + suffix).trim(), pinned = false, archived = false, createdAt = now(), updatedAt = now(), rev = 1)))
            att.forNote(id).forEach { att.insert(it.copyFor(UUID.randomUUID().toString(), copy)) }
            copy
        }
    }

    // --- Organising --------------------------------------------------------------------------------------

    suspend fun archive(ids: Collection<String>, on: Boolean) = each(ids) { dao.setArchived(it, on) }
    suspend fun viewed(id: String) = dao.setViewed(id, now())
    /** The icon is not part of the text, so an editor that is open keeps its revision. */
    suspend fun setIcon(id: String, icon: String) = withContext(Dispatchers.IO) { db.withTransaction { dao.get(id)?.let { dao.update(entity(content(it).copy(icon = icon.take(32), updatedAt = now()))) } } }

    /** All checklists outside private notes, archive and trash. Only notes that changed are read again. */
    fun todos(): Flow<List<TodoList>> {
        val seen = HashMap<String, TodoList>()
        return active.map { l ->
            val out = l.filter { it.checkTotal > 0 && !it.isPrivate && !it.archived }.map { n ->
                seen[n.id]?.takeIf { it.note.updatedAt == n.updatedAt && it.note.checkDone == n.checkDone }?.copy(note = n)
                    ?: TodoList(n, load(n.id)?.doc?.blocks.orEmpty().mapIndexedNotNull { i, b -> if (b.type == BlockType.CHECK && b.text.isNotBlank()) Todo(i, b.text, b.checked, b.indent) else null })
            }
            seen.clear(); out.associateByTo(seen) { it.note.id }
            out.filter { it.items.isNotEmpty() }
        }.flowOn(Dispatchers.IO)
    }

    /** Ticks a line of a checklist. False if the note changed so that this line is not there any more. */
    suspend fun tick(id: String, t: Todo, done: Boolean): Boolean {
        var hit = false
        edit(id) { c ->
            val b = c.doc.blocks; val i = if (b.getOrNull(t.index)?.let { it.type == BlockType.CHECK && it.text == t.text } == true) t.index else b.indexOfFirst { it.type == BlockType.CHECK && it.text == t.text }
            if (i < 0) c else { hit = true; c.copy(doc = c.doc.copy(blocks = b.mapIndexed { j, x -> if (j == i) x.copy(checked = done) else x })) }
        }
        return hit
    }

    suspend fun setPaper(id: String, paper: Int) = dao.setPaper(id, paper)

    /** Puts a note between two others in the hand-made order; only this one note changes. */
    suspend fun place(id: String, before: NoteItem?, after: NoteItem?) = dao.setPosition(id, between(before?.position, after?.position))

    /** Adds and removes tags. Added tags are written at the end of the note, as if typed there. */
    suspend fun changeTags(ids: Collection<String>, add: List<String> = emptyList(), remove: List<String> = emptyList()) = withContext(Dispatchers.IO) {
        db.withTransaction {
            for (id in ids) {
                if (dao.get(id)?.isPrivate != false) continue
                edit(id) { c -> withTags(c, add, remove) }
            }
        }
    }

    /** Renames a tag in every note, or removes it if [to] is null. */
    suspend fun renameTag(from: String, to: String?) = withContext(Dispatchers.IO) {
        db.withTransaction {
            for (id in dao.taggedIds()) if (Tags.split(dao.get(id)!!.tags).any { Tags.key(it) == Tags.key(from) })
                edit(id) { it.copy(title = Tags.rename(it.title, from, to), doc = Tags.rename(it.doc, from, to)) }
        }
    }

    suspend fun setPinned(ids: Collection<String>, pinned: Boolean) = each(ids) { dao.setPinned(it, pinned) }
    /** A Smart Folder only shows notes and can hold none, so nothing can be moved there. */
    suspend fun move(ids: Collection<String>, folderId: String?) { if (folderId == null || db.folders().get(folderId)?.rule == null) each(ids) { dao.setFolder(it, folderId) } }
    suspend fun trash(ids: Collection<String>) = each(ids) { dao.setDeleted(it, now()) }
    suspend fun restore(ids: Collection<String>) = each(ids) { dao.setDeleted(it, null) }

    private suspend fun each(ids: Collection<String>, block: suspend (List<String>) -> Unit) =
        db.withTransaction { ids.chunked(500).forEach { block(it) } }

    suspend fun deleteForever(ids: Collection<String>) = withContext(Dispatchers.IO) {
        for (part in ids.chunked(500)) {
            val names = att.forNotes(part).map { it.fileName }
            db.withTransaction {
                db.misc().forgetImports(part)
                dao.delete(part)
            }
            removeFiles(names)
        }
    }

    suspend fun emptyTrash() = deleteForever(dao.trashedIds())
    suspend fun purgeExpired() = deleteForever(dao.expired(now() - TRASH_DAYS * DAY))

    /** Removes files nothing refers to any more, left behind by a crash. */
    suspend fun sweepFiles() = withContext(Dispatchers.IO) { files.sweep(att.allFileNames().toSet() + db.money().photos().map { it.photo }) }

    // --- Private notes -----------------------------------------------------------------------------------

    /** Encrypts or decrypts a note with all its files. The old files are deleted once the change is stored. */
    suspend fun setPrivate(id: String, private: Boolean) = withContext(Dispatchers.IO) {
        if (!vault.isUnlocked) throw VaultLockedException()
        // A file that is still on its way from the cloud would arrive readable.
        if (private && db.sync().filesOf(id).any { it.pending }) throw FilesOnTheirWayException()
        val list = att.forNote(id)
        val ready = ArrayList<Pair<AttachmentEntity, String>>()
        try {
            for (a in list) if (a.isPrivate != private) {
                val name = files.commit(files.open(a).use { files.stage(it, encrypt = private) })
                ready.add(a to name)
            }
            db.withTransaction {
                val e = dao.get(id) ?: return@withTransaction
                val c = content(e)
                // The content revision also changes, so an open editor reloads instead of saving over it.
                dao.update(entity(c.copy(isPrivate = private, rev = c.rev + 1)))
                for ((a, name) in ready) att.update(convert(a, name, private))
                if (private) {
                    db.misc().forgetImports(listOf(id))
                    for (k in list.map { "a:" + it.id } + ("n:$id")) db.sync().state(k)?.let { s -> db.sync().put(s.copy(base = s.base?.let { SyncEngine.strip(k, it) }, sent = s.sent?.let { SyncEngine.strip(k, it) })) }
                }
            }
        } catch (t: Throwable) {
            files.delete(ready.map { it.second })
            throw t
        }
        removeFiles(ready.map { it.first.fileName })
        if (private) db.flushLog()
    }

    private fun convert(a: AttachmentEntity, fileName: String, private: Boolean): AttachmentEntity {
        val m = meta(a)
        return attachment(a.id, a.noteId, fileName, m.name, m.sha256, a.mime, a.size, a.width, a.height, private, a.createdAt, a.parentId, m.text, m.extra, a.ref)
    }

    private fun meta(a: AttachmentEntity): PrivateFileMeta =
        if (a.isPrivate) json.decodeFromString(PrivateFileMeta.serializer(), vault.decrypt(a.meta!!).decodeToString())
        else PrivateFileMeta(a.name, a.sha256, a.text, a.extra)

    // --- Attachments -------------------------------------------------------------------------------------

    fun attachment(
        id: String, noteId: String, fileName: String, name: String, sha: String, mime: String, size: Long,
        w: Int, h: Int, private: Boolean, createdAt: Long, parentId: String? = null, text: String = "", extra: String = "", ref: String = id,
    ) = if (private) AttachmentEntity(
        id, noteId, fileName, "", "", mime, size, "", w, h, true,
        vault.encrypt(json.encodeToString(PrivateFileMeta.serializer(), PrivateFileMeta(name, sha, text, extra)).encodeToByteArray()), createdAt, ref, parentId,
    ) else AttachmentEntity(id, noteId, fileName, name, SearchText.normalize(name), mime, size, sha, w, h, false, null, createdAt, ref, parentId, text, SearchText.normalize(text), extra)

    fun attachments(noteId: String): Flow<List<AttachmentItem>> =
        combine(att.observe(noteId), vault.state) { l, _ -> val i = l.map(::toItem); i.map { x -> i.filter { it.parentId == x.ref }.let { k -> if (k.isEmpty()) x else x.copy(version = x.version + k.joinToString("") { it.version }) } } }.flowOn(Dispatchers.IO)

    suspend fun attachmentsNow(noteId: String): List<AttachmentItem> = withContext(Dispatchers.IO) { att.forNote(noteId).map(::toItem) }

    private fun toItem(a: AttachmentEntity): AttachmentItem {
        val m = try { meta(a) } catch (e: VaultLockedException) { PrivateFileMeta("", "") } catch (e: DamagedDataException) { PrivateFileMeta("", "") }
        return AttachmentItem(a.id, a.noteId, m.name, a.mime, a.size, a.width, a.height, a.isPrivate, a.parentId, m.text, m.extra, a.createdAt, a.ref, a.fileName)
    }

    suspend fun attachmentEntity(id: String): AttachmentEntity? = att.get(id)

    /** Drawings that lie on top of a file. */
    suspend fun layersOf(a: AttachmentEntity): List<AttachmentEntity> = if (a.isImage || a.isPdf) att.children(a.noteId, a.ref).filter { it.mime == FileKind.MARKUP } else emptyList()
    fun ink(a: AttachmentEntity): Ink = Ink.fromJson(files.open(a).use { it.readBytes() }.decodeToString())
    fun markup(a: AttachmentEntity): Markup = Markup.fromJson(files.open(a).use { it.readBytes() }.decodeToString())

    /** Attaches a completely copied file. The note must exist; a private note needs a file staged encrypted. */
    suspend fun attach(
        noteId: String, staged: StagedFile, name: String, mime: String, w: Int = 0, h: Int = 0,
        id: String = UUID.randomUUID().toString(), parentId: String? = null, text: String = "", extra: String = "",
    ): AttachmentItem = withContext(Dispatchers.IO) {
        val private = dao.get(noteId)?.isPrivate ?: throw IllegalStateException("Note does not exist")
        val fileName = store(staged, private)
        try {
            val a = attachment(id, noteId, fileName, name, staged.sha256, mime, staged.size, w, h, private, now(), parentId, text.take(MAX_FILE_TEXT), extra)
            db.withTransaction { att.insert(a); touch(noteId) }
            toItem(a)
        } catch (t: Throwable) { removeFiles(listOf(fileName)); throw t }
    }

    /** Keeps one copy when the same file is attached again. Private files are never shared between notes. */
    private suspend fun store(s: StagedFile, private: Boolean): String {
        val same = if (private) null else att.sameContent(s.sha256, s.size)?.takeIf { files.file(it).length() == s.size }
        return if (same != null) { s.file.delete(); same } else files.commit(s)
    }

    /** Deletes files that no attachment uses any more. */
    private suspend fun removeFiles(names: List<String>) {
        val used = names.chunked(500).flatMap { att.stillUsed(it) }.toSet()
        files.delete(names.filter { it !in used })
    }

    /** Replaces what a file contains, for example after drawing on it. */
    suspend fun replaceFile(id: String, staged: StagedFile, w: Int = 0, h: Int = 0, text: String? = null, extra: String? = null) = withContext(Dispatchers.IO) {
        val old = att.get(id) ?: run { staged.file.delete(); return@withContext }
        val fileName = store(staged, old.isPrivate)
        try {
            val m = meta(old)
            db.withTransaction {
                att.update(attachment(id, old.noteId, fileName, m.name, staged.sha256, old.mime, staged.size, if (w > 0) w else old.width, if (h > 0) h else old.height, old.isPrivate, old.createdAt, old.parentId, text ?: m.text, extra ?: m.extra, old.ref))
                touch(old.noteId)
            }
        } catch (t: Throwable) { removeFiles(listOf(fileName)); throw t }
        if (fileName != old.fileName) removeFiles(listOf(old.fileName))
    }

    /** Changes name, recognised text or extra facts of a file. */
    suspend fun describe(id: String, name: String? = null, text: String? = null, extra: String? = null) = withContext(Dispatchers.IO) {
        db.withTransaction {
            val a = att.get(id) ?: return@withTransaction
            val m = meta(a)
            att.update(attachment(a.id, a.noteId, a.fileName, name?.trim()?.take(200)?.ifEmpty { null } ?: m.name, m.sha256, a.mime, a.size, a.width, a.height, a.isPrivate, a.createdAt, a.parentId, text?.take(MAX_FILE_TEXT) ?: m.text, extra ?: m.extra, a.ref))
        }
    }

    val allFiles: Flow<List<AttachmentItem>> = att.observeAll().map { l -> l.map(::toItem) }.flowOn(Dispatchers.IO)

    /** A file ready to be stored together with a new note. */
    class NewFile(val staged: StagedFile, val name: String, val mime: String, val width: Int = 0, val height: Int = 0, val extra: String = "", val text: String = "")

    /** Creates a note with all its files in one step: either everything is stored or nothing. */
    suspend fun createWithFiles(title: String, doc: RichDoc, folderId: String?, list: List<NewFile>, importHash: String? = null): String = withContext(Dispatchers.IO) {
        val names = ArrayList<String>()
        try {
            list.forEach { names.add(store(it.staged, false)) }
            db.withTransaction {
                val ids = list.map { UUID.randomUUID().toString() }
                // Every file gets its own line in the note, in the order in which they were shared.
                val placed = list.mapIndexed { i, f -> Block.of(Embed(file = ids[i], name = f.name, small = !(f.mime.startsWith("image/") || f.mime.startsWith("video/")))) }
                val id = create(title, if (placed.isEmpty()) doc else doc.copy(blocks = (if (doc.isBlank) emptyList() else doc.blocks) + placed + Block()), folderId).id
                list.forEachIndexed { i, f ->
                    att.insert(attachment(ids[i], id, names[i], f.name, f.staged.sha256, f.mime, f.staged.size, f.width, f.height, false, now() + i, null, f.text, f.extra))
                }
                if (importHash != null) db.misc().putImport(ImportRecord(importHash, id, now()))
                id
            }
        } catch (t: Throwable) { removeFiles(names); throw t }
    }

    /** The note that an identical earlier import created, if it still exists. */
    suspend fun importedBefore(hash: String): Boolean = db.misc().importRecord(hash)?.let { dao.get(it.noteId) != null } ?: false

    /** Deletes files that were taken out of a note's text while it was open. */
    suspend fun removeRefs(noteId: String, refs: Collection<String>) = withContext(Dispatchers.IO) { att.forNote(noteId).filter { it.ref in refs }.forEach { removeAttachment(it.id) } }

    suspend fun removeAttachment(id: String) = withContext(Dispatchers.IO) {
        val a = att.get(id) ?: return@withContext
        val layers = att.children(a.noteId, a.ref)
        db.withTransaction { layers.forEach { att.delete(it.id) }; att.delete(id); touch(a.noteId) }
        removeFiles((layers + a).map { it.fileName })
    }

    private suspend fun touch(noteId: String) = dao.touch(noteId, now())

    suspend fun isEmpty(id: String): Boolean = withContext(Dispatchers.IO) {
        val e = dao.get(id) ?: return@withContext false
        val c = try { content(e) } catch (x: VaultLockedException) { return@withContext false }
        c.title.isBlank() && c.doc.isBlank && att.forNote(id).isEmpty()
    }

    // --- Search ------------------------------------------------------------------------------------------

    /**
     * Every word must appear somewhere in the note: title, text, folder name or attachment name. Private
     * notes are included only while they are unlocked and [includePrivate] is set.
     */
    suspend fun search(query: String, tree: FolderTree, includePrivate: Boolean = true, limit: Int = 200): List<SearchResult> = withContext(Dispatchers.IO) {
        val terms = SearchText.terms(query)
        if (terms.isEmpty()) return@withContext emptyList()
        val folderNames = tree.folders.associate { it.id to SearchText.normalize(it.name) }

        val args = ArrayList<Any>()
        val score = terms.joinToString("+") { args.add(SearchText.likePattern(it)); "(searchTitle LIKE ? ESCAPE '\\')" }
        val where = terms.joinToString(" AND ") { t ->
            val p = SearchText.likePattern(t)
            repeat(5) { args.add(p) }
            val inFolders = folderNames.filterValues { t in it }.keys.take(200)
            val f = if (inFolders.isEmpty()) "" else " OR folderId IN (${inFolders.joinToString(",") { "?" }})".also { args.addAll(inFolders) }
            "(searchTitle LIKE ? ESCAPE '\\' OR searchText LIKE ? ESCAPE '\\' OR tags LIKE ? ESCAPE '\\' OR id IN (SELECT noteId FROM attachments WHERE searchName LIKE ? ESCAPE '\\' OR searchText LIKE ? ESCAPE '\\')$f)"
        }
        args.add(limit)
        val hits = dao.searchIds(SimpleSQLiteQuery("SELECT id, ($score) AS score FROM notes WHERE deletedAt IS NULL AND isPrivate = 0 AND $where ORDER BY score DESC, updatedAt DESC LIMIT ?", args.toTypedArray()))
        val rows = hits.map { it.id }.chunked(500).flatMap { dao.rows(it) }.associateBy { it.id }
        val open = hits.mapNotNull { h -> rows[h.id]?.let { val n = toItem(it); found(n, dao.plainText(h.id).orEmpty(), att.forNote(h.id).map(::toItem), terms) } }

        if (!includePrivate || !vault.isUnlocked) return@withContext open
        val secret = dao.privateIds().mapNotNull { id ->
            val c = try { load(id) } catch (e: VaultLockedException) { null } catch (e: DamagedDataException) { null } ?: return@mapNotNull null
            val text = c.doc.plainText
            val f = att.forNote(id).map(::toItem)
            val hay = listOf(SearchText.normalize(c.title), SearchText.normalize(text), folderNames[c.folderId].orEmpty()) + f.map { SearchText.normalize(it.name + " " + it.text) }
            if (terms.all { t -> hay.any { t in it } }) dao.rows(listOf(id)).firstOrNull()?.let { found(toItem(it), text, f, terms) } else null
        }
        (secret + open).take(limit)
    }

    /** Shows where the words are: in the note itself or, if one of them is not there, in the file that has it. */
    private fun found(n: NoteItem, text: String, files: List<AttachmentItem>, terms: List<String>): SearchResult {
        val title = SearchText.normalize(n.title + " " + n.tags.joinToString(" ")); val body = SearchText.normalize(text)
        val missing = terms.filter { it !in title && it !in body }
        val f = if (missing.isEmpty()) null else files.maxByOrNull { a -> SearchText.normalize(a.text).let { t -> missing.count { it in t } * 2 } + SearchText.normalize(a.name).let { t -> missing.count { it in t } } }
            ?.takeIf { a -> SearchText.normalize(a.name + " " + a.text).let { t -> missing.any { it in t } } }
        return if (f == null) SearchResult(n, SearchText.snippet(text, terms)) else SearchResult(n, if (f.text.isBlank()) "" else SearchText.snippet(f.text, missing + terms), f)
    }

    /** What the assistant may read: a note with its files. */
    class Found(val note: NoteContent, val files: List<AttachmentItem>, val score: Double)

    /**
     * The notes that fit [terms] best. A word that few notes contain counts more than one that is everywhere.
     * Locked notes, the Trash and [hidden] folders never take part, whatever the state of the lock is.
     */
    suspend fun relevant(terms: List<String>, hidden: Set<String>, limit: Int): List<Found> = withContext(Dispatchers.IO) {
        val words = terms.map(SearchText::normalize).filter { it.isNotBlank() }.distinct().take(16)
        if (words.isEmpty()) return@withContext emptyList()
        val args = ArrayList<Any>()
        val cols = words.joinToString(", ") { t ->
            val p = SearchText.likePattern(t); repeat(4) { args.add(p) }
            "(searchTitle LIKE ? ESCAPE '\\') * 3 + (tags LIKE ? ESCAPE '\\') * 2 + (searchText LIKE ? ESCAPE '\\') * 2 + (id IN (SELECT noteId FROM attachments WHERE searchText LIKE ? ESCAPE '\\'))"
        }
        class Row(val id: String, val folder: String?, val at: Long, val hits: IntArray)
        val rows = ArrayList<Row>(); var all = 0
        db.query(SimpleSQLiteQuery("SELECT id, folderId, updatedAt, $cols FROM notes WHERE deletedAt IS NULL AND isPrivate = 0", args.toTypedArray())).use { c ->
            while (c.moveToNext()) { all++; val h = IntArray(words.size) { c.getInt(it + 3) }; if (h.any { it > 0 }) rows.add(Row(c.getString(0), if (c.isNull(1)) null else c.getString(1), c.getLong(2), h)) }
        }
        val rare = DoubleArray(words.size) { i -> kotlin.math.ln(1.0 + all.toDouble() / (1 + rows.count { it.hits[i] > 0 })) }
        val newest = rows.maxOfOrNull { it.at } ?: 0
        fun score(r: Row) = r.hits.withIndex().sumOf { (i, h) -> h * rare[i] } * (1 + 0.15 / (1 + (newest - r.at) / (30.0 * DAY)))
        rows.filter { it.folder !in hidden }.map { it to score(it) }.sortedByDescending { it.second }.take(limit).mapNotNull { (r, s) -> readable(r.id, s) }
    }

    /** The notes changed last, under the same rules. */
    suspend fun newest(hidden: Set<String>, limit: Int, except: Set<String>): List<Found> = withContext(Dispatchers.IO) {
        active.first().filter { !it.isPrivate && it.folderId !in hidden && it.id !in except }.sortedByDescending { it.updatedAt }.take(limit).mapNotNull { readable(it.id, 0.0) }
    }

    private suspend fun readable(id: String, score: Double): Found? {
        val e = dao.get(id)?.takeIf { !it.isPrivate && it.deletedAt == null } ?: return null
        return Found(try { content(e) } catch (x: DamagedDataException) { return null }, att.forNote(id).map(::toItem), score)
    }

    companion object {
        fun between(a: Double?, b: Double?): Double = when { a != null && b != null -> (a + b) / 2; a != null -> a + 1; b != null -> b - 1; else -> 0.0 }

        fun withTags(c: NoteContent, add: List<String>, remove: List<String>): NoteContent {
            var title = c.title; var doc = c.doc
            for (t in remove) { title = Tags.rename(title, t, null).trim(); doc = Tags.rename(doc, t, null) }
            val have = Tags.of(title, doc).map { Tags.key(it) }.toSet()
            val new = add.mapNotNull { Tags.clean(it) }.distinctBy { Tags.key(it) }.filter { Tags.key(it) !in have }
            if (new.isNotEmpty()) {
                val line = new.joinToString(" ") { "#$it" }
                val last = doc.blocks.lastOrNull()
                val onlyTags = last != null && last.type.hasText && last.text.isNotBlank() && last.text.trim().split(' ').all { it.startsWith("#") }
                doc = if (onlyTags) doc.copy(blocks = doc.blocks.dropLast(1) + last!!.copy(runs = last.runs + app.mynotes.domain.Run(" $line")))
                else doc.copy(blocks = (if (doc.isBlank) emptyList() else doc.blocks) + Block.line(line))
            }
            return c.copy(title = title, doc = doc)
        }

        private fun cleanTitle(s: String) = s.replace('\n', ' ').trim().take(MAX_TITLE)

        fun preview(doc: RichDoc): String {
            val sb = StringBuilder()
            for (b in doc.blocks) {
                val t = b.text.trim()
                if (t.isEmpty()) continue
                if (sb.isNotEmpty()) sb.append('\n')
                sb.append(t)
                if (sb.length >= PREVIEW) break
            }
            var end = minOf(sb.length, PREVIEW)
            if (end in 1 until sb.length && sb[end - 1].isHighSurrogate()) end--
            return sb.substring(0, end)
        }

        /** Longest text kept for one file, see [FileText.MAX]. */
        const val MAX_FILE_TEXT = FileText.MAX
        const val TRASH_DAYS = 30L
        const val DAY = 86_400_000L
        const val MAX_TITLE = 300
        private const val PREVIEW = 240
        internal val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
    }
}
