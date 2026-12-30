package app.mynotes.domain

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Paragraph kinds the editor understands. The serial names are part of the stored format. */
@Serializable
enum class BlockType {
    @SerialName("p") PARAGRAPH,
    @SerialName("h") HEADING,
    @SerialName("ul") BULLET,
    @SerialName("ol") NUMBERED,
    @SerialName("cb") CHECK;

    val isList get() = this == BULLET || this == NUMBERED || this == CHECK
}

/** A stretch of text that shares the same formatting. */
@Serializable
data class Run(
    @SerialName("x") val text: String,
    @SerialName("b") val bold: Boolean = false,
    @SerialName("i") val italic: Boolean = false,
    @SerialName("u") val underline: Boolean = false,
) {
    fun sameStyle(o: Run) = bold == o.bold && italic == o.italic && underline == o.underline
}

/** One line of the note. A block never contains a line break. */
@Serializable
data class Block(
    @SerialName("t") val type: BlockType = BlockType.PARAGRAPH,
    @SerialName("c") val checked: Boolean = false,
    @SerialName("s") val runs: List<Run> = emptyList(),
) {
    val text: String get() = runs.joinToString("") { it.text }
}

/** The content of a note. Stored as JSON with a version so that later releases can still read it. */
@Serializable
data class RichDoc(
    @SerialName("v") val version: Int = 1,
    @SerialName("b") val blocks: List<Block> = emptyList(),
) {
    val plainText: String get() = blocks.joinToString("\n") { it.text }
    val isBlank: Boolean get() = blocks.all { it.text.isBlank() }
    val checkTotal: Int get() = blocks.count { it.type == BlockType.CHECK }
    val checkDone: Int get() = blocks.count { it.type == BlockType.CHECK && it.checked }

    operator fun plus(other: RichDoc): RichDoc = when {
        isBlank -> other
        other.isBlank -> this
        else -> RichDoc(blocks = blocks.dropLastWhile { it.text.isBlank() && it.type == BlockType.PARAGRAPH } + other.blocks)
    }

    /** Merges neighbouring runs with equal style and drops empty ones, so equal notes have equal JSON. */
    fun normalized(): RichDoc = copy(blocks = blocks.map { b ->
        val out = ArrayList<Run>()
        for (r in b.runs) {
            if (r.text.isEmpty()) continue
            val last = out.lastOrNull()
            if (last != null && last.sameStyle(r)) out[out.size - 1] = last.copy(text = last.text + r.text) else out.add(r)
        }
        b.copy(runs = out, checked = b.checked && b.type == BlockType.CHECK)
    })

    fun toJson(): String = json.encodeToString(serializer(), normalized())

    companion object {
        /**
         * Longest text one note may hold. Android can only read about 2 MB per database row, and Khmer
         * needs three bytes per character, so this keeps the largest possible note readable.
         */
        const val MAX_CHARS = 100_000

        val EMPTY = RichDoc()
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = false; coerceInputValues = true }

        fun fromJson(s: String?): RichDoc = if (s.isNullOrEmpty()) EMPTY else json.decodeFromString(serializer(), s)

        fun fromPlainText(s: String): RichDoc {
            val clean = s.replace("\r\n", "\n").replace('\r', '\n')
            if (clean.isEmpty()) return EMPTY
            return RichDoc(blocks = clean.split('\n').map { Block(runs = if (it.isEmpty()) emptyList() else listOf(Run(it))) })
        }
    }

    /** Splits an oversized document at line boundaries. Always returns at least one part. */
    fun splitToFit(max: Int = MAX_CHARS): List<RichDoc> {
        if (plainText.length <= max) return listOf(this)
        val parts = ArrayList<RichDoc>()
        var cur = ArrayList<Block>()
        var len = 0
        fun flush() { if (cur.isNotEmpty()) { parts.add(RichDoc(blocks = cur)); cur = ArrayList(); len = 0 } }
        for (b in blocks) for (piece in b.pieces(max)) {
            val l = piece.text.length + 1
            if (len + l > max + 1) flush()
            cur.add(piece); len += l
        }
        flush()
        return parts
    }

    private fun Block.pieces(max: Int): List<Block> {
        if (text.length <= max) return listOf(this)
        val out = ArrayList<Block>()
        var runsOut = ArrayList<Run>()
        var room = max
        for (r in runs) {
            var rest = r.text
            while (rest.isNotEmpty()) {
                var take = minOf(room, rest.length)
                if (take < rest.length && take > 1 && rest[take - 1].isHighSurrogate()) take--
                runsOut.add(r.copy(text = rest.substring(0, take)))
                rest = rest.substring(take)
                room -= take
                if (room <= 1) { out.add(copy(runs = runsOut)); runsOut = ArrayList(); room = max }
            }
        }
        if (runsOut.isNotEmpty()) out.add(copy(runs = runsOut))
        return out
    }
}
