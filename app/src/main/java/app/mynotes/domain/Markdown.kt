package app.mynotes.domain

/**
 * Converts between [RichDoc] and a small, predictable subset of Markdown. It is what Claude reads and
 * writes, and what a shared note looks like as text.
 *
 * What Markdown has no form for is written as `<u>…</u>`, `<c1>coloured</c1>` (1 to 6), `==highlight==` and `<center>…</center>`. Attachments appear
 * as `![name](mynotes:file:id)`, so that they survive when Claude rewrites a note.
 */
object Markdown {
    private val check = Regex("""^(\s*)(?:[-*+]\s+)?\[([ xX])](?!\()\s?(.*)$""")
    private val bullet = Regex("""^(\s*)([-*+•▪◦–])\s+(.*)$""")
    private val numbered = Regex("""^(\s*)\d{1,4}[.)]\s+(.*)$""")
    private val heading = Regex("""^(#{1,6})\s+(.*?)(?:\s+#+)?$""")
    private val quote = Regex("""^>\s?(.*)$""")
    private val divider = Regex("""^\s*(?:-{3,}|\*{3,}|_{3,})\s*$""")
    private val embed = Regex("""^!\[((?:[^\]\\]|\\.)*)]\((\S+?)( "small")?\)$""")
    private val aligned = Regex("""^<(center|right)>(.*)</\1>$""")
    private val rule = Regex("""^\s*\|?\s*:?-+:?\s*(\|\s*:?-+:?\s*)*\|?\s*$""")
    private val closing = Regex("""(^|\s)#+$""")
    private const val ESCAPABLE = "\\*_<[]#-+.)`>=~|!&{"
    private const val FENCE = "```"
    private const val FILE = "mynotes:file:"
    private const val GRAPH = "mynotes:graph"
    private const val INDENT = "&emsp;"

    fun render(doc: RichDoc): String {
        val sb = StringBuilder()
        val num = doc.numbers()
        doc.blocks.forEachIndexed { i, b ->
            if (i > 0) sb.append('\n')
            val mono = b.type == BlockType.MONO
            if (mono && doc.blocks.getOrNull(i - 1)?.type != BlockType.MONO) sb.append(FENCE).append('\n')
            when {
                mono -> sb.append(b.text)
                b.type == BlockType.DIVIDER -> sb.append("---")
                b.embed != null -> embed(sb, b.embed)
                else -> line(sb, b, num[i])
            }
            if (mono && doc.blocks.getOrNull(i + 1)?.type != BlockType.MONO) sb.append('\n').append(FENCE)
        }
        return sb.toString()
    }

    private fun embed(sb: StringBuilder, e: Embed) {
        fun name(s: String) = s.replace("\\", "\\\\").replace("]", "\\]").replace('\n', ' ')
        val small = if (e.small) " \"small\"" else ""
        when {
            e.file != null -> sb.append("![${name(e.name)}]($FILE${e.file}$small)")
            e.graph != null -> sb.append("![${name(e.graph.joinToString("; "))}]($GRAPH$small)")
            e.url != null -> sb.append("![${name(e.name)}](${e.url.replace(" ", "%20").replace(")", "%29")}$small)")
            e.table != null -> e.table.normalized().rows.forEachIndexed { i, r ->
                if (i > 0) sb.append('\n')
                sb.append(r.joinToString(" | ", "| ", " |") { it.replace("\\", "\\\\").replace("|", "\\|").replace("\n", "<br>") })
                if (i == 0) sb.append('\n').append(r.joinToString(" | ", "| ", " |") { "---" })
            }
        }
    }

    private fun line(sb: StringBuilder, b: Block, number: Int) {
        val line = StringBuilder()
        b.runs.forEach { renderRun(line, it) }
        // A plain line that merely looks like a list or heading must survive the round trip.
        if (b.type == BlockType.PARAGRAPH && b.align == Align.START && looksStructured(line)) escapeFirst(line)
        if ((b.type == BlockType.BULLET || b.type == BlockType.DASH) && check.matches(line)) line.insert(0, '\\')
        if (b.type.level > 0 && closing.containsMatchIn(line)) line.insert(line.length - 1, '\\')
        sb.append(if (b.type.isList) "\t".repeat(b.indent) else INDENT.repeat(b.indent))
        sb.append(when (b.type) {
            BlockType.TITLE -> "# "; BlockType.HEADING -> "## "; BlockType.SUBHEADING -> "### "; BlockType.QUOTE -> "> "
            BlockType.BULLET -> "- "; BlockType.DASH -> "– "; BlockType.NUMBERED -> "$number. "; BlockType.CHECK -> if (b.checked) "- [x] " else "- [ ] "
            else -> ""
        })
        val tag = when (b.align) { Align.START -> null; Align.CENTER -> "center"; Align.END -> "right" }
        if (tag != null) sb.append("<$tag>").append(line).append("</$tag>") else sb.append(line)
    }

    private fun looksStructured(s: CharSequence) = check.matches(s) || bullet.matches(s) || numbered.matches(s) || heading.matches(s) || quote.matches(s) || divider.matches(s) || embed.matches(s) || s.startsWith(FENCE) || s.trimStart().startsWith("|")

    private fun escapeFirst(line: StringBuilder) {
        val lead = line.indexOfFirst { !it.isWhitespace() }
        if (lead < 0) return
        val at = if (line[lead].isDigit()) line.indexOfFirst { it == '.' || it == ')' } else lead
        if (line[at] in ESCAPABLE) line.insert(at, '\\') else line.insert(at, "\u200B")
    }

    private fun renderRun(sb: StringBuilder, r: Run) {
        // Markers must touch text, not spaces, or they would not be recognised again.
        val lead = r.text.takeWhile { it.isWhitespace() }
        val core = r.text.drop(lead.length).trimEnd()
        val tail = r.text.substring(lead.length + core.length)
        sb.append(lead)
        if (core.isNotEmpty()) {
            val m = (if (r.strike) "~~" else "") + (if (r.highlight > 0) "==" else "") + (if (r.bold) "**" else "") + (if (r.italic) "*" else "")
            if (r.color > 0) sb.append("<c${r.color}>")
            if (r.underline) sb.append("<u>")
            sb.append(m)
            // The colour of a highlight is written only if it is not the first one.
            if (r.highlight > 1) sb.append("{${r.highlight}}")
            if (r.link != null) sb.append('[')
            core.forEachIndexed { i, c ->
                if (c in "\\*<" || (c == '=' || c == '~') && (core.getOrNull(i + 1) == c || core.getOrNull(i - 1) == c || i == 0 || i == core.length - 1) || c == '[' && "](" in core || c == ']' && r.link != null || c == '&' && core.startsWith(INDENT, i) || c == '{' && i == 0 && r.highlight > 0) sb.append('\\')
                sb.append(c)
            }
            if (r.link != null) sb.append("](").append(r.link.replace(" ", "%20").replace(")", "%29")).append(')')
            sb.append(m.reversed())
            if (r.underline) sb.append("</u>")
            if (r.color > 0) sb.append("</c${r.color}>")
        }
        sb.append(tail)
    }

    fun parse(text: String): RichDoc {
        if (text.isEmpty()) return RichDoc.EMPTY
        val lines = text.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        val levels = Levels(lines)
        val out = ArrayList<Block>()
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            if (line.startsWith(FENCE)) {
                val end = (i + 1 until lines.size).firstOrNull { lines[it].trimEnd() == FENCE }
                if (end != null) { for (k in i + 1 until end) out.add(Block.line(lines[k], BlockType.MONO)); i = end + 1; continue }
            }
            if (line.trimStart().startsWith("|") && i + 1 < lines.size && '-' in lines[i + 1] && rule.matches(lines[i + 1])) {
                val rows = arrayListOf(cells(line)); i += 2
                while (i < lines.size && lines[i].trimStart().startsWith("|") && lines.getOrNull(i + 1)?.let { it.trimStart().startsWith("|") && '-' in it && rule.matches(it) } != true) rows.add(cells(lines[i++]))
                out.add(Block.of(Embed(table = Table(rows).normalized()))); continue
            }
            out.add(block(line, levels)); i++
        }
        return RichDoc(blocks = out).normalized()
    }

    private fun cells(line: String): List<String> {
        val out = ArrayList<String>(); val b = StringBuilder(); val s = line.trim().removePrefix("|")
        var p = 0
        while (p < s.length) { when { s[p] == '\\' && p + 1 < s.length && s[p + 1] in "|\\" -> { b.append(s[p + 1]); p++ }; s[p] == '|' -> { out.add(b.toString()); b.clear() }; else -> b.append(s[p]) }; p++ }
        if (b.isNotBlank()) out.add(b.toString())
        return out.map { it.trim().replace("<br>", "\n") }
    }

    /** Works out how deep a list item is. Tabs count one each; for spaces the smallest step in the text counts. */
    private class Levels(lines: List<String>) {
        private val step = lines.asSequence().filter { bullet.matches(it) || numbered.matches(it) || check.matches(it) }.map { l -> l.takeWhile { it == ' ' }.length }.filter { it > 1 }.minOrNull() ?: 2
        fun of(lead: String) = lead.count { it == '\t' } + lead.count { it == ' ' } / step
    }

    private fun block(line: String, levels: Levels): Block {
        embed.matchEntire(line)?.let { m ->
            val name = m.groupValues[1].replace(Regex("""\\(.)"""), "$1"); val to = m.groupValues[2]; val small = m.groupValues[3].isNotEmpty()
            return Block.of(when { to.startsWith(FILE) -> Embed(file = to.removePrefix(FILE), name = name, small = small); to == GRAPH -> Embed(graph = name.split(';').map { it.trim() }.filter { it.isNotEmpty() }, small = small); else -> Embed(url = to, name = name, small = small) })
        }
        if (divider.matches(line)) return Block(BlockType.DIVIDER)
        check.matchEntire(line)?.let { return of(BlockType.CHECK, it.groupValues[3], levels.of(it.groupValues[1]), it.groupValues[2].lowercase() == "x") }
        bullet.matchEntire(line)?.let { return of(if (it.groupValues[2] == "–") BlockType.DASH else BlockType.BULLET, it.groupValues[3], levels.of(it.groupValues[1])) }
        numbered.matchEntire(line)?.let { return of(BlockType.NUMBERED, it.groupValues[2], levels.of(it.groupValues[1])) }
        var rest = line; var n = 0
        while (rest.startsWith(INDENT)) { rest = rest.removePrefix(INDENT); n++ }
        heading.matchEntire(rest)?.let { return of(when (it.groupValues[1].length) { 1 -> BlockType.TITLE; 2 -> BlockType.HEADING; else -> BlockType.SUBHEADING }, it.groupValues[2], n) }
        quote.matchEntire(rest)?.let { return of(BlockType.QUOTE, it.groupValues[1], n) }
        return of(BlockType.PARAGRAPH, rest, n)
    }

    private fun of(t: BlockType, s: String, indent: Int, checked: Boolean = false): Block {
        val m = aligned.matchEntire(s)
        return Block(t, checked, inline(m?.groupValues?.get(2) ?: s), indent, when (m?.groupValues?.get(1)) { "center" -> Align.CENTER; "right" -> Align.END; else -> Align.START })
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
        check.matchEntire(t)?.let { return@map of(BlockType.CHECK, it.groupValues[3], it.groupValues[2].lowercase() == "x") }
        bullet.matchEntire(t)?.let { return@map of(BlockType.BULLET, it.groupValues[3]) }
        b
    })

    private val link = Regex("""\[((?:[^\]\\]|\\.)+)]\(([^\s)]+)\)""")

    private fun inline(s: String, base: Run = Run("")): List<Run> {
        val out = ArrayList<Run>()
        val buf = StringBuilder()
        var r = base
        fun flush() { if (buf.isNotEmpty()) { out.add(r.copy(text = buf.toString())); buf.clear() } }
        var p = 0
        while (p < s.length) {
            val c = s[p]
            when {
                c == '\\' && p + 1 < s.length && s[p + 1] in ESCAPABLE -> { buf.append(s[p + 1]); p += 2 }
                s.startsWith("**", p) && toggles(s, p, "**", r.bold) -> { flush(); r = r.copy(bold = !r.bold); p += 2 }
                c == '*' && toggles(s, p, "*", r.italic) -> { flush(); r = r.copy(italic = !r.italic); p += 1 }
                s.startsWith("~~", p) && toggles(s, p, "~~", r.strike) -> { flush(); r = r.copy(strike = !r.strike); p += 2 }
                s.startsWith("==", p) && toggles(s, p, "==", r.highlight > 0) -> {
                    flush(); p += 2
                    r = if (r.highlight > 0) r.copy(highlight = 0) else {
                        // The colour follows any markers opened in between, for example ==**{2}text**==.
                        val m = Regex("""^[*]*\{([2-5])\}""").find(s.substring(p)); r.copy(highlight = m?.groupValues?.get(1)?.toInt() ?: 1)
                    }
                }
                c == '{' && r.highlight > 1 && buf.isEmpty() && s.startsWith("{${r.highlight}}", p) && s.substring(0, p).trimEnd('*').endsWith("==") -> p += 3
                c == '<' && r.color == 0 && p + 3 < s.length && s[p + 1] == 'c' && s[p + 2] in '1'..'6' && s[p + 3] == '>' && s.indexOf("</c${s[p + 2]}>", p) > 0 -> { flush(); r = r.copy(color = s[p + 2] - '0'); p += 4 }
                r.color > 0 && s.startsWith("</c${r.color}>", p) -> { flush(); r = r.copy(color = 0); p += 5 }
                s.startsWith("<u>", p, true) && s.indexOf("</u>", p, true) > 0 -> { flush(); r = r.copy(underline = true); p += 3 }
                r.underline && s.startsWith("</u>", p, true) -> { flush(); r = r.copy(underline = false); p += 4 }
                c == '[' && r.link == null && link.matchAt(s, p) != null -> { flush(); val m = link.matchAt(s, p)!!; out.addAll(inline(m.groupValues[1], r.copy(link = m.groupValues[2]))); p = m.range.last + 1 }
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
            var esc = 0
            while (q - 1 - esc >= 0 && s[q - 1 - esc] == '\\') esc++
            if (esc % 2 == 0 && !s[q - 1].isWhitespace()) return true
            q++
        }
    }
}
