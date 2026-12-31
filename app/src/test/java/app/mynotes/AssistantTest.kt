package app.mynotes

import app.mynotes.cloud.Assistant
import app.mynotes.cloud.Assistant.Source
import app.mynotes.cloud.CloudException
import app.mynotes.data.Inbox
import app.mynotes.domain.BlockType
import app.mynotes.domain.Embed
import app.mynotes.domain.FileInfo
import app.mynotes.domain.Markdown
import app.mynotes.domain.SearchText
import app.mynotes.importer.FileText
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Assume.assumeNotNull
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Finding words in files, choosing what an AI may see, and what happens with its answers. */
@RunWith(AndroidJUnit4::class)
class AssistantTest {
    private val c = app.container

    private fun zip(vararg parts: Pair<String, String>) = ByteArrayOutputStream().also { o -> ZipOutputStream(o).use { z -> parts.forEach { (n, t) -> z.putNextEntry(ZipEntry(n)); z.write(t.toByteArray()); z.closeEntry() } } }.toByteArray()
    private val word = "<?xml version=\"1.0\"?><w:document xmlns:w=\"w\"><w:body><w:p><w:r><w:t>Budget </w:t></w:r><w:r><w:rPr><w:b/></w:rPr><w:t>2026 &amp; plan</w:t></w:r></w:p><w:p><w:r><w:t>ថ្លៃជួលហាង ៣០០ ដុល្លារ</w:t></w:r></w:p></w:body></w:document>"
    private val docx = zip("[Content_Types].xml" to "<x/>", "word/header1.xml" to "<w:hdr xmlns:w=\"w\"><w:p><w:r><w:t>Head</w:t></w:r></w:p></w:hdr>", "word/document.xml" to word)
    private fun read(b: ByteArray, name: String) = FileText.read(b.inputStream(), name, "")

    @Test fun wordsOfOfficeAndTextFiles() {
        assertEquals("Budget 2026 & plan\nថ្លៃជួលហាង ៣០០ ដុល្លារ\nHead", read(docx, "a.DOCX"))
        fun slide(t: String) = "<p:sld xmlns:a=\"a\" xmlns:p=\"p\"><a:p><a:r><a:t>$t</a:t></a:r></a:p></p:sld>"
        assertEquals("slides are in order, notes come last", "One\nTwo\nTen\nSay hello", read(zip("ppt/slides/slide10.xml" to slide("Ten"), "ppt/notesSlides/notesSlide1.xml" to slide("Say hello"), "ppt/slides/slide2.xml" to slide("Two"), "ppt/slides/slide1.xml" to slide("One")), "a.pptx"))
        val sheet = "<worksheet><sheetData><row><c t=\"s\"><v>1</v></c><c><v>12.5</v></c></row><row><c t=\"inlineStr\"><is><t>here</t></is></c><c t=\"s\"><v>0</v></c></row></sheetData></worksheet>"
        assertEquals("Price 12.5\nhere Name", read(zip("xl/worksheets/sheet1.xml" to sheet, "xl/sharedStrings.xml" to "<sst><si><t>Name</t></si><si><r><t>Pri</t></r><r><t>ce</t></r></si></sst>"), "a.xlsx"))
        assertEquals("Title\nSome bold text", read(zip("content.xml" to "<office:document-content xmlns:text=\"t\" xmlns:office=\"o\"><text:h>Title</text:h><text:p>Some <text:span>bold</text:span> text</text:p></office:document-content>"), "a.odt"))
        assertEquals("Hi there", read("<html><style>p{}</style><body><p>Hi <b>there</b></p></body>".toByteArray(), "a.html"))
        assertEquals("សួស្តី", read("សួស្តី".toByteArray(Charsets.UTF_16LE).let { byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + it }, "a.txt"))
        for ((b, n) in listOf("no zip".toByteArray() to "a.docx", zip("x" to "y") to "a.docx", byteArrayOf(1, 0, 2, 0) to "a.txt")) assertThrows("$n ${b.size}", IOException::class.java) { read(b, n) }
        assertFalse(FileText.readable("a.zip", "application/zip")); assertTrue(FileText.readable("a.PPTX", ""))
    }

    @Test fun searchNamesTheFileThatHasTheWord() = test {
        val n = c.notes.create("Shop", text("ideas"))
        val a = c.notes.attach(n.id, c.files.stage(docx.inputStream()), "money.docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document")
        // The app itself looks for the words, without anybody asking.
        waitUntil(20_000, "the document was read") { kotlinx.coroutines.runBlocking { c.notes.attachmentsNow(n.id).first().text.isNotEmpty() } }
        val r = c.notes.search("ជួលហាង", c.folders.currentTree()).single()
        assertEquals("money.docx", r.file?.name); assertTrue(r.snippet, "ជួលហាង" in r.snippet)
        assertNull("words of the note itself need no file", c.notes.search("ideas", c.folders.currentTree()).single().file)
        assertEquals("one word in the note, one in the file", "money.docx", c.notes.search("shop budget", c.folders.currentTree()).single().file?.name)
        assertTrue(FileInfo.of(c.notes.attachmentsNow(n.id).first { it.id == a.id }.extra).read)
    }

    /** The most important test here: what must never leave the phone. */
    @Test fun privateHiddenAndTrashedNotesAreNeverGiven() = test {
        val secret = c.folders.create("Secret"); val below = c.folders.create("Below", secret.id); c.folders.update(secret.id) { it.copy(aiHidden = true) }
        c.vault.load(); c.vault.create("password1")
        c.notes.create("Rent private", text("rent 111"), isPrivate = true)
        c.notes.create("Rent hidden", text("rent 222", "- [ ] pay"), secret.id); c.notes.create("Rent deeper", Markdown.parse("- [ ] rent 333"), below.id)
        val t = c.notes.create("Rent trash", text("rent 444")); c.notes.trash(listOf(t.id))
        val ok = c.notes.create("Rent open", text("rent 555"))
        for (q in listOf("rent", "What about my to-do list?", "Tell me anything", "111 222 333 444")) {
            val l = c.assistant.gather(q, Assistant.words(q))
            assertEquals(q, listOf(ok.id), l.map { it.source.id }); assertTrue(l.single().text.contains("555"))
            assertFalse(Regex("111|222|333|444|Secret|Below|hidden|private|trash").containsMatchIn(l.joinToString { it.text + it.info + it.source.title }))
        }
    }

    @Test fun theRightNotesAreChosenAndTheAmountIsLimited() = test {
        for (i in 1..60) c.notes.create("Lecture $i", text("Marketing segment number $i. " + "Some long filler about customers and brands. ".repeat(80)))
        val pass = c.notes.create("ឯកសារ", text("លិខិតឆ្លងដែនរបស់ខ្ញុំផុតកំណត់នៅថ្ងៃទី ១២ ខែឧសភា ឆ្នាំ ២០២៧"))
        val file = c.notes.create("Files", text("")); c.notes.attach(file.id, c.files.stage("x".byteInputStream()), "talk.m4a", "audio/mp4", text = "We agreed that the Siem Reap office opens in August.")
        c.notes.create("Shopping", Markdown.parse("- [ ] buy charger\n- [x] milk"))
        val q = "តើលិខិតឆ្លងដែនខ្ញុំផុតកំណត់នៅពេលណា?"
        assertEquals(pass.id, c.assistant.gather(q, Assistant.words(q)).first().source.id)
        assertEquals("another word for it, as the AI suggests", pass.id, c.assistant.gather("When does my passport expire?", listOf("passport", "expire", "លិខិតឆ្លងដែន")).first().source.id)
        val s = c.assistant.gather("When does the Siem Reap office open?", Assistant.words("When does the Siem Reap office open?")).first()
        assertEquals(file.id, s.source.id); assertTrue(s.text, "August" in s.text && "talk.m4a" in s.text)
        assertTrue(c.assistant.gather("What is left in my to-do list?", listOf("left")).any { "buy charger" in it.text && "milk" !in it.text || "- [x] milk" in it.text })
        val all = c.assistant.gather("marketing customers brands", listOf("marketing", "customers", "brands"))
        assertTrue("${all.size} notes", all.size in 4..14); assertTrue("${all.sumOf { it.text.length }} characters", all.sumOf { it.text.length } <= 18_500)
    }

    @Test fun passagesKeepTheWordsAndTheLimit() {
        val t = "Start. " + "a ".repeat(3000) + "the key is under the mat " + "b ".repeat(3000) + "the key is lost " + "c ".repeat(3000)
        val p = SearchText.passages(t, listOf("key"), 2000)
        assertTrue(p.startsWith("Start.")); assertTrue("under the mat" in p); assertTrue("is lost" in p); assertTrue("${p.length}", p.length <= 2010)
        assertEquals("short", SearchText.passages(" short ", listOf("x"), 100)); assertTrue(SearchText.passages(t, listOf("absent"), 500).length in 100..510)
    }

    @Test fun wordsOfAQuestion() {
        assertEquals(listOf("project", "deadline", "Mark", "mention"), Assistant.words("What project deadline did Mark mention?"))
        assertEquals("ថ្លៃ/ជួល/ហាង/ប៉ុន្មាន", Assistant.words("តើថ្លៃជួលហាងប៉ុន្មាន?").joinToString("/"))
        assertTrue(Assistant.words("? ! …").isEmpty())
    }

    @Test fun answersLinkToTheirNotes() {
        val src = listOf(Source("aa", "A"), Source("bb", "B"))
        val d = Assistant.linked(Markdown.parse("**Rent** is 300 [1], see [2, 9].\n\n- old [7]\n- both [1][2]"), src)
        assertEquals("Rent is 300 [1], see [2].", d.blocks[0].text)
        assertEquals(listOf("note:aa", "note:bb"), d.blocks[0].runs.mapNotNull { it.link }); assertTrue(d.blocks[0].runs.first().bold)
        assertEquals("old", d.blocks[2].text); assertEquals(listOf("note:aa", "note:bb"), d.blocks[3].runs.mapNotNull { it.link })
        assertEquals("# A\n\n- b", Assistant.plain("```markdown\n# A\n\n- b\n```\n"))
        val (title, rest) = Assistant.split(Assistant.tidy(Markdown.parse("# Pancakes\n\n## Ingredients\n\n- flour\n\n- eggs\n\n## Steps\n\nMix.\n\nBake.")))
        assertEquals("Pancakes", title); assertEquals("Ingredients\nflour\neggs\n\nSteps\nMix.\n\nBake.", rest.plainText)
        assertEquals("" to "no heading", Assistant.split(text("no heading")).let { it.first to it.second.plainText })
    }

    @Test fun textReachesTheNoteEvenIfItIsClosed() = test {
        val n = c.notes.create("", text("before")); val file = listOf(Embed(file = "ref", name = "a.jpg"))
        val box = c.inbox.open(n.id); val upper = c.inbox.open(n.id)
        c.inbox.put(n.id, Inbox.Item(doc = text("x"))); assertEquals("only the note on top gets it", "x", upper.receive().doc.plainText); assertTrue(box.tryReceive().isFailure)
        c.inbox.close(upper); c.inbox.close(box)
        c.inbox.put(n.id, Inbox.Item(file, text("after"), "Name")); waitUntil(what = "saved") { kotlinx.coroutines.runBlocking { c.notes.load(n.id)!!.title == "Name" } }
        assertEquals("before\nafter", c.notes.load(n.id)!!.doc.plainText.trim().lines().filter { it.isNotBlank() && it != "\uFFFC" }.joinToString("\n"))
        c.inbox.put(n.id, Inbox.Item(doc = text("more"), title = "Other")); waitUntil(what = "saved") { kotlinx.coroutines.runBlocking { "more" in c.notes.load(n.id)!!.doc.plainText } }
        assertEquals("Name", c.notes.load(n.id)!!.title); assertTrue("Other" in c.notes.load(n.id)!!.doc.plainText)
    }

    private suspend fun code(f: suspend () -> Unit) = try { f(); null } catch (e: CloudException) { e.code }

    /** Against the real server of cloud/ with a stand-in for the AI; skipped without -Pcloud.url. */
    @Test fun askingThroughTheServer() = test {
        val url = System.getProperty("cloud.url"); assumeNotNull(url); val pw = "correct horse battery"
        assertEquals(Assistant.State.NO_CLOUD, c.assistant.state.first()); assertEquals("ai_off", code { c.assistant.ask("x") })
        if (c.cloud.hasAccount(url!!)) { c.cloud.signIn(url, pw, null); c.cloud.erase(pw) }
        c.cloud.signIn(url, pw, "test-setup-code-1234")
        assertEquals("a cloud account alone does not turn it on", Assistant.State.OFF, c.assistant.state.first()); assertEquals("ai_off", code { c.assistant.ask("x") })
        c.settings.setAssistant(true)
        val n = c.notes.create("Rent", text("The rent is 300 dollars")); val f = c.folders.create("Hidden"); c.folders.update(f.id) { it.copy(aiHidden = true) }; val h = c.notes.create("H", text("x"), f.id)
        val t = c.assistant.ask("How much is the rent?")
        assertEquals(listOf(n.id), t.sources.map { it.id }); assertTrue(t.text, "I got 1 notes" in t.text); assertEquals(10_000, t.limit)
        assertEquals(1, c.assistant.ask("And now?", listOf(t)).sources.size)
        val m = c.assistant.meeting(n.id, "Hello everyone"); assertEquals(2, m.blocks.count { it.type == BlockType.CHECK }); assertEquals("Summary", m.blocks.first().text)
        val p = c.assistant.picture(n.id, android.graphics.Bitmap.createBitmap(40, 30, android.graphics.Bitmap.Config.ARGB_8888)); assertEquals("Pancakes", Assistant.split(p).first)
        assertEquals("ai_hidden", code { c.assistant.meeting(h.id, "x") })
        c.vault.load(); c.vault.create("password1"); val s = c.notes.create("P", text("x"), isPrivate = true); assertEquals("ai_private", code { c.assistant.meeting(s.id, "x") })
        assertEquals("ai_limit", code { c.assistant.ask("FAIL-LIMIT") }); assertEquals("ai_busy", code { c.assistant.meeting(n.id, "FAIL-BUSY") })
        c.cloud.erase(pw); assertEquals("without the cloud it is off again", Assistant.State.NO_CLOUD, c.assistant.state.first()); assertFalse(c.settings.settings.first().assistant)
    }
}
