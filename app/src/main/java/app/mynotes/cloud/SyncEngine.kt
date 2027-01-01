package app.mynotes.cloud

import androidx.room.withTransaction
import app.mynotes.backup.BackupFolder
import app.mynotes.backup.BackupFormat
import app.mynotes.backup.BackupNote
import app.mynotes.data.NoteRepository
import app.mynotes.data.db.AppDatabase
import app.mynotes.data.db.AttachmentEntity
import app.mynotes.data.db.FolderEntity
import app.mynotes.data.db.NoteEntity
import app.mynotes.data.db.SyncDirty
import app.mynotes.data.db.SyncState
import app.mynotes.data.files.AttachmentStore
import app.mynotes.domain.RichDoc
import app.mynotes.domain.SearchText
import app.mynotes.domain.Tags
import app.mynotes.security.SealedKey
import app.mynotes.security.Vault
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.UUID
import kotlin.coroutines.coroutineContext

/** An attachment as the cloud keeps it. [blob] is the checksum of the stored bytes; for private files that is the encrypted form. */
@Serializable
data class CloudFile(
    val id: String, val note: String, val blob: String, val name: String = "", val mime: String, val size: Long, val sha256: String = "",
    val width: Int = 0, val height: Int = 0, val private: Boolean = false, val meta: String? = null, val createdAt: Long,
    val ref: String? = null, val parentId: String? = null, val text: String = "", val extra: String = "",
)

/** [waiting] files wait for Wi-Fi ([held] of them to be sent), [failed] items could not be sent, [copies] notes were kept twice because both sides changed them. */
data class SyncReport(val received: Int = 0, val sent: Int = 0, val copies: Int = 0, val waiting: Int = 0, val failed: Int = 0, val otherVault: Boolean = false, val held: Int = 0, /** Large changes by the AI that wait for a yes. */ val asks: Int = 0, /** The cloud has no room for more files; notes still go up. */ val filesFull: Boolean = false)

/**
 * Keeps this phone and the cloud the same. The phone's database is always the one the app works with; this
 * class only carries changes across. Triggers in the database note what changed, so nothing can be forgotten,
 * and an item stays noted until the cloud has confirmed it.
 */
class SyncEngine(private val db: AppDatabase, private val files: AttachmentStore, private val vault: Vault) {
    private val dao = db.sync()
    private val one = Mutex()

    /** Forgets what the cloud knows, so that the next run compares everything. Notes are not touched. */
    suspend fun reset() = one.withLock { db.withTransaction { dao.clear(); dao.markAll() } }

    suspend fun run(api: CloudApi, withFiles: Boolean, progress: (Int, Int) -> Unit = { _, _ -> }): SyncReport = one.withLock {
        withContext(Dispatchers.IO) {
            val r = Run(api, withFiles, progress)
            r.pull(); r.fetchFiles()
            // A conflict brings the newer version along; the merged one is sent in the next round.
            var round = 0
            while (r.push() && ++round < 6) Unit
            r.pull(); r.fetchFiles()
            // Another phone locked a note: nothing readable of it may stay in the database file.
            if (r.locked) db.flushLog()
            r.report()
        }
    }

    private inner class Run(val api: CloudApi, val withFiles: Boolean, val progress: (Int, Int) -> Unit) {
        var received = 0; var sent = 0; var copies = 0; var locked = false
        val failed = HashSet<String>(); var otherVault = false; var asks = 0; var filesFull = false

        suspend fun report(): SyncReport {
            val held = if (withFiles) 0 else dao.dirty().count { it.key.startsWith("a:") && it.key !in failed }
            return SyncReport(received, sent, copies, dao.pending().count { it.key !in failed } + held, failed.size, otherVault, held, asks, filesFull)
        }

        // --- From the cloud ------------------------------------------------------------------------------

        suspend fun pull() {
            while (true) {
                val at = dao.state(CURSOR)?.version ?: 0
                val c = api.changes(at); asks = c.held
                coroutineContext.ensureActive()
                val gone = ArrayList<String>()
                c.items.firstOrNull { it.key == VAULT && (dao.state(VAULT)?.version ?: 0) < it.ver }?.let { receiveVault(it.ver, it.data) }
                db.withTransaction {
                    // A note must exist before its files.
                    for (i in c.items.sortedBy { ORDER.indexOf(it.key[0]) }) if ((dao.state(i.key)?.version ?: 0) < i.ver) receive(i.key, i.ver, i.data, gone)
                    dao.put(SyncState(CURSOR, maxOf(at, c.seq), null))
                }
                removeUnused(gone)
                if (!c.more) break
                progress(received, 0)
            }
            // A folder deleted elsewhere while a note was moved into it here.
            db.notes().freeOrphans()
        }

        /** Takes one item over, or merges it if it was changed here too. Runs inside a transaction. */
        suspend fun receive(key: String, ver: Long, raw: String?, gone: MutableList<String>) {
            val id = key.drop(2)
            if (key == VAULT) { receiveVault(ver, raw); return }
            val theirs = raw?.let { clean(key, it) }
            if (theirs != null && PRIVATE in theirs && !vaultFits()) { otherVault = true; return }
            val changed = dao.isDirty(key); val known = dao.state(key)
            // If the answer to the last attempt was lost, the cloud's version is simply what this phone sent.
            val base = if (known?.sent != null && theirs != null && same(key, known.sent, theirs)) theirs else fill(key, known?.base, theirs)
            val mine = if (changed) encode(key) else null
            if (!changed || mine == theirs) {
                val done = apply(key, id, theirs, gone)
                dao.put(SyncState(key, ver, if (done) keep(key, theirs) else theirs, !done)); dao.forget(key); received++
                return
            }
            if (theirs == null) {
                // Deleted there, changed here: it comes back, together with its files.
                dao.put(SyncState(key, ver, null))
                if (key[0] == 'n') db.attachments().forNote(id).forEach { if (!dao.isDirty("a:" + it.id)) dao.mark(SyncDirty("a:" + it.id, 1)) }
                return
            }
            if (mine == null && base == theirs) { dao.put(SyncState(key, ver, theirs)); return } // only the deletion is new
            if (mine == null) { dao.put(SyncState(key, ver, theirs, !apply(key, id, theirs, gone))); dao.forget(key); received++
                if (key[0] == 'n') dao.filesOf(id).forEach { dao.put(it.copy(pending = true)); dao.forget(it.key) }
                return
            } // deleted here, changed there: likewise
            val result = if (key[0] == 'n') {
                val m = Merge.notes(base?.let(::note), note(mine), note(theirs))
                if (m.copy != null) { keepCopy(id, m.copy); copies++ }
                json.encodeToString(BackupNote.serializer(), m.note)
            } else clean(key, Merge.fields(base, mine, theirs))
            val done = apply(key, id, result, gone)
            dao.put(SyncState(key, ver, if (done) keep(key, theirs) else theirs, !done)); received++
            // Applying marked it as changed. That is right only if something is left to tell the cloud.
            if (result == theirs) dao.forget(key) else dao.mark(SyncDirty(key, (dao.dirtyCount(key) ?: 0) + 1))
        }

        private suspend fun receiveVault(ver: Long, raw: String?) {
            val theirs = raw?.let { json.decodeFromString(SealedKey.serializer(), it) }
            val mine = vault.sealedKey
            when {
                theirs == null -> dao.put(SyncState(VAULT, ver, null))
                mine == null -> { vault.adopt(theirs); dao.put(SyncState(VAULT, ver, raw)); dao.forget(VAULT) }
                mine.vaultId != theirs.vaultId -> { otherVault = true; dao.put(SyncState(VAULT, ver, raw)); dao.forget(VAULT) }
                // The password was changed on another phone, unless it was also changed here since.
                !dao.isDirty(VAULT) -> { if (mine != theirs) vault.replaceSealedKey(theirs); dao.put(SyncState(VAULT, ver, raw)); dao.forget(VAULT) }
                else -> dao.put(SyncState(VAULT, ver, raw))
            }
        }

        private suspend fun vaultFits(): Boolean {
            val cloud = dao.state(VAULT)?.base?.let { json.decodeFromString(SealedKey.serializer(), it).vaultId } ?: return true
            return vault.sealedKey?.vaultId == cloud
        }

        /** What to remember of an item: without its content if it was locked on this phone in the meantime. */
        private suspend fun keep(key: String, data: String?): String? = when {
            data == null || PRIVATE in data -> data
            key[0] == 'n' && db.notes().get(key.drop(2))?.isPrivate == true || key[0] == 'a' && db.attachments().get(key.drop(2))?.isPrivate == true -> { locked = true; strip(key, data) }
            else -> data
        }

        /** Stores an item of the cloud. False if its file has to be fetched first. */
        private suspend fun apply(key: String, id: String, data: String?, gone: MutableList<String>): Boolean {
            when (key[0]) {
                'f' -> if (data == null) db.folders().delete(listOf(id)) else {
                    val f = json.decodeFromString(BackupFolder.serializer(), data)
                    val e = FolderEntity(id, f.parentId, f.name, f.color, f.pinned, f.aiHidden, f.rule, f.position, f.createdAt, f.updatedAt, f.icon)
                    if (db.folders().get(id) == null) db.folders().insert(e) else db.folders().update(e)
                }
                'n' -> if (data == null) {
                    val names = db.attachments().forNote(id)
                    names.forEach { gone.add(it.fileName) }
                    db.misc().forgetImports(listOf(id)); db.notes().delete(listOf(id))
                    // The database noted the files as deleted here too; the cloud knows already.
                    names.forEach { dao.forget("a:" + it.id) }
                } else write(id, note(data))
                'a' -> {
                    val old = db.attachments().get(id)
                    if (data == null) { if (old != null) { gone.add(old.fileName); db.attachments().delete(id) }; return true }
                    val f = json.decodeFromString(CloudFile.serializer(), data)
                    if (db.notes().get(f.note) == null) return false
                    val name = old?.takeIf { blobOf(it) == f.blob }?.fileName ?: (if (f.private) null else db.attachments().sameContent(f.blob, f.size)?.takeIf { files.file(it).length() == f.size }) ?: return false
                    if (old != null && old.fileName != name) gone.add(old.fileName)
                    put(f, name)
                }
            }
            return true
        }

        private suspend fun put(f: CloudFile, fileName: String) {
            val e = AttachmentEntity(f.id, f.note, fileName, f.name, SearchText.normalize(f.name), f.mime, f.size, f.sha256, f.width, f.height, f.private, f.meta?.let(Vault::unb64), f.createdAt, f.ref ?: f.id, f.parentId, f.text, SearchText.normalize(f.text), f.extra)
            if (db.attachments().get(f.id) == null) db.attachments().insert(e) else db.attachments().update(e)
        }

        private suspend fun write(id: String, n: BackupNote, asNew: Boolean = false) {
            val old = if (asNew) null else db.notes().get(id)
            val doc = if (n.private) RichDoc.EMPTY else RichDoc.fromJson(n.doc); val text = doc.plainText
            val head = n.head?.let(Vault::unb64); val cipher = n.cipher?.let(Vault::unb64)
            // An open editor watches the revision and loads the new text.
            val same = old != null && old.isPrivate == n.private && old.title == n.title && (if (n.private) old.cipher.contentEquals(cipher) else old.doc == n.doc)
            val e = NoteEntity(
                id, n.folderId, n.title, if (n.private) "" else n.doc, text, SearchText.normalize(n.title), SearchText.normalize(text), if (n.private) "" else NoteRepository.preview(doc), doc.checkTotal, doc.checkDone,
                n.pinned, n.private, head, cipher, n.createdAt, n.updatedAt, n.deletedAt, if (n.private) "" else Tags.join(Tags.of(n.title, doc)), n.archived, old?.viewedAt ?: 0, n.position,
                doc.blocks.any { it.embed?.table != null }, n.paper, if (old == null) 1 else if (same) old.rev else old.rev + 1, n.icon,
            )
            if (old == null) db.notes().insert(e) else db.notes().update(e)
            if (old != null && !old.isPrivate && n.private) locked = true
        }

        /** Keeps this phone's version as a second note with the same files. */
        private suspend fun keepCopy(id: String, mine: BackupNote) {
            val copy = UUID.randomUUID().toString()
            write(copy, mine.copy(id = copy, title = if (mine.private) "" else (mine.title + " (2)").trim(), pinned = false), asNew = true)
            db.attachments().forNote(id).forEach { db.attachments().insert(it.copyFor(UUID.randomUUID().toString(), copy)) }
        }

        suspend fun fetchFiles() {
            val list = dao.pending()
            for ((n, s) in list.withIndex()) {
                val f = json.decodeFromString(CloudFile.serializer(), s.base ?: continue)
                if (db.notes().get(f.note) == null) continue
                if (!withFiles && f.size > SMALL) continue
                progress(n, list.size)
                val staged = try {
                    files.ensureSpace(f.size)
                    files.stage(Download(api, f.blob).stream())
                } catch (e: CloudException) { if (e.code == "missing") { failed.add(s.key); continue } else throw e }
                if (staged.sha256 != f.blob) { staged.file.delete(); failed.add(s.key); continue }
                val name = files.commit(staged); val gone = ArrayList<String>()
                db.withTransaction {
                    val now = dao.state(s.key)
                    // It may have been changed or removed while it was being fetched.
                    if (now == null || !now.pending || now.base != s.base || db.notes().get(f.note) == null) { gone.add(name); return@withTransaction }
                    db.attachments().get(f.id)?.let { gone.add(it.fileName) }
                    put(f, name)
                    dao.put(SyncState(s.key, now.version, now.base)); dao.forget(s.key); received++
                }
                removeUnused(gone)
            }
        }

        // --- To the cloud --------------------------------------------------------------------------------

        /** Returns true if something changed again or was in conflict, so that another round is needed. */
        suspend fun push(): Boolean {
            val dirty = dao.dirty().filter { it.key !in failed }.sortedBy { ORDER.indexOf(it.key[0]) }
            var again = false; var done = 0
            var batch = ArrayList<Triple<SyncDirty, SyncState?, String?>>(); var size = 0
            suspend fun flush() {
                if (batch.isEmpty()) return
                coroutineContext.ensureActive()
                db.withTransaction { for ((d, s, data) in batch) dao.put((s ?: SyncState(d.key, 0, null)).copy(sent = keep(d.key, data))) }
                val results = api.push(batch.map { (d, s, data) -> Triple(d.key, s?.version ?: 0, data) })
                if (results.size != batch.size) throw CloudException("server")
                val gone = ArrayList<String>()
                db.withTransaction {
                    results.forEachIndexed { i, r ->
                        val (d, _, data) = batch[i]
                        when (r.status) {
                            "ok" -> { dao.put(SyncState(d.key, r.ver, keep(d.key, data))); dao.clean(d.key, d.n); sent++; if (dao.isDirty(d.key)) again = true }
                            "conflict" -> { if (r.ver == 0L) dao.drop(d.key) else receive(d.key, r.ver, r.data, gone); again = true }
                            else -> failed.add(d.key)
                        }
                    }
                }
                removeUnused(gone)
                done += batch.size; progress(done, dirty.size)
                batch = ArrayList(); size = 0
            }
            for (part in dirty.chunked(100)) {
                val ready = HashMap<String, CloudFile>()
                for (d in part) if (d.key[0] == 'a') db.attachments().get(d.key.drop(2))?.let { cloudFile(it)?.let { f -> ready[d.key] = f } ?: failed.add(d.key) }
                val missing = if (ready.isEmpty()) emptySet() else api.missing(ready.values.map { it.blob }.distinct()).toMutableSet()
                for (d in part) {
                    // Whether a note stays decides what happens to its files, so the answer for the notes comes first.
                    if (batch.isNotEmpty() && batch.last().first.key[0] != d.key[0]) flush()
                    if (d.key in failed || !dao.isDirty(d.key)) continue
                    val state = dao.state(d.key); val data = encode(d.key)
                    if (data == null && state?.base == null && state?.sent == null || data != null && data == state?.base && (state.sent == null || state.sent == data)) { dao.clean(d.key, d.n); continue }
                    if (data != null && PRIVATE in data && !vaultFits()) { otherVault = true; continue }
                    val f = ready[d.key]
                    if (f != null && f.blob in missing) {
                        if (!withFiles && f.size > SMALL) continue
                        val a = db.attachments().get(f.id) ?: continue
                        progress(done, dirty.size)
                        if (filesFull || !upload(files.file(a.fileName), f.blob)) { failed.add(d.key); continue }
                        (missing as MutableSet).remove(f.blob)
                    }
                    if (size + (data?.length ?: 0) > 1_000_000 || batch.size >= 100) flush()
                    batch.add(Triple(d, state, data)); size += data?.length ?: 0
                }
            }
            flush()
            return again
        }

        private suspend fun upload(f: File, blob: String): Boolean {
            val size = f.length(); val parts = maxOf(1, ((size + PART - 1) / PART).toInt()); val buf = ByteArray(PART)
            f.inputStream().use { s -> for (i in 0 until parts) { coroutineContext.ensureActive(); val n = s.readNBytes(buf, 0, PART); try { api.upload(blob, i, parts, size, buf, n) } catch (e: CloudException) { if (e.code == "files_full") filesFull = true; if (filesFull || e.code == "damaged") return false else throw e } } }
            return true
        }
    }

    /** Reads a file of the cloud part by part. */
    private class Download(val api: CloudApi, val hash: String) {
        fun stream(): InputStream = object : InputStream() {
            private var part = 0; private var parts = 1; private var buf = ByteArray(0); private var at = 0
            private fun more(): Boolean {
                while (at >= buf.size) { if (part >= parts) return false; val (b, n) = kotlinx.coroutines.runBlocking { api.download(hash, part) }; buf = b; parts = n; at = 0; part++ }
                return true
            }
            override fun read(): Int = if (more()) buf[at++].toInt() and 0xff else -1
            override fun read(b: ByteArray, off: Int, len: Int): Int { if (len == 0) return 0; if (!more()) return -1; val n = minOf(len, buf.size - at); buf.copyInto(b, off, at, at + n); at += n; return n }
        }
    }

    private suspend fun removeUnused(names: List<String>) { if (names.isNotEmpty()) { val used = names.chunked(500).flatMap { db.attachments().stillUsed(it) }.toSet(); files.delete(names.filter { it !in used }) } }

    // --- How items look in the cloud ---------------------------------------------------------------------

    private fun note(s: String) = json.decodeFromString(BackupNote.serializer(), s)

    /** Brings what another device or an AI wrote into exactly the form this app writes, so that equal means equal. */
    private fun clean(key: String, s: String): String = when (key[0]) {
        'f' -> json.encodeToString(BackupFolder.serializer(), json.decodeFromString(BackupFolder.serializer(), s))
        'n' -> json.encodeToString(BackupNote.serializer(), note(s).let { if (it.private) it.copy(title = "", doc = "", icon = "") else it.copy(doc = RichDoc.fromJson(it.doc).toJson()) })
        else -> json.encodeToString(CloudFile.serializer(), json.decodeFromString(CloudFile.serializer(), s))
    }

    /** The item as it is on this phone, or null if it does not exist (any more). */
    private suspend fun encode(key: String): String? {
        val id = key.drop(2)
        return when (key[0]) {
            'v' -> vault.sealedKey?.let { json.encodeToString(SealedKey.serializer(), it) }
            'f' -> db.folders().get(id)?.let { json.encodeToString(BackupFolder.serializer(), BackupFolder(it.id, it.parentId, it.name, it.color, it.pinned, it.aiHidden, it.rule, it.position, it.createdAt, it.updatedAt, it.icon)) }
            'n' -> db.notes().get(id)?.let { json.encodeToString(BackupNote.serializer(), BackupNote(it.id, it.folderId, it.title, it.doc, it.pinned, it.isPrivate, it.cipherHead?.let(Vault::b64), it.cipher?.let(Vault::b64), it.createdAt, it.updatedAt, it.deletedAt, emptyList(), it.archived, it.position, it.paper, it.icon)) }
            else -> db.attachments().get(id)?.let(::cloudFile)?.let { json.encodeToString(CloudFile.serializer(), it) }
        }
    }

    /** Null if the file itself is missing on this phone. */
    private fun cloudFile(a: AttachmentEntity): CloudFile? = blobOf(a)?.let { CloudFile(a.id, a.noteId, it, a.name, a.mime, a.size, a.sha256, a.width, a.height, a.isPrivate, a.meta?.let(Vault::b64), a.createdAt, a.ref, a.parentId, a.text, a.extra) }

    private fun blobOf(a: AttachmentEntity): String? {
        val f = files.file(a.fileName)
        if (!f.isFile) return null
        if (!a.isPrivate) return a.sha256
        val md = MessageDigest.getInstance("SHA-256"); val b = ByteArray(64 * 1024)
        try { f.inputStream().use { while (true) { val n = it.read(b); if (n < 0) break; md.update(b, 0, n) } } } catch (e: IOException) { return null }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        private val json = BackupFormat.json
        private const val PRIVATE = "\"private\":true"

        /**
         * What the cloud last had, without anything that says what is in the note or file. Kept for notes that were
         * locked since: the dates are enough to notice whether somebody else changed them as well.
         */
        fun strip(key: String, s: String): String = when {
            PRIVATE in s -> s
            key[0] == 'n' -> json.encodeToString(BackupNote.serializer(), json.decodeFromString(BackupNote.serializer(), s).copy(title = "", doc = "", icon = ""))
            key[0] == 'a' -> json.encodeToString(CloudFile.serializer(), json.decodeFromString(CloudFile.serializer(), s).copy(name = "", text = "", extra = "", sha256 = ""))
            else -> s
        }

        private fun same(key: String, remembered: String?, data: String) = remembered != null && (remembered == data || remembered == strip(key, data))

        /** Puts back what [strip] took out, as far as the cloud's version shows that nobody changed it. */
        private fun fill(key: String, base: String?, theirs: String?): String? {
            if (base == null || theirs == null || PRIVATE in base || PRIVATE in theirs || strip(key, base) != base) return base
            if (key[0] == 'n') { val b = json.decodeFromString(BackupNote.serializer(), base); val t = json.decodeFromString(BackupNote.serializer(), theirs); if (b.updatedAt == t.updatedAt) return json.encodeToString(BackupNote.serializer(), b.copy(title = t.title, doc = t.doc, icon = t.icon)) }
            if (key[0] == 'a') { val t = json.decodeFromString(CloudFile.serializer(), theirs); return json.encodeToString(CloudFile.serializer(), json.decodeFromString(CloudFile.serializer(), base).copy(name = t.name, text = t.text, extra = t.extra, sha256 = t.sha256)) }
            return base
        }

        private const val VAULT = "v:1"
        private const val CURSOR = "#cursor"
        private const val ORDER = "vfna"
        private const val PART = 1_000_000
        /** Small files are carried even without Wi-Fi. */
        private const val SMALL = 300_000
    }
}
