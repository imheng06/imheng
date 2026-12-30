package app.mynotes

import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.mynotes.domain.*
import app.mynotes.domain.BlockType.*
import app.mynotes.ui.editor.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.random.Random

@RunWith(AndroidJUnit4::class)
class EditorTest {
    private val e = RichEditText(app)
    private val ic: InputConnection by lazy { e.onCreateInputConnection(EditorInfo())!! }
    private fun type(s: String) = s.forEach { ic.commitText(it.toString(), 1) }
    private fun types() = e.toDoc().blocks.map { it.type }
    private fun lines() = e.toDoc().blocks.map { it.text }
    private fun b(t: BlockType, s: String, c: Boolean = false) = Block(t, c, if (s.isEmpty()) emptyList() else listOf(Run(s)))
    private fun load(vararg l: Block) = e.setDoc(RichDoc(blocks = l.toList()))

    @Test fun roundTripRandom() {
        val r = Random(1)
        repeat(500) {
            val d = RichDoc(blocks = List(r.nextInt(1, 7)) { Block(BlockType.entries.filter { it.hasText }.random(r), false, List(r.nextInt(0, 4)) { Run(listOf("a", "ខ្មែរ ", "🙂", " x ").random(r), r.nextBoolean(), r.nextBoolean(), r.nextBoolean()) }) }).normalized()
            e.setDoc(d); assertEquals(if (d.blocks == listOf(Block())) RichDoc.EMPTY else d, e.toDoc())
        }
    }

    @Test fun listsContinueAndEnd() {
        type("* one\ntwo\n"); assertEquals(listOf(BULLET, BULLET, BULLET), types())
        type("\n"); assertEquals(listOf(BULLET, BULLET, PARAGRAPH), types()); type("after"); assertEquals(listOf("one", "two", "after"), lines())
        load(b(PARAGRAPH, "")); type("[] milk\n"); assertEquals(listOf(CHECK, CHECK), types())
        load(b(PARAGRAPH, "")); type("1. a\nb"); assertEquals(listOf(NUMBERED, NUMBERED), types()); assertEquals(listOf("a", "b"), lines())
    }

    @Test fun enterAfterTickedItemMakesOpenItem() { load(b(CHECK, "done", true)); e.setSelection(4); type("\nnew"); assertEquals(listOf(true, false), e.toDoc().blocks.map { it.checked }) }
    @Test fun enterInMiddleOfItem() { load(b(CHECK, "ab", true)); e.setSelection(1); type("\n"); assertEquals(listOf(b(CHECK, "a", true), b(CHECK, "b")).map { it.text to it.type }, e.toDoc().blocks.map { it.text to it.type }) }
    @Test fun headingDoesNotContinue() { load(b(HEADING, "Head")); e.setSelection(4); type("\nx"); assertEquals(listOf(HEADING, PARAGRAPH), types()) }

    @Test fun backspace() {
        load(b(BULLET, "a"), b(BULLET, "b")); e.setSelection(2)
        ic.deleteSurroundingText(1, 0); assertEquals(listOf(BULLET, PARAGRAPH), types()); assertEquals(listOf("a", "b"), lines())
        ic.deleteSurroundingText(1, 0); assertEquals(listOf(b(BULLET, "ab")), e.toDoc().blocks)
    }

    @Test fun deletingWholeLinesKeepsTheRest() { load(b(HEADING, "H"), b(BULLET, "x"), b(CHECK, "y", true)); e.text.delete(0, 4); assertEquals(listOf(b(CHECK, "y", true)), e.toDoc().blocks) }

    @Test fun toggleFormats() {
        load(b(PARAGRAPH, "hello world")); e.setSelection(0, 5); e.toggleInline(Inline.BOLD)
        assertEquals(listOf(Run("hello", bold = true), Run(" world")), e.toDoc().blocks[0].runs)
        e.setSelection(2, 8); e.toggleInline(Inline.BOLD); assertEquals("hello wo", e.toDoc().blocks[0].runs[0].text)
        e.setSelection(0, 8); e.toggleInline(Inline.BOLD); assertEquals(1, e.toDoc().blocks[0].runs.size)
        e.setSelection(11); e.toggleInline(Inline.ITALIC); type("!?"); assertEquals(Run("!?", italic = true), e.toDoc().blocks[0].runs.last())
        e.toggleInline(Inline.ITALIC); type("x"); assertEquals(Run("x"), e.toDoc().blocks[0].runs.last())
    }

    @Test fun composingKeyboardKeepsBold() {
        load(b(PARAGRAPH, "")); e.toggleInline(Inline.BOLD)
        for (s in listOf("h", "he", "hel", "help")) ic.setComposingText(s, 1)
        ic.commitText("help", 1); assertEquals(listOf(Run("help", bold = true)), e.toDoc().blocks[0].runs)
    }

    @Test fun lineTypes() {
        load(b(PARAGRAPH, "a"), b(PARAGRAPH, "b"), b(PARAGRAPH, "c")); e.setSelection(0, 3); e.toggleLine(CHECK); assertEquals(listOf(CHECK, CHECK, PARAGRAPH), types())
        assertTrue(e.toggleCheckAt(2)); assertEquals(listOf(false, true, false), e.toDoc().blocks.map { it.checked }); assertFalse(e.toggleCheckAt(4))
        e.setSelection(0, 3); e.toggleLine(CHECK); assertEquals(listOf(PARAGRAPH, PARAGRAPH, PARAGRAPH), types())
    }

    @Test fun undoRedo() {
        load(b(PARAGRAPH, "start")); val d0 = e.toDoc(); e.setSelection(0, 5); e.toggleInline(Inline.BOLD); val d1 = e.toDoc(); e.toggleLine(BULLET); val d2 = e.toDoc()
        e.undo(); assertEquals(d1, e.toDoc()); e.undo(); assertEquals(d0, e.toDoc()); e.undo(); assertEquals(d0, e.toDoc())
        e.redo(); e.redo(); assertEquals(d2, e.toDoc())
    }

    @Test fun insertMarkdownPaste() {
        load(b(PARAGRAPH, "")); e.insert(Markdown.parse("# T\n- a\n- b")); assertEquals(listOf(TITLE, BULLET, BULLET), types())
        load(b(PARAGRAPH, "xy")); e.setSelection(1); e.insert(Markdown.parse("1\n- 2")); assertEquals(listOf("x1", "2y"), lines())
    }

    private val table = Embed(table = Table.empty())
    private fun objs(vararg l: Any) = e.setDoc(RichDoc(blocks = l.map { if (it is Embed) Block.of(it) else b(PARAGRAPH, it as String) }))

    @Test fun everyStyleSurvives() {
        val d = RichDoc(blocks = listOf(Block(QUOTE, runs = listOf(Run("a", strike = true, highlight = 3), Run("b", link = "https://x.y", color = 2)), indent = 2, align = Align.CENTER), Block(DIVIDER), Block.of(table), Block(MONO, runs = listOf(Run("x = 1")))))
        e.setDoc(d); assertEquals(d, e.toDoc()); assertEquals(1, e.objects().size)
    }

    @Test fun textNextToAnObjectGetsItsOwnLine() {
        objs("ab", table, "cd"); e.setSelection(4); type("x"); assertEquals(listOf(PARAGRAPH, OBJECT, PARAGRAPH, PARAGRAPH), types()); assertEquals("x", lines()[2])
        objs("ab", table, "cd"); e.setSelection(3); type("yz"); assertEquals(listOf("ab", "yz", table.text, "cd"), lines())
        objs("ab", table, "cd"); e.text.delete(2, 3); assertEquals("joining lines keeps the table", listOf(PARAGRAPH, OBJECT, PARAGRAPH), types())
        objs(table, table); e.text.delete(1, 2); assertEquals(listOf(OBJECT, OBJECT), types())
        objs("ab", table, "cd"); e.text.delete(1, 6); assertEquals(listOf("ad"), lines()); assertEquals(0, e.objects().size)
        objs(table); e.setSelection(1); type("\nq"); assertEquals(listOf(OBJECT, PARAGRAPH), types())
    }

    @Test fun backspaceBehindObjectRemovesItAndUndoBringsItBack() {
        objs("a", table, "b"); e.setSelection(4); ic.deleteSurroundingText(1, 0); assertEquals(listOf("a", "b"), lines()); e.undo(); assertEquals(1, e.objects().size)
    }

    @Test fun insertObjects() {
        objs(""); e.insertObject(table); assertEquals(listOf(OBJECT, PARAGRAPH), types()); type("z"); assertEquals("z", lines()[1])
        objs("one two"); e.setSelection(3); e.insertObject(table); assertEquals(listOf("one", table.text, " two"), lines())
        load(b(PARAGRAPH, "")); type("---\nx"); assertEquals(listOf(DIVIDER, PARAGRAPH), types()); assertEquals("x", lines()[1])
        val o = run { objs(table); e.objects()[0] }; e.updateObject(o, Embed(table = Table(listOf(listOf("q"))))); assertEquals("q", e.toDoc().plainText)
    }

    @Test fun sectionsFold() {
        load(b(TITLE, "T"), b(PARAGRAPH, "one"), b(HEADING, "H"), b(PARAGRAPH, "two")); val d = e.toDoc(); e.toggleFoldAt(0); assertTrue(e.toDoc().blocks[0].folded); assertEquals(d.plainText, e.toDoc().plainText)
        e.layoutParams = android.view.ViewGroup.LayoutParams(600, android.view.ViewGroup.LayoutParams.WRAP_CONTENT)
        e.measure(android.view.View.MeasureSpec.makeMeasureSpec(600, android.view.View.MeasureSpec.EXACTLY), 0); e.layout(0, 0, 600, e.measuredHeight)
        val l = e.layout; assertEquals(0, l.getLineBottom(3) - l.getLineTop(1)); e.setSelection(3); assertFalse(e.selectionStart in 2..12)
        e.setSelection(1); type("!"); assertEquals("T!", lines()[0]); e.toggleFoldAt(0); assertEquals(listOf("T!", "one", "H", "two"), lines()); assertTrue(e.layout.height > 100)
        e.toggleFoldAt(0); assertEquals(1, e.find("two")); e.findStep(1); assertFalse("found text is opened", e.toDoc().blocks[0].folded)
    }

    @Test fun coloursLinksAndFind() {
        load(b(PARAGRAPH, "Hello big World")); e.setSelection(6, 9); e.highlight(2); e.colour(3); e.link("https://a.b"); assertEquals(Run("big", highlight = 2, color = 3, link = "https://a.b"), e.toDoc().blocks[0].runs[1])
        type("ger"); assertEquals("typing behind a link leaves the link", "big", e.toDoc().blocks[0].runs.first { it.link != null }.text)
        load(b(PARAGRAPH, "ខ្\u200Bមែរ a Khmer ខ្មែរ")); assertEquals(2, e.find("ខ្មែរ")); assertEquals(2, e.replaceAll("ខ្មែរ", "X")); assertEquals("X a Khmer X", lines()[0]); e.undo(); assertEquals(2, e.find("ខ្មែរ"))
        e.setSelection(0); e.findStep(1); e.replaceFound("ខ្មែរ", "Y"); assertEquals(1, e.find("Y"))
    }

    @Test fun findInTables() {
        val t = Embed(table = Table(listOf(listOf("Item", "ខ្មែរ rice"), listOf("Rice rice", "4500"))))
        load(b(PARAGRAPH, "rice first"), Block.of(t), b(PARAGRAPH, "last rice")); assertEquals(5, e.find("rice"))
        assertEquals("text and table in reading order", listOf(1, 2, 3, 4, 5, 1), List(6) { e.findStep(1) })
        e.findStep(1); e.replaceFound("rice", "corn"); assertEquals("ខ្មែរ corn", e.toDoc().blocks[1].embed!!.table!!.rows[0][1]); assertEquals(4, e.find("rice"))
        assertEquals(4, e.replaceAll("rice", "egg")); assertEquals(listOf(listOf("Item", "ខ្មែរ corn"), listOf("egg egg", "4500")), e.toDoc().blocks[1].embed!!.table!!.rows); assertEquals(listOf("egg first", "last egg"), lines().let { listOf(it.first(), it.last()) })
        e.undo(); assertEquals(4, e.find("rice"))
    }

    @Test fun checklistOrder() {
        load(b(CHECK, "a"), b(CHECK, "a1").copy(indent = 1), b(CHECK, "b"), b(CHECK, "c", true), b(PARAGRAPH, "end")); e.sortChecked = true
        e.toggleCheckAt(0); assertEquals(listOf("b", "a", "a1", "c", "end"), lines()); assertEquals(listOf(false, true, true, true, false), e.toDoc().blocks.map { it.checked })
        e.undo(); assertEquals("a", lines()[0]); e.setSelection(0); e.moveLine(1); assertEquals(listOf("b", "a", "a1", "c", "end"), lines()); e.moveLine(-1); assertEquals(listOf("a", "a1", "b", "c", "end"), lines())
    }

    @Test fun indentAndLeaveList() {
        load(b(BULLET, "a")); e.setSelection(1); type("\n"); e.indent(1); type("b\n"); assertEquals(listOf(0, 1, 1), e.toDoc().blocks.map { it.indent }); type("\n"); assertEquals(0, e.toDoc().blocks[2].indent); type("\n"); assertEquals(PARAGRAPH, types()[2])
    }

    @Test fun lengthLimit() { var hit = 0; e.onLimit = { hit++ }; load(b(PARAGRAPH, "x".repeat(RichDoc.MAX_CHARS))); e.setSelection(5); type("abc"); assertEquals(RichDoc.MAX_CHARS, e.length()); assertTrue(hit > 0) }

    /** Whatever happens to the text, no crash, no lost characters. */
    @Test fun randomEditing() {
        val r = Random(5)
        repeat(60) {
            load(b(PARAGRAPH, "")); val model = StringBuilder(); val withObjects = it % 3 == 0
            repeat(80) {
                val a = r.nextInt(e.length() + 1)
                when (r.nextInt(6)) {
                    0, 1, 2 -> { val s = listOf("a", "\n", "ខ្", "x\ny", "🙂").random(r); val t = e.text; val lone = s == "\n"; e.setSelection(a); if (!lone) { t.insert(a, s); model.insert(a, s) } else { t.insert(a, s); model.clear(); model.append(t) } }
                    3 -> { val z = r.nextInt(a, e.length() + 1); e.text.delete(a, z); model.delete(a, z) }
                    4 -> { e.setSelection(a); e.toggleLine(BlockType.entries.filter { it.hasText }.random(r)) }
                    else -> if (withObjects && r.nextInt(3) == 0) { e.setSelection(a); e.insertObject(table); model.clear(); model.append(e.text) } else { e.setSelection(a, r.nextInt(a, e.length() + 1)); e.toggleInline(Inline.entries.random(r)) }
                }
                val d = e.toDoc()
                if (withObjects) {
                    val letters = { x: CharSequence -> x.filter { it != '\n' && it != '\uFFFC' }.toString() }; assertEquals(letters(model), letters(e.text)); model.clear(); model.append(e.text)
                    assertEquals(e.text.count { it == '\uFFFC' }, e.objects().size); assertEquals(e.objects().size, d.blocks.count { it.type == OBJECT }); assertTrue(e.text.split("\n").all { '\uFFFC' !in it || it.length == 1 })
                } else { assertEquals(model.toString(), e.text.toString()); assertEquals(model.toString(), if (e.length() == 0) "" else d.plainText) }
            }
            val d = e.toDoc(); e.setDoc(d); assertEquals(d, e.toDoc())
        }
    }

    // --- Saving --------------------------------------------------------------------------------------------

    private val c = app.container
    private class Fields(var t: String = "", var d: RichDoc = RichDoc.EMPTY) : EditorSource { override fun title() = t; override fun doc() = d }
    private fun vm(id: String, new: Boolean) = EditorViewModel(c, id, null, new).also { v -> waitUntil { v.phase is EditorPhase.Ready } }
    private fun body(id: String) = kotlinx.coroutines.runBlocking { c.notes.load(id)?.doc?.plainText }
    private fun clear(v: EditorViewModel) = androidx.lifecycle.ViewModelStore().run { put("k", v); clear() }

    @Test fun autosaveWithoutLeaving() {
        val v = vm("n1", true); val f = Fields(); v.attach(f)
        assertNull("opening creates nothing", body("n1")); f.t = "T"; f.d = text("typed"); v.edited()
        waitUntil(what = "autosave") { org.robolectric.shadows.ShadowLooper.idleMainLooper(500, java.util.concurrent.TimeUnit.MILLISECONDS); body("n1") == "typed" }
        f.d = text("typed more"); v.edited(); v.detach(f); waitUntil { body("n1") == "typed more" }
        assertEquals(1, kotlinx.coroutines.runBlocking { c.notes.active.first().size })
    }

    @Test fun emptyNewNoteDisappearsButOldEmptiedNoteStays() {
        val v = vm("n2", true); val f = Fields("x"); v.attach(f); v.edited(); v.flush(); waitUntil { body("n2") != null }; f.t = ""; v.edited(); clear(v); waitUntil { body("n2") == null }
        test { c.notes.create("old", text("content"), id = "n3") }
        val w = vm("n3", false); val g = Fields(); w.attach(g); w.edited(); clear(w); waitUntil { body("n3") == "" }; Thread.sleep(200); assertNotNull(body("n3"))
    }

    @Test fun changesByClaudeAppearInOpenNote() {
        test { c.notes.create("T", text("v1"), id = "n4") }
        val v = vm("n4", false); v.attach(Fields("T", text("v1"))); test { c.notes.edit("n4") { it.copy(doc = text("v2")) } }
        waitUntil { (v.phase as? EditorPhase.Ready)?.doc?.plainText == "v2" }
    }

    @Test fun lockingHidesAnOpenPrivateNote() {
        test { c.vault.load(); c.vault.create("password"); c.notes.create("T", text("secret"), id = "n5", isPrivate = true) }
        val v = vm("n5", false); v.attach(Fields("T", text("secret"))); c.vault.lock(); waitUntil { v.phase == EditorPhase.Locked }; assertEquals("", v.meta!!.doc.plainText)
        test { c.vault.unlock("password") }; waitUntil { v.phase is EditorPhase.Ready }
    }
}
