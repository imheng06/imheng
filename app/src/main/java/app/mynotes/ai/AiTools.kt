package app.mynotes.ai

import app.mynotes.data.AiGrant
import app.mynotes.data.FolderRepository
import app.mynotes.data.FolderTree
import app.mynotes.data.NoteContent
import app.mynotes.data.NoteItem
import app.mynotes.data.NoteRepository
import app.mynotes.data.SettingsStore
import app.mynotes.data.db.AiLogEntry
import app.mynotes.data.db.FolderEntity
import app.mynotes.data.db.MiscDao
import app.mynotes.domain.Markdown
import app.mynotes.domain.RichDoc
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.time.Instant

data class ToolResult(val ok: Boolean, val text: String)

/** Why a request from Claude was turned down, in words Claude can pass on. */
private class Refused(message: String) : Exception(message)

/** How to reverse one action. */
@Serializable
data class Undo(
    val createdNote: String? = null, val createdFolder: String? = null,
    val note: String? = null, val title: String? = null, val doc: String? = null,
    /** Revision the edit produced, to notice changes the user made after it. */
    val rev: Int = 0,
    /** Note id to former folder id. */
    val moved: Map<String, String?>? = null,
    val trashed: List<String>? = null,
    val pinned: Boolean? = null,
    val folder: String? = null, val folderName: String? = null, val folderParent: String? = null,
)

/**
 * Everything Claude can do. The phone, not the relay, decides: every call checks the main switch, the
 * grant, and the read and write permissions. Private notes and hidden folders do not exist here.
 */
class AiTools(
    private val notes: NoteRepository, private val folders: FolderRepository, private val settings: SettingsStore,
    private val log: MiscDao, private val now: () -> Long = System::currentTimeMillis,
) {
    private enum class Need { READ, WRITE }
    private class Tool(val need: Need, val run: suspend (Args) -> Done)
    private class Done(val result: JsonElement, val summary: String, val noteId: String? = null, val undo: Undo? = null)
    private val one = Mutex()

    suspend fun call(grantId: String, tool: String, args: JsonObject): ToolResult = one.withLock {
        val s = settings.aiNow()
        val grant: AiGrant = s.grants.firstOrNull { it.id == grantId } ?: return ToolResult(false, "This connection was revoked in MyNotes.")
        if (!s.enabled) return ToolResult(false, "Claude Integration is turned off in MyNotes.")
        val t = tools[tool] ?: return ToolResult(false, "Unknown tool: $tool")
        val (done, error) = try {
            if (t.need == Need.READ && !s.canRead) throw Refused("The user has not allowed reading notes. It can be allowed in MyNotes > Settings > Claude Integration.")
            if (t.need == Need.WRITE && !s.canWrite) throw Refused("The user has not allowed changing notes. It can be allowed in MyNotes > Settings > Claude Integration.")
            t.run(Args(args)) to null
        } catch (e: Refused) { null to e.message!! } catch (e: IllegalArgumentException) { null to (e.message ?: "Invalid request") }
        log.addLog(AiLogEntry(at = now(), client = grant.client, tool = tool, summary = done?.summary ?: error!!, ok = done != null, noteId = done?.noteId, undo = done?.undo?.let { Json.encodeToString(Undo.serializer(), it) }))
        log.trimLog()
        return if (done != null) ToolResult(true, done.result.toString()) else ToolResult(false, error!!)
    }

    private inner class Args(private val o: JsonObject) {
        private fun p(k: String) = (o[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }
        fun has(k: String) = p(k) != null
        fun str(k: String) = p(k)?.contentOrNull
        fun need(k: String) = str(k)?.takeIf { it.isNotBlank() } ?: throw Refused("Missing \"$k\".")
        fun int(k: String, d: Int, r: IntRange) = (p(k)?.intOrNull ?: d).coerceIn(r)
        fun bool(k: String) = p(k)?.booleanOrNull ?: throw Refused("\"$k\" must be true or false.")
        fun list(k: String) = (o[k] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }?.takeIf { it.isNotEmpty() } ?: throw Refused("Missing \"$k\".")
    }

    private suspend fun tree() = folders.currentTree()

    /** Accepts an id, a name, or a path such as "Study / MK310". Empty means no folder. */
    private fun FolderTree.resolve(ref: String?): FolderEntity? {
        if (ref.isNullOrBlank()) return null
        val visible = this.folders.filter { it.id !in aiHidden }
        visible.firstOrNull { it.id == ref }?.let { return it }
        fun key(s: String) = s.split('/').joinToString("/") { it.trim().lowercase() }
        val m = visible.filter { key(it.name) == key(ref) || key(pathName(it.id)) == key(ref) }
        return when (m.size) {
            1 -> m[0]
            0 -> throw Refused("There is no folder \"$ref\". Use list_folders to see the folders or create_folder to add one.")
            else -> throw Refused("Several folders match \"$ref\": " + m.joinToString { pathName(it.id) + " (id ${it.id})" })
        }
    }

    private suspend fun visible(t: FolderTree): List<NoteItem> = notes.active.first().filter { !it.isPrivate && it.folderId !in t.aiHidden }

    private suspend fun note(ref: String): NoteItem {
        val all = visible(tree())
        all.firstOrNull { it.id == ref }?.let { return it }
        val m = all.filter { it.title.equals(ref.trim(), ignoreCase = true) }
        return when (m.size) {
            1 -> m[0]
            0 -> throw Refused("There is no note \"$ref\". Use search_notes or list_notes to find its id. Private notes are never available.")
            else -> throw Refused("Several notes are called \"$ref\". Use one of these ids: " + m.joinToString { it.id })
        }
    }

    private fun describe(n: NoteItem, t: FolderTree) = buildJsonObject {
        put("id", n.id); put("title", n.title); put("folder", t.pathName(n.folderId).ifEmpty { null })
        put("preview", n.preview.replace('\n', ' ').take(160)); put("pinned", n.pinned); put("edited", Instant.ofEpochMilli(n.updatedAt).toString())
    }

    private fun label(title: String) = title.ifBlank { "(untitled)" }.take(80)

    private fun parse(md: String): RichDoc = Markdown.parse(md).also { if (it.plainText.length > RichDoc.MAX_CHARS) throw Refused("The text is too long: a note can hold ${RichDoc.MAX_CHARS} characters.") }

    private suspend fun change(id: String, f: (NoteContent) -> NoteContent): Undo {
        val before = notes.load(id) ?: throw Refused("The note no longer exists.")
        val after = f(before)
        if (after.doc.plainText.length > RichDoc.MAX_CHARS) throw Refused("The note would become too long (limit ${RichDoc.MAX_CHARS} characters). Create a second note instead.")
        val done = notes.edit(id) { f(it) } ?: throw Refused("The note no longer exists.")
        return Undo(note = id, title = before.title, doc = before.doc.toJson(), rev = done.rev)
    }

    private val tools: Map<String, Tool> = mapOf(
        "list_folders" to Tool(Need.READ) {
            val t = tree(); val counts = visible(t).groupingBy { it.folderId }.eachCount()
            Done(buildJsonArray { t.flattened().filter { it.first.id !in t.aiHidden }.forEach { (f, _) -> addJsonObject { put("id", f.id); put("path", t.pathName(f.id)); put("notes", counts[f.id] ?: 0) } } }, "")
        },
        "list_notes" to Tool(Need.READ) { a ->
            val t = tree(); val f = t.resolve(a.str("folder"))
            val scope = f?.let { t.subtree(it.id) }
            val all = visible(t).filter { scope == null || it.folderId in scope }
            val off = a.int("offset", 0, 0..1_000_000); val lim = a.int("limit", 50, 1..200)
            Done(buildJsonObject { put("total", all.size); putJsonArray("notes") { all.drop(off).take(lim).forEach { add(describe(it, t)) } } }, f?.name.orEmpty())
        },
        "search_notes" to Tool(Need.READ) { a ->
            val t = tree(); val q = a.need("query")
            val r = notes.search(q, t, includePrivate = false).filter { it.note.folderId !in t.aiHidden }.take(a.int("limit", 20, 1..100))
            Done(buildJsonArray { r.forEach { h -> add(JsonObject(describe(h.note, t) + ("match" to JsonPrimitive(h.snippet)))) } }, q.take(80))
        },
        "read_note" to Tool(Need.READ) { a ->
            val n = note(a.need("note")); val c = notes.load(n.id) ?: throw Refused("The note no longer exists.")
            val md = Markdown.render(c.doc); val off = a.int("offset", 0, 0..md.length)
            val names = notes.attachmentsNow(n.id).map { it.name }
            val part = md.substring(off, (off + PAGE).coerceAtMost(md.length))
            Done(buildJsonObject {
                put("id", n.id); put("title", c.title); put("folder", tree().pathName(c.folderId).ifEmpty { null }); put("content", part)
                if (off + PAGE < md.length) { put("nextOffset", off + PAGE); put("totalLength", md.length) }
                putJsonArray("attachments") { names.forEach { add(it) } }
            }, label(c.title), n.id)
        },
        "create_folder" to Tool(Need.WRITE) { a ->
            val t = tree(); val parent = t.resolve(a.str("parent")); val name = FolderRepository.cleanName(a.need("name"))
            if (t.childrenOf(parent?.id).any { it.id !in t.aiHidden && it.name.equals(name, true) }) throw Refused("A folder called \"$name\" already exists there.")
            val f = folders.create(name, parent?.id, name.hashCode().mod(8))
            Done(buildJsonObject { put("id", f.id); put("path", tree().pathName(f.id)) }, f.name, undo = Undo(createdFolder = f.id))
        },
        "update_folder" to Tool(Need.WRITE) { a ->
            val t = tree(); val f = t.resolve(a.need("folder"))!!
            if (a.has("parent")) { val p = t.resolve(a.str("parent")); if (!folders.move(f.id, p?.id)) throw Refused("A folder cannot be moved into itself.") }
            a.str("name")?.let { n -> folders.update(f.id) { it.copy(name = n) } }
            Done(buildJsonObject { put("id", f.id); put("path", tree().pathName(f.id)) }, f.name, undo = Undo(folder = f.id, folderName = f.name, folderParent = f.parentId))
        },
        "create_note" to Tool(Need.WRITE) { a ->
            val f = tree().resolve(a.str("folder"))
            val n = notes.create(a.need("title"), parse(a.str("content").orEmpty()), f?.id)
            Done(buildJsonObject { put("id", n.id); put("title", n.title); put("folder", f?.name) }, label(n.title), n.id, Undo(createdNote = n.id))
        },
        "append_to_note" to Tool(Need.WRITE) { a ->
            val n = note(a.need("note")); val extra = parse(a.need("content"))
            val u = change(n.id) { it.copy(doc = it.doc + extra) }
            Done(buildJsonObject { put("id", n.id); put("title", n.title); put("status", "added") }, label(n.title), n.id, u)
        },
        "edit_note" to Tool(Need.WRITE) { a ->
            val n = note(a.need("note")); val doc = a.str("content")?.let(::parse); val title = a.str("title")
            if (doc == null && title == null) throw Refused("Give a new title, new content, or both.")
            val u = change(n.id) { it.copy(title = title ?: it.title, doc = doc ?: it.doc) }
            Done(buildJsonObject { put("id", n.id); put("title", title ?: n.title); put("status", "saved") }, label(title ?: n.title), n.id, u)
        },
        "move_notes" to Tool(Need.WRITE) { a ->
            val f = tree().resolve(a.str("folder")); val l = a.list("notes").map { note(it) }
            notes.move(l.map { it.id }, f?.id)
            Done(buildJsonObject { put("moved", l.size); put("folder", f?.name) }, l.joinToString { label(it.title) }.take(200) + " → " + (f?.name ?: "—"), undo = Undo(moved = l.associate { it.id to it.folderId }))
        },
        "pin_note" to Tool(Need.WRITE) { a ->
            val n = note(a.need("note")); val p = a.bool("pinned"); notes.setPinned(listOf(n.id), p)
            Done(buildJsonObject { put("id", n.id); put("pinned", p) }, label(n.title), n.id, Undo(note = n.id, pinned = n.pinned))
        },
        "trash_notes" to Tool(Need.WRITE) { a ->
            val l = a.list("notes").map { note(it) }; notes.trash(l.map { it.id })
            Done(buildJsonObject { put("movedToTrash", l.size); put("recoverableDays", NoteRepository.TRASH_DAYS) }, l.joinToString { label(it.title) }.take(200), undo = Undo(trashed = l.map { it.id }))
        },
    )

    /** Reverses a logged action. Returns false if it can no longer be reversed. */
    suspend fun undo(id: Long): Boolean = one.withLock {
        val e = log.logEntry(id) ?: return false
        if (e.undone) return false
        val u = e.undo?.let { Json.decodeFromString(Undo.serializer(), it) } ?: return false
        val ok = when {
            u.createdNote != null -> { notes.trash(listOf(u.createdNote)); true }
            u.createdFolder != null -> folders.get(u.createdFolder) != null && run { folders.delete(u.createdFolder, app.mynotes.data.FolderDeletion.MoveNotes(null)); true }
            u.pinned != null && u.note != null -> { notes.setPinned(listOf(u.note), u.pinned); true }
            u.note != null && u.doc != null -> // Anything the user wrote after Claude's edit is kept as a separate note.
                notes.save(u.note, u.rev, u.title.orEmpty(), RichDoc.fromJson(u.doc)) != null
            u.moved != null -> { val t = tree(); u.moved.entries.groupBy({ it.value }, { it.key }).forEach { (f, ids) -> notes.move(ids, f?.takeIf { it in t.byId }) }; true }
            u.trashed != null -> { notes.restore(u.trashed); true }
            u.folder != null -> { folders.move(u.folder, u.folderParent); folders.update(u.folder) { it.copy(name = u.folderName ?: it.name) }; true }
            else -> false
        }
        if (ok) log.updateLog(e.copy(undone = true))
        ok
    }

    companion object {
        private const val PAGE = 30_000

        /** The tool list Claude sees. It is sent to the relay when the phone connects. */
        val definitions: JsonArray by lazy {
            val note = "The note's id, or its exact title"
            val folder = "Folder id, name, or path such as \"Study / MK310\""
            val md = "Markdown. Supported: # heading, - bullet, 1. number, - [ ] checklist, **bold**, *italic*, <u>underline</u>"
            buildJsonArray {
                fun tool(name: String, title: String, desc: String, write: Boolean, destructive: Boolean, required: List<String>, vararg props: Pair<String, Pair<String, String>>) = addJsonObject {
                    put("name", name); put("title", title); put("description", desc)
                    putJsonObject("inputSchema") {
                        put("type", "object")
                        putJsonObject("properties") {
                            for ((k, v) in props) putJsonObject(k) {
                                if (v.first == "strings") { put("type", "array"); putJsonObject("items") { put("type", "string") } } else put("type", v.first)
                                put("description", v.second)
                            }
                        }
                        putJsonArray("required") { required.forEach { add(it) } }
                        put("additionalProperties", false)
                    }
                    putJsonObject("annotations") { put("title", title); put("readOnlyHint", !write); put("destructiveHint", destructive); put("openWorldHint", false) }
                }
                tool("list_folders", "List folders", "Lists all folders in MyNotes with their paths and number of notes.", false, false, emptyList())
                tool("list_notes", "List notes", "Lists notes, most recently edited first, with a short preview.", false, false, emptyList(), "folder" to ("string" to "Only this folder and its subfolders. $folder"), "limit" to ("integer" to "1-200, default 50"), "offset" to ("integer" to "Skip this many notes"))
                tool("search_notes", "Search notes", "Finds notes whose title, text, folder or attachment names contain all the given words. Works for Khmer and English. Matches exact spelling, so try other words if nothing is found.", false, false, listOf("query"), "query" to ("string" to "Words to look for"), "limit" to ("integer" to "1-100, default 20"))
                tool("read_note", "Read a note", "Returns the full text of a note as Markdown. Long notes come in parts: continue with nextOffset.", false, false, listOf("note"), "note" to ("string" to note), "offset" to ("integer" to "Where to continue"))
                tool("create_folder", "Create a folder", "Creates a folder.", true, false, listOf("name"), "name" to ("string" to "Folder name"), "parent" to ("string" to "Create it inside this folder. $folder"))
                tool("update_folder", "Rename or move a folder", "Renames a folder or moves it into another one.", true, false, listOf("folder"), "folder" to ("string" to folder), "name" to ("string" to "New name"), "parent" to ("string" to "New parent folder; empty text for the top level"))
                tool("create_note", "Create a note", "Creates a note.", true, false, listOf("title"), "title" to ("string" to "Title"), "content" to ("string" to md), "folder" to ("string" to folder))
                tool("append_to_note", "Add to a note", "Adds text to the end of a note and keeps what is there. Prefer this over edit_note for additions.", true, false, listOf("note", "content"), "note" to ("string" to note), "content" to ("string" to md))
                tool("edit_note", "Edit a note", "Replaces the title, the whole content, or both. Read the note first so that nothing is lost.", true, true, listOf("note"), "note" to ("string" to note), "title" to ("string" to "New title"), "content" to ("string" to "The complete new content. $md"))
                tool("move_notes", "Move notes", "Moves notes into a folder.", true, false, listOf("notes"), "notes" to ("strings" to "Note ids or exact titles"), "folder" to ("string" to "$folder. Leave out to move them out of all folders"))
                tool("pin_note", "Pin a note", "Pins a note to the top, or unpins it.", true, false, listOf("note", "pinned"), "note" to ("string" to note), "pinned" to ("boolean" to "true to pin"))
                tool("trash_notes", "Move notes to Trash", "Moves notes to Trash, where the user can recover them for 30 days. Only when the user asked for it.", true, true, listOf("notes"), "notes" to ("strings" to "Note ids or exact titles"))
            }
        }
    }
}
