package app.mynotes.domain

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Paragraph kinds the editor understands. The serial names are part of the stored format. */
@Serializable
enum class BlockType {
    @SerialName("p") PARAGRAPH,
    @SerialName("t") TITLE,
    @SerialName("h") HEADING,
    @SerialName("sh") SUBHEADING,
    @SerialName("m") MONO,
    @SerialName("q") QUOTE,
    @SerialName("ul") BULLET,
    @SerialName("ud") DASH,
    @SerialName("ol") NUMBERED,
    @SerialName("cb") CHECK,
    @SerialName("hr") DIVIDER,
    /** A line that holds an attachment, table, graph or link card instead of text. */
    @SerialName("o") OBJECT;

    val isList get() = this == BULLET || this == DASH || this == NUMBERED || this == CHECK
    /** 1 to 3 for lines that start a section which can be collapsed, 0 for others. */
    val level get() = when (this) { TITLE -> 1; HEADING -> 2; SUBHEADING -> 3; else -> 0 }
    val hasText get() = this != DIVIDER && this != OBJECT
}

@Serializable
enum class Align { @SerialName("s") START, @SerialName("c") CENTER, @SerialName("e") END }

/** A stretch of text that shares the same formatting. */
@Serializable
data class Run(
    @SerialName("x") val text: String,
    @SerialName("b") val bold: Boolean = false,
    @SerialName("i") val italic: Boolean = false,
    @SerialName("u") val underline: Boolean = false,
    @SerialName("k") val strike: Boolean = false,
    /** Highlight colour, 1 to 5; 0 is none. */
    @SerialName("g") val highlight: Int = 0,
    /** A web address, or `note:<id>` for a link to another note. */
    @SerialName("l") val link: String? = null,
    /** Text colour, 1 to 6; 0 is the normal colour. */
    @SerialName("y") val color: Int = 0,
) {
    val isPlain get() = !bold && !italic && !underline && !strike && highlight == 0 && link == null && color == 0
    fun sameStyle(o: Run) = copy(text = "") == o.copy(text = "")
}

/** The cells of a table, row by row. Every row has the same number of cells. */
@Serializable
data class Table(
    @SerialName("r") val rows: List<List<String>>,
    /** Width of each column in dp; missing or 0 means the standard width. */
    @SerialName("w") val widths: List<Int> = emptyList(),
) {
    val columns get() = rows.maxOfOrNull { it.size } ?: 0
    fun normalized(): Table {
        val c = columns.coerceIn(1, MAX_COLUMNS)
        return Table(rows.take(MAX_ROWS).map { r -> List(c) { r.getOrElse(it) { "" } } }.ifEmpty { listOf(List(c) { "" }) }, if (widths.all { it <= 0 }) emptyList() else List(c) { widths.getOrElse(it) { 0 } })
    }
    val text get() = rows.joinToString("\n") { it.joinToString("\t") }

    companion object {
        const val MAX_COLUMNS = 20
        const val MAX_ROWS = 300
        fun empty(rows: Int = 2, columns: Int = 2) = Table(List(rows) { List(columns) { "" } })
    }
}

/** What an [BlockType.OBJECT] line shows. Exactly one of the content fields is set. */
@Serializable
data class Embed(
    /** Id of an attachment of the same note. */
    @SerialName("f") val file: String? = null,
    @SerialName("t") val table: Table? = null,
    /** Equations drawn in one graph, such as `y = 5x + 3`. */
    @SerialName("g") val graph: List<String>? = null,
    @SerialName("u") val url: String? = null,
    @SerialName("n") val name: String = "",
    /** Shown small, as one line. */
    @SerialName("z") val small: Boolean = false,
) {
    val text: String get() = when { table != null -> table.text; graph != null -> graph.joinToString("\n"); url != null -> listOf(name, url.takeUnless { it.startsWith("note:") }.orEmpty()).filter { it.isNotBlank() }.joinToString(" "); else -> "" }
}

/** One line of the note. A block never contains a line break. */
@Serializable
data class Block(
    @SerialName("t") val type: BlockType = BlockType.PARAGRAPH,
    @SerialName("c") val checked: Boolean = false,
    @SerialName("s") val runs: List<Run> = emptyList(),
    @SerialName("n") val indent: Int = 0,
    @SerialName("a") val align: Align = Align.START,
    /** The section below this heading is collapsed. */
    @SerialName("f") val folded: Boolean = false,
    @SerialName("o") val embed: Embed? = null,
) {
    val text: String get() = embed?.text ?: runs.joinToString("") { it.text }

    companion object {
        const val MAX_INDENT = 6
        fun of(e: Embed) = Block(BlockType.OBJECT, embed = e)
        fun line(text: String, type: BlockType = BlockType.PARAGRAPH, checked: Boolean = false, indent: Int = 0) = Block(type, checked, if (text.isEmpty()) emptyList() else listOf(Run(text)), indent)
    }
}

/** The content of a note. Stored as JSON with a version so that later releases can still read it. */
@Serializable
data class RichDoc(
    @SerialName("v") val version: Int = 1,
    @SerialName("b") val blocks: List<Block> = emptyList(),
) {
    val plainText: String get() = blocks.joinToString("\n") { it.text }
    val isBlank: Boolean get() = blocks.all { it.text.isBlank() && it.type.hasText }
    /** Attachments that the text places somewhere. */
    val fileIds: List<String> get() = blocks.mapNotNull { it.embed?.file }
    val checkTotal: Int get() = blocks.count { it.type == BlockType.CHECK }
    val checkDone: Int get() = blocks.count { it.type == BlockType.CHECK && it.checked }

    operator fun plus(other: RichDoc): RichDoc = when {
        isBlank -> other
        other.isBlank -> this
        else -> RichDoc(blocks = blocks.dropLastWhile { it.text.isBlank() && it.type == BlockType.PARAGRAPH } + other.blocks)
    }

    /** Merges neighbouring runs with equal style and drops empty ones, so equal notes have equal JSON. */
    fun normalized(): RichDoc = copy(blocks = blocks.map { b ->
        if (b.type == BlockType.OBJECT) return@map if (b.embed == null) Block() else Block(BlockType.OBJECT, embed = b.embed.copy(table = b.embed.table?.normalized()))
        if (b.type == BlockType.DIVIDER) return@map Block(BlockType.DIVIDER)
        val out = ArrayList<Run>()
        for (r in b.runs) {
            if (r.text.isEmpty()) continue
            val last = out.lastOrNull()
            if (last != null && last.sameStyle(r)) out[out.size - 1] = last.copy(text = last.text + r.text) else out.add(r)
        }
        b.copy(runs = out, checked = b.checked && b.type == BlockType.CHECK, indent = b.indent.coerceIn(0, Block.MAX_INDENT), folded = b.folded && b.type.level > 0, embed = null)
    })

    /** The number shown in front of each numbered line; 0 for other lines. Every level counts for itself. */
    fun numbers(): IntArray = numbers(blocks.map { it.type to it.indent })

    /** Lines hidden because a heading above them is collapsed. */
    fun hidden(): Set<Int> {
        val out = HashSet<Int>(); var level = 0
        blocks.forEachIndexed { i, b ->
            val l = b.type.level
            if (level > 0 && (l == 0 || l > level)) { out.add(i); return@forEachIndexed }
            level = if (b.folded) l else 0
        }
        return out
    }

    fun toJson(): String = json.encodeToString(serializer(), normalized())

    companion object {
        /**
         * Longest text one note may hold. Android can only read about 2 MB per database row, and Khmer
         * needs three bytes per character, so this keeps the largest possible note readable.
         */
        const val MAX_CHARS = 100_000

        val EMPTY = RichDoc()

        fun numbers(lines: List<Pair<BlockType, Int>>): IntArray {
            val n = IntArray(Block.MAX_INDENT + 1)
            return IntArray(lines.size) { i ->
                val (t, level) = lines[i]
                if (!t.isList) { n.fill(0); return@IntArray 0 }
                n.fill(0, level + 1)
                if (t == BlockType.NUMBERED) ++n[level] else { n[level] = 0; 0 }
            }
        }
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
        if (text.length <= max || embed != null) return listOf(this)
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
