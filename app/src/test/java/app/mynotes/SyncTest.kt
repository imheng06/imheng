package app.mynotes

import okhttp3.ResponseBody.Companion.toResponseBody
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.Json
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import android.content.Context
import android.content.ContextWrapper
import app.mynotes.cloud.CloudApi
import app.mynotes.cloud.CloudException
import app.mynotes.cloud.SyncEngine
import app.mynotes.cloud.SyncReport
import app.mynotes.data.FolderDeletion
import app.mynotes.data.FolderRepository
import app.mynotes.data.NoteRepository
import app.mynotes.data.db.AppDatabase
import app.mynotes.data.files.AttachmentStore
import app.mynotes.domain.RichDoc
import app.mynotes.security.Vault
import app.mynotes.security.VaultState
import kotlinx.coroutines.flow.first
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNotNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import kotlin.random.Random

/**
 * Two phones against the real server from cloud/, started on this computer (see docs/BUILD.md). Without
 * -Pcloud.url these tests are reported as skipped, not as passed.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = TestApp::class)
class SyncTest {
    private val url: String? = System.getProperty("cloud.url")
    private val pw = "correct horse battery"
    private val phones = ArrayList<Phone>()

    private inner class Phone(val name: String) {
        val dir = File(app.cacheDir, "phone-$name-${System.nanoTime()}").apply { mkdirs() }
        val ctx: Context = object : ContextWrapper(app) { override fun getFilesDir() = dir }
        val db = AppDatabase.open(app, null); val vault = Vault(db.misc()); val files = AttachmentStore(ctx, vault)
        val notes = NoteRepository(db, files, vault); val folders = FolderRepository(db); val engine = SyncEngine(db, files, vault)
        /** Counts down with every request; at 0 the connection breaks, before or after the server got the request. */
        var breakAt = -1; var answerLost = false; var requests = 0; var filesFull = false
        val http = CloudApi.client().newBuilder().addInterceptor { c ->
            requests++
            if (filesFull && c.request().method == "PUT") return@addInterceptor okhttp3.Response.Builder().request(c.request()).protocol(okhttp3.Protocol.HTTP_1_1).code(507).message("").body("""{"error":"files_full"}""".toResponseBody()).build()
            if (breakAt == 0 && !answerLost) throw IOException("no network")
            val r = c.proceed(c.request())
            if (breakAt == 0) { r.close(); throw IOException("answer lost") }
            if (breakAt > 0) breakAt--
            r
        }.build()
        lateinit var api: CloudApi
        init { phones.add(this) }
        suspend fun join(): Phone { vault.load(); val a = CloudApi(http, url!!); val s = if (a.hasAccount()) a.login(pw, name) else a.create("test-setup-code-1234", pw, name); engine.reset(); api = CloudApi(http, url, s.token); return this }
        suspend fun sync(wifi: Boolean = true): SyncReport = engine.run(api, wifi)
        suspend fun add(title: String, doc: RichDoc, folder: String? = null) = notes.create(title, doc, folder).id
        suspend fun titles() = (notes.active.first() ).map { it.title }.sorted()
        suspend fun body(id: String) = notes.load(id)?.doc?.plainText
        suspend fun write(id: String, vararg l: String) { val n = notes.load(id)!!; notes.save(id, n.rev, n.title, text(*l)) }
        suspend fun attach(id: String, bytes: ByteArray, name: String = "f.bin") = notes.attach(id, files.stage(bytes.inputStream(), notes.load(id)!!.isPrivate), name, "application/octet-stream")
        suspend fun bytes(noteId: String): List<ByteArray> = db.attachments().forNote(noteId).map { a -> files.open(a).use { it.readBytes() } }
        suspend fun clean() { assertEquals("$name has nothing left to send", emptyList<String>(), db.sync().dirty().map { it.key }); assertEquals(0, db.sync().pending().size) }
    }

    @Before fun start() {
        assumeNotNull(url)
        test { val h = CloudApi(CloudApi.client(), url!!); if (h.hasAccount()) { val t = h.login(pw, "x"); CloudApi(CloudApi.client(), url, t.token).erase(pw) } }
    }
    @After fun stop() { phones.forEach { it.db.close(); it.dir.deleteRecursively() } }

    @Test fun everythingArrivesOnTheOtherPhone() = test {
        val a = Phone("A").join(); val b = Phone("B").join()
        val f = a.folders.create("ការងារ Work", null, 3); val g = a.folders.create("Inner", f.id)
        val id = a.add("Title ចំណងជើង", RichDoc.fromJson("""{"blocks":[{"t":"HEADING","s":[{"x":"Head"}]},{"t":"CHECK","c":true,"s":[{"x":"done","b":true}]},{"s":[{"x":"plain"}]}]}"""), g.id)
        a.notes.setPinned(listOf(id), true); a.notes.setIcon(id, "🌿")
        val big = Random(1).nextBytes(2_500_000); a.attach(id, big, "ឯកសារ.bin"); a.attach(id, ByteArray(0), "empty")
        val old = a.add("Old", text("x"), null); a.notes.trash(listOf(old)); val ar = a.add("Archived", text("y"), null); a.notes.archive(listOf(ar), true)
        a.sync(); val r = b.sync(); a.clean(); b.clean()
        assertEquals(0, r.failed); assertEquals(0, r.copies)
        for (t in listOf(a.db.notes(), b.db.notes())) assertNotNull(t.get(id))
        val (x, y) = listOf(a, b).map { it.db.notes().get(id)!!.let { n -> listOf(n.folderId, n.title, n.doc, n.plainText, n.searchTitle, n.searchText, n.preview, n.checkTotal, n.checkDone, n.pinned, n.tags, n.createdAt, n.updatedAt, n.position, n.paper, n.icon) } }
        assertEquals(x, y)
        assertEquals(a.db.notes().get(old)!!.deletedAt, b.db.notes().get(old)!!.deletedAt); assertTrue(b.db.notes().get(ar)!!.archived)
        assertEquals(a.db.folders().all().sortedBy { it.id }, b.db.folders().all().sortedBy { it.id })
        val files = b.bytes(id); assertTrue(files.any { it.contentEquals(big) }); assertTrue(files.any { it.isEmpty() })
        assertEquals(1, b.notes.search("ឯកសារ", b.folders.currentTree()).size)
        // Nothing changed, so nothing travels.
        assertEquals(0, a.sync().let { it.received + it.sent }); assertEquals(0, b.sync().let { it.received + it.sent })
    }

    @Test fun offlineChangesOfDifferentPartsAreJoined() = test {
        val a = Phone("A").join(); val b = Phone("B").join()
        val id = a.add("N", text("one", "two", "three", "four"), null); a.sync(); b.sync()
        a.write(id, "ONE", "two", "three", "four"); b.write(id, "one", "two", "three", "four", "five"); val f = b.folders.create("F"); b.notes.move(listOf(id), f.id)
        a.sync(); assertEquals(0, b.sync().copies); a.sync()
        for (p in listOf(a, b)) { assertEquals("ONE\ntwo\nthree\nfour\nfive", p.body(id)); assertEquals(f.id, p.notes.load(id)!!.folderId); assertEquals(1, p.titles().size); p.clean() }
    }

    @Test fun changesOfTheSameLineKeepBothVersions() = test {
        val a = Phone("A").join(); val b = Phone("B").join()
        val id = a.add("N", text("one"), null); val data = Random(2).nextBytes(5000); a.attach(id, data); a.sync(); b.sync()
        a.write(id, "from A"); b.write(id, "from B"); a.sync(); assertEquals(1, b.sync().copies); a.sync()
        for (p in listOf(a, b)) {
            assertEquals(listOf("N", "N (2)"), p.titles()); val copy = p.notes.active.first().first { it.title == "N (2)" }.id
            assertEquals("from A", p.body(id)); assertEquals("from B", p.body(copy)); assertArrayEquals(data, p.bytes(copy).single()); assertArrayEquals(data, p.bytes(id).single()); p.clean()
        }
    }

    @Test fun aDeletedNoteThatWasEditedElsewhereComesBackWithItsFiles() = test {
        val a = Phone("A").join(); val b = Phone("B").join(); val data = Random(3).nextBytes(700_000)
        val x = a.add("X", text("x"), null); val y = a.add("Y", text("y"), null); val z = a.add("Z", text("z"), null); for (i in listOf(x, y, z)) a.attach(i, data + i.toByteArray()); a.sync(); b.sync()
        a.notes.deleteForever(listOf(x, z)); b.write(x, "x", "more"); b.write(y, "y", "more"); a.sync(); b.sync(); a.sync() // B edited what A deleted
        b.notes.deleteForever(listOf(y)); a.write(y, "y", "again"); a.sync(); b.sync(); a.sync() // B deleted what A edited
        for (p in listOf(a, b)) { assertEquals(listOf("X", "Y"), p.titles()); assertEquals("x\nmore", p.body(x)); for (i in listOf(x, y)) assertArrayEquals(p.name, data + i.toByteArray(), p.bytes(i).single()); assertNull(p.notes.load(z)); p.clean() }
        assertEquals(2, b.dir.resolve("attachments").list()!!.size)
    }

    @Test fun aBrokenConnectionLosesAndDoublesNothing() = test {
        val a = Phone("A").join(); val b = Phone("B").join()
        val id = a.add("N", text("start"), null); a.attach(id, Random(4).nextBytes(2_200_000)); var breaks = 0
        for (lost in listOf(false, true)) for (at in 0..14) {
            a.write(id, "start", "step $lost $at"); if (at % 5 == 0) a.add("Extra $lost $at", text("e"), null)
            a.breakAt = at; a.answerLost = lost; try { a.sync() } catch (e: IOException) { breaks++ }
            a.write(id, "start", "step $lost $at", "typed after the break") // before the phone knows whether it arrived
            a.breakAt = -1; val r = a.sync(); assertEquals("break $at $lost", 0, r.copies)
        }
        b.sync(); assertTrue("$breaks", breaks >= 6)
        assertEquals("start\nstep true 14\ntyped after the break", b.body(id)); assertEquals(7, b.titles().size); assertArrayEquals(a.bytes(id).single(), b.bytes(id).single()); a.clean(); b.clean()
        // The same while receiving.
        val c = Phone("C").join()
        for (at in 0..8) for (lost in listOf(false, true)) { c.breakAt = at; c.answerLost = lost; try { c.sync() } catch (e: IOException) { /* expected */ } }
        c.breakAt = -1; c.sync(); assertEquals(b.titles(), c.titles()); assertArrayEquals(a.bytes(id).single(), c.bytes(id).single()); c.clean()
    }

    @Test fun privateNotesTravelOnlyEncrypted() = test {
        val a = Phone("A").join(); val b = Phone("B").join(); a.vault.create("vault password")
        val id = a.add("Secret title", text("secret words"), null); a.attach(id, "secret file".toByteArray(), "secret.txt"); a.notes.setPrivate(id, true); a.sync()
        val all = a.api.changes(0).items.joinToString { it.data.orEmpty() }
        assertFalse(all.contains("ecret title") || all.contains("secret words") || all.contains("secret.txt"))
        val blob = Regex("\"blob\":\"(\\w+)\"").find(all)!!.groupValues[1]; assertFalse(String(a.api.download(blob, 0).first, Charsets.ISO_8859_1).contains("secret file"))
        b.sync(); assertEquals(VaultState.LOCKED, b.vault.state.value); assertTrue(b.vault.unlock("vault password"))
        assertEquals("secret words", b.body(id)); assertEquals("Secret title", b.notes.load(id)!!.title); assertEquals("secret file", String(b.bytes(id).single())); assertEquals("secret.txt", b.notes.attachmentsNow(id).single().name)
        // Both phones change it: it cannot be joined, so both versions stay.
        a.write(id, "secret A"); b.write(id, "secret B"); a.sync(); assertEquals(1, b.sync().copies); a.sync()
        assertEquals(setOf("secret A", "secret B"), a.notes.active.first().map { a.body(it.id) }.toSet())
        // The password is changed on one phone and holds on the other.
        a.vault.changePassword("another password"); a.sync(); b.sync(); b.vault.lock(); assertFalse(b.vault.unlock("vault password")); assertTrue(b.vault.unlock("another password")); a.clean(); b.clean()
    }

    @Test fun lockingANoteLeavesNothingReadableInTheSyncMemory() = test {
        val a = Phone("A").join(); val b = Phone("B").join(); a.vault.create("vault password")
        suspend fun memory(p: Phone) = p.db.sync().run { listOf("n", "a").flatMap { k -> (p.db.notes().allIds() + p.db.notes().allIds().flatMap { n -> p.db.attachments().forNote(n).map { it.id } }).mapNotNull { state("$k:$it") } } }.joinToString { it.base + it.sent }
        val id = a.add("Secret title", text("secret words"), null); a.attach(id, "secret file".toByteArray(), "secret.txt"); a.sync(); b.sync(); b.vault.unlock("vault password")
        assertTrue("secret words" in memory(a) && "secret.txt" in memory(a))
        a.notes.setPrivate(id, true); memory(a).let { m -> assertTrue(m.isNotEmpty()); assertFalse(m, "ecret title" in m || "secret words" in m || "secret.txt" in m) }
        // The other phone only pinned it meanwhile: that is no conflict, and it is locked there too.
        b.notes.setPinned(listOf(id), true); b.sync(); assertEquals(0, a.sync().copies); assertTrue(a.db.notes().get(id)!!.isPrivate); assertTrue(a.db.notes().get(id)!!.pinned)
        assertEquals(0, b.sync().copies); assertTrue(b.db.notes().get(id)!!.isPrivate); assertEquals("secret words", b.body(id)); assertEquals("secret file", String(b.bytes(id).single())); a.clean(); b.clean()
        for (p in listOf(a, b)) memory(p).let { m -> assertFalse(m, "ecret title" in m || "secret words" in m || "secret.txt" in m) }
        // The answer of the cloud was lost before it was locked: still one note, and a locked one.
        val x = a.add("Second", text("other secret"), null); a.breakAt = 0; a.answerLost = true; runCatching { a.sync() }; a.breakAt = 1; runCatching { a.sync() }; a.breakAt = -1
        a.notes.setPrivate(x, true); assertEquals(0, a.sync().copies); b.sync(); assertEquals(2, b.notes.active.first().size); assertTrue(b.notes.active.first().all { it.isPrivate })
        // Changed elsewhere in the same moment: nothing is lost.
        val y = a.add("Third", text("one"), null); a.sync(); b.sync(); b.write(y, "two"); b.sync(); a.notes.setPrivate(y, true); assertEquals(1, a.sync().copies)
        assertEquals(setOf("one", "two"), a.notes.active.first().map { a.body(it.id) }.toSet() - setOf("secret words", "other secret"))
    }

    @Test fun aPhoneWithAnotherVaultKeepsItsPrivateNotes() = test {
        val a = Phone("A").join(); val b = Phone("B").join(); a.vault.create("password A"); b.vault.create("password B")
        val x = a.add("a", text("of A"), null); a.notes.setPrivate(x, true); val y = b.add("b", text("of B"), null); b.notes.setPrivate(y, true); b.add("open", text("o"), null)
        a.sync(); assertTrue(b.sync().otherVault); a.sync()
        assertEquals("of B", b.body(y)); assertNull(b.notes.load(x)); assertNull(a.notes.load(y)); assertTrue(b.vault.unlock("password B")); assertEquals(2, a.titles().size)
    }

    @Test fun signingInAgainDoublesNothing() = test {
        val a = Phone("A").join(); repeat(5) { a.add("n$it", text("t$it"), null) }; val f = a.folders.create("F"); a.sync()
        a.write(a.notes.active.first().first().id, "changed while signed out"); a.join(); assertEquals(1, a.sync().copies); assertEquals(6, a.titles().size)
        a.join(); assertEquals(0, a.sync().copies); assertEquals(6, a.titles().size); assertEquals(1, a.db.folders().all().count { it.id == f.id })
    }

    @Test fun largeFilesWaitForWifi() = test {
        val a = Phone("A").join(); val b = Phone("B").join(); val id = a.add("N", text("t"), null); val data = Random(5).nextBytes(400_000); a.attach(id, data); a.attach(id, ByteArray(10))
        val r = a.sync(false); assertEquals(1, r.waiting); assertEquals(0, r.failed); assertEquals(1, b.sync().let { b.bytes(id).size })
        a.sync(true); assertEquals(1, b.sync(false).waiting); assertEquals("t", b.body(id)); b.sync(true); assertTrue(b.bytes(id).any { it.contentEquals(data) }); a.clean(); b.clean()
    }

    @Test fun notesStillGoUpWhenThereIsNoRoomForFiles() = test {
        val a = Phone("A").join(); val b = Phone("B").join(); val id = a.add("With a file", text("words")); a.attach(id, ByteArray(5000) { 7 }); a.add("Another", text("more"))
        a.filesFull = true; assertTrue(a.sync().filesFull); b.sync(); assertEquals(listOf("Another", "With a file"), b.titles()); assertEquals(0, b.bytes(b.db.notes().allIds().first { b.body(it)!!.startsWith("words") }).size)
        a.filesFull = false; assertEquals(false, a.sync().filesFull); a.clean(); b.sync(); assertEquals(5000, b.bytes(id).single().size)
    }

    @Test fun aFolderDeletedElsewhereFreesItsNotes() = test {
        val a = Phone("A").join(); val b = Phone("B").join(); val f = a.folders.create("F"); a.sync(); b.sync()
        a.folders.delete(f.id, FolderDeletion.MoveNotes(null)); val id = b.add("in F", text("t"), f.id); a.sync(); b.sync(); a.sync(); b.sync()
        for (p in listOf(a, b)) { assertNull(p.notes.load(id)!!.folderId); assertEquals(0, p.db.folders().all().size); p.clean() }
    }

    @Test fun strangersAndRemovedPhonesGetNothing() = test {
        val a = Phone("A").join(); a.add("N", text("t"), null); a.sync()
        fun code(f: suspend () -> Unit): String? { var c: String? = null; test { try { f() } catch (e: CloudException) { c = e.code } }; return c }
        assertEquals("password", code { CloudApi(a.http, url!!).login("wrong password", "x") }); assertEquals("signed_out", code { CloudApi(a.http, url!!, "guess").changes(0) }); assertEquals("signed_out", code { CloudApi(a.http, url!!).changes(0) })
        val b = Phone("B").join(); b.sync(); val other = a.api.info().devices.first { it.name == "B" }; a.api.signOut(other.id)
        assertEquals("signed_out", code { b.sync() }); assertEquals(listOf("N"), b.titles())
        a.api.changePassword("a new long password"); assertEquals("password", code { CloudApi(a.http, url!!).login(pw, "x") }); a.api.changePassword(pw)
    }

    /** Signs in as an AI would, and returns a function that calls a tool. */
    private suspend fun assistant(p: Phone): (String, String) -> String {
        val http = OkHttpClient.Builder().followRedirects(false).build(); val back = "http://localhost:3999/callback"; val verifier = "v".repeat(43)
        fun send(path: String, body: okhttp3.RequestBody, token: String? = null) = http.newCall(okhttp3.Request.Builder().url(url + path).apply { if (token != null) header("Authorization", "Bearer $token") }.post(body).build()).execute()
        fun form(vararg f: Pair<String, String>) = okhttp3.FormBody.Builder().apply { f.forEach { (k, v) -> add(k, v) } }.build()
        fun String.field(k: String) = Json.parseToJsonElement(this).jsonObject[k]!!.jsonPrimitive.content
        val json = "application/json".toMediaType()
        val id = send("/register", """{"redirect_uris":["$back"]}""".toRequestBody(json)).use { it.body.string().field("client_id") }
        val challenge = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(java.security.MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))
        val code = send("/authorize", form("client_id" to id, "redirect_uri" to back, "response_type" to "code", "code_challenge" to challenge, "code_challenge_method" to "S256", "code" to p.api.aiCode().code, "access" to "write")).use { it.header("location")!!.toHttpUrl().queryParameter("code")!! }
        val token = send("/token", form("grant_type" to "authorization_code", "code" to code, "client_id" to id, "redirect_uri" to back, "code_verifier" to verifier)).use { it.body.string().field("access_token") }
        return { tool, args -> send("/mcp", """{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"$tool","arguments":$args}}""".toRequestBody(json), token).use { r -> Json.parseToJsonElement(r.body.string()).jsonObject["result"]!!.jsonObject["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content } }
    }

    @Test fun largeChangesByTheAiWaitForThePhone() = test {
        val a = Phone("A").join(); val ids = List(12) { a.add("Idea $it", text("one")) }; a.sync(); a.api.setAi(true)
        val ai = assistant(a); val all = ids.joinToString(",", "[", "]") { "\"$it\"" }
        assertTrue(ai("trash_notes", """{"notes":$all}""").contains("waiting for the user"))
        assertEquals(1, a.sync().asks); assertEquals(12, a.titles().size)
        val h = a.api.ai().held.single(); assertEquals(listOf("trash_notes", 12), listOf(h.tool, h.count))
        assertEquals(false, a.api.decide(h.id, false).done); assertEquals(0, a.sync().asks); assertEquals(12, a.titles().size)
        ai("trash_notes", """{"notes":$all}"""); assertEquals(true, a.api.decide(a.api.ai().held.single().id, true).done); a.sync(); assertEquals(0, a.titles().size)
        a.api.undo(a.api.ai().log.first { it.undoable }.id); a.sync(); assertEquals(12, a.titles().size)
        // What was done to one note can be looked up from that note.
        ai("append_to_note", """{"note":"${ids[0]}","content":"two"}"""); a.sync(); assertEquals("one\ntwo", a.body(ids[0]))
        assertEquals(listOf("append_to_note", "trash_notes"), a.api.history(ids[0]).filter { it.ok }.map { it.tool }); assertEquals(ids[0], a.api.history(ids[0]).first().note)
        assertEquals(listOf("trash_notes"), a.api.history(ids[1]).filter { it.ok }.map { it.tool })
    }

    @Test fun fiveThousandNotes() = test {
        val a = Phone("A").join(); val b = Phone("B").join()
        repeat(5000) { a.add("Note $it", text("Some words of note $it", "and a second line that makes it longer ".repeat(4)), null) }
        var t = System.currentTimeMillis(); a.sync(); println("PERF first upload of 5000 notes: ${System.currentTimeMillis() - t} ms, ${a.requests} requests")
        t = System.currentTimeMillis(); b.sync(); println("PERF first download of 5000 notes: ${System.currentTimeMillis() - t} ms"); assertEquals(5000, b.titles().size)
        b.write(b.notes.active.first().first().id, "x"); t = System.currentTimeMillis(); b.sync(); println("PERF one change: ${System.currentTimeMillis() - t} ms"); a.clean(); b.clean()
    }
}
