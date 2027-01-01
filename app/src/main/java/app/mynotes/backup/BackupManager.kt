package app.mynotes.backup

import app.mynotes.domain.MoneyKind
import app.mynotes.domain.Currency
import app.mynotes.domain.Amount
import app.mynotes.data.db.MoneyEntry
import androidx.room.withTransaction
import app.mynotes.data.FolderTree
import app.mynotes.data.NoteRepository
import app.mynotes.data.db.AppDatabase
import app.mynotes.data.db.AttachmentEntity
import app.mynotes.data.db.FolderEntity
import app.mynotes.data.db.NoteEntity
import app.mynotes.data.files.AttachmentStore
import app.mynotes.data.files.StagedFile
import app.mynotes.domain.RichDoc
import app.mynotes.domain.SearchText
import app.mynotes.domain.Tags
import app.mynotes.security.ChunkedCipher
import app.mynotes.security.DamagedDataException
import app.mynotes.security.SealedKey
import app.mynotes.security.Vault
import app.mynotes.security.VaultLockedException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.coroutines.coroutineContext

data class ExportReport(val notes: Int, val folders: Int, val files: Int, val missingFiles: Int, val money: Int = 0)

enum class NoteStatus { NEW, SAME, IN_TRASH, DIFFERENT }

data class RestorePreview(
    val manifest: Manifest,
    val status: Map<String, NoteStatus>,
    /** Private notes come from a different vault, so the password of that vault is needed to read them. */
    val foreignVault: Boolean,
) {
    val hasMoney get() = manifest.money > 0
    fun count(s: NoteStatus) = status.values.count { it == s }
}

enum class ConflictPolicy { KEEP_BOTH, KEEP_PHONE, USE_BACKUP }

data class RestoreReport(val added: Int, val replaced: Int, val copied: Int, val skipped: Int, val privateSkipped: Int, val adoptedVault: Boolean, /** Entries of the money book that were added or brought up to date. */ val money: Int = 0)

class BackupManager(
    private val db: AppDatabase,
    private val repo: NoteRepository,
    private val files: AttachmentStore,
    private val vault: Vault,
    private val appVersion: String,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val json = BackupFormat.json

    // --- Export ------------------------------------------------------------------------------------------

    /**
     * Writes everything, or only the notes in the folders [only] (with "" for notes without a folder), to
     * [out]. Private notes stay encrypted, so the vault may be locked.
     */
    suspend fun export(out: OutputStream, password: String?, only: Set<String>? = null, progress: (Float) -> Unit = {}): ExportReport = withContext(Dispatchers.IO) {
        val target = if (password.isNullOrEmpty()) out else {
            val key = Vault.randomBytes(32)
            val header = json.encodeToString(SealedKey.serializer(), Vault.seal("backup", key, password)).encodeToByteArray()
            out.write(BackupFormat.MAGIC); out.write(header.size shr 8); out.write(header.size and 0xff); out.write(header)
            ChunkedCipher.encrypting(key, out)
        }
        // One consistent picture of the database; the notes themselves are read one at a time.
        val all = db.folders().all()
        val folders = if (only == null) all else FolderTree(all).let { t -> all.filter { f -> f.id in only || only.any { it.isNotEmpty() && t.path(it).any { p -> p.id == f.id } } } }
        val ids = if (only == null) db.notes().allIds() else db.notes().allIds().filter { (db.notes().get(it)?.folderId ?: "") in only }
        val attachments = ids.chunked(500).flatMap { db.attachments().forNotes(it) }
        val (present, missing) = attachments.partition { files.file(it.fileName).isFile }
        // The money book does not belong to a folder, so it is only in a backup of everything.
        val money = if (only == null) db.money().all() else emptyList()
        val photos = money.filter { it.photo != null && files.file(it.photo).isFile }
        val bytes = present.sumOf { files.file(it.fileName).length() } + photos.sumOf { files.file(it.photo!!).length() }
        val names = db.money().names(); val repeats = db.money().repeats()
        val sums = LinkedHashMap<String, String>()
        var written = 0

        ZipOutputStream(target.buffered(128 * 1024)).use { zip ->
            zip.setLevel(Deflater.BEST_SPEED)
            fun entry(name: String, write: (OutputStream) -> Unit) {
                val md = MessageDigest.getInstance("SHA-256")
                zip.putNextEntry(ZipEntry(name))
                write(object : OutputStream() {
                    override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
                    override fun write(b: ByteArray, o: Int, l: Int) { md.update(b, o, l); zip.write(b, o, l) }
                })
                zip.closeEntry()
                sums[name] = hex(md.digest())
            }
            val privateCount = if (only == null) db.notes().privateCount() else ids.count { db.notes().get(it)?.isPrivate == true }
            val m = Manifest(BackupFormat.NAME, BackupFormat.VERSION, now(), appVersion, ids.size, folders.size, present.size + photos.size, bytes, privateCount, vault = vault.sealedKey?.takeIf { privateCount > 0 }, partial = only != null, money = money.size)
            entry(BackupFormat.MANIFEST) { it.write(json.encodeToString(Manifest.serializer(), m).encodeToByteArray()) }
            entry(BackupFormat.FOLDERS) { o ->
                o.write(json.encodeToString(ListSerializer(BackupFolder.serializer()), folders.map { BackupFolder(it.id, it.parentId, it.name, it.color, it.pinned, it.aiHidden, it.rule, it.position, it.createdAt, it.updatedAt, it.icon) }).encodeToByteArray())
            }
            var done = 0L
            for ((id, name) in present.map { it.id to it.fileName } + photos.map { PHOTO + it.id to it.photo!! }) {
                coroutineContext.ensureActive()
                entry(BackupFormat.FILES + id) { o ->
                    files.file(name).inputStream().use { copy(it, o) { n -> done += n; progress(0.9f * done / bytes.coerceAtLeast(1)) } }
                }
            }
            val byNote = present.groupBy { it.noteId }
            val lines = ByteArrayOutputStream()
            // Notes are written as one JSON object per line, so thousands of them never sit in memory together.
            val md = MessageDigest.getInstance("SHA-256")
            zip.putNextEntry(ZipEntry(BackupFormat.NOTES))
            for (id in ids) {
                coroutineContext.ensureActive()
                val n = db.notes().get(id) ?: continue
                lines.reset()
                lines.write(json.encodeToString(BackupNote.serializer(), toBackup(n, byNote[id].orEmpty())).encodeToByteArray()); lines.write('\n'.code)
                val b = lines.toByteArray()
                md.update(b); zip.write(b); written++
            }
            zip.closeEntry()
            sums[BackupFormat.NOTES] = hex(md.digest())
            if (only == null) entry(BackupFormat.MONEY) { o ->
                fun line(s: String) { o.write(s.encodeToByteArray()); o.write('\n'.code) }
                line(json.encodeToString(BackupMoney.serializer(), BackupMoney(names, repeats)))
                val seen = photos.mapTo(HashSet()) { it.id }
                money.forEach { line(json.encodeToString(MoneyEntry.serializer(), it.copy(photo = if (it.id in seen) PHOTO + it.id else null))) }
            }
            zip.putNextEntry(ZipEntry(BackupFormat.CHECKSUMS))
            zip.write(json.encodeToString(MapSerializer(String.serializer(), String.serializer()), sums).encodeToByteArray())
            zip.closeEntry()
        }
        progress(1f)
        ExportReport(written, folders.size, present.size + photos.size, missing.size + money.count { it.photo != null } - photos.size, money.size)
    }

    private fun toBackup(n: NoteEntity, a: List<AttachmentEntity>) = BackupNote(
        n.id, n.folderId, n.title, n.doc, n.pinned, n.isPrivate, n.cipherHead?.let(Vault::b64), n.cipher?.let(Vault::b64), n.createdAt, n.updatedAt, n.deletedAt,
        a.map { BackupFile(it.id, it.name, it.mime, it.size, it.sha256, it.width, it.height, it.isPrivate, it.meta?.let(Vault::b64), it.createdAt, it.ref, it.parentId, it.text, it.extra) },
        n.archived, n.position, n.paper, n.icon,
    )

    // --- Reading -----------------------------------------------------------------------------------------

    /** Receives the entries of a backup in file order. */
    private interface Visitor {
        fun manifest(m: Manifest) {}
        suspend fun folders(l: List<BackupFolder>) {}
        suspend fun file(id: String, input: InputStream) { val b = ByteArray(64 * 1024); while (input.read(b) >= 0) coroutineContext.ensureActive() }
        suspend fun note(n: BackupNote)
        suspend fun money(m: BackupMoney) {}
        suspend fun money(e: MoneyEntry) {}
    }

    private suspend fun read(raw: InputStream, password: String?, v: Visitor) {
        try {
            raw.buffered(64 * 1024).use { input ->
                input.mark(64)
                val head = input.readNBytes(BackupFormat.MAGIC.size)
                val zipInput: InputStream = if (head.contentEquals(BackupFormat.MAGIC)) {
                    if (password.isNullOrEmpty()) throw BackupException(BackupProblem.NEEDS_PASSWORD)
                    val size = (input.read() shl 8) or input.read()
                    val sealed = json.decodeFromString(SealedKey.serializer(), input.readNBytes(size).decodeToString())
                    ChunkedCipher.decrypting(Vault.open(sealed, password) ?: throw BackupException(BackupProblem.WRONG_PASSWORD), input)
                } else {
                    if (head.size < 4 || head[0] != 'P'.code.toByte() || head[1] != 'K'.code.toByte()) throw BackupException(BackupProblem.NOT_A_BACKUP)
                    input.reset(); input
                }
                readZip(ZipInputStream(zipInput), v)
            }
        } catch (e: BackupException) { throw e
        } catch (e: DamagedDataException) { throw BackupException(BackupProblem.DAMAGED, e)
        } catch (e: ZipException) { throw BackupException(BackupProblem.DAMAGED, e)
        } catch (e: EOFException) { throw BackupException(BackupProblem.DAMAGED, e)
        } catch (e: SerializationException) { throw BackupException(BackupProblem.DAMAGED, e)
        } catch (e: IllegalArgumentException) { throw BackupException(BackupProblem.DAMAGED, e) }
    }

    private suspend fun readZip(zip: ZipInputStream, v: Visitor) {
        val sums = HashMap<String, String>()
        var manifest: Manifest? = null
        var expected: Map<String, String>? = null
        var notes = 0
        while (true) {
            val e = zip.nextEntry ?: break
            if (manifest == null && e.name != BackupFormat.MANIFEST) throw BackupException(BackupProblem.NOT_A_BACKUP)
            val md = MessageDigest.getInstance("SHA-256")
            val body = object : FilterInputStream(zip) {
                override fun read(): Int { val b = ByteArray(1); return if (read(b, 0, 1) < 0) -1 else b[0].toInt() and 0xff }
                override fun read(b: ByteArray, o: Int, l: Int): Int = super.read(b, o, l).also { if (it > 0) md.update(b, o, it) }
                override fun close() {}
            }
            when {
                e.name == BackupFormat.MANIFEST -> {
                    val m = try { json.decodeFromString(Manifest.serializer(), small(body)) } catch (x: SerializationException) { throw BackupException(BackupProblem.NOT_A_BACKUP, x) }
                    if (m.format != BackupFormat.NAME) throw BackupException(BackupProblem.NOT_A_BACKUP)
                    if (m.version > BackupFormat.VERSION) throw BackupException(BackupProblem.NEWER_VERSION)
                    manifest = m; v.manifest(m)
                }
                e.name == BackupFormat.FOLDERS -> v.folders(json.decodeFromString(ListSerializer(BackupFolder.serializer()), small(body)))
                e.name.startsWith(BackupFormat.FILES) -> { v.file(e.name.removePrefix(BackupFormat.FILES), body); drain(body) }
                e.name == BackupFormat.NOTES -> eachLine(body) { coroutineContext.ensureActive(); v.note(json.decodeFromString(BackupNote.serializer(), it)); notes++ }
                e.name == BackupFormat.MONEY -> { var first = true; eachLine(body) { coroutineContext.ensureActive(); if (first) { first = false; v.money(json.decodeFromString(BackupMoney.serializer(), it)) } else v.money(sound(json.decodeFromString(MoneyEntry.serializer(), it))) } }
                e.name == BackupFormat.CHECKSUMS -> expected = json.decodeFromString(MapSerializer(String.serializer(), String.serializer()), small(body))
                else -> drain(body)
            }
            if (e.name != BackupFormat.CHECKSUMS) sums[e.name] = hex(md.digest())
        }
        if (manifest == null) throw BackupException(BackupProblem.NOT_A_BACKUP)
        // The checksum list is written last: if it is missing, the file was cut off.
        val want = expected ?: throw BackupException(BackupProblem.DAMAGED)
        if (want.any { sums[it.key] != it.value } || BackupFormat.NOTES !in want) throw BackupException(BackupProblem.DAMAGED)
    }

    private fun sound(e: MoneyEntry): MoneyEntry {
        fun known(c: String?) = c == null || Currency.entries.any { it.name == c }
        if (e.kind !in MoneyKind.entries.indices || !known(e.currency) || !known(e.toCurrency) || e.type != MoneyKind.BALANCE && e.amount !in 1..Amount.MAX || e.toAmount?.let { it !in 1..Amount.MAX } == true) throw BackupException(BackupProblem.DAMAGED)
        return e
    }

    private fun drain(i: InputStream) { val b = ByteArray(16 * 1024); while (i.read(b) >= 0) Unit }

    private fun small(i: InputStream): String {
        val b = i.readNBytes(MAX_SMALL + 1)
        if (b.size > MAX_SMALL) throw BackupException(BackupProblem.DAMAGED)
        return b.decodeToString()
    }

    private suspend fun eachLine(input: InputStream, block: suspend (String) -> Unit) {
        val buf = ByteArray(64 * 1024)
        val line = ByteArrayOutputStream()
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            var from = 0
            for (i in 0 until n) if (buf[i] == '\n'.code.toByte()) {
                line.write(buf, from, i - from); from = i + 1
                if (line.size() > 0) block(line.toByteArray().decodeToString())
                line.reset()
            }
            line.write(buf, from, n - from)
            if (line.size() > MAX_SMALL) throw BackupException(BackupProblem.DAMAGED)
        }
        if (line.size() > 0) block(line.toByteArray().decodeToString())
    }

    // --- Preview -----------------------------------------------------------------------------------------

    /** Reads and checks the whole file without changing anything. */
    suspend fun inspect(input: InputStream, password: String?): RestorePreview = withContext(Dispatchers.IO) {
        lateinit var man: Manifest
        val status = LinkedHashMap<String, NoteStatus>()
        read(input, password, object : Visitor {
            override fun manifest(m: Manifest) { man = m }
            override suspend fun note(n: BackupNote) { validate(n, man); status[n.id] = compare(n) }
        })
        RestorePreview(man, status, man.vault != null && vault.sealedKey != null && vault.sealedKey?.vaultId != man.vault?.vaultId)
    }

    private fun validate(n: BackupNote, m: Manifest) {
        if (n.private) { if (n.cipher == null || n.head == null || m.vault == null) throw BackupException(BackupProblem.DAMAGED) }
        else if (RichDoc.fromJson(n.doc).plainText.length > RichDoc.MAX_CHARS) throw BackupException(BackupProblem.DAMAGED)
    }

    private suspend fun compare(n: BackupNote): NoteStatus {
        val e = db.notes().get(n.id) ?: return NoteStatus.NEW
        val same = e.isPrivate == n.private && if (n.private) e.cipher.contentEquals(Vault.unb64(n.cipher!!)) else {
            e.title == n.title && RichDoc.fromJson(e.doc).normalized() == RichDoc.fromJson(n.doc).normalized()
        }
        val sameFiles = db.attachments().forNote(n.id).map { it.id }.toSet() == n.files.map { it.id }.toSet()
        return when {
            !same || !sameFiles -> NoteStatus.DIFFERENT
            e.deletedAt != null && n.deletedAt == null -> NoteStatus.IN_TRASH
            else -> NoteStatus.SAME
        }
    }

    // --- Restore -----------------------------------------------------------------------------------------

    /**
     * Adds the backup to what is already on the phone. Everything is stored in one database transaction, so
     * an interrupted or damaged restore changes nothing.
     *
     * [vaultPassword] is only needed when [RestorePreview.foreignVault] is set; without it private notes of
     * the backup are skipped. In that case the vault of this phone must be unlocked.
     */
    suspend fun restore(
        input: InputStream, password: String?, preview: RestorePreview, policy: ConflictPolicy,
        vaultPassword: String? = null, progress: (Float) -> Unit = {},
    ): RestoreReport = withContext(Dispatchers.IO) {
        files.ensureSpace(preview.manifest.fileBytes)
        val foreignKey = if (preview.foreignVault && vaultPassword != null) {
            Vault.open(preview.manifest.vault!!, vaultPassword) ?: throw BackupException(BackupProblem.WRONG_PASSWORD)
        } else null
        if (foreignKey != null && !vault.isUnlocked) throw VaultLockedException()
        val skipPrivate = preview.foreignVault && foreignKey == null

        val staged = HashMap<String, StagedFile>()
        val committed = ArrayList<String>()
        val pending = ArrayList<BackupNote>()
        var added = 0; var replaced = 0; var copied = 0; var skipped = 0; var privateSkipped = 0; var money = 0
        val replacedPhotos = ArrayList<String>()
        val total = preview.manifest.fileBytes.coerceAtLeast(1)
        var seen = 0L
        var adopting = false

        try {
            val adopt = db.withTransaction {
                var folderMap = emptyMap<String, String>()
                suspend fun insertBatch() {
                    for (n in pending) {
                        val st = preview.status[n.id] ?: throw BackupException(BackupProblem.DAMAGED)
                        if (n.private && skipPrivate) { privateSkipped++; continue }
                        val folder = n.folderId?.let { folderMap[it] }
                        when (st) {
                            NoteStatus.NEW -> { insert(n, n.id, folder, foreignKey, staged, committed); added++ }
                            NoteStatus.SAME -> skipped++
                            NoteStatus.IN_TRASH -> { db.notes().setDeleted(listOf(n.id), null); added++ }
                            NoteStatus.DIFFERENT -> when (policy) {
                                ConflictPolicy.KEEP_PHONE -> skipped++
                                ConflictPolicy.KEEP_BOTH -> { insert(n, UUID.randomUUID().toString(), folder, foreignKey, staged, committed); copied++ }
                                ConflictPolicy.USE_BACKUP -> {
                                    // The phone's version goes to Trash under a new id, so the choice can be undone for 30 days.
                                    keepInTrash(n.id)
                                    insert(n, n.id, folder, foreignKey, staged, committed); replaced++
                                }
                            }
                        }
                    }
                    pending.clear()
                }
                read(input, password, object : Visitor {
                    override suspend fun folders(l: List<BackupFolder>) { folderMap = mergeFolders(l) }
                    override suspend fun file(id: String, input: InputStream) {
                        staged[id] = files.stage(input) { seen += it; progress((0.9f * seen / total).coerceAtMost(0.9f)) }
                        coroutineContext.ensureActive()
                    }
                    override suspend fun note(n: BackupNote) { pending.add(n); if (pending.size >= 50) insertBatch() }
                    override suspend fun money(m: BackupMoney) {
                        val dao = db.money(); val mine = dao.names().associateBy { it.id }
                        // A name given on this phone stays. One the app came with takes the name it was given in the backup.
                        for (n in m.names) if (mine[n.id].let { it == null || it.name.isEmpty() && n.name.isNotEmpty() }) dao.putName(n)
                        for (r in m.repeats) if (dao.repeat(r.id) == null) dao.putRepeat(r)
                    }
                    /** Two versions of an amount would be counted twice, so there is only ever one: the one changed last. */
                    override suspend fun money(e: MoneyEntry) {
                        val old = db.money().get(e.id); if (old != null && old.updatedAt >= e.updatedAt) return
                        val photo = e.photo?.let { files.commit(staged[it] ?: throw BackupException(BackupProblem.DAMAGED)).also { n -> committed.add(n) } }
                        db.money().put(e.copy(photo = photo)); old?.photo?.let { replacedPhotos.add(it) }; money++
                    }
                })
                insertBatch()
                // read() has verified all checksums by now; any problem above rolled the transaction back.
                (preview.manifest.vault != null && vault.sealedKey == null).also { if (it) { adopting = true; vault.adopt(preview.manifest.vault!!) } }
            }
            progress(1f)
            files.delete(replacedPhotos)
            RestoreReport(added, replaced, copied, skipped, privateSkipped, adopt, money)
        } catch (t: Throwable) {
            files.delete(committed)
            // The database went back to having no vault; so must its copy in memory.
            if (adopting) withContext(NonCancellable) { vault.load() }
            throw t
        } finally {
            staged.values.forEach { it.file.delete() }
        }
    }

    private suspend fun keepInTrash(id: String) {
        val e = db.notes().get(id) ?: return
        val copy = UUID.randomUUID().toString()
        db.notes().insert(NoteEntity(copy, e.folderId, e.title, e.doc, e.plainText, e.searchTitle, e.searchText, e.preview, e.checkTotal, e.checkDone, false, e.isPrivate, e.cipherHead, e.cipher, e.createdAt, e.updatedAt, now(), e.tags, e.archived, e.viewedAt, e.position, e.hasTable, e.paper, 1, e.icon))
        for (a in db.attachments().forNote(id)) {
            db.attachments().delete(a.id)
            db.attachments().insert(a.copyFor(UUID.randomUUID().toString(), copy))
        }
        db.notes().delete(listOf(id))
    }

    /** Folders are matched by id, then by equal name in the same place, so restoring twice adds nothing. */
    private suspend fun mergeFolders(l: List<BackupFolder>): Map<String, String> {
        val map = HashMap<String, String>()
        val byId = l.associateBy { it.id }
        val existing = db.folders().all().toMutableList()
        val busy = HashSet<String>()
        suspend fun place(f: BackupFolder): String {
            map[f.id]?.let { return it }
            busy.add(f.id)
            val parent = f.parentId?.let { byId[it] }?.takeIf { it.id in map || it.id !in busy }?.let { place(it) }
            val hit = existing.firstOrNull { it.id == f.id } ?: existing.firstOrNull { it.parentId == parent && it.name == f.name }
            val id = hit?.id ?: FolderEntity(f.id, parent, f.name, f.color, f.pinned, f.aiHidden, f.rule, f.position, f.createdAt, f.updatedAt, f.icon).also { db.folders().insert(it); existing.add(it) }.id
            map[f.id] = id
            return id
        }
        l.forEach { place(it) }
        return map
    }

    private suspend fun insert(n: BackupNote, id: String, folder: String?, foreignKey: ByteArray?, staged: Map<String, StagedFile>, committed: MutableList<String>) {
        var head = n.head?.let(Vault::unb64)
        var cipher = n.cipher?.let(Vault::unb64)
        if (n.private && foreignKey != null) {
            head = vault.encrypt(Vault.decrypt(foreignKey, head!!)); cipher = vault.encrypt(Vault.decrypt(foreignKey, cipher!!))
        }
        val doc = if (n.private) RichDoc.EMPTY else RichDoc.fromJson(n.doc).normalized()
        val text = doc.plainText
        db.notes().insert(NoteEntity(
            id, folder, n.title, if (n.private) "" else doc.toJson(), text, SearchText.normalize(n.title), SearchText.normalize(text),
            if (n.private) "" else NoteRepository.preview(doc), doc.checkTotal, doc.checkDone, n.pinned, n.private, head, cipher, n.createdAt, n.updatedAt, n.deletedAt,
            if (n.private) "" else Tags.join(Tags.of(n.title, doc)), n.archived, 0, n.position, doc.blocks.any { it.embed?.table != null }, n.paper, 1, n.icon,
        ))
        for (f in n.files) {
            var s = staged[f.id] ?: throw BackupException(BackupProblem.DAMAGED)
            var meta = f.meta?.let(Vault::unb64)
            if (f.private && foreignKey != null) {
                s = ChunkedCipher.decrypting(foreignKey, s.file.inputStream()).use { files.stage(it, encrypt = true) }
                meta = vault.encrypt(Vault.decrypt(foreignKey, meta!!))
            }
            val name = files.commit(s).also { committed.add(it) }
            val aid = if (id == n.id && db.attachments().get(f.id) == null) f.id else UUID.randomUUID().toString()
            db.attachments().insert(AttachmentEntity(aid, id, name, f.name, SearchText.normalize(f.name), f.mime, f.size, f.sha256, f.width, f.height, f.private, meta, f.createdAt, f.ref ?: f.id, f.parentId, f.text, SearchText.normalize(f.text), f.extra))
        }
    }

    private inline fun copy(i: InputStream, o: OutputStream, on: (Int) -> Unit) {
        val b = ByteArray(64 * 1024)
        while (true) { val n = i.read(b); if (n < 0) return; o.write(b, 0, n); on(n) }
    }

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

    private companion object { const val MAX_SMALL = 16 shl 20; const val PHOTO = "m-" }
}
