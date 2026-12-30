package app.mynotes

import app.mynotes.backup.BackupNote
import app.mynotes.cloud.CloudApi
import app.mynotes.cloud.Merge
import app.mynotes.domain.RichDoc
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.random.Random

@RunWith(RobolectricTestRunner::class)
class MergeTest {
    private fun n(vararg l: String, title: String = "T", folder: String? = null, at: Long = 1) = BackupNote("i", folder, title, text(*l).toJson(), false, false, null, null, 1, at, null, emptyList())
    private fun BackupNote.text() = RichDoc.fromJson(doc).plainText

    @Test fun differentLinesAreJoined() {
        val b = n("a", "b", "c", "d")
        val r = Merge.notes(b, n("A", "b", "c", "d", at = 5), n("a", "b", "c", "D", "e", folder = "f", title = "New", at = 9))
        assertNull(r.copy); assertEquals("A\nb\nc\nD\ne", r.note.text()); assertEquals("New", r.note.title); assertEquals("f", r.note.folderId); assertEquals(9L, r.note.updatedAt)
    }
    @Test fun theSameLineKeepsBoth() {
        val r = Merge.notes(n("a", "b"), n("a", "mine"), n("a", "theirs"))
        assertEquals("a\ntheirs", r.note.text()); assertEquals("a\nmine", r.copy!!.text())
        assertNotNull(Merge.notes(n("a"), n("a", "x"), n("a", "y")).copy) // both added at the end
        assertNotNull(Merge.notes(null, n("a"), n("b")).copy)
        assertNull(Merge.notes(null, n("a", at = 3), n("a")).copy)
    }
    @Test fun aNoteSomebodyStillWorksOnStays() {
        val b = n("a"); val gone = b.copy(deletedAt = 7)
        assertNull(Merge.notes(b, n("a", "more"), gone).note.deletedAt); assertNull(Merge.notes(b, gone, n("a", "more")).note.deletedAt)
        assertEquals("a\nmore", Merge.notes(b, gone, n("a", "more")).note.text())
        assertEquals(7L, Merge.notes(b, b.copy(folderId = "x"), gone).note.deletedAt)
    }
    /** Every line typed on either side must survive, whatever the two sides did. */
    @Test fun nothingTypedIsEverLost() {
        val r = Random(7); var k = 0; var joined = 0
        fun edit(l: List<String>): List<String> { val o = l.toMutableList(); repeat(r.nextInt(1, 4)) { when (r.nextInt(3)) { 0 -> o.add(r.nextInt(o.size + 1), "new${k++}"); 1 -> if (o.isNotEmpty()) o[r.nextInt(o.size)] = "new${k++}"; else -> if (o.size > 1) o.removeAt(r.nextInt(o.size)) } }; return o }
        repeat(3000) {
            val b = List(r.nextInt(1, 12)) { "line$it" }; val m = edit(b); val t = edit(b)
            val x = Merge.notes(n(*b.toTypedArray()), n(*m.toTypedArray()), n(*t.toTypedArray()))
            val all = (x.note.text() + "\n" + x.copy?.text().orEmpty()).lines()
            (m + t).filter { it.startsWith("new") }.forEach { l -> assertEquals(l, 1, all.count { it == l }.coerceAtMost(1)) }
            if (x.copy == null && m != b && t != b) joined++
        }
        assert(joined > 300) { "$joined" }
    }
    @Test fun addresses() {
        assertEquals("https://a.workers.dev", CloudApi.address(" a.workers.dev/ ")); assertEquals("https://a.workers.dev", CloudApi.address("https://a.workers.dev/mcp?x=1"))
        for (s in listOf("", "hello", "http://a.dev", "https://u:p@a.dev", "ftp://a.dev", "a b.dev")) assertNull(s, CloudApi.address(s))
        assertEquals("http://127.0.0.1:8787", CloudApi.address("http://127.0.0.1:8787", true))
    }
}
