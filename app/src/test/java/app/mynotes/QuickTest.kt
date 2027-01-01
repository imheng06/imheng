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
import app.mynotes.data.Todo
import app.mynotes.domain.Markdown
import app.mynotes.quick.FolderWidget
import app.mynotes.quick.FoldersWidget
import app.mynotes.quick.TodoWidget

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

    private val plain = Todo(0, "", false, 0)
    private suspend fun todos() = TodoWidget.pick(c.notes.todos().first(), false)
    private fun look(v: android.widget.RemoteViews) = v.apply(app, FrameLayout(app)).let { it.findViewById<TextView>(R.id.title).text.toString() to it.findViewById<TextView>(R.id.empty) }

    @Test fun toDosAreTickedOnTheHomeScreen() = test {
        c.vault.load(); c.vault.create("password")
        val a = c.notes.create("Shop", Markdown.parse("- [ ] Milk\n- [x] Eggs\n- [ ] Rice")); c.notes.create("ផ្ទះ", Markdown.parse("- [ ] លាងចាន")); c.notes.create("Secret", Markdown.parse("- [ ] hidden"), isPrivate = true)
        val old = c.notes.create("Old", Markdown.parse("- [ ] archived")); c.notes.archive(listOf(old.id), true); val gone = c.notes.create("Gone", Markdown.parse("- [ ] deleted")); c.notes.trash(listOf(gone.id))
        var l = todos(); assertEquals(3, l.left); assertEquals(setOf("Milk", "Rice", "លាងចាន"), l.rows!!.filter { !it.t.done }.map { it.t.text }.toSet()); assertEquals(listOf("Eggs"), l.rows!!.filter { it.t.done }.map { it.t.text }); assertTrue("finished lines stand at the end", l.rows!!.last().t.done)
        for (g in listOf(true, false)) { val (title, empty) = look(TodoWidget.views(app, TodoWidget.pick(c.notes.todos().first(), false, g))); assertTrue(title, title.contains("3")); assertEquals(android.view.View.GONE, empty.visibility) }
        // A tick from the home screen, and taking it back.
        val milk = l.rows!!.single { it.t.text == "Milk" }; assertEquals(a.id, milk.note); TodoWidget.tick(c, milk.note, milk.t, true); l = todos(); assertEquals(2, l.left); assertTrue(l.rows!!.single { it.t.text == "Milk" }.t.done)
        TodoWidget.tick(c, milk.note, plain.copy(text = "Milk"), false); assertEquals(3, todos().left)
        // A line that is no longer there, and a note that is private, stay untouched.
        TodoWidget.tick(c, milk.note, plain.copy(text = "Bread"), true); assertEquals(3, todos().left); val secret = c.notes.active.first().single { it.title == "Secret" }; TodoWidget.tick(c, secret.id, plain.copy(text = "hidden"), true); assertEquals(0, c.notes.item(secret.id)!!.checkDone)
        // With the lock on, nothing is shown and nothing is ticked.
        c.settings.setAppLock(true); TodoWidget.tick(c, milk.note, milk.t, true); assertEquals(3, todos().left); val shut = TodoWidget.pick(c.notes.todos().first(), true); assertNull(shut.rows); val (title, empty) = look(TodoWidget.views(app, shut)); assertEquals(app.getString(R.string.todo), title); assertEquals(app.getString(R.string.widget_locked), empty.text)
        c.settings.setAppLock(false); assertEquals(app.getString(R.string.todo_empty), look(TodoWidget.views(app, TodoWidget.pick(emptyList(), false))).second.text)
    }

    @Test fun aToDoTypedOnTheHomeScreenGoesToTheList() {
        fun type(t: String) { val a = Robolectric.buildActivity(QuickNoteActivity::class.java, QuickNoteActivity.intent(app, true)).create().start(); a.get().text = t; a.stop().destroy() }
        type("Buy stamps"); waitUntil { all().size == 1 }; type("Call Dara\n\nបង់ថ្លៃភ្លើង"); waitUntil { all().single().checkTotal == 3 }
        assertEquals(listOf("Call Dara", "បង់ថ្លៃភ្លើង", "Buy stamps"), kotlinx.coroutines.runBlocking { todos().rows!!.map { it.t.text } })
    }

    @Test fun folderWidgetsShowOnlyWhatTheyMay() = test {
        c.vault.load(); c.vault.create("password"); val a = c.folders.create("Work"); val inner = c.folders.create("Inner", a.id); val b = c.folders.create("Travel")
        c.notes.create("in Work", text("1"), a.id); c.notes.create("in Inner", text("2"), inner.id); c.notes.create("in Travel", text("3"), b.id); c.notes.create("Secret", text("4"), a.id, isPrivate = true)
        val notes = c.notes.active.first(); val tree = c.folders.currentTree()
        val w = FolderWidget.pick(notes, tree, a.id, false); assertEquals("Work", w.folder!!.name); assertEquals(listOf("in Work"), w.rows!!.map { it.title }); assertEquals("Work", look(FolderWidget.views(app, 7, w)).first)
        assertEquals(app.getString(R.string.widget_choose), look(FolderWidget.views(app, 7, FolderWidget.pick(notes, tree, null, false))).second.text); assertEquals(app.getString(R.string.widget_folder_gone), look(FolderWidget.views(app, 7, FolderWidget.pick(notes, tree, "gone", false))).second.text)
        val shut = look(FolderWidget.views(app, 7, FolderWidget.pick(notes, tree, a.id, true))); assertFalse("the name of the folder is hidden too", shut.first.contains("Work")); assertEquals(app.getString(R.string.widget_locked), shut.second.text)
        // The choice is kept for each widget by itself and goes with it.
        FolderWidget.choose(c, 7, a.id); FolderWidget.choose(c, 8, b.id); assertEquals(a.id, FolderWidget.chosen(app, 7)); FolderWidget().onDeleted(app, intArrayOf(7)); assertNull(FolderWidget.chosen(app, 7)); assertEquals(b.id, FolderWidget.chosen(app, 8))
        val all = FoldersWidget.pick(notes, tree, false)!!; assertEquals(setOf("Work" to 2, "Inner" to 1, "Travel" to 1), all.map { it.folder.name to it.count }.toSet()); assertEquals(1, all.single { it.folder.name == "Inner" }.depth)
        assertNull(FoldersWidget.pick(notes, tree, true)); assertEquals(app.getString(R.string.widget_locked), look(FoldersWidget.views(app, null)).second.text); assertEquals(android.view.View.GONE, look(FoldersWidget.views(app, all, true)).second.visibility)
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
