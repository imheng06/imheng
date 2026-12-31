package app.mynotes

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.mynotes.backup.*
import app.mynotes.data.db.AppDatabase
import app.mynotes.data.db.MoneyEntry
import app.mynotes.domain.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import kotlin.random.Random

@RunWith(AndroidJUnit4::class)
class BackupTest {
    private val a = app.container
    /** A second phone. The app holds one set of files per phone, so this one gets its own folder. */
    private val b by lazy { other("b") }
    private fun other(name: String): AppContainer {
        val ctx = object : android.content.ContextWrapper(app) {
            val dir = java.io.File(app.dataDir, name).apply { mkdirs() }
            override fun getFilesDir() = java.io.File(dir, "files").apply { mkdirs() }
            override fun getNoBackupFilesDir() = java.io.File(dir, "nb").apply { mkdirs() }
            override fun getCacheDir() = java.io.File(dir, "cache").apply { mkdirs() }
            override fun getApplicationContext() = this
        }
        return AppContainer(ctx, AppDatabase.open(app, "$name.db"), FakeBox)
    }

    private suspend fun export(c: AppContainer, pw: String? = null) = ByteArrayOutputStream().also { c.backup.export(it, pw) }.toByteArray()
    private suspend fun restore(c: AppContainer, x: ByteArray, pw: String? = null, p: ConflictPolicy = ConflictPolicy.KEEP_BOTH, vault: String? = null): RestoreReport {
        val v = c.backup.inspect(x.inputStream(), pw); return c.backup.restore(x.inputStream(), pw, v, p, vault)
    }
    private suspend fun problem(f: suspend () -> Unit): BackupProblem? = try { f(); null } catch (e: BackupException) { e.problem }

    private suspend fun fill() {
        val f = a.folders.create("ការងារ", null, 2); val g = a.folders.create("Inner", f.id)
        val n = a.notes.create("Rich", RichDoc(blocks = listOf(Block(BlockType.CHECK, true, listOf(Run("ធ្វើ", bold = true))), Block(BlockType.HEADING, false, listOf(Run("H"))))), g.id)
        a.notes.attach(n.id, a.files.stage(ByteArray(300_000) { (it * 7).toByte() }.inputStream()), "ឯកសារ.pdf", "application/pdf")
        a.notes.setPinned(listOf(n.id), true)
        val t = a.notes.create("Trashed", text("old")); a.notes.trash(listOf(t.id))
        a.vault.load(); a.vault.create("vaultpw"); val p = a.notes.create("Private", text("hidden"), isPrivate = true)
        a.notes.attach(p.id, a.files.stage("private file".byteInputStream(), encrypt = true), "p.pdf", "application/pdf")
    }

    @Test fun moveToANewPhone() = test {
        fill()
        for (pw in listOf(null, "backup password")) {
            a.vault.lock()
            val x = export(a, pw)
            val c = other("new$pw"); c.vault.load()
            val r = restore(c, x, pw)
            assertEquals(3, r.added); assertTrue(r.adoptedVault)
            val rich = c.notes.active.first().single { it.title == "Rich" }
            assertTrue(rich.pinned); assertEquals(1, rich.checkDone); assertEquals("ការងារ / Inner", c.folders.currentTree().pathName(rich.folderId))
            val file = c.notes.attachmentsNow(rich.id).single(); assertEquals("ឯកសារ.pdf", file.name)
            assertArrayEquals(ByteArray(300_000) { (it * 7).toByte() }, c.files.open(c.notes.attachmentEntity(file.id)!!).use { it.readBytes() })
            assertEquals(1, c.notes.trash.first().size)
            val secret = c.notes.active.first().single { it.isPrivate }; assertTrue(secret.locked)
            assertTrue(c.vault.unlock("vaultpw")); assertEquals("hidden", c.notes.load(secret.id)!!.doc.plainText)
            assertEquals("private file", c.files.open(c.notes.attachmentEntity(c.notes.attachmentsNow(secret.id).single().id)!!).use { it.readBytes().decodeToString() })
            // A second restore must not add anything.
            assertEquals(0, restore(c, x, pw).let { it.added + it.copied + it.replaced })
            assertEquals(2, c.folders.currentTree().folders.size)
        }
    }

    @Test fun protectedBackupHidesEverythingAndChecksPassword() = test {
        a.notes.create("visibletitle", text("visiblebody"))
        val x = export(a, "pass1234")
        assertFalse(x.toString(Charsets.ISO_8859_1).contains("visible"))
        assertEquals(BackupProblem.NEEDS_PASSWORD, problem { a.backup.inspect(x.inputStream(), null) })
        assertEquals(BackupProblem.WRONG_PASSWORD, problem { a.backup.inspect(x.inputStream(), "nope") })
        assertEquals(1, a.backup.inspect(x.inputStream(), "pass1234").status.size)
    }

    @Test fun damagedFilesChangeNothing() = test {
        fill(); b.vault.load(); val kept = b.notes.create("mine", text("keep"))
        val rnd = Random(3)
        for (pw in listOf(null, "backup password")) {
            val x = export(a, pw); val good = b.backup.inspect(x.inputStream(), pw)
            repeat(40) { i ->
                val bad = if (i % 2 == 0) x.copyOf(rnd.nextInt(x.size)) else x.copyOf().also { val p = rnd.nextInt(x.size); it[p] = (it[p].toInt() xor (1 shl rnd.nextInt(8))).toByte() }
                val res = try { assertEquals("content was verified", good.status, b.backup.inspect(bad.inputStream(), pw).status); "read" } catch (e: BackupException) { "refused" }
                // Bytes without content, such as ZIP time stamps or its closing index, may differ.
                if (res == "refused") {
                    // Even if the file breaks between preview and restore, the phone stays as it was.
                    assertTrue(runCatching { b.backup.restore(bad.inputStream(), pw, good, ConflictPolicy.USE_BACKUP) }.isFailure)
                    assertEquals(listOf(kept.id), b.notes.active.first().map { it.id }); assertEquals(0, b.notes.trash.first().size)
                    assertEquals(0, b.folders.currentTree().folders.size); assertEquals(0, b.files.dir.walk().count { it.isFile }); assertNull(b.vault.sealedKey)
                }
            }
        }
    }

    @Test fun otherFilesAreRefused() = test {
        assertEquals(BackupProblem.NOT_A_BACKUP, problem { a.backup.inspect("hello".byteInputStream(), null) })
        assertEquals(BackupProblem.NOT_A_BACKUP, problem { a.backup.inspect(ByteArray(0).inputStream(), null) })
        fun zip(name: String, body: String) = ByteArrayOutputStream().also { o -> java.util.zip.ZipOutputStream(o).use { it.putNextEntry(java.util.zip.ZipEntry(name)); it.write(body.toByteArray()); it.closeEntry() } }.toByteArray()
        assertEquals(BackupProblem.NOT_A_BACKUP, problem { a.backup.inspect(zip("word/document.xml", "x").inputStream(), null) })
        assertEquals(BackupProblem.NOT_A_BACKUP, problem { a.backup.inspect(zip("manifest.json", "{}").inputStream(), null) })
        assertEquals(BackupProblem.NEWER_VERSION, problem { a.backup.inspect(zip("manifest.json", """{"format":"mynotes-backup","version":9,"createdAt":1,"appVersion":"9","notes":0,"folders":0,"files":0,"fileBytes":0}""").inputStream(), null) })
    }

    @Test fun conflictsNeverOverwriteSilently() = test {
        val n = a.notes.create("Doc", text("from backup")); val x = export(a)
        a.notes.save(n.id, 1, "Doc", text("newer on phone"))
        assertEquals(1, a.backup.inspect(x.inputStream(), null).count(NoteStatus.DIFFERENT))
        restore(a, x, p = ConflictPolicy.KEEP_PHONE); assertEquals(listOf("newer on phone"), bodies())
        restore(a, x, p = ConflictPolicy.KEEP_BOTH); assertEquals(setOf("newer on phone", "from backup"), bodies().toSet())
        restore(a, x, p = ConflictPolicy.USE_BACKUP); assertEquals("from backup", a.notes.load(n.id)!!.doc.plainText)
        assertEquals("replaced version is in Trash", "newer on phone", a.notes.load(a.notes.trash.first().single().id)!!.doc.plainText)
    }
    private suspend fun bodies() = a.notes.active.first().map { a.notes.load(it.id)!!.doc.plainText }

    @Test fun privateNotesFromAnotherVault() = test {
        fill(); val x = export(a)
        b.vault.load(); b.vault.create("other password")
        assertEquals(1, restore(b, x).privateSkipped)
        assertTrue(b.notes.active.first().none { it.isPrivate })
        assertEquals(BackupProblem.WRONG_PASSWORD, problem { restore(b, x, vault = "bad") })
        val r = restore(b, x, vault = "vaultpw"); assertEquals(1, r.added)
        b.vault.lock(); assertTrue(b.vault.unlock("other password"))
        val p = b.notes.active.first().single { it.isPrivate }; assertEquals("Private", p.title); assertEquals("hidden", b.notes.load(p.id)!!.doc.plainText)
        assertEquals("private file", b.files.open(b.notes.attachmentEntity(b.notes.attachmentsNow(p.id).single().id)!!).use { it.readBytes().decodeToString() })
    }

    @Test fun missingFileIsReportedNotFatal() = test {
        val n = a.notes.create("t", text("x")); a.notes.attach(n.id, a.files.stage("a".byteInputStream()), "a.pdf", "application/pdf")
        a.files.dir.walk().filter { it.isFile }.forEach { it.delete() }
        val o = ByteArrayOutputStream(); assertEquals(1, a.backup.export(o, null).missingFiles)
        assertEquals(1, a.backup.inspect(o.toByteArray().inputStream(), null).status.size)
    }

    @Test fun interruptedReadChangesNothing() = test {
        fill(); val x = export(a); val v = b.backup.inspect(x.inputStream(), null)
        val dying = object : InputStream() {
            val i = ByteArrayInputStream(x); var n = 0
            override fun read(): Int { if (++n > x.size / 2) throw java.io.IOException("unplugged"); return i.read() }
        }
        assertTrue(runCatching { b.backup.restore(dying, null, v, ConflictPolicy.KEEP_BOTH) }.isFailure)
        assertEquals(0, b.notes.active.first().size); assertEquals(0, b.folders.currentTree().folders.size)
    }

    @Test fun theMoneyBookMovesToo() = test {
        val day = java.time.LocalDate.of(2026, 3, 15); fun entry(id: String, amount: Long, note: String) = MoneyEntry(id, 1, amount, "USD", "e-food", "a-cash", day = day.toEpochDay().toInt(), minute = 5, note = note, createdAt = 0, updatedAt = 0)
        a.money.open(day); a.money.saveName("e-food", 1, "អាហារ", "🍚"); val own = a.money.saveName(null, 1, "Cat", "🐈")
        val photo = a.files.commit(a.files.stage("receipt".byteInputStream()))
        a.money.save(entry("one", 1_250, "Lunch").copy(photo = photo), null, day); a.money.save(entry("two", 900, "Cat food").copy(category = own), Every.MONTH, day)
        suspend fun all(c: AppContainer) = c.db.money().all().associate { it.id to it.amount }
        val x = export(a, "pw"); assertEquals(2, b.backup.inspect(x.inputStream(), "pw").manifest.money)
        assertEquals(2, restore(b, x, "pw").money); assertEquals(mapOf("one" to 1_250L, "two" to 900L), all(b))
        assertEquals("receipt", b.files.file(b.money.get("one")!!.photo!!).readText()); assertEquals("អាហារ", b.db.money().names().first { it.id == "e-food" }.name); assertTrue(b.db.money().names().any { it.id == own }); assertEquals(1, b.db.money().repeats().size)
        // The photo survives the cleaning at the start of the app.
        b.files.file(b.money.get("one")!!.photo!!).setLastModified(0); b.notes.sweepFiles(); assertTrue(b.files.file(b.money.get("one")!!.photo!!).isFile)
        // Again changes nothing. What was changed later on the phone stays, whatever is chosen for notes: an amount must not be counted twice.
        assertEquals(0, restore(b, x, "pw").money)
        b.money.save(b.money.get("one")!!.copy(amount = 2_000), null, day); for (p in ConflictPolicy.entries) assertEquals(0, restore(b, x, "pw", p).money)
        assertEquals(mapOf("one" to 2_000L, "two" to 900L), all(b))
        // Both phones write next month's entry by themselves. It is one entry.
        val next = day.plusMonths(1); a.money.open(next); b.money.open(next); assertEquals(3, all(b).size); restore(b, export(a)); assertEquals(3, all(b).size)
        // A backup of some folders is about notes only.
        val part = ByteArrayOutputStream().also { a.backup.export(it, null, setOf("")) }.toByteArray(); assertEquals(0, b.backup.inspect(part.inputStream(), null).manifest.money)
    }
}
