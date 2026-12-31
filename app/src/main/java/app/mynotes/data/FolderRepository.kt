package app.mynotes.data

import androidx.room.withTransaction
import app.mynotes.data.db.AppDatabase
import app.mynotes.data.db.FolderEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.util.UUID

/** What happens to the notes of a folder that is being deleted. */
sealed interface FolderDeletion {
    data class MoveNotes(val target: String?) : FolderDeletion
    data object TrashNotes : FolderDeletion
}

class FolderRepository(private val db: AppDatabase, private val now: () -> Long = System::currentTimeMillis) {
    private val dao = db.folders()

    val tree: Flow<FolderTree> = dao.observeAll().map(::FolderTree)
    suspend fun currentTree() = FolderTree(dao.all())
    suspend fun get(id: String) = dao.get(id)

    suspend fun create(name: String, parentId: String? = null, color: Int = 0): FolderEntity {
        val t = now()
        val f = FolderEntity(UUID.randomUUID().toString(), parentId?.takeIf { dao.get(it) != null }, cleanName(name), color, createdAt = t, updatedAt = t)
        dao.insert(f)
        return f
    }

    suspend fun update(id: String, change: (FolderEntity) -> FolderEntity) = db.withTransaction {
        val f = dao.get(id) ?: return@withTransaction
        val n = change(f)
        dao.update(n.copy(id = f.id, name = cleanName(n.name), updatedAt = now()))
    }

    /** Returns false if the move would put a folder inside itself. */
    suspend fun move(id: String, parentId: String?): Boolean = db.withTransaction {
        if (parentId != null && parentId in currentTree().subtree(id)) return@withTransaction false
        update(id) { it.copy(parentId = parentId) }
        true
    }

    /** Swaps a folder with the one before or after it. All neighbours get fresh positions, because at first they are all equal. */
    suspend fun shift(id: String, by: Int) = db.withTransaction {
        val tree = currentTree(); val f = tree.byId[id] ?: return@withTransaction
        val l = tree.childrenOf(f.parentId?.takeIf { it in tree.byId }).filter { it.pinned == f.pinned }.toMutableList(); val i = l.indexOfFirst { it.id == id }; val j = i + by
        if (j !in l.indices) return@withTransaction
        l[i] = l[j].also { l[j] = l[i] }
        l.forEachIndexed { k, x -> if (x.position != k + 1.0) dao.update(x.copy(position = k + 1.0, updatedAt = now())) }
    }

    suspend fun delete(id: String, how: FolderDeletion) = db.withTransaction {
        val tree = currentTree()
        val f = tree.byId[id] ?: return@withTransaction
        when (how) {
            is FolderDeletion.MoveNotes -> {
                db.notes().moveAll(listOf(id), how.target?.takeIf { it != id && tree.byId[it]?.rule == null && it in tree.byId })
                dao.reparent(id, f.parentId)
                dao.delete(listOf(id))
            }
            FolderDeletion.TrashNotes -> {
                val all = tree.subtree(id).toList()
                val notes = db.notes().idsInFolders(all)
                notes.chunked(500).forEach { db.notes().setDeleted(it, now()) }
                db.notes().moveAll(all, null)
                dao.delete(all)
            }
        }
    }

    companion object {
        const val MAX_NAME = 80
        fun cleanName(s: String) = s.replace(Regex("\\s+"), " ").trim().take(MAX_NAME).also { require(it.isNotEmpty()) { "Folder name is empty" } }
    }
}
