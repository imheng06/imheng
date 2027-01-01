package app.mynotes.domain

/** A note as plain text or HTML, for other apps, printing and the clipboard. */
object Export {
    /** [file] gives the text for an attachment, for example its name. */
    fun text(title: String, doc: RichDoc, file: (Embed) -> String = { "[${it.name}]" }): String {
        val sb = StringBuilder(title.trim()); val num = doc.numbers(); val maths = NoteMath.solve(doc.blocks.map { if (it.type.hasText) it.text else "" })
        doc.blocks.forEachIndexed { i, b ->
            if (sb.isNotEmpty()) sb.append(if (i == 0) "\n\n" else "\n")
            sb.append("    ".repeat(b.indent))
            sb.append(when (b.type) { BlockType.BULLET -> "• "; BlockType.DASH -> "– "; BlockType.NUMBERED -> "${num[i]}. "; BlockType.CHECK -> if (b.checked) "☑ " else "☐ "; BlockType.QUOTE -> "> "; BlockType.DIVIDER -> "――――――――――"; else -> "" })
            sb.append(if (b.embed?.file != null) file(b.embed) else b.text)
            (maths[i] as? MathLine.Result)?.let { sb.append(' ').append(it.value) }
        }
        return sb.toString()
    }

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
    val highlights = listOf("", "#FFE48A", "#FFC4D6", "#BFE3FF", "#C6EFC2", "#DDD0FF")

    val colors = listOf("", "#C5322B", "#B85C00", "#1F7A3D", "#1F62C2", "#7A3FB8", "#6B7671")

    fun runs(b: Block): String = b.runs.joinToString("") { r ->
        var t = esc(r.text)
        if (r.bold) t = "<b>$t</b>"; if (r.italic) t = "<i>$t</i>"; if (r.underline) t = "<u>$t</u>"; if (r.strike) t = "<s>$t</s>"
        if (r.color > 0) t = "<span style=\"color:${colors[r.color.coerceIn(0, 6)]}\">$t</span>"
        if (r.highlight > 0) t = "<span style=\"background-color:${highlights[r.highlight.coerceIn(0, 5)]}\">$t</span>"
        if (r.link != null && !r.link.startsWith("note:")) t = "<a href=\"${esc(r.link)}\">$t</a>"
        t
    }

    /** [file] returns HTML for an attachment, [graph] for a graph. */
    fun html(title: String, doc: RichDoc, page: Boolean = true, graph: (List<String>) -> String = { it.joinToString("<br>") { e -> esc(e) } }, file: (Embed) -> String = { "<p>[${esc(it.name)}]</p>" }): String {
        val sb = StringBuilder(); val num = doc.numbers(); val maths = NoteMath.solve(doc.blocks.map { if (it.type.hasText) it.text else "" })
        if (page) sb.append("<!DOCTYPE html><html><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width\"><title>${esc(title)}</title><style>$CSS</style></head><body>")
        if (title.isNotBlank()) sb.append("<h1>${esc(title)}</h1>")
        doc.blocks.forEachIndexed { i, b ->
            val body = runs(b) + ((maths[i] as? MathLine.Result)?.let { " <b class=\"m\">${esc(it.value)}</b>" } ?: "")
            val style = listOfNotNull(if (b.indent > 0) "margin-left:${b.indent * 1.6}em" else null, when (b.align) { Align.START -> null; Align.CENTER -> "text-align:center"; Align.END -> "text-align:right" }).joinToString(";").let { if (it.isEmpty()) "" else " style=\"$it\"" }
            fun item(mark: String, c: String = "") = "<div class=\"li$c\"$style><span class=\"k\">$mark</span><span>$body</span></div>"
            sb.append(when (b.type) {
                BlockType.TITLE -> "<h2$style>$body</h2>"; BlockType.HEADING -> "<h3$style>$body</h3>"; BlockType.SUBHEADING -> "<h4$style>$body</h4>"
                BlockType.MONO -> "<pre$style>${esc(b.text)}</pre>"; BlockType.QUOTE -> "<blockquote$style>$body</blockquote>"; BlockType.DIVIDER -> "<hr>"
                BlockType.BULLET -> item("•"); BlockType.DASH -> item("–"); BlockType.NUMBERED -> item("${num[i]}."); BlockType.CHECK -> item(if (b.checked) "☑" else "☐", if (b.checked) " d" else "")
                BlockType.PARAGRAPH -> "<p$style>${body.ifEmpty { "&nbsp;" }}</p>"
                BlockType.OBJECT -> b.embed!!.let { e -> when {
                    e.table != null -> e.table.rows.joinToString("", "<table>", "</table>") { r -> r.joinToString("", "<tr>", "</tr>") { "<td>${esc(it).replace("\n", "<br>")}</td>" } }
                    e.graph != null -> graph(e.graph); e.url?.startsWith("note:") == true -> "<p>${esc(e.name)}</p>"; e.url != null -> "<p><a href=\"${esc(e.url)}\">${esc(e.name.ifBlank { e.url })}</a></p>"; else -> file(e)
                } }
            }).append('\n')
        }
        if (page) sb.append("</body></html>")
        return sb.toString()
    }

    private const val CSS = "body{font-family:'Kantumruy Pro','Noto Sans Khmer',sans-serif;line-height:1.6;color:#1b211e;max-width:46em;margin:1.5em auto;padding:0 1em}h1{font-size:1.7em}h2{font-size:1.4em}h3{font-size:1.2em}h4{font-size:1.05em}p{margin:.25em 0}pre{font-family:monospace;margin:0;background:#f2f4f3;padding:.1em .6em;white-space:pre-wrap}blockquote{margin:.3em 0;border-left:3px solid #1f6f5c;padding-left:.8em;color:#4a5550}.li{display:flex;gap:.6em;margin:.15em 0}.k{min-width:1.2em;color:#1f6f5c}.d{color:#6b7671;text-decoration:line-through}table{border-collapse:collapse;margin:.6em 0}td{border:1px solid #c3cbc7;padding:.35em .6em;vertical-align:top}img{max-width:100%;height:auto;margin:.4em 0}.m{color:#1f6f5c}hr{border:0;border-top:1px solid #c3cbc7;margin:1em 0}"
}
