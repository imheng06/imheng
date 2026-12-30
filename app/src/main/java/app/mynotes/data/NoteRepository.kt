package app.mynotes.data

import androidx.room.withTransaction
import androidx.sqlite.db.SimpleSQLiteQuery
import app.mynotes.data.db.AppDatabase
import app.mynotes.data.db.AttachmentEntity
import app.mynotes.data.db.ImportRecord
import app.mynotes.data.db.NoteEntity
import app.mynotes.data.db.NoteRow
import app.mynotes.data.files.AttachmentStore
import app.mynotes.data.files.StagedFile
import app.mynotes.domain.RichDoc
import app.mynotes.domain.SearchText
import app.mynotes.security.DamagedDataException
import app.mynotes.security.Vault
import app.mynotes.security.VaultLockedException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.util.UUID

data class SearchResult(val note: NoteItem, val snippet: String)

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
        )
    }

    private fun readHead(b: ByteArray): PrivateHead? = try {
        json.decodeFromString(PrivateHead.serializer(), vault.decrypt(b).decodeToString())
    } catch (e: VaultLockedException) { null } catch (e: DamagedDataException) { null }

    // --- Reading and writing content ---------------------------------------------------------------------

    /** Throws [VaultLockedException] for a private note while locked. */
    suspend fun load(id: String): NoteContent? = withContext(Dispatchers.IO) { dao.get(id)?.let(::content) }

    private fun content(n: NoteEntity): NoteContent {
        val body = if (n.isPrivate) json.decodeFromString(PrivateBody.serializer(), vault.decrypt(n.cipher!!).decodeToString())
        else PrivateBody(n.title, RichDoc.fromJson(n.doc))
        return NoteContent(n.id, n.folderId, body.title, body.doc, n.pinned, n.isPrivate, n.createdAt, n.updatedAt, n.deletedAt, n.rev)
    }

    private fun entity(c: NoteContent): NoteEntity {
        val title = cleanTitle(c.title)
        val doc = c.doc.normalized()
        val text = doc.plainText
        require(text.length <= RichDoc.MAX_CHARS) { "Note is too long" }
        val preview = preview(doc)
        return if (c.isPrivate) NoteEntity(
            c.id, c.folderId, "", "", "", "", "", "", 0, 0, c.pinned, true,
            vault.encrypt(json.encodeToString(PrivateHead.serializer(), PrivateHead(title, preview)).encodeToByteArray()),
            vault.encrypt(json.encodeToString(PrivateBody.serializer(), PrivateBody(title, doc)).encodeToByteArray()),
            c.createdAt, c.updatedAt, c.deletedAt, c.rev,
        ) else NoteEntity(
            c.id, c.folderId, title, doc.toJson(), text, SearchText.normalize(title), SearchText.normalize(text), preview,
            doc.checkTotal, doc.checkDone, c.pinned, false, null, null, c.createdAt, c.updatedAt, c.deletedAt, c.rev,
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
            }
            val new = old.copy(title = clean, doc = doc, updatedAt = now(), rev = e.rev + 1)
            dao.update(entity(new))
            SaveResult(new.rev, new.updatedAt, copy)
        }
    }

    /** Changes title or content in one step, for example when Claude edits a note. */
    suspend fun edit(id: String, change: (NoteContent) -> NoteContent): NoteContent? = withContext(Dispatchers.IO) {
        db.withTransaction {
            val old = dao.get(id)?.let(::content) ?: return@withTransaction null
            val new = change(old).copy(id = id, isPrivate = old.isPrivate, rev = old.rev + 1, updatedAt = now())
            dao.update(entity(new))
            new
        }
    }

    // --- Organising --------------------------------------------------------------------------------------

    suspend fun setPinned(ids: Collection<String>, pinned: Boolean) = each(ids) { dao.setPinned(it, pinned) }
    suspend fun move(ids: Collection<String>, folderId: String?) = each(ids) { dao.setFolder(it, folderId) }
    suspend fun trash(ids: Collection<String>) = each(ids) { dao.setDeleted(it, now()) }
    suspend fun restore(ids: Collection<String>) = each(ids) { dao.setDeleted(it, null) }

    private suspend fun each(ids: Collection<String>, block: suspend (List<String>) -> Unit) =
        db.withTransaction { ids.chunked(500).forEach { block(it) } }

    suspend fun deleteForever(ids: Collection<String>) = withContext(Dispatchers.IO) {
        for (part in ids.chunked(500)) {
            val names = att.forNotes(part).map { it.fileName }
            db.withTransaction {
                db.misc().scrubLog(part)
                db.misc().forgetImports(part)
                dao.delete(part)
            }
            files.delete(names)
        }
    }

    suspend fun emptyTrash() = deleteForever(dao.trashedIds())
    suspend fun purgeExpired() = deleteForever(dao.expired(now() - TRASH_DAYS * DAY))

    /** Removes files nothing refers to any more, left behind by a crash. */
    suspend fun sweepFiles() = withContext(Dispatchers.IO) { files.sweep(att.allFileNames().toSet()) }

    // --- Private notes -----------------------------------------------------------------------------------

    /** Encrypts or decrypts a note with all its files. The old files are deleted once the change is stored. */
    suspend fun setPrivate(id: String, private: Boolean) = withContext(Dispatchers.IO) {
        if (!vault.isUnlocked) throw VaultLockedException()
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
                if (private) { db.misc().scrubLog(listOf(id)); db.misc().forgetImports(listOf(id)) }
            }
        } catch (t: Throwable) {
            files.delete(ready.map { it.second })
            throw t
        }
        files.delete(ready.map { it.first.fileName })
        if (private) db.flushLog()
    }

    private fun convert(a: AttachmentEntity, fileName: String, private: Boolean): AttachmentEntity {
        val m = meta(a)
        return attachment(a.id, a.noteId, fileName, m.name, m.sha256, a.mime, a.size, a.width, a.height, private, a.createdAt)
    }

    private fun meta(a: AttachmentEntity): PrivateFileMeta =
        if (a.isPrivate) json.decodeFromString(PrivateFileMeta.serializer(), vault.decrypt(a.meta!!).decodeToString())
        else PrivateFileMeta(a.name, a.sha256)

    // --- Attachments -------------------------------------------------------------------------------------

    fun attachment(
        id: String, noteId: String, fileName: String, name: String, sha: String, mime: String, size: Long,
        w: Int, h: Int, private: Boolean, createdAt: Long,
    ) = if (private) AttachmentEntity(
        id, noteId, fileName, "", "", mime, size, "", w, h, true,
        vault.encrypt(json.encodeToString(PrivateFileMeta.serializer(), PrivateFileMeta(name, sha)).encodeToByteArray()), createdAt,
    ) else AttachmentEntity(id, noteId, fileName, name, SearchText.normalize(name), mime, size, sha, w, h, false, null, createdAt)

    fun attachments(noteId: String): Flow<List<AttachmentItem>> =
        combine(att.observe(noteId), vault.state) { l, _ -> l.map(::toItem) }.flowOn(Dispatchers.IO)

    suspend fun attachmentsNow(noteId: String): List<AttachmentItem> = withContext(Dispatchers.IO) { att.forNote(noteId).map(::toItem) }

    private fun toItem(a: AttachmentEntity): AttachmentItem {
        val name = try { meta(a).name } catch (e: VaultLockedException) { "" } catch (e: DamagedDataException) { "" }
        return AttachmentItem(a.id, a.noteId, name, a.mime, a.size, a.width, a.height, a.isPrivate)
    }

    suspend fun attachmentEntity(id: String): AttachmentEntity? = att.get(id)

    /** Attaches a completely copied file. The note must exist; a private note needs a file staged encrypted. */
    suspend fun attach(noteId: String, staged: StagedFile, name: String, mime: String, w: Int = 0, h: Int = 0): AttachmentItem = withContext(Dispatchers.IO) {
        val private = dao.get(noteId)?.isPrivate ?: throw IllegalStateException("Note does not exist")
        val fileName = files.commit(staged)
        try {
            val a = attachment(UUID.randomUUID().toString(), noteId, fileName, name, staged.sha256, mime, staged.size, w, h, private, now())
            db.withTransaction { att.insert(a); touch(noteId) }
            toItem(a)
        } catch (t: Throwable) { files.delete(listOf(fileName)); throw t }
    }

    /** A file ready to be stored together with a new note. */
    class NewFile(val staged: StagedFile, val name: String, val mime: String, val width: Int = 0, val height: Int = 0)

    /** Creates a note with all its files in one step: either everything is stored or nothing. */
    suspend fun createWithFiles(title: String, doc: RichDoc, folderId: String?, list: List<NewFile>, importHash: String? = null): String = withContext(Dispatchers.IO) {
        val names = ArrayList<String>()
        try {
            list.forEach { names.add(files.commit(it.staged)) }
            db.withTransaction {
                val id = create(title, doc, folderId).id
                list.forEachIndexed { i, f ->
                    // The index keeps the order in which the files were shared.
                    att.insert(attachment(UUID.randomUUID().toString(), id, names[i], f.name, f.staged.sha256, f.mime, f.staged.size, f.width, f.height, false, now() + i))
                }
                if (importHash != null) db.misc().putImport(ImportRecord(importHash, id, now()))
                id
            }
        } catch (t: Throwable) { files.delete(names); throw t }
    }

    /** The note that an identical earlier import created, if it still exists. */
    suspend fun importedBefore(hash: String): Boolean = db.misc().importRecord(hash)?.let { dao.get(it.noteId) != null } ?: false

    suspend fun removeAttachment(id: String) = withContext(Dispatchers.IO) {
        val a = att.get(id) ?: return@withContext
        db.withTransaction { att.delete(id); touch(a.noteId) }
        files.delete(listOf(a.fileName))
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
            repeat(3) { args.add(p) }
            val inFolders = folderNames.filterValues { t in it }.keys.take(200)
            val f = if (inFolders.isEmpty()) "" else " OR folderId IN (${inFolders.joinToString(",") { "?" }})".also { args.addAll(inFolders) }
            "(searchTitle LIKE ? ESCAPE '\\' OR searchText LIKE ? ESCAPE '\\' OR id IN (SELECT noteId FROM attachments WHERE searchName LIKE ? ESCAPE '\\')$f)"
        }
        args.add(limit)
        val hits = dao.searchIds(SimpleSQLiteQuery("SELECT id, ($score) AS score FROM notes WHERE deletedAt IS NULL AND isPrivate = 0 AND $where ORDER BY score DESC, updatedAt DESC LIMIT ?", args.toTypedArray()))
        val rows = hits.map { it.id }.chunked(500).flatMap { dao.rows(it) }.associateBy { it.id }
        val open = hits.mapNotNull { h -> rows[h.id]?.let { SearchResult(toItem(it), SearchText.snippet(dao.plainText(h.id).orEmpty(), terms)) } }

        if (!includePrivate || !vault.isUnlocked) return@withContext open
        val secret = dao.privateIds().mapNotNull { id ->
            val c = try { load(id) } catch (e: VaultLockedException) { null } catch (e: DamagedDataException) { null } ?: return@mapNotNull null
            val text = c.doc.plainText
            val hay = listOf(SearchText.normalize(c.title), SearchText.normalize(text), folderNames[c.folderId].orEmpty()) +
                att.forNote(id).map { SearchText.normalize(toItem(it).name) }
            if (terms.all { t -> hay.any { t in it } }) dao.rows(listOf(id)).firstOrNull()?.let { SearchResult(toItem(it), SearchText.snippet(text, terms)) } else null
        }
        (secret + open).take(limit)
    }

    companion object {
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

        const val TRASH_DAYS = 30L
        const val DAY = 86_400_000L
        const val MAX_TITLE = 300
        private const val PREVIEW = 240
        internal val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
    }
}
