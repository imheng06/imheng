package app.mynotes.cloud

import app.mynotes.backup.BackupNote
import app.mynotes.domain.RichDoc
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/** Brings together two changes of the same item that were made without knowing of each other. */
object Merge {
    /**
     * [note] is what both sides should have. [copy] is set if both changed the same lines: then the version
     * of this phone must be kept as a note of its own.
     */
    class Result(val note: BackupNote, val copy: BackupNote? = null)

    private fun <T> pick(base: T?, mine: T, theirs: T): T = if (mine == base) theirs else mine

    /** Without [base] (never synchronised before) every difference counts as a change on both sides. */
    fun notes(base: BackupNote?, mine: BackupNote, theirs: BackupNote): Result {
        fun content(n: BackupNote) = listOf(n.private, n.title, n.doc, n.icon, n.head, n.cipher)
        val iWrote = base == null || content(base) != content(mine); val theyWrote = base == null || content(base) != content(theirs)
        var text = if (theyWrote) theirs else mine
        var copy: BackupNote? = null
        if (iWrote && theyWrote && content(mine) != content(theirs)) {
            val doc = if (base != null && !mine.private && !theirs.private && !base.private) lines(RichDoc.fromJson(base.doc), RichDoc.fromJson(mine.doc), RichDoc.fromJson(theirs.doc)) else null
            val titleClash = base == null || (mine.title != theirs.title && mine.title != base.title && theirs.title != base.title)
            if (doc != null && !titleClash && doc.plainText.length <= RichDoc.MAX_CHARS) text = theirs.copy(title = pick(base!!.title, mine.title, theirs.title), doc = doc.toJson(), icon = pick(base.icon, mine.icon, theirs.icon))
            else copy = mine
        }
        val trashed = when {
            // Somebody still worked on it, so it must not disappear.
            theirs.deletedAt != null && base?.deletedAt == null && iWrote && base != null -> null
            mine.deletedAt != null && base?.deletedAt == null && theyWrote && base != null -> null
            base == null -> if (mine.deletedAt != null && theirs.deletedAt != null) theirs.deletedAt else null
            else -> pick(base.deletedAt, mine.deletedAt, theirs.deletedAt)
        }
        return Result(text.copy(
            folderId = pick(base?.folderId, mine.folderId, theirs.folderId), pinned = pick(base?.pinned ?: false, mine.pinned, theirs.pinned), archived = pick(base?.archived ?: false, mine.archived, theirs.archived),
            position = pick(base?.position ?: 0.0, mine.position, theirs.position), paper = pick(base?.paper ?: 0, mine.paper, theirs.paper),
            createdAt = minOf(mine.createdAt, theirs.createdAt), updatedAt = maxOf(mine.updatedAt, theirs.updatedAt), deletedAt = trashed,
        ), copy)
    }

    /** Joins changes of different lines. Null if both changed the same lines. */
    fun lines(base: RichDoc, mine: RichDoc, theirs: RichDoc): RichDoc? {
        val b = base.normalized().blocks; val m = mine.normalized().blocks; val t = theirs.normalized().blocks
        fun <T> changed(a: List<T>, c: List<T>): Triple<Int, Int, Int> {
            var start = 0; while (start < a.size && start < c.size && a[start] == c[start]) start++
            var end = 0; while (end < a.size - start && end < c.size - start && a[a.size - 1 - end] == c[c.size - 1 - end]) end++
            return Triple(start, a.size - end, c.size - end)
        }
        val (ms, me, mc) = changed(b, m); val (ts, te, tc) = changed(b, t)
        // Two changes that touch could belong together, for example two texts added at the end.
        return when {
            me < ts || (me == ts && ms < me && ts < te) -> RichDoc(blocks = b.subList(0, ms) + m.subList(ms, mc) + b.subList(me, ts) + t.subList(ts, tc) + b.subList(te, b.size))
            te < ms || (te == ms && ts < te && ms < me) -> RichDoc(blocks = b.subList(0, ts) + t.subList(ts, tc) + b.subList(te, ms) + m.subList(ms, mc) + b.subList(me, b.size))
            else -> null
        }
    }

    /** Folders and attachments: field by field; where both changed the same field, this phone's change stays. */
    fun fields(base: String?, mine: String, theirs: String): String {
        val b: JsonObject? = base?.let { Json.parseToJsonElement(it).jsonObject }; val m = Json.parseToJsonElement(mine).jsonObject; val t = Json.parseToJsonElement(theirs).jsonObject
        if (b == null) return theirs
        val out = LinkedHashMap<String, JsonElement>()
        for (k in t.keys + m.keys) pick(b[k], m[k], t[k])?.let { out[k] = it }
        return JsonObject(out).toString()
    }
}
