package app.mynotes.data

import app.mynotes.data.db.FolderEntity
import app.mynotes.domain.FileKind
import app.mynotes.domain.NoteFacts
import app.mynotes.domain.RichDoc
import kotlinx.serialization.Serializable

/** A note as lists show it. [locked] means its title and preview are encrypted and cannot be read now. */
data class NoteItem(
    val id: String,
    override val folderId: String?,
    override val title: String,
    val preview: String,
    override val checkTotal: Int,
    override val checkDone: Int,
    override val pinned: Boolean,
    override val isPrivate: Boolean,
    val locked: Boolean,
    override val createdAt: Long,
    override val updatedAt: Long,
    val deletedAt: Long?,
    val attachmentCount: Int,
    val firstImageId: String?,
    override val tags: List<String> = emptyList(),
    val archived: Boolean = false,
    val viewedAt: Long = 0,
    val position: Double = 0.0,
    override val hasTable: Boolean = false,
    override val kinds: Set<FileKind> = emptySet(),
    val icon: String = "",
    val fileName: String = "",
) : NoteFacts {
    /** What the note is called in lists: without a title, its first line, or else its first file. Empty if there is nothing at all. */
    val heading: String get() = title.ifBlank { preview.substringBefore('\n').take(120) }.ifBlank { fileName }
    /** The text below the heading. */
    val below: String get() = if (title.isBlank()) preview.substringAfter('\n', "") else preview
}

data class NoteContent(
    val id: String,
    val folderId: String?,
    val title: String,
    val doc: RichDoc,
    val pinned: Boolean,
    val isPrivate: Boolean,
    val createdAt: Long,
    val updatedAt: Long,
    val deletedAt: Long?,
    val rev: Int,
    val archived: Boolean = false,
    val viewedAt: Long = 0,
    val position: Double = 0.0,
    val paper: Int = 0,
    val icon: String = "",
)

data class AttachmentItem(
    val id: String, val noteId: String, val name: String, val mime: String, val size: Long,
    val width: Int, val height: Int, val isPrivate: Boolean,
    val parentId: String? = null, val text: String = "", val extra: String = "", val createdAt: Long = 0, val ref: String = id,
    /** Changes whenever the file or a drawing on it changes. */ val version: String = "",
) {
    val kind get() = FileKind.of(mime)
    val isImage get() = mime.startsWith("image/")
    val isPdf get() = mime == "application/pdf"
}

/** [conflictCopyId] is set when somebody else changed the note; their version was kept under that id. */
data class SaveResult(val rev: Int, val updatedAt: Long, val conflictCopyId: String? = null)

@Serializable internal data class PrivateHead(val title: String, val preview: String, val icon: String = "")
@Serializable internal data class PrivateBody(val title: String, val doc: RichDoc, val icon: String = "")
@Serializable internal data class PrivateFileMeta(val name: String, val sha256: String, val text: String = "", val extra: String = "")

enum class SortOrder { EDITED, CREATED, TITLE, MANUAL }
enum class ViewMode { LIST, GRID }

/** The checklist of one note, for the to-do screen. [Todo.index] is the line in the note. */
data class Todo(val index: Int, val text: String, val done: Boolean, val indent: Int)
data class TodoList(val note: NoteItem, val items: List<Todo>)

/** Read-only view of the folder hierarchy. Tolerates damaged data such as loops or missing parents. */
class FolderTree(val folders: List<FolderEntity>) {
    val byId = folders.associateBy { it.id }
    private val children = folders.groupBy { f -> f.parentId?.takeIf { it in byId } }

    fun childrenOf(id: String?): List<FolderEntity> = children[id].orEmpty()

    /** The folder itself and everything below it. */
    fun subtree(id: String): Set<String> {
        val out = LinkedHashSet<String>()
        val todo = ArrayDeque(listOf(id))
        while (todo.isNotEmpty()) { val f = todo.removeFirst(); if (out.add(f)) children[f]?.forEach { todo.add(it.id) } }
        return out
    }

    /** The folders [ids] with everything below them. */
    fun withInner(ids: Set<String>): Set<String> = ids.flatMapTo(LinkedHashSet()) { if (it.isEmpty()) setOf(it) else subtree(it) }

    fun path(id: String?): List<FolderEntity> {
        val out = ArrayDeque<FolderEntity>()
        val seen = HashSet<String>()
        var f = byId[id]
        while (f != null && seen.add(f.id)) { out.addFirst(f); f = byId[f.parentId] }
        return out
    }

    fun pathName(id: String?): String = path(id).joinToString(" / ") { it.name }

    /** All folders in display order with their depth. */
    fun flattened(): List<Pair<FolderEntity, Int>> {
        val out = ArrayList<Pair<FolderEntity, Int>>()
        val seen = HashSet<String>()
        fun walk(parent: String?, depth: Int) {
            for (f in childrenOf(parent)) if (seen.add(f.id)) { out.add(f to depth); walk(f.id, depth + 1) }
        }
        walk(null, 0)
        folders.filter { it.id !in seen }.forEach { out.add(it to 0) }
        return out
    }

    val aiHidden: Set<String> by lazy { folders.filter { it.aiHidden }.flatMap { subtree(it.id) }.toSet() }
}
