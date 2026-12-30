package app.mynotes.domain

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import kotlin.random.Random

/**
 * The cloud server reads and writes notes with its own code (cloud/src/doc.js). These examples keep it in step
 * with the app: this test writes them, and the server's tests must reach the same results.
 */
class FormatTest {
    @Serializable data class Example(val md: String, val doc: String, val back: String, val plain: String, val tags: List<String>, val fold: String)

    private val hand = listOf(
        "", "Hello", "# Big\n## Middle\n### Small\n#### Smaller", "- a\n- b\n\t- c\n1. one\n2. two\n\t1. deep\n3. three", "– dash\n– dash 2",
        "- [ ] milk\n- [x] bread\n  - [X] rye\n[ ] no bullet\n[x](link)", "> quote **bold**\n---\n***\n___", "```\ncode *stays*\n  # here\n```\nafter", "```\nnever closed",
        "| a | b |\n|---|:-:|\n| 1 | x\\|y |\n| only one |\n\ntext", "| a |\n| b |", "**b** *i* ~~s~~ ==h== <u>u</u> ***bi*** ==**{3}deep**==", "2 * 3 * 4 and a*b", "\\*not italic\\* \\# \\[x\\]",
        "[site](https://example.com/a%20b) and [note](note:abc) and [not a link]", "![photo \\] 1](mynotes:file:11-22 \"small\")\n![y = x; y = 2x](mynotes:graph)\n![Page](note:77)\n![Site](https://example.com)",
        "<center>middle</center>\n<right>- not a list</right>\n## <center>Head</center>", "&emsp;&emsp;indented\n&emsp;> quote", "<c3>red **bold**</c3> <c9>no</c9> <c2>open", "#Marketing #ទីផ្សារ #1 a#b #x-y- #UPPER #upper `#code`",
        "ខ្ញុំ​ទៅ​សាលា **រៀន** ក្នុង\u200Bថ្ងៃ", "Café ÀÉÎ ñ ß Ω", "   three\n     five\n  - two\n    - four", "1) a\n1. b\n10. c", "\\- dash\n\\1. x\n1\\. x\n+ plus\n* star\n• dot", "a \\\\ b\\", "x\r\ny\rz", "# Title #\n## Two ##", "[ ]\n- \n-\n#\n#no", "**open\n*a **b* c**", "====\n== x ==\n==x==y==", "<U>big</U>",
    )

    private fun random(r: Random): String {
        val bits = listOf("**", "*", "~~", "==", "<u>", "</u>", "[", "](", ")", "\\", "{2}", "<c1>", "</c1>", "`", "|", "- ", "– ", "1. ", "# ", "## ", "> ", "- [ ] ", "- [x] ", "\t", "  ", "&emsp;", "---", "```", "\n", "\n", "\n", "word", "ខ្មែរ", "#tag", "a", " ", " ", "!", "<center>", "</center>", "| a | b |", "|---|---|", "é", "=")
        return List(r.nextInt(1, 24)) { bits.random(r) }.joinToString("")
    }

    @Test fun theServerUnderstandsNotesTheSameWay() {
        val r = Random(7)
        val made = (hand + List(1500) { random(r) }).distinct().map { md ->
            val d = Markdown.parse(md); Example(md, d.toJson(), Markdown.render(d), d.plainText, Tags.of("#title $md".lines().first(), d), SearchText.normalize(md))
        }
        val f = File("../cloud/test/format.json"); val json = Json.encodeToString(ListSerializer(Example.serializer()), made).replace("},{\"md\"", "},\n{\"md\"")
        if (System.getProperty("format.update") != null) f.writeText(json)
        assertEquals("Run with -Dformat.update to renew the examples, then the tests in cloud/", f.readText(), json)
    }
}
