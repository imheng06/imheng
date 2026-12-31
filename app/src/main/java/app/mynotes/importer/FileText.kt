package app.mynotes.importer

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipInputStream

/** The words of a Word, PowerPoint, Excel, OpenDocument or plain text file, so that search can find them. */
object FileText {
    /** Longest text kept for one file. Android reads at most 2 MB per database row, and Khmer needs three bytes per letter. */
    const val MAX = 150_000
    private const val MAX_XML = 40 shl 20
    private val PLAIN = setOf("txt", "md", "markdown", "csv", "tsv", "json", "xml", "html", "htm", "log", "rtf", "srt", "vtt", "ics", "vcf", "yaml", "yml")
    private val PACKED = setOf("docx", "pptx", "xlsx", "odt", "odp", "ods")

    private fun ext(name: String) = name.substringAfterLast('.', "").lowercase()
    fun readable(name: String, mime: String) = ext(name).let { it in PLAIN || it in PACKED } || mime.startsWith("text/")

    /** Throws [IOException] if the file is not what its name says. */
    fun read(input: InputStream, name: String, mime: String): String {
        val e = ext(name)
        val s = try { if (e in PACKED) packed(input) else plain(input, e, mime) } catch (x: org.xmlpull.v1.XmlPullParserException) { throw IOException(x) } catch (x: IllegalArgumentException) { throw IOException(x) }
        return s.replace(Regex("[ \\t\\u00A0]+"), " ").replace(Regex(" ?\\n[ \\n]*"), "\n").trim().take(MAX)
    }

    private fun plain(i: InputStream, ext: String, mime: String): String {
        val b = i.readNBytes(4 shl 20)
        // A real text file has no zero bytes, except in UTF-16, which begins with a mark.
        val s = when {
            b.size >= 2 && b[0] == 0xFF.toByte() && b[1] == 0xFE.toByte() -> String(b, Charsets.UTF_16LE)
            b.size >= 2 && b[0] == 0xFE.toByte() && b[1] == 0xFF.toByte() -> String(b, Charsets.UTF_16BE)
            b.take(4000).any { it == 0.toByte() } -> throw IOException("Not a text file")
            else -> b.decodeToString()
        }.removePrefix("\uFEFF")
        return when {
            ext == "rtf" -> s.replace(Regex("\\{\\\\\\*[^{}]*\\}"), "").replace(Regex("\\\\par[d]?\\b"), "\n").replace(Regex("\\\\u(-?\\d+)\\??")) { ((it.groupValues[1].toInt() + 65536) % 65536).toChar().toString() }.replace(Regex("\\\\[a-z]+-?\\d* ?|\\\\'[0-9a-f]{2}|[{}]"), "")
            ext == "html" || ext == "htm" || ext == "xml" || mime == "text/html" -> s.replace(Regex("(?is)<(script|style)\\b.*?</\\1>"), " ").replace(Regex("(?i)</?(p|div|br|li|tr|h\\d)\\b[^>]*>"), "\n").replace(Regex("<[^>]*>"), " ").replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")
            else -> s
        }
    }

    private fun number(n: String) = n.filter { it.isDigit() }.toIntOrNull() ?: 0

    private fun packed(input: InputStream): String {
        // The parts of the file come in any order, so they are put in order afterwards.
        val parts = ArrayList<Triple<Int, Int, String>>()
        var shared: List<String>? = null; val sheets = ArrayList<Pair<Int, ByteArray>>()
        var left = MAX_XML
        ZipInputStream(input.buffered()).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break; val n = e.name
                val rank = when {
                    n == "word/document.xml" || n == "content.xml" || n.startsWith("ppt/slides/slide") -> 0
                    n.startsWith("word/header") || n.startsWith("word/foot") || n.startsWith("word/endnotes") || n.startsWith("word/comments") || n.startsWith("ppt/notesSlides/notesSlide") -> 1
                    n == "xl/sharedStrings.xml" || n.startsWith("xl/worksheets/sheet") -> 2
                    else -> continue
                }
                if (!n.endsWith(".xml")) continue
                val b = zip.readNBytes(left + 1); left -= b.size; if (left < 0) throw IOException("Document too large")
                when { n == "xl/sharedStrings.xml" -> shared = strings(b); rank == 2 -> sheets.add(number(n) to b); else -> parts.add(Triple(rank, number(n), words(b))) }
            }
        }
        if (parts.isEmpty() && sheets.isEmpty()) throw IOException("Not a document")
        return (parts.sortedWith(compareBy({ it.first }, { it.second })).map { it.third } + sheets.sortedBy { it.first }.map { cells(it.second, shared.orEmpty()) }).joinToString("\n")
    }

    private fun parser(b: ByteArray): XmlPullParser = Xml.newPullParser().apply { setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false); setInput(ByteArrayInputStream(b), null) }

    /** Word and PowerPoint keep letters in `t`; in OpenDocument they stand directly in paragraphs. */
    private fun words(b: ByteArray): String {
        val p = parser(b); val sb = StringBuilder(); var open = false; var depth = 0
        while (sb.length < MAX) when (p.next()) {
            XmlPullParser.END_DOCUMENT -> break
            XmlPullParser.START_TAG -> when (p.name) { "w:t", "a:t" -> open = true; "text:p", "text:h" -> depth++; "w:tab", "text:tab", "text:s" -> sb.append(' '); "w:br", "a:br", "text:line-break" -> sb.append('\n') }
            XmlPullParser.END_TAG -> when (p.name) { "w:t", "a:t" -> open = false; "text:p", "text:h" -> { depth--; sb.append('\n') }; "w:p", "a:p" -> sb.append('\n') }
            XmlPullParser.TEXT -> if (open || depth > 0) sb.append(p.text)
        }
        return sb.toString()
    }

    private fun strings(b: ByteArray): List<String> {
        val p = parser(b); val out = ArrayList<String>(); val sb = StringBuilder(); var open = false
        while (true) when (p.next()) {
            XmlPullParser.END_DOCUMENT -> return out
            XmlPullParser.START_TAG -> when (p.name) { "si" -> sb.clear(); "t" -> open = true }
            XmlPullParser.END_TAG -> when (p.name) { "t" -> open = false; "si" -> out.add(sb.toString()) }
            XmlPullParser.TEXT -> if (open) sb.append(p.text)
        }
    }

    private fun cells(b: ByteArray, shared: List<String>): String {
        val p = parser(b); val sb = StringBuilder(); var type = ""; var open = false; val v = StringBuilder()
        while (sb.length < MAX) when (p.next()) {
            XmlPullParser.END_DOCUMENT -> break
            XmlPullParser.START_TAG -> when (p.name) { "c" -> { type = p.getAttributeValue(null, "t").orEmpty(); v.clear() }; "v", "t" -> open = true }
            XmlPullParser.END_TAG -> when (p.name) { "v", "t" -> open = false; "c" -> if (v.isNotEmpty()) sb.append(if (type == "s") shared.getOrElse(v.toString().trim().toIntOrNull() ?: -1) { "" } else v).append(' '); "row" -> sb.append('\n') }
            XmlPullParser.TEXT -> if (open) v.append(p.text)
        }
        return sb.toString()
    }
}
