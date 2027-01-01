package app.mynotes.importer

import android.util.Xml
import app.mynotes.domain.Block
import app.mynotes.domain.BlockType
import app.mynotes.domain.RichDoc
import app.mynotes.domain.Run
import org.xmlpull.v1.XmlPullParser
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipInputStream

/** Reads text, basic formatting and pictures from a Word file. Tables become plain lines. */
object DocxReader {
    private const val MAX_XML = 64L shl 20

    fun read(input: InputStream, onImage: (name: String, data: InputStream) -> Unit): RichDoc {
        var doc: RichDoc? = null
        ZipInputStream(input.buffered()).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                val body = object : FilterInputStream(zip) { override fun close() {} }
                when {
                    e.name == "word/document.xml" -> doc = parse(limited(body))
                    e.name.startsWith("word/media/") && !e.isDirectory -> onImage(e.name.substringAfterLast('/'), body)
                }
            }
        }
        return doc ?: throw IOException("Not a Word document")
    }

    private fun limited(i: InputStream) = object : FilterInputStream(i) {
        var left = MAX_XML
        override fun read(b: ByteArray, o: Int, l: Int): Int = super.read(b, o, l).also { left -= it; if (left < 0) throw IOException("Document too large") }
    }

    private fun parse(xml: InputStream): RichDoc {
        val p = Xml.newPullParser().apply { setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false); setInput(xml, null) }
        val blocks = ArrayList<Block>()
        var runs = ArrayList<Run>()
        var type = BlockType.PARAGRAPH
        var inRun = false; var b = false; var i = false; var u = false
        fun on(): Boolean = p.getAttributeValue(null, "w:val").let { it == null || it !in setOf("0", "false", "none") }
        fun add(s: String) { if (s.isNotEmpty()) runs.add(Run(s, b, i, u)) }
        fun endBlock() { blocks.add(Block(type, runs = runs)); runs = ArrayList() }
        while (true) {
            when (p.next()) {
                XmlPullParser.END_DOCUMENT -> return RichDoc(blocks = blocks).normalized()
                XmlPullParser.START_TAG -> when (p.name) {
                    "w:p" -> { type = BlockType.PARAGRAPH; runs = ArrayList() }
                    "w:numPr" -> type = BlockType.BULLET
                    "w:pStyle" -> if (p.getAttributeValue(null, "w:val").orEmpty().startsWith("Heading")) type = BlockType.HEADING
                    "w:r" -> { inRun = true; b = false; i = false; u = false }
                    "w:b" -> if (inRun) b = on()
                    "w:i" -> if (inRun) i = on()
                    "w:u" -> if (inRun) u = on()
                    "w:t" -> add(p.nextText().replace('\n', ' '))
                    "w:tab" -> if (inRun) add("\t")
                    "w:br", "w:cr" -> if (inRun) endBlock()
                }
                XmlPullParser.END_TAG -> when (p.name) { "w:r" -> inRun = false; "w:p" -> endBlock() }
            }
        }
    }
}
