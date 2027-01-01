package app.mynotes.media

import android.content.Context
import android.os.PowerManager
import app.mynotes.data.NoteRepository
import app.mynotes.data.SettingsStore
import app.mynotes.data.db.AttachmentEntity
import app.mynotes.data.db.AttachmentDao
import app.mynotes.domain.FileInfo
import app.mynotes.importer.FileText
import app.mynotes.security.Vault
import app.mynotes.security.VaultLockedException
import app.mynotes.security.VaultState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Looks for words in new files, one after the other, so that search finds what is inside them. Everything
 * happens on the phone. Pictures take the most work: they are left out while the phone saves power, and
 * altogether if the user turned that off.
 */
class Indexer(private val app: Context, private val dao: AttachmentDao, private val notes: NoteRepository, private val ocr: Ocr, private val settings: SettingsStore, private val vault: Vault, private val scope: CoroutineScope) {
    /** Files that were looked at since the app started. One that cannot be read is not tried again and again. */
    private val tried = HashSet<String>()

    fun start(pause: Long = 3_000) = scope.launch(Dispatchers.IO) {
        combine(dao.observeUnread().distinctUntilChanged(), settings.settings.map { it.readPictures }.distinctUntilChanged(), vault.state) { ids, pictures, v -> Triple(ids, pictures, v == VaultState.UNLOCKED) }.conflate().collect { (ids, pictures, open) ->
            // The file may just have been added; whoever added it comes first.
            delay(pause)
            for (id in ids) if (id !in tried) {
                val a = dao.get(id) ?: continue
                if (a.isPrivate && !open || a.isImage && (!pictures || app.getSystemService(PowerManager::class.java).isPowerSaveMode)) continue
                tried.add(id); read(a)
            }
        }
    }

    private suspend fun read(a: AttachmentEntity) {
        try {
            val f = notes.attachmentsNow(a.noteId).firstOrNull { it.id == a.id } ?: return
            val info = FileInfo.of(f.extra)
            if (f.text.isNotEmpty() || info.read) return
            val text = when {
                a.isImage || a.isPdf -> ocr.read(a, MAX_PAGES) ?: return
                FileText.readable(f.name, a.mime) -> notes.files.open(a).use { FileText.read(it, f.name, a.mime) }
                else -> return
            }
            notes.describe(a.id, text = text, extra = info.copy(read = true).toJson())
        } catch (e: CancellationException) { throw e } catch (e: VaultLockedException) { tried.remove(a.id) } catch (e: Exception) { /* It stays findable by its name. */ } catch (e: LinkageError) { } catch (e: OutOfMemoryError) { }
    }

    private companion object { /** Longer scans are only read when the user asks for it. */ const val MAX_PAGES = 30 }
}
