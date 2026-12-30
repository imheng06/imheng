package app.mynotes.domain

import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class ModelTest {
    private fun ask(vararg l: String) = NoteMath.solve(l.toList())
    private fun result(vararg l: String) = (ask(*l).last() as? MathLine.Result)?.value

    @Test fun arithmetic() {
        for ((q, a) in listOf("2+3*4=" to "14", "(2+3)*4 =" to "20", "0.1+0.2=" to "0.3", "2^3^2=" to "512", "-3^2=" to "−9", "7/2=" to "3.5", "1,250,000 × 2 =" to "2,500,000", "10 ÷ 4=" to "2.5",
            "200 + 10% =" to "220", "200 - 10%=" to "180", "50% * 80=" to "40", "5!=" to "120", "√16 + 1=" to "5", "sqrt(2)=" to "1.414213562", "2(3+4)=" to "14", "3²=" to "9", "max(3, 9, 2)=" to "9", "sin(0)=" to "0",
            "១២ + ៣ =" to "15", "\$20 + \$5 =" to "25", "៛5000*2=" to "10,000", "2π=" to "6.283185307", "log(1000)=" to "3", "1/3=" to "0.3333333333", "10^20*1=" to "1 × 10^20", "average(2,4)=" to "3")) assertEquals(q, a, result(q))
    }

    @Test fun textBeforeAFormula() { assertEquals("8", result("Lunch 5 + 3 =")); assertEquals("8", result("Total: 5+3=")); assertEquals("15", result("ថ្លៃម្ហូប 10+5=")) }

    @Test fun ordinaryTextIsLeftAlone() {
        for (s in listOf("Name =", "a = b", "MK310 =", "x", "=", "5 =", "2026-12-30", "Room 5 =", "STP = segmentation", "==", "note = important!", "https://a.b/?q=1", "a=b=c")) assertTrue(s + ask(s), ask(s)[0].let { it == null })
    }

    @Test fun variablesFollowTheNote() {
        assertEquals("60", result("price = 20", "count = 3", "price * count ="))
        assertEquals("66", result("price = 20", "total = price * 3 + 10% ="))
        assertEquals("70", result("price = 20", "total = price * 3 =", "total + 10 ="))
        assertEquals("5", result("a = 2", "a = 5", "a ="))
        assertEquals("30", result("ថ្លៃ = 10", "ថ្លៃ * 3 ="))
        assertEquals("30", result("ថ្\u200Bលៃ = 10", "ថ្លៃ * 3 ="))
        assertEquals("16", result("f(x) = x^2", "f(3) + 7 ="))
        assertEquals("6", result("x = 2", "y1 = 3", "x y1 ="))
        assertEquals("13", result("x = 4", "3x + 1 ="))
    }

    @Test fun errorsAreExplained() {
        fun err(vararg l: String) = (ask(*l).last() as? MathLine.Failed ?: throw AssertionError(l.toList().toString() + ask(*l)))
        assertEquals(MathError.DIVIDE_BY_ZERO, err("5/0=").error)
        assertEquals(MathError.SYNTAX, err("5 + * 3 =").error)
        assertEquals(MathError.SYNTAX, err("(5 + 3 =").error)
        assertEquals("apples", err("3 apples + 2 =").detail)
        assertEquals(MathError.NOT_REAL, err("sqrt(0-1)*1=").error)
        assertEquals(MathError.TOO_LARGE, err("10^400*2=").error)
        assertEquals(MathError.TOO_DEEP, err("f(x) = f(x)+1", "f(2)+1=").error)
        assertEquals(5 to 8, err("Cost 5/0=").let { it.from to it.to })
        assertEquals(MathError.TOO_DEEP, err("1+" + "(".repeat(100) + "1" + ")".repeat(100) + "=").error)
    }

    @Test fun graphs() {
        assertTrue(ask("y = 5x + 3")[0] is MathLine.Equation)
        assertTrue(ask("y = 5")[0] is MathLine.Definition)
        assertEquals(13.0, NoteMath.graph("y = 5x + 3")!!(2.0), 1e-9)
        assertEquals(12.0, NoteMath.graph("y = a x^2", listOf("a = 3"))!!(2.0), 1e-9)
        assertTrue(NoteMath.graph("y = 1/x")!!(0.0).isNaN())
        assertNull(NoteMath.graph("y = q x")); assertNull(NoteMath.graph("hello"))
    }

    @Test fun randomInputNeverCrashes() { val r = Random(3); val a = "0123456789+-*/^%!()=., xyπ√ab%កខ\u200B"; repeat(30_000) { NoteMath.solve(listOf("a = 2", String(CharArray(r.nextInt(1, 18)) { a.random(r) }), "a + 1 =")) } }

    @Test fun tags() {
        fun t(s: String) = Tags.of("", RichDoc.fromPlainText(s))
        assertEquals(listOf("Study", "Marketing", "ទីផ្សារ", "gardening-supplies"), t("#Study and (#Marketing) #ទីផ្សារ, #gardening-supplies. #study"))
        assertEquals(emptyList<String>(), t("#1 a#b http://x.y/#frag ## # C# &#39;"))
        val d = RichDoc(blocks = listOf(Block(runs = listOf(Run("see #Mar", bold = true), Run("keting now #Marketing2")))))
        assertEquals("see #MK310 now #Marketing2", Tags.rename(d, "marketing", "MK310").plainText)
        assertEquals("see  now #Marketing2", Tags.rename(d, "marketing", null).plainText)
        assertEquals("my-tag", Tags.clean(" #my tag! ")); assertNull(Tags.clean("#!!"))
    }

    private class Fact(override val tags: List<String> = emptyList(), override val updatedAt: Long = 0, override val createdAt: Long = 0, override val pinned: Boolean = false, override val isPrivate: Boolean = false, override val checkTotal: Int = 0, override val checkDone: Int = 0, override val kinds: Set<FileKind> = emptySet(), override val hasTable: Boolean = false, override val folderId: String? = null, override val title: String = "") : NoteFacts

    @Test fun smartFolders() {
        val day = 86_400_000L; val now = 1000 * day
        fun m(r: SmartRule, f: Fact) = SmartRule.fromJson(r.toJson())!!.matches(f, now, now - 5)
        assertTrue(m(SmartRule(tagRule = TagRule.ALL_OF, tags = listOf("study", "MK310")), Fact(listOf("Study", "mk310", "x"))))
        assertFalse(m(SmartRule(tagRule = TagRule.ALL_OF, tags = listOf("study", "MK310")), Fact(listOf("Study"))))
        assertTrue(m(SmartRule(tagRule = TagRule.ANY_OF, tags = listOf("study", "MK310")), Fact(listOf("Study"))))
        assertTrue(m(SmartRule(matchAll = false, pinned = true, checklist = CheckRule.UNFINISHED), Fact(checkTotal = 2, checkDone = 1)))
        assertFalse(m(SmartRule(matchAll = true, pinned = true, checklist = CheckRule.UNFINISHED), Fact(checkTotal = 2, checkDone = 1)))
        assertTrue(m(SmartRule(edited = DateFilter(DateRule.LAST_7)), Fact(updatedAt = now - 6 * day)))
        assertFalse(m(SmartRule(edited = DateFilter(DateRule.LAST_7)), Fact(updatedAt = now - 8 * day)))
        assertTrue(m(SmartRule(kinds = setOf(FileKind.PDF), table = true), Fact(hasTable = true)))
        assertFalse(m(SmartRule(), Fact()))
        assertNull(SmartRule.fromJson("{broken"))
    }

    @Test fun collapsedSections() {
        fun b(t: BlockType, f: Boolean = false) = Block(t, runs = listOf(Run("x")), folded = f)
        val d = RichDoc(blocks = listOf(b(BlockType.TITLE), b(BlockType.HEADING, true), b(BlockType.PARAGRAPH), b(BlockType.SUBHEADING), b(BlockType.PARAGRAPH), b(BlockType.HEADING), b(BlockType.PARAGRAPH)))
        assertEquals(setOf(2, 3, 4), d.hidden())
    }

    @Test fun nestedNumbers() {
        fun b(t: BlockType, n: Int) = Block(t, runs = listOf(Run("x")), indent = n)
        val o = BlockType.NUMBERED
        assertArrayEquals(intArrayOf(1, 1, 2, 2, 1, 0, 1), RichDoc(blocks = listOf(b(o, 0), b(o, 1), b(o, 1), b(o, 0), b(o, 1), b(BlockType.PARAGRAPH, 0), b(o, 0))).numbers())
    }

    /** Everything Claude can see must come back unchanged when Claude writes it again. */
    @Test fun fullMarkdownRoundTrip() {
        val r = Random(11); val words = listOf("alpha", "ខ្មែរ", "a*b", "1. x", "==", "~~", "a=b", "x~y", "[k](z)", "&emsp;", "|", "---", "> q", "```", "{2}", "<center>", "tag #a", "–", "\\", "![a](b)", "2+2=")
        fun run() = Run(words.random(r), r.nextInt(4) == 0, r.nextInt(4) == 0, r.nextInt(5) == 0, r.nextInt(5) == 0, if (r.nextInt(3) == 0) r.nextInt(1, 6) else 0, if (r.nextInt(6) == 0) "https://a.b/c?d=1&e=2" else null, if (r.nextInt(5) == 0) r.nextInt(1, 7) else 0)
        repeat(8000) {
            val d = RichDoc(blocks = List(r.nextInt(1, 6)) {
                when (val t = BlockType.entries.random(r)) {
                    BlockType.OBJECT -> Block.of(when (r.nextInt(4)) { 0 -> Embed(file = "id-${r.nextInt()}", name = "a ]b.pdf", small = r.nextBoolean()); 1 -> Embed(graph = listOf("y = x^2", "y = 3")); 2 -> Embed(url = "https://x.y/(z)".replace(")", "%29"), name = "Site"); else -> Embed(table = Table(listOf(listOf("a|b", "c\nd"), listOf("", "\\e")))) })
                    BlockType.DIVIDER -> Block(t)
                    BlockType.MONO -> Block.line(listOf("val x = 1 * 2", "  indented", "# no").random(r), t)
                    else -> Block(t, t == BlockType.CHECK && r.nextBoolean(), listOf(run(), Run(" "), run()), r.nextInt(3), Align.entries.random(r))
                }
            }).normalized()
            val md = Markdown.render(d); val back = Markdown.parse(md)
            assertEquals(md, d.plainText.replace("\u200B", ""), back.plainText.replace("\u200B", ""))
            assertEquals(md, d.blocks.map { Triple(it.type, it.indent, it.align) }, back.blocks.map { Triple(it.type, it.indent, it.align) })
            assertEquals(md, d.blocks.map { it.embed }, back.blocks.map { it.embed })
        }
    }

    @Test fun claudeStyleMarkdown() {
        val d = Markdown.parse("# T\n## H\n### S\n- a\n    - b\n        - c\n1. x\n    1. y\n| A | B |\n|---|---|\n| 1 | 2 |\n\n```python\nprint(1)\n```\n> said\n---\n==hi== ~~no~~ [Site](https://s.t)")
        assertEquals(listOf(0, 1, 2, 0, 1), d.blocks.filter { it.type.isList }.map { it.indent })
        assertEquals(listOf(listOf("A", "B"), listOf("1", "2")), d.blocks.first { it.embed != null }.embed!!.table!!.rows)
        assertEquals(listOf(1 to "hi"), d.blocks.last().runs.filter { it.highlight > 0 }.map { it.highlight to it.text })
        assertTrue(d.blocks.last().runs.any { it.link == "https://s.t" && it.text == "Site" } && d.blocks.last().runs.any { it.strike })
        assertTrue(d.blocks.any { it.type == BlockType.MONO && it.text == "print(1)" })
    }

    @Test fun exportEscapesHtml() {
        val h = Export.html("a<b", RichDoc(blocks = listOf(Block(runs = listOf(Run("<script>", bold = true))), Block.line("1+1=")))); assertTrue(h.contains("<b>&lt;script&gt;</b>") && "a&lt;b" in h && ">2</b>" in h && "<script>" !in h)
        assertEquals("T\n\n• a\n☑ b", Export.text("T", RichDoc(blocks = listOf(Block.line("a", BlockType.BULLET), Block.line("b", BlockType.CHECK, true)))))
    }
}
