package app.mynotes

import app.mynotes.domain.Run
import app.mynotes.domain.BlockType
import app.mynotes.domain.Block
import app.mynotes.domain.RichDoc
import androidx.room.withTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.mynotes.data.FolderDeletion
import app.mynotes.data.FolderTree
import app.mynotes.data.NoteRepository
import app.mynotes.data.SearchResult
import app.mynotes.data.db.AppDatabase
import app.mynotes.data.db.FolderEntity
import app.mynotes.security.VaultState
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class NotesTest {
    private val c = app.container
    private suspend fun find(q: String): List<SearchResult> = c.notes.search(q, c.folders.currentTree())

    @Test fun createEditAndUnchangedSave() = test {
        val n = c.notes.create("A\nB", text("one"))
        assertEquals("A B", n.title)
        val s = c.notes.save(n.id, 1, "A B", text("one"))!!
        assertEquals("unchanged content is not a new revision", 1, s.rev)
        assertEquals(2, c.notes.save(n.id, 1, "A", text("two"))!!.rev)
        assertEquals("two", c.notes.load(n.id)!!.doc.plainText)
        assertNull(c.notes.save("missing", 1, "x", text("y")))
    }

    @Test fun twoWritersLoseNothing() = test {
        val n = c.notes.create("Plan", text("start"))
        c.notes.edit(n.id) { it.copy(doc = text("from Claude")) }
        val r = c.notes.save(n.id, 1, "Plan", text("from user"))!!
        assertEquals("from user", c.notes.load(n.id)!!.doc.plainText)
        assertEquals("from Claude", c.notes.load(r.conflictCopyId!!)!!.doc.plainText)
    }

    @Test fun trashRestoreAndPurgeAfter30Days() = test {
        // Starts today, because the app itself clears old trash by the real clock while this test runs.
        var t = System.currentTimeMillis()
        val repo = NoteRepository(c.db, c.files, c.vault) { t }
        val a = repo.create("a", text("")); val b = repo.create("b", text(""))
        repo.trash(listOf(a.id)); t += 29 * NoteRepository.DAY; repo.trash(listOf(b.id))
        repo.purgeExpired(); assertEquals(2, repo.trash.first().size)
        t += 2 * NoteRepository.DAY; repo.purgeExpired()
        assertEquals(listOf(b.id), repo.trash.first().map { it.id })
        repo.restore(listOf(b.id)); assertEquals(listOf(b.id), repo.active.first().map { it.id })
    }

    @Test fun deleteForeverRemovesFilesAndText() = test {
        val secret = "zebraquartz"
        val n = c.notes.create("t", text(secret))
        c.notes.attach(n.id, c.files.stage("filecontent".byteInputStream()), "a.pdf", "application/pdf")
        assertEquals(1, c.files.dir.listFiles()!!.count { it.isFile })
        c.notes.deleteForever(listOf(n.id)); c.db.flushLog()
        assertEquals(0, c.files.dir.listFiles()!!.count { it.isFile })
        assertFalse(databaseContains(secret))
    }

    @Test fun foldersNestMoveAndRefuseLoops() = test {
        val a = c.folders.create("School"); val b = c.folders.create("MK310", a.id); val d = c.folders.create("Week 1", b.id)
        assertFalse(c.folders.move(a.id, d.id)); assertFalse(c.folders.move(a.id, a.id))
        assertEquals("School / MK310 / Week 1", c.folders.currentTree().pathName(d.id))
        c.folders.update(b.id) { it.copy(name = "  MK 311 ", color = 3, pinned = true) }
        assertEquals("MK 311", c.folders.get(b.id)!!.name)
        assertTrue(c.folders.move(d.id, null))
    }

    @Test fun deletingAFolderNeverLosesNotes() = test {
        val a = c.folders.create("A"); val b = c.folders.create("B", a.id); val x = c.folders.create("X")
        val n1 = c.notes.create("n1", text("1"), a.id); val n2 = c.notes.create("n2", text("2"), b.id)
        c.folders.delete(a.id, FolderDeletion.MoveNotes(x.id))
        assertEquals(x.id, c.notes.load(n1.id)!!.folderId); assertEquals(b.id, c.notes.load(n2.id)!!.folderId)
        assertNull("subfolder moves up", c.folders.get(b.id)!!.parentId)
        c.folders.delete(b.id, FolderDeletion.TrashNotes)
        assertEquals(listOf(n2.id), c.notes.trash.first().map { it.id })
        c.notes.restore(listOf(n2.id)); assertEquals("2", c.notes.load(n2.id)!!.doc.plainText)
    }

    @Test fun searchFindsTitleTextFolderAttachmentAndKhmer() = test {
        val f = c.folders.create("Marketing 50%")
        val n = c.notes.create("ផែនការអាជីវកម្ម", text("ថ្ងៃនេះខ្ញុំទៅរៀននៅសាលា", "Café résumé"), f.id)
        val m = c.notes.create("Other", text("nothing"))
        c.notes.attach(m.id, c.files.stage("x".byteInputStream()), "Lecture_Slides.pdf", "application/pdf")
        for (q in listOf("អាជីវកម្ម", "រៀន", "រៀន\u200Bនៅ", "cafe", "RESUME", "marketing", "50%", "marketing រៀន")) assertEquals(q, listOf(n.id), find(q).map { it.note.id })
        assertEquals(listOf(m.id), find("lecture_sl").map { it.note.id })
        assertTrue(find("50_").isEmpty()); assertTrue(find("' OR 1=1 --").isEmpty()); assertTrue(find("   ").isEmpty())
        c.notes.trash(listOf(n.id)); assertTrue(find("cafe").isEmpty())
    }

    @Test fun titleMatchesComeFirst() = test {
        c.notes.create("x", text("budget")); val t = c.notes.create("Budget", text("")); c.notes.create("y", text("budget"))
        assertEquals(t.id, find("budget").first().note.id)
    }

    @Test fun thousandsOfNotesStayFast() = test {
        val body = "Lorem ipsum ខ្ញុំចូលចិត្តរៀន dolor sit amet. ".repeat(40)
        c.db.withTransaction { repeat(5000) { i -> c.notes.create("Note $i", text(body, "unique$i")) } }
        val t0 = System.nanoTime(); val l = c.notes.active.first(); val t1 = System.nanoTime()
        val r = find("unique4321"); val t2 = System.nanoTime(); find("រៀន"); val t3 = System.nanoTime()
        println("PERF 5000 notes: list ${(t1 - t0) / 1_000_000} ms, search rare ${(t2 - t1) / 1_000_000} ms, search common ${(t3 - t2) / 1_000_000} ms")
        assertEquals(5000, l.size); assertEquals(1, r.size)
        assertTrue((t1 - t0) < 3e9); assertTrue((t2 - t1) < 3e9)
    }

    // --- Private notes ---

    private fun databaseContains(s: String): Boolean = app.getDatabasePath("mynotes.db").parentFile!!.listFiles()!!.any { f -> f.isFile && f.readBytes().toString(Charsets.ISO_8859_1).let { b -> b.contains(s) || b.contains(s.toByteArray(Charsets.UTF_16LE).toString(Charsets.ISO_8859_1)) } }
    private fun filesContain(s: String): Boolean = c.files.dir.walk().any { it.isFile && it.readText(Charsets.ISO_8859_1).contains(s) }

    @Test fun privateNotesAreReallyEncrypted() = test {
        val body = "supersecretbody"; val title = "secrettitle"; val file = "secretfilecontent"
        val n = c.notes.create(title, text(body))
        c.notes.attach(n.id, c.files.stage(file.byteInputStream()), "secretname.pdf", "application/pdf")
        c.vault.load(); c.vault.create("correct horse"); c.db.flushLog()
        assertTrue("test can see plain text", databaseContains(body) && filesContain(file))
        val f = c.db.attachments().forNote(n.id).single().fileName; c.files.previews.mkdirs(); java.io.File(c.files.previews, "$f-240-").writeText("picture")
        c.notes.setPrivate(n.id, true); assertEquals(0, c.files.previews.list()!!.size)
        for (s in listOf(body, title, "secretname")) assertFalse(s, databaseContains(s))
        assertFalse(filesContain(file))
        assertEquals(body, c.notes.load(n.id)!!.doc.plainText)
        assertEquals(1, find("supersecret").size)

        c.vault.lock()
        assertTrue(runCatching { c.notes.load(n.id) }.isFailure)
        val item = c.notes.active.first().single(); assertTrue(item.locked && item.title.isEmpty() && item.preview.isEmpty())
        assertTrue(find("supersecret").isEmpty()); assertTrue(find("secrettitle").isEmpty())
        assertFalse(c.vault.unlock("wrong horse")); assertTrue(c.vault.unlock("correct horse"))

        c.vault.changePassword("new password"); c.vault.lock()
        assertFalse(c.vault.unlock("correct horse")); assertTrue(c.vault.unlock("new password"))
        c.notes.save(n.id, 2, title, text("edited secret")); assertEquals("edited secret", c.notes.load(n.id)!!.doc.plainText)
        c.notes.setPrivate(n.id, false); c.vault.lock()
        assertEquals("edited secret", c.notes.load(n.id)!!.doc.plainText)
        assertEquals("secretname.pdf", c.notes.attachmentsNow(n.id).single().name)
        assertEquals(file, c.files.open(c.notes.attachmentEntity(c.notes.attachmentsNow(n.id).single().id)!!).use { it.readBytes().decodeToString() })
    }

    @Test fun collapsingASectionIsKeptButIsNoEdit() = test {
        fun doc(folded: Boolean) = RichDoc(blocks = listOf(Block(BlockType.HEADING, runs = listOf(Run("H")), folded = folded)) + text("below").blocks)
        val n = c.notes.create("t", doc(false)); Thread.sleep(5)
        val r = c.notes.save(n.id, n.rev, "t", doc(true))!!; assertEquals(n.updatedAt, r.updatedAt); assertTrue(c.notes.load(n.id)!!.doc.blocks[0].folded)
        assertTrue(c.notes.save(n.id, r.rev, "t2", doc(true))!!.updatedAt > n.updatedAt)
    }

    @Test fun nothingCanBeMovedIntoASmartFolder() = test {
        val smart = c.folders.create("Smart"); c.folders.update(smart.id) { it.copy(rule = "{}") }
        val a = c.folders.create("A"); val n = c.notes.create("t", text("x"), a.id)
        c.notes.move(listOf(n.id), smart.id); assertEquals(a.id, c.notes.load(n.id)!!.folderId)
        c.folders.delete(a.id, FolderDeletion.MoveNotes(smart.id)); assertNull(c.notes.load(n.id)!!.folderId); assertNull(c.notes.load(n.id)!!.let { x -> c.notes.trash.first().firstOrNull { it.id == x.id } })
    }

    @Test fun aNoteWithOnlyAFileIsCalledLikeTheFile() = test {
        val n = c.notes.create("", text("")); c.notes.attach(n.id, c.files.stage("x".byteInputStream()), "exam.pdf", "application/pdf")
        assertEquals("exam.pdf", c.notes.active.first().single().heading)
        c.vault.load(); c.vault.create("correct horse"); c.notes.setPrivate(n.id, true); c.vault.lock()
        assertEquals("", c.notes.active.first().single().heading)
    }

    @Test fun nothingOfAnEditedNoteIsLeftAfterLockingIt() = test {
        // Many edits of different lengths move the text around in the database file, like real use does.
        val many = List(40) { c.notes.create("note $it", text("filler ".repeat(it * 20))) }
        val n = c.notes.create("t", text("hiddenphrase")); var rev = 1
        for (i in 1..30) { c.notes.save(n.id, rev++, "t", text("hiddenphrase ".repeat(i * 7 % 50 + 1))); c.notes.save(many[i].id, 1, "x", text("other ".repeat(i * 30))) }
        c.vault.load(); c.vault.create("correct horse"); c.notes.setPrivate(n.id, true)
        assertFalse(databaseContains("hiddenphrase")); assertTrue(c.db.flushLog())
        c.db.openHelper.writableDatabase.query("PRAGMA secure_delete").use { it.moveToFirst(); assertEquals(1, it.getInt(0)) }
    }

    @Test fun vaultSurvivesRestart() = test {
        c.vault.load(); assertEquals(VaultState.NOT_SET_UP, c.vault.state.value)
        c.vault.create("password1"); val n = c.notes.create("p", text("hidden"), isPrivate = true)
        c.db.close()
        val again = AppContainer(app.applicationContext, AppDatabase.open(app), FakeBox).also { it.vault.load() }
        assertEquals(VaultState.LOCKED, again.vault.state.value)
        assertTrue(again.vault.unlock("password1")); assertEquals("hidden", again.notes.load(n.id)!!.doc.plainText)
    }

    @Test fun sweepKeepsUsedFiles() = test {
        val n = c.notes.create("t", text("")); c.notes.attach(n.id, c.files.stage("a".byteInputStream()), "a", "image/png")
        val orphan = File(c.files.dir, "orphan").apply { writeText("x"); setLastModified(1000) }
        c.files.dir.listFiles()!!.forEach { it.setLastModified(1000) }
        c.notes.sweepFiles()
        assertFalse(orphan.exists()); assertEquals(1, c.files.dir.listFiles()!!.count { it.isFile })
    }

    @Test fun treeToleratesDamage() {
        fun f(id: String, p: String?) = FolderEntity(id, p, id, 0, createdAt = 0, updatedAt = 0)
        val t = FolderTree(listOf(f("a", "b"), f("b", "a"), f("c", "gone")))
        assertEquals(3, t.flattened().size); assertEquals(2, t.path("a").size); assertEquals(setOf("a", "b"), t.subtree("a"))
    }
}

