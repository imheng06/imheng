package app.mynotes.data

import app.mynotes.domain.Block
import app.mynotes.domain.BlockType
import app.mynotes.domain.RichDoc
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** To-dos that were not written in a note go to one note, which is made when it is first needed. */
class TodoInbox(private val notes: NoteRepository, private val settings: SettingsStore) {
    private val one = Mutex()

    /** Each line of [text] becomes a to-do; [title] is the name of the note if it has to be made. */
    suspend fun add(text: String, title: String) = one.withLock {
        val lines = text.lines().filter { it.isNotBlank() }.map { Block.line(it.trim(), BlockType.CHECK) }; if (lines.isEmpty()) return@withLock
        val id = settings.now().todoNote; val old = notes.item(id)?.takeIf { !it.isPrivate && !it.archived }
        if (old != null) notes.edit(id) { n -> n.copy(doc = n.doc.copy(blocks = lines + n.doc.blocks.filterNot { it.text.isBlank() && it.type == BlockType.PARAGRAPH })) }
        else settings.setTodoNote(notes.create(title, RichDoc(blocks = lines)).id)
    }
}
