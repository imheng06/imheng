package app.mynotes

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.mynotes.ai.AiTools
import app.mynotes.ai.RelayClient
import app.mynotes.ai.ToolResult
import app.mynotes.data.AiGrant
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AiToolsTest {
    private val c = app.container
    private suspend fun call(t: String, a: String = "{}", grant: String = "g") = c.aiTools.call(grant, t, Json.parseToJsonElement(a).jsonObject)
    private suspend fun allow(read: Boolean = true, write: Boolean = true) { c.settings.setRelay("https://r.example", "k".repeat(40)); c.settings.addGrant(AiGrant("g", "Claude", 1)); c.settings.setAi(true); c.settings.setAiRead(read); c.settings.setAiWrite(write) }
    private fun ToolResult.obj() = Json.parseToJsonElement(text).jsonObject
    private fun ToolResult.id() = obj()["id"]!!.jsonPrimitive.content
    private suspend fun lastLog() = c.db.misc().observeLog().first().first()

    @Test fun nothingWorksUntilAllowed() = test {
        c.notes.create("n", text("x"))
        assertFalse(call("list_notes").ok)
        allow(read = false, write = false)
        assertFalse(call("list_notes").ok); assertFalse(call("create_note", """{"title":"x"}""").ok)
        c.settings.setAiRead(true); assertTrue(call("list_notes").ok); assertFalse(call("create_note", """{"title":"x"}""").ok)
        assertFalse(call("list_notes", grant = "stranger").ok); assertFalse(call("drop_database").ok)
        c.settings.setAi(false); assertFalse(call("list_notes").ok)
        c.settings.setAi(true); c.settings.removeGrant("g"); assertFalse("revoked at once", call("list_notes").ok)
    }

    @Test fun privateAndHiddenNotesDoNotExist() = test {
        allow(); c.vault.load(); c.vault.create("password")
        val p = c.notes.create("Topsecret", text("private words"), isPrivate = true)
        val f = c.folders.create("Diary"); c.folders.update(f.id) { it.copy(aiHidden = true) }; val sub = c.folders.create("Sub", f.id)
        val h = c.notes.create("Hidden", text("hidden words"), sub.id)
        assertTrue(call("list_notes").obj()["notes"]!!.jsonArray.isEmpty()); assertEquals("[]", call("list_folders").text); assertEquals("[]", call("search_notes", """{"query":"words"}""").text)
        for (id in listOf(p.id, h.id, "Topsecret", "Hidden")) for (t in listOf("read_note" to "", "edit_note" to ""","content":"x"""", "append_to_note" to ""","content":"x"""", "pin_note" to ""","pinned":true"""))
            assertFalse("${t.first} $id", call(t.first, """{"note":"$id"${t.second}}""").ok)
        assertFalse(call("trash_notes", """{"notes":["${h.id}"]}""").ok); assertFalse(call("create_note", """{"title":"x","folder":"Diary"}""").ok)
        assertEquals("hidden words", c.notes.load(h.id)!!.doc.plainText)
    }

    @Test fun everyToolWorksAndCanBeUndone() = test {
        allow()
        val f = call("create_folder", """{"name":"Study"}""").id(); val g = call("create_folder", """{"name":"MK310","parent":"Study"}""").id()
        assertFalse(call("create_folder", """{"name":"study"}""").ok)
        val n = call("create_note", """{"title":"Lecture 1","content":"# Intro\n- [ ] read\n- point **bold**","folder":"study / mk310"}""").id()
        assertEquals(g, c.notes.load(n)!!.folderId); assertEquals(1, c.notes.load(n)!!.doc.checkTotal)
        assertEquals("# Intro\n- [ ] read\n- point **bold**", call("read_note", """{"note":"Lecture 1"}""").obj()["content"]!!.jsonPrimitive.content.trim())
        assertTrue(call("append_to_note", """{"note":"$n","content":"ខ្មែរ"}""").ok); assertTrue(c.notes.load(n)!!.doc.plainText.endsWith("ខ្មែរ"))
        c.aiTools.undo(lastLog().id); assertFalse(c.notes.load(n)!!.doc.plainText.contains("ខ្មែរ"))
        call("edit_note", """{"note":"$n","title":"T2","content":"all new"}"""); assertEquals("all new", c.notes.load(n)!!.doc.plainText)
        val e = lastLog(); assertTrue(c.aiTools.undo(e.id)); assertFalse("only once", c.aiTools.undo(e.id)); assertEquals("Lecture 1", c.notes.load(n)!!.title)
        call("move_notes", """{"notes":["$n"],"folder":"Study"}"""); assertEquals(f, c.notes.load(n)!!.folderId); c.aiTools.undo(lastLog().id); assertEquals(g, c.notes.load(n)!!.folderId)
        call("pin_note", """{"note":"$n","pinned":true}"""); assertTrue(c.notes.load(n)!!.pinned); c.aiTools.undo(lastLog().id); assertFalse(c.notes.load(n)!!.pinned)
        call("trash_notes", """{"notes":["$n"]}"""); assertNotNull(c.notes.load(n)!!.deletedAt); c.aiTools.undo(lastLog().id); assertNull(c.notes.load(n)!!.deletedAt)
        call("update_folder", """{"folder":"$g","name":"MK311","parent":""}"""); assertEquals("MK311", c.folders.currentTree().pathName(g)); c.aiTools.undo(lastLog().id); assertEquals("Study / MK310", c.folders.currentTree().pathName(g))
        assertFalse(call("update_folder", """{"folder":"$f","parent":"$g"}""").ok)
        assertEquals(1, Json.parseToJsonElement(call("search_notes", """{"query":"intro"}""").text).jsonArray.size)
    }

    @Test fun undoKeepsWhatTheUserWroteLater() = test {
        allow(); val n = c.notes.create("N", text("v1"))
        call("edit_note", """{"note":"${n.id}","content":"claude"}"""); val e = lastLog()
        c.notes.save(n.id, 2, "N", text("claude plus my work")); assertTrue(c.aiTools.undo(e.id))
        assertEquals("v1", c.notes.load(n.id)!!.doc.plainText)
        assertTrue(c.notes.active.first().any { c.notes.load(it.id)!!.doc.plainText == "claude plus my work" })
    }

    @Test fun makingANotePrivateCleansTheLog() = test {
        allow(); c.vault.load(); c.vault.create("password"); val n = c.notes.create("Salary", text("one million"))
        call("edit_note", """{"note":"${n.id}","content":"two million"}"""); call("trash_notes", """{"notes":["${n.id}"]}"""); c.notes.restore(listOf(n.id))
        c.notes.setPrivate(n.id, true)
        assertTrue(c.db.misc().observeLog().first().none { it.summary.contains("Salary") || it.undo.orEmpty().contains("million") })
    }

    @Test fun longNotesComeInPartsAndLimitsHold() = test {
        allow(); val n = c.notes.create("Long", text("x".repeat(70_000)))
        var off = 0; var all = ""
        while (true) { val o = call("read_note", """{"note":"${n.id}","offset":$off}""").obj(); all += o["content"]!!.jsonPrimitive.content; off = o["nextOffset"]?.jsonPrimitive?.int ?: break }
        assertEquals(70_000, all.trim().length)
        assertFalse(call("append_to_note", """{"note":"${n.id}","content":"${"y".repeat(40_000)}"}""").ok); assertEquals(70_000, c.notes.load(n.id)!!.doc.plainText.length)
    }

    @Test fun definitionsMatchTools() = test {
        allow(); assertEquals(12, AiTools.definitions.size)
        for (d in AiTools.definitions) assertNotEquals("Unknown tool: " + d.jsonObject["name"]!!.jsonPrimitive.content, call(d.jsonObject["name"]!!.jsonPrimitive.content).text)
    }

    @Test fun connectionCode() {
        val k = "a".repeat(40)
        assertEquals("https://x.workers.dev" to k, RelayClient.parseConnection(" https://x.workers.dev/#$k ", false))
        for (s in listOf("http://x.dev#$k", "https://x.dev#short", "hello", "", "https://x.dev")) assertNull(s, RelayClient.parseConnection(s, false))
        assertNotNull(RelayClient.parseConnection("http://10.0.2.2:8787#$k", true))
    }
}
