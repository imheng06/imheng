package app.mynotes.domain

/** Hashtags inside a note, such as #Marketing or #ទីផ្សារ. */
object Tags {
    // Khmer vowel signs are marks (\p{M}), not letters.
    private val tag = Regex("""(?<![\p{L}\p{N}\p{M}_/#&])#([\p{L}\p{N}_](?:[\p{L}\p{N}\p{M}_\u200B-]*[\p{L}\p{N}\p{M}_])?)""")

    /** Where tags are in [line]. A number alone, as in "#1", is not a tag. */
    fun ranges(line: CharSequence): List<IntRange> = if ('#' !in line) emptyList() else
        tag.findAll(line).filter { m -> m.groupValues[1].any { it.isLetter() } }.map { it.range }.toList()

    fun key(name: String) = SearchText.normalize(name.removePrefix("#"))

    /** All different tags in the order they appear, without the #. */
    fun of(title: String, doc: RichDoc): List<String> {
        val out = LinkedHashMap<String, String>()
        fun scan(s: String) = ranges(s).forEach { r -> val n = s.substring(r).drop(1).replace("\u200B", ""); out.putIfAbsent(key(n), n) }
        scan(title)
        doc.blocks.forEach { b -> if (b.type != BlockType.MONO) b.text.split('\n', '\t').forEach(::scan) }
        return out.values.toList()
    }

    fun join(tags: List<String>) = tags.joinToString(" ")
    fun split(s: String) = if (s.isEmpty()) emptyList() else s.split(' ')

    /** Replaces the tag everywhere in the note, or removes it if [to] is null. */
    fun rename(text: String, from: String, to: String?): String {
        val sb = StringBuilder(text)
        for (r in ranges(text).asReversed()) if (key(text.substring(r)) == key(from)) sb.replace(r.first, r.last + 1, if (to == null) "" else "#$to")
        return sb.toString()
    }

    fun rename(doc: RichDoc, from: String, to: String?): RichDoc = doc.copy(blocks = doc.blocks.map { b ->
        when {
            b.embed?.table != null -> b.copy(embed = b.embed.copy(table = b.embed.table.copy(rows = b.embed.table.rows.map { r -> r.map { rename(it, from, to) } })))
            b.embed != null || b.type == BlockType.MONO -> b
            else -> renameIn(b, from, to)
        }
    })

    /** A tag may be split over differently formatted runs, so positions are worked out on the whole line. */
    private fun renameIn(b: Block, from: String, to: String?): Block {
        val line = b.text
        val hits = ranges(line).filter { key(line.substring(it)) == key(from) }
        if (hits.isEmpty()) return b
        val out = ArrayList<Run>(); var at = 0
        for (r in b.runs) {
            val sb = StringBuilder()
            r.text.forEachIndexed { i, c -> val p = at + i; val h = hits.firstOrNull { p in it }; if (h == null) sb.append(c) else if (p == h.first && to != null) sb.append('#').append(to) }
            at += r.text.length
            out.add(r.copy(text = sb.toString()))
        }
        return b.copy(runs = out)
    }

    /** Makes typed text usable as a tag: one word. Null if nothing is left. */
    fun clean(s: String): String? = s.trim().trimStart('#').replace(Regex("""\s+"""), "-").filter { it.isLetterOrDigit() || it == '_' || it == '-' || Character.getType(it).toByte() in MARKS }.trim('-').take(50).takeIf { n -> n.any { it.isLetter() } }
    private val MARKS = setOf(Character.NON_SPACING_MARK, Character.COMBINING_SPACING_MARK, Character.ENCLOSING_MARK)
}
