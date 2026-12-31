package app.mynotes.data.db

import android.content.Context
import android.database.sqlite.SQLiteException
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RawQuery
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Update
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteQuery
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

private const val ROW = """
    SELECT n.id, n.folderId, n.title, n.preview, n.checkTotal, n.checkDone, n.pinned, n.isPrivate, n.cipherHead,
      n.createdAt, n.updatedAt, n.deletedAt, n.tags, n.archived, n.viewedAt, n.position, n.hasTable, n.icon,
      (SELECT GROUP_CONCAT(DISTINCT a.mime) FROM attachments a WHERE a.noteId = n.id AND a.parentId IS NULL) AS mimes,
      (SELECT COUNT(*) FROM attachments a WHERE a.noteId = n.id AND a.parentId IS NULL) AS attachmentCount,
      (SELECT a.id FROM attachments a WHERE a.noteId = n.id AND a.mime LIKE 'image/%' ORDER BY a.createdAt, a.id LIMIT 1) AS firstImageId,
      (SELECT a.name FROM attachments a WHERE n.title = '' AND n.preview = '' AND a.noteId = n.id AND a.parentId IS NULL AND a.isPrivate = 0 AND a.name != '' ORDER BY a.createdAt, a.id LIMIT 1) AS fileName
    FROM notes n """

@Dao
interface NoteDao {
    @Query("$ROW WHERE n.deletedAt IS NULL ORDER BY n.updatedAt DESC")
    fun observeActive(): Flow<List<NoteRow>>

    @Query("$ROW WHERE n.deletedAt IS NOT NULL ORDER BY n.deletedAt DESC")
    fun observeTrash(): Flow<List<NoteRow>>

    @Query("$ROW WHERE n.id IN (:ids)")
    suspend fun rows(ids: List<String>): List<NoteRow>

    @Query("SELECT * FROM notes WHERE id = :id") suspend fun get(id: String): NoteEntity?
    @Query("SELECT rev FROM notes WHERE id = :id") fun observeRev(id: String): Flow<Int?>
    @Query("SELECT id FROM notes") suspend fun allIds(): List<String>
    @Query("SELECT id FROM notes WHERE folderId IN (:folders) AND deletedAt IS NULL") suspend fun idsInFolders(folders: List<String>): List<String>
    @Query("SELECT id FROM notes WHERE isPrivate = 1 AND deletedAt IS NULL") suspend fun privateIds(): List<String>
    @Query("SELECT COUNT(*) FROM notes WHERE isPrivate = 1") suspend fun privateCount(): Int
    @Query("SELECT plainText FROM notes WHERE id = :id") suspend fun plainText(id: String): String?

    @Insert suspend fun insert(n: NoteEntity)
    @Update suspend fun update(n: NoteEntity)
    @Query("UPDATE notes SET updatedAt = :at WHERE id = :id") suspend fun touch(id: String, at: Long)
    @Query("DELETE FROM notes WHERE id IN (:ids)") suspend fun delete(ids: List<String>)
    @Query("UPDATE notes SET pinned = :pinned WHERE id IN (:ids)") suspend fun setPinned(ids: List<String>, pinned: Boolean)
    @Query("UPDATE notes SET folderId = :folderId WHERE id IN (:ids)") suspend fun setFolder(ids: List<String>, folderId: String?)
    @Query("UPDATE notes SET folderId = :to WHERE folderId IN (:from)") suspend fun moveAll(from: List<String>, to: String?)
    @Query("UPDATE notes SET deletedAt = :at WHERE id IN (:ids)") suspend fun setDeleted(ids: List<String>, at: Long?)
    @Query("UPDATE notes SET archived = :on, pinned = CASE WHEN :on THEN 0 ELSE pinned END WHERE id IN (:ids)") suspend fun setArchived(ids: List<String>, on: Boolean)
    @Query("UPDATE notes SET viewedAt = :at WHERE id = :id") suspend fun setViewed(id: String, at: Long)
    @Query("UPDATE notes SET position = :pos WHERE id = :id") suspend fun setPosition(id: String, pos: Double)
    @Query("UPDATE notes SET paper = :paper WHERE id = :id") suspend fun setPaper(id: String, paper: Int)
    @Query("UPDATE notes SET folderId = NULL WHERE folderId IS NOT NULL AND folderId NOT IN (SELECT id FROM folders)") suspend fun freeOrphans()
    @Query("SELECT id FROM notes WHERE tags != ''") suspend fun taggedIds(): List<String>
    @Query("SELECT COALESCE(SUM(LENGTH(CAST(doc AS BLOB)) + LENGTH(CAST(plainText AS BLOB)) + LENGTH(CAST(searchText AS BLOB)) + COALESCE(LENGTH(cipher), 0)), 0) FROM notes") suspend fun contentBytes(): Long
    @Query("SELECT id FROM notes WHERE deletedAt IS NOT NULL AND deletedAt < :before") suspend fun expired(before: Long): List<String>
    @Query("SELECT id FROM notes WHERE deletedAt IS NOT NULL") suspend fun trashedIds(): List<String>

    @RawQuery suspend fun searchIds(q: SupportSQLiteQuery): List<SearchHit>
}

class MimeUsage(val mime: String, val bytes: Long, val count: Int)

@Dao
interface SyncDao {
    @Query("SELECT * FROM sync_dirty ORDER BY key") suspend fun dirty(): List<SyncDirty>
    @Query("SELECT COUNT(*) FROM sync_dirty") fun observeDirty(): Flow<Int>
    /** Only if it did not change again while it was being sent. */
    @Query("DELETE FROM sync_dirty WHERE key = :key AND n = :n") suspend fun clean(key: String, n: Long)
    @Query("DELETE FROM sync_dirty WHERE key = :key") suspend fun forget(key: String)
    @Query("SELECT EXISTS(SELECT 1 FROM sync_dirty WHERE key = :key)") suspend fun isDirty(key: String): Boolean
    @Query("SELECT n FROM sync_dirty WHERE key = :key") suspend fun dirtyCount(key: String): Long?
    /** Files the cloud has and this phone does not have yet. */
    @Query("SELECT * FROM sync_state WHERE pending = 1") suspend fun pending(): List<SyncState>
    @Query("SELECT * FROM sync_state WHERE key LIKE 'a:%' AND base LIKE '%\"note\":\"' || :note || '\"%'") suspend fun filesOf(note: String): List<SyncState>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun mark(d: SyncDirty)
    @Query("SELECT * FROM sync_state WHERE key = :key") suspend fun state(key: String): SyncState?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(s: SyncState)
    @Query("DELETE FROM sync_state WHERE key = :key") suspend fun drop(key: String)
    @Query("DELETE FROM sync_state") suspend fun clear()
    @Query("INSERT OR IGNORE INTO sync_dirty(key, n) SELECT 'f:' || id, 1 FROM folders UNION SELECT 'n:' || id, 1 FROM notes UNION SELECT 'a:' || id, 1 FROM attachments UNION SELECT 'v:1', 1 FROM vault") suspend fun markAll()
}

class SearchHit(val id: String, val score: Int)

@Dao
interface FolderDao {
    @Query("SELECT * FROM folders ORDER BY pinned DESC, position, name COLLATE NOCASE") fun observeAll(): Flow<List<FolderEntity>>
    /** In the order of the screen, because moving a folder up or down starts from it. */
    @Query("SELECT * FROM folders ORDER BY pinned DESC, position, name COLLATE NOCASE") suspend fun all(): List<FolderEntity>
    @Query("SELECT * FROM folders WHERE id = :id") suspend fun get(id: String): FolderEntity?
    @Insert suspend fun insert(f: FolderEntity)
    @Update suspend fun update(f: FolderEntity)
    @Query("DELETE FROM folders WHERE id IN (:ids)") suspend fun delete(ids: List<String>)
    @Query("UPDATE folders SET parentId = :to WHERE parentId = :from") suspend fun reparent(from: String, to: String?)
}

@Dao
interface AttachmentDao {
    @Query("SELECT * FROM attachments WHERE noteId = :noteId ORDER BY createdAt, id") fun observe(noteId: String): Flow<List<AttachmentEntity>>
    @Query("SELECT * FROM attachments WHERE noteId = :noteId ORDER BY createdAt, id") suspend fun forNote(noteId: String): List<AttachmentEntity>
    @Query("SELECT * FROM attachments WHERE noteId IN (:ids)") suspend fun forNotes(ids: List<String>): List<AttachmentEntity>
    @Query("SELECT * FROM attachments WHERE id = :id") suspend fun get(id: String): AttachmentEntity?
    @Query("SELECT * FROM attachments") suspend fun all(): List<AttachmentEntity>
    @Query("SELECT * FROM attachments WHERE noteId = :noteId AND parentId = :ref") suspend fun children(noteId: String, ref: String): List<AttachmentEntity>
    @Query("SELECT a.* FROM attachments a JOIN notes n ON n.id = a.noteId WHERE n.deletedAt IS NULL AND n.isPrivate = 0 AND a.parentId IS NULL ORDER BY a.createdAt DESC") fun observeAll(): Flow<List<AttachmentEntity>>
    @Query("SELECT fileName FROM attachments WHERE sha256 = :sha AND size = :size AND isPrivate = 0 LIMIT 1") suspend fun sameContent(sha: String, size: Long): String?
    @Query("SELECT DISTINCT fileName FROM attachments WHERE fileName IN (:names)") suspend fun stillUsed(names: List<String>): List<String>
    @Query("SELECT mime, SUM(size) AS bytes, COUNT(*) AS count FROM (SELECT mime, size FROM attachments GROUP BY fileName) GROUP BY mime") suspend fun usage(): List<MimeUsage>
    @Query("SELECT COALESCE(SUM(size), 0) FROM (SELECT size FROM attachments a JOIN notes n ON n.id = a.noteId GROUP BY fileName HAVING MIN(n.deletedAt IS NOT NULL) = 1)") suspend fun trashBytes(): Long
    @Query("UPDATE attachments SET text = :text, searchText = :search WHERE id = :id") suspend fun setText(id: String, text: String, search: String)
    /** Files whose words are not known yet. What is known about private files is encrypted, so all of them are listed. */
    @Query("""SELECT a.id FROM attachments a JOIN notes n ON n.id = a.noteId WHERE n.deletedAt IS NULL AND a.parentId IS NULL AND (a.isPrivate = 1 OR a.text = '' AND a.extra NOT LIKE '%"r":true%')
        AND (a.mime LIKE 'image/%' OR a.mime LIKE 'text/%' OR a.mime LIKE 'application/%') AND a.mime NOT LIKE 'application/vnd.mynotes%' ORDER BY a.createdAt DESC""")
    fun observeUnread(): Flow<List<String>>
    @Query("SELECT fileName FROM attachments") suspend fun allFileNames(): List<String>
    @Insert suspend fun insert(a: AttachmentEntity)
    @Update suspend fun update(a: AttachmentEntity)
    @Query("DELETE FROM attachments WHERE id = :id") suspend fun delete(id: String)
}

@Dao
interface MiscDao {
    @Query("SELECT * FROM import_records WHERE hash = :hash") suspend fun importRecord(hash: String): ImportRecord?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putImport(r: ImportRecord)
    @Query("DELETE FROM import_records WHERE noteId IN (:ids)") suspend fun forgetImports(ids: List<String>)


    @Query("SELECT * FROM vault WHERE id = 1") suspend fun vault(): VaultRow?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putVault(v: VaultRow)
    @Query("DELETE FROM vault") suspend fun deleteVault()

}

@Database(
    entities = [FolderEntity::class, NoteEntity::class, AttachmentEntity::class, ImportRecord::class, VaultRow::class, SyncDirty::class, SyncState::class, MoneyEntry::class, MoneyName::class, MoneyRepeat::class],
    version = 1,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun notes(): NoteDao
    abstract fun folders(): FolderDao
    abstract fun attachments(): AttachmentDao
    abstract fun misc(): MiscDao
    abstract fun sync(): SyncDao
    abstract fun money(): MoneyDao

    /**
     * Rewrites the database file and empties its write-ahead log, so that text which was just encrypted or deleted
     * lingers in neither. A reader can be in the way of that for a moment; says whether it worked in the end.
     */
    suspend fun flushLog(): Boolean = withContext(Dispatchers.IO) {
        val db = openHelper.writableDatabase
        repeat(40) {
            try {
                db.execSQL("VACUUM")
                if (db.query("PRAGMA wal_checkpoint(TRUNCATE)").use { it.moveToFirst() && it.getInt(0) == 0 }) return@withContext true
            } catch (_: SQLiteException) {}
            delay(50)
        }
        false
    }

    companion object {
        /**
         * Every change that other devices must learn about is noted by the database itself, so no code path
         * can forget to. Looking at a note is not a change.
         */
        private fun triggers(db: SupportSQLiteDatabase) {
            fun note(name: String, event: String, key: String) = db.execSQL("CREATE TRIGGER $name AFTER $event BEGIN " +
                // Not "INSERT OR REPLACE": inside a trigger the outer statement's conflict rule would win, and Room uses ABORT.
                "UPDATE sync_dirty SET n = n + 1 WHERE key = $key; INSERT INTO sync_dirty(key, n) SELECT $key, 1 WHERE NOT EXISTS (SELECT 1 FROM sync_dirty WHERE key = $key); END")
            for ((t, p, cols) in listOf(
                Triple("folders", "f", "parentId, name, color, pinned, aiHidden, rule, position, icon"),
                Triple("notes", "n", "folderId, title, doc, cipher, pinned, isPrivate, deletedAt, archived, position, paper, icon, updatedAt"),
                Triple("attachments", "a", "noteId, name, mime, sha256, isPrivate, meta, ref, parentId, text, extra"),
            )) {
                note("sync_${t}_i", "INSERT ON $t", "'$p:' || NEW.id")
                note("sync_${t}_u", "UPDATE OF $cols ON $t", "'$p:' || NEW.id")
                note("sync_${t}_d", "DELETE ON $t", "'$p:' || OLD.id")
            }
            for (e in listOf("INSERT", "UPDATE", "DELETE")) note("sync_vault_${e.lowercase()}", "$e ON vault", "'v:1'")
        }

        fun open(context: Context, name: String? = "mynotes.db"): AppDatabase {
            val b = if (name == null) Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            else Room.databaseBuilder(context, AppDatabase::class.java, name)
            // Destructive migration is deliberately not enabled: failing loudly is better than losing notes.
            return b.addCallback(object : Callback() {
                override fun onCreate(db: SupportSQLiteDatabase) = triggers(db)

                override fun onOpen(db: SupportSQLiteDatabase) {
                    // Overwrite deleted content with zeros instead of leaving it in free pages. This is a setting of a
                    // connection, and Android has several: it must reach the one that writes.
                    db.execPerConnectionSQL("PRAGMA secure_delete = ON", null)
                }
            }).build()
        }
    }
}
