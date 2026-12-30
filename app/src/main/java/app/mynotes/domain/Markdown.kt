package app.mynotes.domain

/**
 * Converts between [RichDoc] and a small, predictable subset of Markdown. It is what Claude reads and
 * writes, and what a shared note looks like as text.
 *
 * Underline has no Markdown form, so `<u>…</u>` is used, which most Markdown apps also accept.
 */
object Markdown {
    private val check = Regex("""^\s*(?:[-*+]\s+)?\[([ xX])]\s?(.*)$""")
    private val bullet = Regex("""^\s*[-*+•▪◦]\s+(.*)$""")
    private val numbered = Regex("""^\s*\d{1,4}[.)]\s+(.*)$""")
    private val heading = Regex("""^#{1,6}\s+(.*?)(?:\s+#+)?$""")
    private val closing = Regex("""(^|\s)#+$""")
    private const val ESCAPABLE = "\\*_<[]#-+.)`"

    fun render(doc: RichDoc): String {
        val sb = StringBuilder()
        var n = 0
        doc.blocks.forEachIndexed { i, b ->
            if (i > 0) sb.append('\n')
            n = if (b.type == BlockType.NUMBERED) n + 1 else 0
            when (b.type) {
                BlockType.PARAGRAPH -> {}
                BlockType.HEADING -> sb.append("# ")
                BlockType.BULLET -> sb.append("- ")
                BlockType.NUMBERED -> sb.append(n).append(". ")
                BlockType.CHECK -> sb.append(if (b.checked) "- [x] " else "- [ ] ")
            }
            val line = StringBuilder()
            b.runs.forEach { renderRun(line, it) }
            // A plain line that merely looks like a list or heading must survive the round trip.
            if (b.type == BlockType.PARAGRAPH && looksStructured(line)) escapeFirst(line)
            if (b.type == BlockType.BULLET && line.startsWith("[")) line.insert(0, '\\')
            if (b.type == BlockType.HEADING && closing.containsMatchIn(line)) line.insert(line.length - 1, '\\')
            sb.append(line)
        }
        return sb.toString()
    }

    private fun looksStructured(s: CharSequence) =
        check.matches(s) || bullet.matches(s) || numbered.matches(s) || heading.matches(s)

    private fun escapeFirst(line: StringBuilder) {
        val lead = line.indexOfFirst { !it.isWhitespace() }
        if (lead < 0) return
        val at = if (line[lead].isDigit()) line.indexOfFirst { it == '.' || it == ')' } else lead
        if (line[at] in ESCAPABLE) line.insert(at, '\\')
    }

    private fun renderRun(sb: StringBuilder, r: Run) {
        // Markers must touch text, not spaces, or they would not be recognised again.
        val lead = r.text.takeWhile { it.isWhitespace() }
        val core = r.text.drop(lead.length).trimEnd()
        val tail = r.text.substring(lead.length + core.length)
        sb.append(lead)
        if (core.isNotEmpty()) {
            val m = (if (r.bold) "**" else "") + (if (r.italic) "*" else "")
            if (r.underline) sb.append("<u>")
            sb.append(m)
            for (c in core) { if (c == '\\' || c == '*' || c == '<') sb.append('\\'); sb.append(c) }
            sb.append(m.reversed())
            if (r.underline) sb.append("</u>")
        }
        sb.append(tail)
    }

    fun parse(text: String): RichDoc {
        if (text.isEmpty()) return RichDoc.EMPTY
        val lines = text.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        return RichDoc(blocks = lines.map { line ->
            check.matchEntire(line)?.let { return@map Block(BlockType.CHECK, it.groupValues[1].lowercase() == "x", inline(it.groupValues[2])) }
            bullet.matchEntire(line)?.let { return@map Block(BlockType.BULLET, runs = inline(it.groupValues[1])) }
            numbered.matchEntire(line)?.let { return@map Block(BlockType.NUMBERED, runs = inline(it.groupValues[1])) }
            heading.matchEntire(line)?.let { return@map Block(BlockType.HEADING, runs = inline(it.groupValues[1])) }
            Block(runs = inline(line))
        }).normalized()
    }

    private val shared = Regex("""^\s*([☐□▢◻☑☒✅✔✓])\s*(.*)$""")

    /**
     * Text shared from another notes app. Lists and tick boxes are recognised, but characters such as `*`
     * and `#` inside a line are kept, because nobody typed them as formatting.
     */
    fun parseShared(text: String): RichDoc = RichDoc(blocks = RichDoc.fromPlainText(text).blocks.map { b ->
        val t = b.text
        fun of(type: BlockType, s: String, c: Boolean = false) = Block(type, c, if (s.isEmpty()) emptyList() else listOf(Run(s)))
        shared.matchEntire(t)?.let { return@map of(BlockType.CHECK, it.groupValues[2], it.groupValues[1] !in "☐□▢◻") }
        check.matchEntire(t)?.let { return@map of(BlockType.CHECK, it.groupValues[2], it.groupValues[1].lowercase() == "x") }
        bullet.matchEntire(t)?.let { return@map of(BlockType.BULLET, it.groupValues[1]) }
        b
    })

    private fun inline(s: String): List<Run> {
        val out = ArrayList<Run>()
        val buf = StringBuilder()
        var b = false; var i = false; var u = false
        fun flush() { if (buf.isNotEmpty()) { out.add(Run(buf.toString(), b, i, u)); buf.clear() } }
        var p = 0
        while (p < s.length) {
            val c = s[p]
            when {
                c == '\\' && p + 1 < s.length && s[p + 1] in ESCAPABLE -> { buf.append(s[p + 1]); p += 2 }
                s.startsWith("**", p) && toggles(s, p, "**", b) -> { flush(); b = !b; p += 2 }
                c == '*' && toggles(s, p, "*", i) -> { flush(); i = !i; p += 1 }
                s.startsWith("<u>", p, true) && s.indexOf("</u>", p, true) > 0 -> { flush(); u = true; p += 3 }
                u && s.startsWith("</u>", p, true) -> { flush(); u = false; p += 4 }
                else -> { buf.append(c); p++ }
            }
        }
        flush()
        return out
    }

    /** An opening marker counts only if it touches text and is closed later, so "2 * 3" stays as typed. */
    private fun toggles(s: String, p: Int, marker: String, open: Boolean): Boolean {
        if (open) return true
        val next = s.getOrNull(p + marker.length) ?: return false
        if (next.isWhitespace()) return false
        var q = p + marker.length
        while (true) {
            q = s.indexOf(marker, q)
            if (q < 0) return false
            if (s[q - 1] != '\\' && !s[q - 1].isWhitespace()) return true
            q += marker.length
        }
    }
}
