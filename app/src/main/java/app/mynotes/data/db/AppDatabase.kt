package app.mynotes.data.db

import android.content.Context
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
import androidx.sqlite.db.SimpleSQLiteQuery
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteQuery
import kotlinx.coroutines.flow.Flow

private const val ROW = """
    SELECT n.id, n.folderId, n.title, n.preview, n.checkTotal, n.checkDone, n.pinned, n.isPrivate, n.cipherHead,
      n.createdAt, n.updatedAt, n.deletedAt,
      (SELECT COUNT(*) FROM attachments a WHERE a.noteId = n.id) AS attachmentCount,
      (SELECT a.id FROM attachments a WHERE a.noteId = n.id AND a.mime LIKE 'image/%' ORDER BY a.createdAt, a.id LIMIT 1) AS firstImageId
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
    @Query("SELECT id FROM notes WHERE deletedAt IS NOT NULL AND deletedAt < :before") suspend fun expired(before: Long): List<String>
    @Query("SELECT id FROM notes WHERE deletedAt IS NOT NULL") suspend fun trashedIds(): List<String>

    @RawQuery suspend fun searchIds(q: SupportSQLiteQuery): List<SearchHit>
}

class SearchHit(val id: String, val score: Int)

@Dao
interface FolderDao {
    @Query("SELECT * FROM folders ORDER BY pinned DESC, name COLLATE NOCASE") fun observeAll(): Flow<List<FolderEntity>>
    @Query("SELECT * FROM folders") suspend fun all(): List<FolderEntity>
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

    @Query("SELECT * FROM ai_log ORDER BY id DESC LIMIT 500") fun observeLog(): Flow<List<AiLogEntry>>
    @Query("SELECT * FROM ai_log WHERE id = :id") suspend fun logEntry(id: Long): AiLogEntry?
    @Insert suspend fun addLog(e: AiLogEntry): Long
    @Update suspend fun updateLog(e: AiLogEntry)
    @Query("DELETE FROM ai_log") suspend fun clearLog()
    @Query("DELETE FROM ai_log WHERE id NOT IN (SELECT id FROM ai_log ORDER BY id DESC LIMIT 500)") suspend fun trimLog()
    /** The log must not keep readable copies of notes that were made private or erased. */
    @Query("UPDATE ai_log SET undo = NULL, summary = '' WHERE noteId = :id OR undo LIKE '%' || :id || '%'") suspend fun scrubLogOf(id: String)
    @Transaction suspend fun scrubLog(ids: List<String>) = ids.forEach { scrubLogOf(it) }

    @Query("SELECT * FROM vault WHERE id = 1") suspend fun vault(): VaultRow?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putVault(v: VaultRow)
    @Query("DELETE FROM vault") suspend fun deleteVault()

    @RawQuery suspend fun pragma(q: SupportSQLiteQuery): Int
}

@Database(
    entities = [FolderEntity::class, NoteEntity::class, AttachmentEntity::class, ImportRecord::class, AiLogEntry::class, VaultRow::class],
    version = 1,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun notes(): NoteDao
    abstract fun folders(): FolderDao
    abstract fun attachments(): AttachmentDao
    abstract fun misc(): MiscDao

    /** Empties the write-ahead log so that text which was just encrypted does not linger there. */
    suspend fun flushLog() { misc().pragma(SimpleSQLiteQuery("PRAGMA wal_checkpoint(TRUNCATE)")) }

    companion object {
        fun open(context: Context, name: String? = "mynotes.db"): AppDatabase {
            val b = if (name == null) Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            else Room.databaseBuilder(context, AppDatabase::class.java, name)
            // Destructive migration is deliberately not enabled: failing loudly is better than losing notes.
            return b.addCallback(object : Callback() {
                override fun onOpen(db: SupportSQLiteDatabase) {
                    // Overwrite deleted content with zeros instead of leaving it in free pages.
                    db.query("PRAGMA secure_delete = ON").use { it.moveToFirst() }
                }
            }).build()
        }
    }
}
