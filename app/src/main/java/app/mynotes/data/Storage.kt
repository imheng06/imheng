package app.mynotes.data

import app.mynotes.AppContainer
import app.mynotes.domain.FileKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** What takes up space on the phone. */
class StorageUse(val notes: Long, val files: Map<FileKind, Pair<Long, Int>>, val trash: Long, val cache: Long, val model: Long, val free: Long) {
    val total get() = notes + files.values.sumOf { it.first } + cache + model
    val low get() = free < LOW

    companion object {
        const val LOW = 500L shl 20

        private fun File.bytes(): Long = walkBottomUp().filter { it.isFile }.sumOf { it.length() }

        suspend fun read(c: AppContainer): StorageUse = withContext(Dispatchers.IO) {
            val db = c.app.getDatabasePath("mynotes.db").parentFile?.listFiles()?.filter { it.name.startsWith("mynotes.db") }?.sumOf { it.length() } ?: 0L
            val files = c.db.attachments().usage().groupBy { FileKind.of(it.mime) }.mapValues { (_, l) -> l.sumOf { it.bytes } to l.sumOf { it.count } }.toMutableMap()
            // Photos of receipts belong to the money book, not to a note.
            val receipts = c.db.money().photos().map { it.photo }.distinct().map(c.files::file).filter { it.exists() }
            if (receipts.isNotEmpty()) files.merge(FileKind.IMAGE, receipts.sumOf { it.length() } to receipts.size) { a, b -> a.first + b.first to a.second + b.second }
            StorageUse(db, files, c.db.attachments().trashBytes(), c.app.cacheDir.bytes(), c.speech.modelBytes(), c.app.filesDir.usableSpace)
        }

        /** Deletes only what the app makes again by itself. Notes and their files are stored elsewhere. */
        suspend fun clearCache(c: AppContainer) = withContext(Dispatchers.IO) { c.app.cacheDir.listFiles()?.forEach { it.deleteRecursively() } }
    }
}
