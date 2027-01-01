package app.mynotes

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.text.SpannableString
import android.text.style.StyleSpan
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.mynotes.domain.BlockType
import app.mynotes.importer.ImportManager
import app.mynotes.importer.ImportPlan
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import app.mynotes.importer.ImportUi
import app.mynotes.importer.ImportViewModel
import kotlinx.coroutines.flow.first
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(AndroidJUnit4::class)
class ImportTest {
    private val c = app.container
    private fun file(name: String, data: ByteArray): Uri = Uri.parse("content://vivo/$name").also { u -> shadowOf(app.contentResolver).registerInputStreamSupplier(u) { data.inputStream() } }
    private fun png(w: Int = 40, h: Int = 30) = ByteArrayOutputStream().also { Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    private val pdf = "%PDF-1.4\n%%EOF".toByteArray()
    private fun staged() = java.io.File(app.filesDir, "staging").listFiles()!!.size
    private suspend fun commit(p: ImportPlan, folder: String? = null) = p.drafts.map { c.importer.commit(it, folder) }

    @Test fun plainTextShare() = test {
        val p = c.importer.fromIntent(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "បញ្ជីទិញឥវ៉ាន់\n☑ ត្រី\n☐ បន្លែ\n• អង្ករ\nPrice * 2 # note"))
        val d = p.drafts.single(); assertEquals("បញ្ជីទិញឥវ៉ាន់", d.title); assertFalse(d.duplicate)
        assertEquals(listOf(BlockType.CHECK, BlockType.CHECK, BlockType.BULLET, BlockType.PARAGRAPH), d.doc.blocks.map { it.type })
        assertEquals(listOf(true, false), d.doc.blocks.take(2).map { it.checked }); assertEquals("Price * 2 # note", d.doc.blocks.last().text)
        assertTrue("nothing is stored before the user confirms", c.notes.active.first().isEmpty())
        val f = c.folders.create("Vivo"); commit(p, f.id); assertEquals(f.id, c.notes.active.first().single().folderId)
        assertTrue(c.importer.prepare(null, "បញ្ជីទិញឥវ៉ាន់\n☑ ត្រី\n☐ បន្លែ\n• អង្ករ\nPrice * 2 # note", null, emptyList()).drafts.single().duplicate)
        c.notes.deleteForever(c.notes.active.first().map { it.id })
        assertFalse("may be imported again after deletion", c.importer.prepare(null, "បញ្ជីទិញឥវ៉ាន់\n☑ ត្រី\n☐ បន្លែ\n• អង្ករ\nPrice * 2 # note", null, emptyList()).drafts.single().duplicate)
    }

    @Test fun formattedText() = test {
        val html = "<h1>Plan</h1><p>Hello <b>bold</b> <i>it</i> <u>un</u></p><ul><li>one</li><li>two</li></ul><ol><li>first</li></ol><script>alert(1)</script>"
        val d = c.importer.prepare(null, "Plan Hello", html, emptyList()).drafts.single()
        assertEquals("Plan", d.title); val all = d.doc.blocks
        assertTrue(all.any { b -> b.runs.any { it.bold && it.text == "bold" } && b.runs.any { it.italic } && b.runs.any { it.underline } })
        assertEquals(listOf("one", "two"), all.filter { it.type == BlockType.BULLET }.map { it.text }); assertEquals("first", all.single { it.type == BlockType.NUMBERED }.text)
        assertFalse(d.doc.plainText.contains("alert"))
        val s = SpannableString("Title\nbig word"); s.setSpan(StyleSpan(1), 6, 9, 0)
        assertTrue(c.importer.prepare(null, s, null, emptyList()).drafts.single().doc.blocks[0].runs[0].let { it.bold && it.text == "big" })
    }

    @Test fun imagesAndPdfsTogether() = test {
        val i = Intent(Intent.ACTION_SEND_MULTIPLE).setType("*/*").putExtra(Intent.EXTRA_TEXT, "Trip").putParcelableArrayListExtra(Intent.EXTRA_STREAM, arrayListOf(file("a.png", png()), file("b.png", png(20, 20)), file("c.pdf", pdf), file("v.mp4", ByteArray(50))))
        val p = c.importer.fromIntent(i); assertTrue(p.skipped.isEmpty()); assertEquals(4, p.drafts.single().files.size)
        val id = commit(p).single(); val a = c.notes.attachmentsNow(id)
        assertEquals(listOf("a.png", "b.png", "c.pdf", "v.mp4"), a.map { it.name }); assertEquals(40 to 30, a[0].width to a[0].height); assertTrue(a[2].isPdf)
        assertNotNull(c.notes.active.first().single().firstImageId); assertEquals(0, staged())
    }

    @Test fun severalTextFilesBecomeSeveralNotes() = test {
        val p = c.importer.prepare(null, null, null, listOf(file("one.txt", "\uFEFFAlpha".toByteArray()), file("two.md", "# T\n- [x] done".toByteArray()), file("three.txt", byteArrayOf(-1, -2) + "ខ្មែរ".toByteArray(Charsets.UTF_16LE))))
        assertEquals(listOf("one", "two", "three"), p.drafts.map { it.title }); assertEquals("ខ្មែរ", p.drafts[2].doc.plainText); assertEquals(1, p.drafts[1].doc.checkDone)
        commit(p); assertEquals(3, c.notes.active.first().size)
    }

    @Test fun wordDocument() = test {
        val w = "xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\""
        val z = ByteArrayOutputStream(); ZipOutputStream(z).use { o ->
            fun e(n: String, b: ByteArray) { o.putNextEntry(ZipEntry(n)); o.write(b); o.closeEntry() }
            e("word/document.xml", "<w:document $w><w:body><w:p><w:r><w:t>My title</w:t></w:r></w:p><w:p><w:r><w:rPr><w:b/></w:rPr><w:t>bold</w:t></w:r><w:r><w:t xml:space=\"preserve\"> text ខ្មែរ</w:t></w:r></w:p></w:body></w:document>".toByteArray()); e("word/media/image1.png", png())
        }
        val d = c.importer.prepare(null, null, null, listOf(file("note.docx", z.toByteArray()))).drafts.single()
        assertTrue(d.doc.plainText.contains("bold text ខ្មែរ")); assertTrue(d.doc.blocks.any { b -> b.runs.any { it.bold && it.text == "bold" } }); assertEquals(1, d.files.size)
    }

    @Test fun hostileAndBrokenInput() = test {
        val own = Uri.fromFile(app.getDatabasePath("mynotes.db"))
        val p = c.importer.fromIntent(Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, own)); assertTrue(p.drafts.isEmpty()); assertEquals(1, p.skipped.size)
        // Broken files are kept as they are, but nothing trusts what they claim to be. Empty ones are left out.
        val b = c.importer.prepare(null, "  ", null, listOf(file("x.docx", "no zip".toByteArray()), file("fake.pdf", "text".toByteArray()), file("fake.png", "text".toByteArray()), file("empty.png", ByteArray(0))))
        assertEquals(setOf("x.docx", "empty.png"), b.skipped.toSet()); val f = b.drafts.flatMap { it.files }; assertEquals(2, f.size); assertTrue(f.none { it.mime == "application/pdf" || it.mime.startsWith("image/") }); b.drafts.forEach(c.importer::discard)
        assertTrue(c.importer.fromIntent(Intent(Intent.ACTION_SEND)).drafts.isEmpty()); assertEquals(0, staged())
    }

    @Test fun veryLongTextIsSplitNotCut() = test {
        val p = c.importer.prepare("Book", (1..30_000).joinToString("\n") { "line $it" }, null, emptyList())
        assertTrue(p.drafts.size > 1); val all = p.drafts.joinToString("\n") { it.doc.plainText }
        assertTrue(all.contains("line 1\n") && all.endsWith("line 30000")); assertEquals(30_000, all.lines().count { it.startsWith("line") }); commit(p)
    }

    @Test fun discardRemovesCopies() = test {
        val p = c.importer.prepare(null, null, null, listOf(file("a.png", png()))); assertEquals(1, staged()); p.drafts.forEach(c.importer::discard); assertEquals(0, staged())
    }

    @Test fun aSecondShareJoinsTheOpenOne() {
        fun share(t: String) = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, t)
        val vm = ImportViewModel(c); vm.receive(share("first")); vm.more(share("second"))
        waitUntil { org.robolectric.shadows.ShadowLooper.idleMainLooper(); (vm.ui as? ImportUi.Ready)?.plan?.drafts?.size == 2 }
        vm.commit(); waitUntil { org.robolectric.shadows.ShadowLooper.idleMainLooper(); vm.ui is ImportUi.Done }
        assertEquals(setOf("first", "second"), kotlinx.coroutines.runBlocking { c.notes.active.first() }.map { it.heading }.toSet())
    }
}
