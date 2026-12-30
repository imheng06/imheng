package app.mynotes

import android.appwidget.AppWidgetManager
import android.widget.FrameLayout
import android.widget.TextView
import app.mynotes.quick.NotesWidget
import app.mynotes.quick.QuickNoteActivity
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(application = TestApp::class, qualifiers = "w411dp-h914dp")
class QuickTest {
    private val c get() = app.container
    private fun all() = kotlinx.coroutines.runBlocking { c.notes.active.first() }

    /** The buttons themselves are checked on the emulator; this simulated Android cannot draw a text field in a floating window. */
    @Test fun leavingTheQuickNoteSavesItOnce() {
        fun leave(t: String, discard: Boolean = false) { val a = Robolectric.buildActivity(QuickNoteActivity::class.java).create().start(); a.get().text = t; a.get().finished = discard; a.stop().destroy() }
        leave("Call the bank\nបង់ប្រាក់"); waitUntil { all().size == 1 }; assertEquals("Call the bank", all().single().heading); assertEquals("បង់ប្រាក់", all().single().below)
        leave("  "); leave("not wanted", true); Thread.sleep(300); assertEquals(1, all().size)
    }

    @Test fun widgetNeverShowsPrivateOrLockedNotes() = test {
        c.vault.load(); c.vault.create("password"); c.notes.create("Open", text("words"), null); c.notes.create("Secret", text("hidden"), isPrivate = true); val t = c.notes.create("Gone", text("x"), null); c.notes.trash(listOf(t.id))
        val list = c.notes.active.first() // unlocked, so the private title is readable here
        assertTrue(list.any { it.title == "Secret" }); assertEquals(listOf("Open"), NotesWidget.pick(list, false).list!!.map { it.title }); assertNull(NotesWidget.pick(list, true).list)
        for (r in listOf(NotesWidget.pick(list, true), NotesWidget.pick(emptyList(), false), NotesWidget.pick(list, false))) {
            val v = NotesWidget.views(app, r).apply(app, FrameLayout(app)); val e = v.findViewById<TextView>(R.id.empty)
            assertEquals(if (r.list == null) app.getString(R.string.widget_locked) else app.getString(R.string.widget_empty), e.text); assertEquals(r.list.isNullOrEmpty(), e.visibility == android.view.View.VISIBLE)
        }
    }

    @Test fun aBackupOfSomeFoldersHoldsOnlyThose() = test {
        val a = c.folders.create("A"); val inner = c.folders.create("Inner", a.id); val b = c.folders.create("B")
        c.notes.create("in A", text("1"), a.id); c.notes.create("in Inner", text("2"), inner.id); c.notes.create("in B", text("3"), b.id); c.notes.create("loose", text("4"), null)
        val tree = c.folders.currentTree()
        suspend fun titles(only: Set<String>): Set<String> { val o = ByteArrayOutputStream(); val n = c.backup.export(o, null, tree.withInner(only)); val p = c.backup.inspect(ByteArrayInputStream(o.toByteArray()), null); assertEquals(n.notes, p.status.size)
            val z = java.util.zip.ZipInputStream(o.toByteArray().inputStream()); val s = StringBuilder(); while (true) { z.nextEntry ?: break; s.append(z.readBytes().decodeToString()) }; return listOf("in A", "in Inner", "in B", "loose").filter { "\"$it\"" in s }.toSet() }
        assertEquals(setOf("in A", "in Inner"), titles(setOf(a.id))); assertEquals(setOf("in Inner"), titles(setOf(inner.id))); assertEquals(setOf("in B", "loose"), titles(setOf(b.id, "")))
        assertFalse(titles(setOf("")).contains("in A"))
    }
}
