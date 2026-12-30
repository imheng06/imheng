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
    val createdAt: Long,
    val updatedAt: Long,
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
    /** Increases with every content change; used to detect edits made elsewhere. */
    val rev: Int,
)

@Entity(
    tableName = "attachments",
    indices = [Index("noteId")],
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
) {
    val isImage get() = mime.startsWith("image/")
    val isPdf get() = mime == "application/pdf"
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
)
