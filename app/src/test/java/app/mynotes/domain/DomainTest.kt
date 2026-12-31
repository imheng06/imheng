package app.mynotes.domain

import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class DomainTest {
    private fun p(t: BlockType, vararg r: Run, c: Boolean = false) = Block(t, c, r.toList())

    @Test fun jsonRoundTripKeepsEverything() {
        val d = RichDoc(blocks = listOf(
            p(BlockType.HEADING, Run("Exam")), p(BlockType.PARAGRAPH, Run("a "), Run("b", bold = true), Run("c", italic = true, underline = true)),
            p(BlockType.CHECK, Run("ធ្វើកិច្ចការ"), c = true), p(BlockType.NUMBERED, Run("one")), p(BlockType.PARAGRAPH)))
        assertEquals(d, RichDoc.fromJson(d.toJson()))
        assertEquals(1, d.checkDone)
    }

    @Test fun unknownFieldsFromNewerVersionsAreIgnored() {
        assertEquals("hi", RichDoc.fromJson("""{"v":2,"new":1,"b":[{"t":"p","z":3,"s":[{"x":"hi","q":1}]}]}""").plainText)
        assertEquals(BlockType.PARAGRAPH, RichDoc.fromJson("""{"b":[{"t":"future","s":[{"x":"hi"}]}]}""").blocks[0].type)
    }

    @Test fun markdownParsesCommonForms() {
        val d = Markdown.parse("# Title\n- a\n* b\n1. c\n2) d\n- [ ] e\n- [x] f\n[x] g\nplain **bold** *it* <u>un</u>")
        assertEquals(listOf("h", "ul", "ul", "ol", "ol", "cb", "cb", "cb", "p"), d.blocks.map {
            mapOf(BlockType.TITLE to "h", BlockType.BULLET to "ul", BlockType.NUMBERED to "ol", BlockType.CHECK to "cb", BlockType.PARAGRAPH to "p")[it.type] })
        assertEquals("plain bold it un", d.blocks.last().text)
        assertTrue(d.blocks.last().runs.any { it.bold && it.text == "bold" })
    }

    @Test fun arithmeticIsNotFormatting() = assertEquals("2 * 3 * 4 and 5*6", Markdown.parse("2 * 3 * 4 and 5*6").plainText)

    @Test fun markdownRoundTripRandom() {
        val rnd = Random(7)
        val words = listOf("alpha", "ខ្មែរ", "a*b", "1. x", "- y", "<u>", "\\", "# h", "[x] k", "2)", "50%", "🙂", "-", "**", "C#", "x ##", "#")
        repeat(3000) {
            val d = RichDoc(blocks = List(rnd.nextInt(1, 5)) {
                val t = BlockType.entries.filter { it.hasText && it != BlockType.MONO }.random(rnd)
                Block(t, t == BlockType.CHECK && rnd.nextBoolean(), List(rnd.nextInt(0, 3)) { Run(words.random(rnd)) })
            }).normalized()
            if (d.blocks.size == 1 && d.plainText.isEmpty()) return@repeat
            val md = Markdown.render(d)
            assertEquals("via: $md", d.plainText, Markdown.parse(md).plainText)
            assertEquals("via: $md", d.blocks.filter { it.text.isNotEmpty() }.map { it.type }, Markdown.parse(md).blocks.filter { it.text.isNotEmpty() }.map { it.type })
        }
    }

    @Test fun styledRoundTrip() {
        val d = RichDoc(blocks = listOf(p(BlockType.PARAGRAPH, Run("x ", bold = true), Run("y"), Run(" z ", italic = true), Run("w", bold = true, italic = true, underline = true))))
        val back = Markdown.parse(Markdown.render(d))
        assertEquals("x y z w", back.plainText)
        assertTrue(back.blocks[0].runs.last().let { it.bold && it.italic && it.underline })
    }

    @Test fun khmerSearchIgnoresZeroWidthSpaces() {
        val note = "ខ្ញុំ\u200Bរៀន\u200Bទីផ្សារ"
        assertTrue(SearchText.normalize(note).contains(SearchText.normalize("រៀនទីផ្សារ")))
        val r = SearchText.find(note, SearchText.normalize("រៀនទីផ្សារ"))!!
        assertEquals("រៀន\u200Bទីផ្សារ", note.substring(r))
    }

    @Test fun likeEscaping() = assertEquals("%50\\%\\_a%", SearchText.likePattern("50%_a"))

    @Test fun snippetSurroundsMatch() {
        val s = SearchText.snippet("x".repeat(500) + " Marketing " + "y".repeat(500), listOf("marketing"))
        assertTrue(s.contains("Marketing") && s.startsWith("…") && s.endsWith("…") && s.length < 200)
    }

    @Test fun splitKeepsAllText() {
        val d = RichDoc.fromPlainText("a".repeat(250) + "\n" + "b".repeat(30) + "\n" + "🙂".repeat(80))
        val parts = d.splitToFit(100)
        assertTrue(parts.all { it.plainText.length <= 100 })
        assertEquals(d.plainText.replace("\n", ""), parts.joinToString("") { it.plainText }.replace("\n", ""))
    }

    @Test fun titlesInOrderWithIcons() {
        val l = listOf("Inbox", "10. End", "", "២. ផែនការ", "1. Rules", "ខ", "ក", "3")
        assertEquals(listOf("1. Rules", "២. ផែនការ", "3", "10. End", "Inbox", "ក", "ខ", ""), l.sortedWith(Titles.order(java.util.Locale.ENGLISH)))
        assertEquals(listOf("📜", "📚", "📖", "📁", "🎯", "📄", "📄", "📄"), listOf("1. Rules for all", "2. Shared knowledge", "4. Guide", "AI Workspace", "ផែនការ 2027", "Planet", "Overruled", "").map(Titles::icon))
    }
}
