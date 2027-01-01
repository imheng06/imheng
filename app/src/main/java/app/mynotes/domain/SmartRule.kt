package app.mynotes.domain

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable enum class FileKind { IMAGE, VIDEO, AUDIO, PDF, DRAWING, FILE;
    companion object {
        const val INK = "application/vnd.mynotes.ink+json"
        const val MARKUP = "application/vnd.mynotes.markup+json"
        fun of(mime: String) = when {
            mime.startsWith("image/") -> IMAGE; mime.startsWith("video/") -> VIDEO; mime.startsWith("audio/") -> AUDIO
            mime == "application/pdf" -> PDF; mime == INK -> DRAWING; else -> FILE
        }
    }
}

/** What a Smart Folder needs to know about a note. */
interface NoteFacts {
    val title: String; val tags: List<String>; val createdAt: Long; val updatedAt: Long; val pinned: Boolean; val isPrivate: Boolean
    val checkTotal: Int; val checkDone: Int; val kinds: Set<FileKind>; val hasTable: Boolean; val folderId: String?
}

@Serializable enum class TagRule { ANY_OF, ALL_OF, ANY_TAG, NO_TAG }
@Serializable enum class CheckRule { ANY, UNFINISHED, DONE }
@Serializable enum class DateRule { TODAY, LAST_7, LAST_30, LAST_90, LAST_365, BEFORE, AFTER }
@Serializable data class DateFilter(val rule: DateRule, val at: Long = 0)

/** The filters of a Smart Folder. Filters that are null are not used; a note never moves because of one. */
@Serializable
data class SmartRule(
    val matchAll: Boolean = true,
    val tagRule: TagRule? = null, val tags: List<String> = emptyList(),
    val created: DateFilter? = null, val edited: DateFilter? = null,
    val kinds: Set<FileKind> = emptySet(), val table: Boolean = false,
    val checklist: CheckRule? = null, val pinned: Boolean? = null, val locked: Boolean? = null,
    val folder: String? = null,
) {
    fun matches(n: NoteFacts, now: Long, dayStart: Long, inFolder: (String?, String) -> Boolean = { a, b -> a == b }): Boolean {
        val c = ArrayList<Boolean>()
        tagRule?.let { r ->
            val have = n.tags.mapTo(HashSet()) { Tags.key(it) }; val want = tags.map { Tags.key(it) }
            c.add(when (r) { TagRule.ANY_OF -> want.any { it in have }; TagRule.ALL_OF -> want.isNotEmpty() && have.containsAll(want); TagRule.ANY_TAG -> have.isNotEmpty(); TagRule.NO_TAG -> have.isEmpty() })
        }
        fun date(f: DateFilter, t: Long) = when (f.rule) {
            DateRule.TODAY -> t >= dayStart; DateRule.LAST_7 -> t >= now - 7 * DAY; DateRule.LAST_30 -> t >= now - 30 * DAY; DateRule.LAST_90 -> t >= now - 90 * DAY
            DateRule.LAST_365 -> t >= now - 365 * DAY; DateRule.BEFORE -> t < f.at; DateRule.AFTER -> t >= f.at
        }
        created?.let { c.add(date(it, n.createdAt)) }
        edited?.let { c.add(date(it, n.updatedAt)) }
        if (kinds.isNotEmpty() || table) c.add(kinds.any { it in n.kinds } || table && n.hasTable)
        checklist?.let { r -> c.add(when (r) { CheckRule.ANY -> n.checkTotal > 0; CheckRule.UNFINISHED -> n.checkDone < n.checkTotal; CheckRule.DONE -> n.checkTotal > 0 && n.checkDone == n.checkTotal }) }
        pinned?.let { c.add(n.pinned == it) }
        locked?.let { c.add(n.isPrivate == it) }
        folder?.let { c.add(inFolder(n.folderId, it)) }
        return c.isNotEmpty() && if (matchAll) c.all { it } else c.any { it }
    }

    val isEmpty get() = tagRule == null && created == null && edited == null && kinds.isEmpty() && !table && checklist == null && pinned == null && locked == null && folder == null
    fun toJson() = json.encodeToString(serializer(), this)

    companion object {
        private const val DAY = 86_400_000L
        private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
        fun fromJson(s: String?): SmartRule? = s?.let { try { json.decodeFromString(serializer(), it) } catch (e: IllegalArgumentException) { null } }
    }
}
