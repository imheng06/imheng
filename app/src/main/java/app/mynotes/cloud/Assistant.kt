package app.mynotes.cloud

import android.graphics.Bitmap
import android.util.Base64
import app.mynotes.data.AttachmentItem
import app.mynotes.data.FolderRepository
import app.mynotes.data.FolderTree
import app.mynotes.data.NoteRepository
import app.mynotes.data.SettingsStore
import app.mynotes.domain.Block
import app.mynotes.domain.BlockType
import app.mynotes.domain.Markdown
import app.mynotes.domain.RichDoc
import app.mynotes.domain.Run
import app.mynotes.domain.SearchText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.ByteArrayOutputStream
import java.io.IOException
import android.icu.text.BreakIterator
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Answers questions from the notes, turns pictures into notes and sums up recordings, with the AI of the user's
 * own cloud. The phone chooses what is sent: only passages that fit the question, and never anything from locked
 * notes, the Trash or folders that are hidden from AI. Nothing of the talk is stored.
 */
class Assistant(private val notes: NoteRepository, private val folders: FolderRepository, private val settings: SettingsStore, private val cloud: Cloud) {
    enum class State { NO_CLOUD, OFF, ON }
    data class Source(val id: String, val title: String)
    /** One question with its answer. [doc] has a link to the note wherever the answer names its number. */
    data class Turn(val question: String, val doc: RichDoc, val text: String, val sources: List<Source>, val cut: Boolean, val used: Int, val limit: Int)

    val state: Flow<State> = combine(settings.cloud, settings.settings) { c, s -> if (c == null) State.NO_CLOUD else if (s.assistant) State.ON else State.OFF }.distinctUntilChanged()

    private suspend fun api(): CloudApi {
        if (state.first() != State.ON) throw CloudException("ai_off")
        return cloud.api(settings.cloudNow() ?: throw CloudException("ai_off"))
    }

    suspend fun ask(question: String, before: List<Turn> = emptyList()): Turn {
        val api = api(); val q = question.trim()
        val talk = before.takeLast(3)
        // The AI knows other words for the same thing, also in the other language. Without its help the words of the question do.
        val words = try { api.assist("words", buildJsonObject { put("question", (talk.takeLast(1).map { it.question } + q).joinToString("\n")) }).text.split(',', '\n', '、', '៖').map { it.trim().trim('"', '.', '-', '*') }.filter { it.length in 2..40 && SearchText.normalize(it) !in COMMON } } catch (e: CancellationException) { throw e } catch (e: CloudException) { if (e.code in setOf("ai_busy", "ai_failed")) emptyList() else throw e }
        val given = gather(q, (words + words(q) + talk.takeLast(1).flatMap { words(it.question) }).distinctBy(SearchText::normalize))
        val r = api.assist("ask", buildJsonObject {
            put("question", q); put("today", LocalDate.now().format(DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy", Locale.ENGLISH)))
            put("notes", JsonArray(given.map { p -> buildJsonObject { put("title", p.source.title); put("info", p.info); put("text", p.text) } }))
            put("history", JsonArray(talk.map { t -> buildJsonObject { put("q", t.question); put("a", t.text.replace(NUMBER, "")) } }))
        })
        val sources = given.map { it.source }
        val doc = linked(tidy(Markdown.parse(plain(r.text))), sources)
        val used = doc.blocks.flatMap { it.runs }.mapNotNull { it.link?.removePrefix(LINK) }.toSet()
        return Turn(q, doc, r.text, sources.filter { it.id in used }, r.cut, r.used, r.limit)
    }

    /** Reads a picture, also handwriting, and gives it back as a well-ordered note. */
    suspend fun picture(noteId: String, b: Bitmap): RichDoc {
        val api = api(); allowed(noteId)
        val data = withContext(Dispatchers.Default) {
            val s = 1800f / maxOf(b.width, b.height); val small = if (s < 1) Bitmap.createScaledBitmap(b, (b.width * s).toInt().coerceAtLeast(1), (b.height * s).toInt().coerceAtLeast(1), true) else b
            ByteArrayOutputStream().also { small.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
        }
        return tidy(Markdown.parse(plain(api.assist("picture", buildJsonObject { put("image", "data:image/jpeg;base64," + Base64.encodeToString(data, Base64.NO_WRAP)) }).text)))
    }

    /** Summary, key points and things to do from what was said in a recording. */
    suspend fun meeting(noteId: String, transcript: String): RichDoc {
        val api = api(); allowed(noteId)
        return tidy(Markdown.parse(plain(api.assist("meeting", buildJsonObject { put("text", transcript) }).text)))
    }

    /** Whether the assistant is on and allowed to see things of this note. */
    suspend fun mayRead(noteId: String): Boolean = state.first() == State.ON && try { allowed(noteId); true } catch (e: CloudException) { false }

    /** Checked here for everything that belongs to one note, so that no screen can forget it. */
    private suspend fun allowed(noteId: String) {
        val n = notes.head(noteId) ?: throw CloudException("missing")
        if (n.isPrivate) throw CloudException("ai_private")
        if (n.folderId in folders.tree.first().aiHidden) throw CloudException("ai_hidden")
    }

    // --- Choosing what is sent --------------------------------------------------------------------------------

    internal class Passage(val source: Source, val info: String, val text: String)

    internal suspend fun gather(question: String, terms: List<String>): List<Passage> = withContext(Dispatchers.Default) {
        val tree = folders.tree.first(); val hidden = tree.aiHidden
        val n = SearchText.normalize(question); val todo = TODO.any { it in n }
        var hits = notes.relevant(terms, hidden, MAX_NOTES)
        // Notes that share only a common word with the question would push out better ones and cost money.
        hits.firstOrNull()?.let { best -> hits = hits.filterIndexed { i, h -> i < 3 || h.score > best.score * 0.2 } }
        // "What have I been working on?" has no word to search for, so the newest notes answer it.
        if (hits.size < 5) hits = hits + notes.newest(hidden, 10 - hits.size, hits.map { it.note.id }.toSet())
        val out = ArrayList<Passage>(); var left = MAX_CHARS
        for (h in hits) {
            if (left < 300) break
            val t = passage(h, terms, minOf(left, if (out.size < 3) 4_000 else 2_000)); if (t.isBlank() && h.note.title.isBlank()) continue
            out.add(Passage(Source(h.note.id, title(h)), info(h, tree), t)); left -= t.length + 100
        }
        if (todo || hits.none { it.score > 0 }) {
            val have = out.map { it.source.id }.toSet()
            for (l in notes.todos().first()) {
                if (left < 300 || out.size >= 36) break
                val e = l.note; if (e.isPrivate || e.folderId in hidden || e.id in have) continue
                val open = l.items.filter { !it.done }.take(10); if (open.isEmpty()) continue
                val t = "Open to-dos:\n" + open.joinToString("\n") { "- [ ] " + it.text.take(200) }
                out.add(Passage(Source(e.id, e.heading.take(120)), "changed ${day(e.updatedAt)}", t)); left -= t.length + 100
            }
        }
        out
    }

    private fun title(h: NoteRepository.Found) = h.note.title.ifBlank { h.note.doc.blocks.firstOrNull { it.text.isNotBlank() }?.text.orEmpty().take(120) }.ifBlank { h.files.firstOrNull()?.name.orEmpty() }
    private fun day(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate().toString()
    private fun info(h: NoteRepository.Found, tree: FolderTree) = listOfNotNull("written ${day(h.note.createdAt)}", "changed ${day(h.note.updatedAt)}".takeIf { day(h.note.updatedAt) != day(h.note.createdAt) }, h.note.folderId?.let { "folder " + tree.pathName(it) }).joinToString(", ")

    private fun passage(h: NoteRepository.Found, terms: List<String>, max: Int): String {
        val words = terms.map(SearchText::normalize).filter { it.isNotBlank() }
        val body = SearchText.passages(Markdown.render(h.note.doc.copy(blocks = h.note.doc.blocks.filter { it.type != BlockType.OBJECT || it.embed?.table != null })), words, max)
        val sb = StringBuilder(body)
        for (f in h.files.filter { it.text.isNotBlank() && it.parentId == null }.sortedByDescending { f -> SearchText.normalize(f.text).let { t -> words.count { it in t } } }.take(4)) {
            val room = max - sb.length - f.name.length - 10; if (room < 200) break
            sb.append("\n\n${label(f)} \"${f.name}\":\n").append(SearchText.passages(f.text, words, room))
        }
        return sb.toString().trim()
    }
    private fun label(f: AttachmentItem) = when (f.kind) { app.mynotes.domain.FileKind.AUDIO -> "Recording"; app.mynotes.domain.FileKind.IMAGE -> "Text in picture"; app.mynotes.domain.FileKind.DRAWING -> "Handwriting"; else -> "File" }

    companion object {
        const val LINK = "note:"
        /** About 5,000 tokens of English or 15,000 of Khmer, so that the free allowance lasts for many questions a day. */
        private const val MAX_CHARS = 18_000; private const val MAX_NOTES = 14
        private val NUMBER = Regex("\\s?\\[(\\d{1,2}(?:\\s?,\\s?\\d{1,2})*)]")
        private val TODO = listOf("to-do", "todo", "to do", "task", "checklist", "next step", "deadline", "unfinished", "what is left", "ត្រូវធ្វើ", "កិច្ចការ", "ការងារ", "នៅសល់", "មិនទាន់")
        private val COMMON = setOf("the", "and", "for", "are", "was", "were", "what", "when", "where", "who", "why", "how", "which", "that", "this", "with", "about", "from", "have", "has", "had", "did", "does", "do", "is", "it", "in", "on", "of", "to", "my", "me", "an", "or", "at", "be", "can", "you", "your", "all", "any", "note", "notes", "tell", "show", "find", "please",
            "ខ្ញុំ", "គឺ", "ជា", "នៅ", "ក្នុង", "និង", "មាន", "អ្វី", "ណា", "តើ", "របស់", "ទេ", "បាន", "ដែល", "នេះ", "នោះ", "ពី", "ឲ្យ", "ឱ្យ", "ទៅ", "មក", "ដើម្បី", "កំណត់ត្រា", "អ្វីខ្លះ", "ដែរ", "នឹង")

        /** The words of a question without the ones that are in every sentence. Khmer has no spaces between words, so a dictionary finds them. */
        internal fun words(s: String): List<String> {
            val b = BreakIterator.getWordInstance(if (s.any { it in '\u1780'..'\u17FF' }) Locale("km") else Locale.ENGLISH); b.setText(s)
            val out = ArrayList<String>(); var from = b.first(); var to = b.next()
            while (to != BreakIterator.DONE) { val w = s.substring(from, to); if (w.length >= 2 && w.any { it.isLetterOrDigit() } && SearchText.normalize(w) !in COMMON) out.add(w); from = to; to = b.next() }
            return out.distinctBy(SearchText::normalize).take(12)
        }

        /** Some answers come wrapped in a code fence. */
        internal fun plain(s: String) = Regex("^\\s*```\\w*\\n([\\s\\S]*?)\\n```\\s*$").find(s)?.groupValues?.get(1) ?: s

        /** An AI puts empty lines everywhere. Here one stands before each heading and between paragraphs, as people write. */
        internal fun tidy(d: RichDoc): RichDoc {
            val out = ArrayList<Block>()
            for (b in d.blocks) {
                if (b.type.hasText && b.text.isBlank()) continue
                val last = out.lastOrNull()
                if (last != null && last.type.level == 0 && (b.type.level > 0 || b.type == BlockType.PARAGRAPH && last.type == BlockType.PARAGRAPH)) out.add(Block())
                out.add(b)
            }
            return d.copy(blocks = out)
        }

        /** Turns "[2]" into a link to the second note. A number that does not exist disappears. */
        internal fun linked(d: RichDoc, sources: List<Source>): RichDoc = d.copy(blocks = d.blocks.map { b -> b.copy(runs = b.runs.flatMap { r ->
            if (r.link != null) return@flatMap listOf(r)
            val out = ArrayList<Run>(); var at = 0
            for (m in NUMBER.findAll(r.text)) {
                out.add(r.copy(text = r.text.substring(at, m.range.first)))
                m.groupValues[1].split(',').forEach { x -> val i = x.trim().toInt(); sources.getOrNull(i - 1)?.let { out.add(Run(" ")); out.add(Run("[$i]", link = LINK + it.id)) } }
                at = m.range.last + 1
            }
            out + r.copy(text = r.text.substring(at))
        }.filter { it.text.isNotEmpty() }) }).normalized()

        /** What the answer is without a heading: the first heading becomes the title of a new note. */
        fun split(d: RichDoc): Pair<String, RichDoc> {
            val i = d.blocks.indexOfFirst { it.text.isNotBlank() }
            return if (i >= 0 && d.blocks[i].type == BlockType.TITLE) d.blocks[i].text to d.copy(blocks = d.blocks.drop(i + 1).dropWhile { it.text.isBlank() && it.type.hasText }) else "" to d
        }
    }
}
