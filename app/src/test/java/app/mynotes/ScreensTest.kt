package app.mynotes

import android.app.LocaleManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.LocaleList
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.mynotes.data.AiGrant
import app.mynotes.data.ThemeMode
import app.mynotes.data.ViewMode
import app.mynotes.data.db.AiLogEntry
import app.mynotes.domain.Markdown
import app.mynotes.ui.editor.EditorFields
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import java.io.ByteArrayOutputStream
import java.io.File

/** Drives the real app through its screens. With -Dshots.dir=… it also saves a picture of each one. */
@RunWith(AndroidJUnit4::class)
class ScreensTest {
    // Effects run on the main looper, as in the real app, and not on whichever thread woke them up.
    @OptIn(ExperimentalTestApi::class) @get:Rule val ui = createEmptyComposeRule(kotlinx.coroutines.test.StandardTestDispatcher())
    private val c = app.container
    private lateinit var s: ActivityScenario<MainActivity>
    private val dir = System.getProperty("shots.dir")

    private fun shot(name: String) {
        ui.waitForIdle()
        if (dir == null) return
        s.onActivity { a ->
            val v = a.window.decorView; val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); v.draw(Canvas(b))
            File(dir).mkdirs(); File(dir, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }
    private fun str(id: Int) = app.getString(id)
    private fun see(t: String) { ui.waitUntil(10_000) { ui.onAllNodesWithText(t, substring = true).fetchSemanticsNodes().isNotEmpty() } }
    private fun tap(t: String) { see(t); ui.onAllNodesWithText(t, substring = true).onFirst().performClick(); ui.waitForIdle() }
    private fun tapScroll(t: String) { see(t); ui.onAllNodesWithText(t, substring = true).onFirst().performScrollTo().performClick(); ui.waitForIdle() }
    private fun icon(id: Int) { ui.waitUntil(10_000) { ui.onAllNodesWithContentDescription(str(id)).fetchSemanticsNodes().isNotEmpty() }; ui.onAllNodesWithContentDescription(str(id)).onFirst().performClick(); ui.waitForIdle() }

    private fun picture(w: Int, h: Int): ByteArray {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(b).drawPaint(android.graphics.Paint().apply { shader = android.graphics.LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), 0xFFE8A87C.toInt(), 0xFF41B3A3.toInt(), android.graphics.Shader.TileMode.CLAMP) })
        return ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.PNG, 90, it) }.toByteArray()
    }

    private lateinit var main: String
    private fun seed() = runBlocking {
        val school = c.folders.create("Study", null, 1); c.folders.create("ទីផ្សារ MK310", school.id, 4); val biz = c.folders.create("គំនិតអាជីវកម្ម", null, 5); c.folders.create("Travel", null, 6)
        c.notes.create("Gym plan", Markdown.parse("Monday: legs\nWednesday: back\nFriday: chest and shoulders"))
        c.notes.create("", Markdown.parse("Quick thought without a title, long enough to run over more than a single line of the card in the list."))
        val n = c.notes.create("ផែនការបើកហាងកាហ្វេ", Markdown.parse("# ជំហានដំបូង\nខ្ញុំចង់បើកហាងកាហ្វេតូចមួយនៅភ្នំពេញ។ ត្រូវស្រាវជ្រាវទីផ្សារជាមុនសិន។\n- [x] សិក្សាតម្លៃជួលហាង\n- [ ] ស្វែងរកអ្នកផ្គត់ផ្គង់ **កាហ្វេមណ្ឌលគិរី**\n- [ ] Compare three *espresso* machines\n1. Budget: <u>\$8,000</u>\n2. Location\n- Students nearby"), biz.id)
        main = n.id
        c.notes.create("Marketing lecture 4", Markdown.parse("- [x] Segmentation\n- [x] Targeting\n- [ ] Positioning map"), school.id)
        val g = c.files.stage(picture(600, 400).inputStream()); c.notes.attach(n.id, g, "shop.png", "image/png", 600, 400)
        c.notes.attach(n.id, c.files.stage("%PDF-1.4".byteInputStream()), "ការវិភាគ-ទីផ្សារ.pdf", "application/pdf")
        c.notes.setPinned(listOf(n.id), true)
        val t = c.notes.create("Old shopping list", Markdown.parse("Milk, eggs")); c.notes.trash(listOf(t.id))
        c.vault.load(); c.vault.create("password"); c.notes.create("Diary", Markdown.parse("private"), isPrivate = true); c.vault.lock()
        c.settings.addRecentSearch("កាហ្វេ"); c.settings.addRecentSearch("exam")
        c.settings.setRelay("https://mynotes-relay.example.workers.dev", "k".repeat(43)); c.settings.addGrant(AiGrant("g", "Claude", System.currentTimeMillis()))
        c.db.misc().addLog(AiLogEntry(at = System.currentTimeMillis(), client = "Claude", tool = "create_note", summary = "Marketing lecture 4", ok = true, undo = """{"createdNote":"x"}"""))
        c.db.misc().addLog(AiLogEntry(at = System.currentTimeMillis(), client = "Claude", tool = "trash_notes", summary = "The user has not allowed changing notes.", ok = false))
    }

    private fun start() { s = ActivityScenario.launch(MainActivity::class.java); ui.waitForIdle() }

    private fun tour(p: String) {
        see("ផែនការបើកហាងកាហ្វេ"); Thread.sleep(400); shot("${p}_home")
        tap("ផែនការបើកហាងកាហ្វេ"); see("ការវិភាគ"); Thread.sleep(400); shot("${p}_editor"); icon(R.string.more); shot("${p}_menu"); s.onActivity { it.onBackPressedDispatcher.onBackPressed() }; ui.waitForIdle()
        tap(str(R.string.search_hint)); shot("${p}_search0"); ui.onAllNodes(hasSetTextAction()).onFirst().performTextInput("កាហ្វេ"); see("ផែនការ"); Thread.sleep(500); shot("${p}_search"); icon(R.string.back)
        icon(R.string.settings); shot("${p}_settings"); tapScroll(str(R.string.version)); shot("${p}_settings2")
        for ((name, label) in listOf("private" to R.string.private_notes, "backup" to R.string.backup, "import" to R.string.import_title, "claude" to R.string.claude_title, "privacy" to R.string.privacy, "trash" to R.string.trash)) {
            tapScroll(str(label)); shot("${p}_$name")
            if (name == "claude") { ui.onAllNodesWithText(str(R.string.activity_body), substring = true).onFirst().performScrollTo().performClick(); see("Marketing lecture 4"); shot("${p}_log"); icon(R.string.back) }
            icon(R.string.back)
        }
        icon(R.string.back)
    }

    @Test fun englishLight() { seed(); start(); tour("en_light") }
    @Test fun khmerDark() { seed(); runBlocking { c.settings.setTheme(ThemeMode.DARK); c.settings.setView(ViewMode.GRID) }; RuntimeEnvironment.setQualifiers("+km"); start(); tour("km_dark") }
    @Test fun largeFontNarrow() { seed(); runBlocking { c.settings.setFontScale(1.6f) }; RuntimeEnvironment.setQualifiers("+w320dp-h640dp"); start(); tour("big") }
    @Test fun landscape() { seed(); RuntimeEnvironment.setQualifiers("+w914dp-h411dp-land"); start(); see("ផែនការ"); shot("land_home"); tap("ផែនការបើកហាងកាហ្វេ"); shot("land_editor") }

    @Test fun emptyApp() { start(); shot("empty_home"); ui.onAllNodesWithText("Study").assertCountEquals(0) }

    @Test fun writeANoteFromScratch() {
        start(); icon(R.string.new_note); fields()
        s.onActivity { a -> val f = find(a.window.decorView)!!; assertTrue("ready to type", f.body.isFocused); f.title.setText("My first note"); f.body.text.insert(0, "- buy milk\nand eggs") }
        icon(R.string.back); see("My first note")
        val n = runBlocking { c.notes.active.first().single() }; assertEquals("My first note", n.title); assertTrue(n.preview.contains("eggs"))
        // The app is closed and opened again.
        s.close(); start(); tap("My first note"); fields(); s.onActivity { a -> assertTrue(find(a.window.decorView)!!.doc().plainText.contains("eggs")) }
        icon(R.string.more); tap(str(R.string.move_to_trash)); ui.waitUntil(5000) { runBlocking { c.notes.trash.first().size == 1 } }
        icon(R.string.settings); tapScroll(str(R.string.trash)); tap(str(R.string.restore)); ui.waitUntil(5000) { runBlocking { c.notes.active.first().size == 1 } }
    }

    @Test fun foldersFromTheUi() {
        // The dialog itself is checked on a device: a focused field in a dialog never counts as idle in Robolectric.
        runBlocking { c.folders.create("សាលារៀន") }; start(); tap("សាលារៀន"); icon(R.string.new_note); fields()
        s.onActivity { find(it.window.decorView)!!.title.setText("Inside") }; icon(R.string.back); see("Inside")
        val f = runBlocking { c.folders.currentTree().folders.single() }; assertEquals(f.id, runBlocking { c.notes.active.first().single().folderId })
    }


    /** Waits until the note is loaded. */
    private fun fields() = ui.waitUntil(5000) { var f = false; s.onActivity { f = find(it.window.decorView) != null }; f }
    private fun find(v: android.view.View): EditorFields? { if (v is EditorFields) return v; if (v is android.view.ViewGroup) for (i in 0 until v.childCount) find(v.getChildAt(i))?.let { return it }; return null }
}
