package app.mynotes.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "folders", indices = [Index("parentId")])
data class FolderEntity(
    @PrimaryKey val id: String,
    val parentId: String? = null,
    val name: String,
    /** Index into the folder colour palette, not an ARGB value, so it can differ in dark mode. */
    val color: Int = 0,
    val pinned: Boolean = false,
    /** Hidden from Claude, together with everything inside. */
    val aiHidden: Boolean = false,
    /** Filters of a Smart Folder as JSON; null for an ordinary folder. */
    val rule: String? = null,
    /** Place in the list when folders are arranged by hand. */
    val position: Double = 0.0,
    val createdAt: Long,
    val updatedAt: Long,
    /** An emoji shown instead of the folder symbol. */
    val icon: String = "",
)

/**
 * A note. For private notes every readable column is empty: the title and preview live encrypted in
 * [cipherHead] and the whole content in [cipher].
 */
@Entity(tableName = "notes", indices = [Index("folderId"), Index("deletedAt"), Index("updatedAt")])
class NoteEntity(
    @PrimaryKey val id: String,
    val folderId: String?,
    val title: String,
    val doc: String,
    val plainText: String,
    val searchTitle: String,
    val searchText: String,
    val preview: String,
    val checkTotal: Int,
    val checkDone: Int,
    val pinned: Boolean,
    val isPrivate: Boolean,
    @ColumnInfo(typeAffinity = ColumnInfo.BLOB) val cipherHead: ByteArray?,
    @ColumnInfo(typeAffinity = ColumnInfo.BLOB) val cipher: ByteArray?,
    val createdAt: Long,
    val updatedAt: Long,
    val deletedAt: Long?,
    /** Tags without #, separated by spaces. Always empty for private notes. */
    val tags: String = "",
    val archived: Boolean = false,
    val viewedAt: Long = 0,
    /** Place in the list when notes are arranged by hand. */
    val position: Double = 0.0,
    val hasTable: Boolean = false,
    /** 0 plain, 1 lines, 2 grid. */
    val paper: Int = 0,
    /** Increases with every content change; used to detect edits made elsewhere. */
    val rev: Int,
    /** An emoji shown before the title. Empty for private notes, where it is part of [cipherHead]. */
    val icon: String = "",
)

@Entity(
    tableName = "attachments",
    indices = [Index("noteId"), Index("sha256")],
    foreignKeys = [ForeignKey(NoteEntity::class, ["id"], ["noteId"], onDelete = ForeignKey.CASCADE)],
)
class AttachmentEntity(
    @PrimaryKey val id: String,
    val noteId: String,
    val fileName: String,
    val name: String,
    val searchName: String,
    val mime: String,
    val size: Long,
    val sha256: String,
    val width: Int,
    val height: Int,
    val isPrivate: Boolean,
    /** Encrypted name and checksum of a private attachment. */
    @ColumnInfo(typeAffinity = ColumnInfo.BLOB) val meta: ByteArray?,
    val createdAt: Long,
    /**
     * The name by which the note's text refers to this file. It stays the same when a note is copied, so the
     * text (which may be encrypted) never has to be rewritten.
     */
    val ref: String = id,
    /** The [ref] of another file of the note, for a layer of drawings on top of it. */
    val parentId: String? = null,
    /** Text found in the file (recognised, spoken or contained in a PDF). Empty for private files. */
    val text: String = "",
    val searchText: String = "",
    /** Extra facts as JSON, for example length and waveform of a recording. Empty for private files. */
    val extra: String = "",
) {
    val isImage get() = mime.startsWith("image/")
    val isPdf get() = mime == "application/pdf"

    /** The same file as part of another note. */
    fun copyFor(newId: String, newNote: String) = AttachmentEntity(newId, newNote, fileName, name, searchName, mime, size, sha256, width, height, isPrivate, meta, createdAt, ref, parentId, text, searchText, extra)
}

@Entity(tableName = "import_records")
data class ImportRecord(@PrimaryKey val hash: String, val noteId: String, val importedAt: Long)

@Entity(tableName = "ai_log", indices = [Index("at")])
data class AiLogEntry(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val at: Long,
    val client: String,
    val tool: String,
    val summary: String,
    val ok: Boolean,
    val noteId: String? = null,
    /** What is needed to reverse the action. Null when there is nothing to undo. */
    val undo: String? = null,
    val undone: Boolean = false,
)

/** The locked box that holds the encryption key of private notes. At most one row. */
@Entity(tableName = "vault")
data class VaultRow(@PrimaryKey val id: Int = 1, val json: String)

/** What a list needs to draw a note, without loading its content. */
class NoteRow(
    val id: String,
    val folderId: String?,
    val title: String,
    val preview: String,
    val checkTotal: Int,
    val checkDone: Int,
    val pinned: Boolean,
    val isPrivate: Boolean,
    val cipherHead: ByteArray?,
    val createdAt: Long,
    val updatedAt: Long,
    val deletedAt: Long?,
    val attachmentCount: Int,
    val firstImageId: String?,
    val tags: String,
    val archived: Boolean,
    val viewedAt: Long,
    val position: Double,
    val hasTable: Boolean,
    /** File types in the note, separated by commas. */
    val mimes: String?,
    val icon: String = "",
)

/** Something that changed on this phone and was not sent to the cloud yet. Filled by triggers. */
@Entity(tableName = "sync_dirty")
data class SyncDirty(@PrimaryKey val key: String, val n: Long = 0)

/** What the cloud last knew about an item: its version there and its content, the base for merging. */
@Entity(tableName = "sync_state")
class SyncState(@PrimaryKey val key: String, val version: Long, val base: String?)
