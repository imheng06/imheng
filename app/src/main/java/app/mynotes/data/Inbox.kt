package app.mynotes.data

import app.mynotes.domain.Block
import app.mynotes.domain.BlockType
import app.mynotes.domain.Embed
import app.mynotes.domain.RichDoc
import app.mynotes.domain.Run
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import java.io.IOException

/**
 * Brings what was made elsewhere, such as photos, recordings and their text, to the cursor of the right note.
 * Several notes can be open on top of each other. If the note is not open, text goes to its end; files need
 * nothing, because a note shows files that its text does not mention when it opens.
 */
class Inbox(private val notes: NoteRepository, private val scope: CoroutineScope) {
    class Item(val files: List<Embed> = emptyList(), val doc: RichDoc = RichDoc.EMPTY, /** For a note that has no title yet. */ val title: String = "", /** The file of this note that the text belongs to. */ val below: String? = null) {
        val all get() = if (doc.isBlank) RichDoc(blocks = files.map(Block::of)) else doc.copy(blocks = doc.blocks + files.map(Block::of))
        /** With the title as a heading, for a note that has one already. */
        val titled get() = if (title.isBlank()) all else all.copy(blocks = listOf(Block.line(title, BlockType.TITLE)) + all.blocks)
    }

    private val open = ArrayList<Pair<String, Channel<Item>>>()
    fun open(noteId: String): Channel<Item> = Channel<Item>(Channel.UNLIMITED).also { synchronized(open) { open.add(noteId to it) } }
    fun close(box: Channel<Item>) { synchronized(open) { open.removeAll { it.second === box } } }

    fun put(noteId: String, i: Item) {
        val box = synchronized(open) { open.lastOrNull { it.first == noteId }?.second }
        if (box != null) box.trySend(i)
        else if (!i.doc.isBlank || i.title.isNotBlank()) scope.launch {
            try { notes.edit(noteId) { n -> if (n.title.isBlank() && i.title.isNotBlank()) n.copy(title = i.title, doc = n.doc + i.all) else n.copy(doc = n.doc + i.titled) } } catch (e: IOException) { /* Locked meanwhile. The text is still next to its recording. */ }
        }
    }

    companion object { fun lines(t: String) = RichDoc(blocks = t.lines().map { Block(runs = if (it.isEmpty()) emptyList() else listOf(Run(it))) }) }
}
