package app.mynotes

import android.app.LocaleManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.LocaleList
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.mynotes.data.ThemeMode
import app.mynotes.data.ViewMode
import app.mynotes.data.MoneyReport
import app.mynotes.data.db.MoneyEntry
import app.mynotes.domain.Markdown
import app.mynotes.domain.MoneyKind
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
    private fun tapScroll(t: String) { see(t); val exact = ui.onAllNodesWithText(t).fetchSemanticsNodes().isNotEmpty(); ui.onAllNodesWithText(t, substring = !exact).onFirst().performScrollTo().performClick(); ui.waitForIdle() }
    private fun icon(id: Int) { ui.waitUntil(10_000) { ui.onAllNodesWithContentDescription(str(id)).fetchSemanticsNodes().isNotEmpty() }; ui.onAllNodesWithContentDescription(str(id)).onFirst().performClick(); ui.waitForIdle() }

    /** A button of the bottom bar: the last thing on the screen with this text. */
    private fun tab(id: Int) { see(str(id)); ui.onAllNodes(hasText(str(id)) and hasClickAction() and SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.Selected)).onLast().performClick(); ui.waitForIdle() }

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
    }

    private fun start() { s = ActivityScenario.launch(MainActivity::class.java); ui.waitForIdle() }

    private fun tour(p: String) {
        see("ផែនការបើកហាងកាហ្វេ"); Thread.sleep(400); shot("${p}_home")
        tap("ផែនការបើកហាងកាហ្វេ"); see("ការវិភាគ"); Thread.sleep(400); shot("${p}_editor"); icon(R.string.more); shot("${p}_menu"); s.onActivity { it.onBackPressedDispatcher.onBackPressed() }; ui.waitForIdle()
        tap(str(R.string.search_hint)); shot("${p}_search0"); ui.onAllNodes(hasSetTextAction()).onFirst().performTextInput("កាហ្វេ"); see("ផែនការ"); Thread.sleep(500); shot("${p}_search"); icon(R.string.back)
        tab(R.string.folders); see("Study"); shot("${p}_folders"); tab(R.string.todo); see("Positioning map"); shot("${p}_todo"); tab(R.string.settings); shot("${p}_settings"); tapScroll(str(R.string.version)); shot("${p}_settings2")
        for ((name, label) in listOf("private" to R.string.private_notes, "backup" to R.string.backup, "import" to R.string.import_title, "storage" to R.string.storage, "cloud" to R.string.cloud_title, "ai" to R.string.ai_title, "privacy" to R.string.privacy, "trash" to R.string.trash)) {
            tapScroll(str(label)); shot("${p}_$name")
            if (name == "storage") see(str(R.string.storage_never)).also { shot("${p}_storage") }
            icon(R.string.back)
        }
        tab(R.string.notes_tab); see("ផែនការ")
    }

    @Test fun englishLight() { seed(); start(); tour("en_light") }
    @Test fun khmerDark() { seed(); runBlocking { c.settings.setTheme(ThemeMode.DARK); c.settings.setView(ViewMode.GRID) }; RuntimeEnvironment.setQualifiers("+km"); start(); tour("km_dark") }
    @Test fun largeFontNarrow() { seed(); runBlocking { c.settings.setFontScale(1.6f) }; RuntimeEnvironment.setQualifiers("+w320dp-h640dp"); start(); tour("big") }
    @Test fun landscape() { seed(); RuntimeEnvironment.setQualifiers("+w914dp-h411dp-land"); start(); see("ផែនការ"); shot("land_home"); tap("ផែនការបើកហាងកាហ្វេ"); shot("land_editor") }

    /** The real server of cloud/ answers here; skipped without -Pcloud.url. */
    @Test fun cloudAndAi() {
        val url = System.getProperty("cloud.url"); org.junit.Assume.assumeNotNull(url); val pw = "correct horse battery"
        runBlocking { if (c.cloud.hasAccount(url!!)) { c.cloud.signIn(url, pw, null); c.cloud.erase(pw) } }; seed(); start()
        tab(R.string.settings); tapScroll(str(R.string.cloud_title)); shot("cloud_1off")
        ui.onAllNodes(hasSetTextAction()).onFirst().performTextInput(url!!); tapScroll(str(R.string.cloud_next)); see(str(R.string.cloud_setup)); shot("cloud_2new")
        val f = ui.onAllNodes(hasSetTextAction()); f[1].performTextInput("test-setup-code-1234"); f[2].performTextInput("correct horse battery"); f[3].performTextInput("correct horse battery"); tapScroll(str(R.string.cloud_create))
        see(str(R.string.cloud_devices)); runBlocking { c.cloud.sync() }; Thread.sleep(500); ui.waitForIdle(); shot("cloud_3on"); assert(c.cloud.state.value.dirty == 0)
        icon(R.string.back); tapScroll(str(R.string.ai_title)); see(str(R.string.ai_off_body)); shot("ai_1off"); tap(str(R.string.ai_on)); see(str(R.string.ai_code)); tapScroll(str(R.string.ai_code)); see("Works once"); shot("ai_2code")
        // Last, because the running countdown keeps the test clock busy.
        ui.mainClock.autoAdvance = false; runBlocking { c.cloud.erase(pw) }
    }

    /** The + menu, the way to turn on the assistant, and a talk with it, against the server with its stand-in AI. */
    @Test fun createMenuAndAsking() {
        val url = System.getProperty("cloud.url"); org.junit.Assume.assumeNotNull(url); val pw = "correct horse battery"; seed(); start()
        icon(R.string.new_note); see(str(R.string.create_dictate)); see(str(R.string.create_picture)); Thread.sleep(400); shot("create_menu"); s.onActivity { it.onBackPressedDispatcher.onBackPressed() }; ui.waitForIdle()
        icon(R.string.ask); see(str(R.string.ask_needs_cloud)); shot("ask_1cloud")
        runBlocking { if (c.cloud.hasAccount(url!!)) { c.cloud.signIn(url, pw, null); c.cloud.erase(pw) }; c.cloud.signIn(url, pw, "test-setup-code-1234") }
        tap(str(R.string.ask_turn_on)); see(str(R.string.cancel)); shot("ask_2consent"); assert(!runBlocking { c.settings.settings.first().assistant })
        ui.onAllNodesWithText(str(R.string.ask_turn_on)).onLast().performClick(); see(str(R.string.ask_example1)); shot("ask_3start")
        ui.onAllNodes(hasSetTextAction()).onFirst().performTextInput("Marketing positioning"); icon(R.string.ask_send); see("This is a test answer"); shot("ask_4answer")
        tap(str(R.string.ask_save)); ui.waitUntil(10_000) { runBlocking { c.notes.active.first() }.any { it.title == "Marketing positioning" } }
        icon(R.string.back); see("This is a test answer"); icon(R.string.back)
        tap(str(R.string.search_hint)); ui.onAllNodes(hasSetTextAction()).onFirst().performTextInput("Positioning map"); tap(app.getString(R.string.ask_search, "Positioning map")); see("This is a test answer")
        runBlocking { c.cloud.erase(pw) }
    }

    /** A shortcut must start a new note even if another one is open. */
    @Test fun shortcutLeavesTheOpenNoteAlone() {
        val id = runBlocking { c.notes.create("Open note", Markdown.parse("stay as you are")).id }
        fun intent(k: String, v: String) = android.content.Intent(app, MainActivity::class.java).putExtra(k, v)
        // The text fields are Android views, which the Compose tests cannot see.
        fun fields(): List<String> { val out = ArrayList<String>(); s.onActivity { a -> fun walk(v: android.view.View) { if (v is android.widget.EditText) out.add(v.text.toString()); if (v is android.view.ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i)) }; walk(a.window.decorView) }; return out }
        s = ActivityScenario.launch(intent(MainActivity.EXTRA_NOTE, id)); ui.waitUntil(10_000) { fields().any { "stay as you are" in it } }
        s.onActivity { androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(it, intent(MainActivity.EXTRA_OPEN, "checklist")) }
        ui.waitUntil(10_000) { fields().let { f -> f.isNotEmpty() && f.none { "stay" in it } } }
        icon(R.string.back)
        runBlocking { assert(c.notes.load(id)!!.doc.checkTotal == 0) }
    }

    private fun desc(id: Int) = ui.onAllNodesWithContentDescription(str(id))
    private fun keys(k: String) = ui.waitUntil(10_000) { ui.onAllNodes(hasText("7") and hasClickAction()).fetchSemanticsNodes().isNotEmpty() }.also { k.split(' ').filter { it.isNotEmpty() }.forEach { x -> if (x == "done") ui.onAllNodesWithText(str(R.string.done)).onLast().performClick() else ui.onAllNodes(hasText(x) and hasClickAction()).onLast().performClick(); ui.waitForIdle() } }

    /** A few weeks of ordinary life, ending today. */
    private fun money(today: java.time.LocalDate) = runBlocking {
        c.money.open(today); val r = kotlin.random.Random(7)
        suspend fun add(kind: MoneyKind, amount: Long, cur: String, cat: String?, d: java.time.LocalDate, note: String = "", account: String = "a-cash", to: String? = null, toAmount: Long? = null, toCur: String? = null) =
            c.money.save(MoneyEntry(java.util.UUID.randomUUID().toString(), kind.ordinal, amount, cur, cat, account, to, toAmount, toCur, d.toEpochDay().toInt(), 480 + r.nextInt(700), note, createdAt = 0, updatedAt = 0), null, today)
        for (m in 0L..5L) add(MoneyKind.INCOME, 45_000 + m * 1_500, "USD", "i-salary", today.minusMonths(m).withDayOfMonth(1), "Salary", "a-bank")
        for (n in 0L until 170) { val d = today.minusDays(n); if (r.nextInt(4) > 0) add(MoneyKind.EXPENSE, 100L + r.nextInt(900), "USD", listOf("e-food", "e-coffee", "e-transport", "e-study")[r.nextInt(4)], d); if (r.nextInt(3) == 0) add(MoneyKind.EXPENSE, 1_000L * (2 + r.nextInt(30)), "KHR", listOf("e-market", "e-food")[r.nextInt(2)], d, "នំបញ្ចុក") }
        add(MoneyKind.TRANSFER, 10_000, "USD", null, today, account = "a-bank", to = "a-cash"); add(MoneyKind.TRANSFER, 2_000, "USD", null, today, account = "a-cash", to = "a-cash", toAmount = 82_000, toCur = "KHR")
        add(MoneyKind.EXPENSE, 12_000, "USD", "e-home", today.withDayOfMonth(1), "Rent", "a-bank")
    }
    private fun moneyTour(p: String) {
        tab(R.string.folders); ui.onAllNodesWithText(str(R.string.money)).onFirst().performScrollTo(); shot("${p}_folders"); ui.onAllNodesWithText(str(R.string.money)).onFirst().performClick(); see(str(R.string.money_by_day)); Thread.sleep(300); shot("${p}_month")
        ui.onAllNodes(hasScrollToIndexAction()).onLast().performScrollToIndex(6); shot("${p}_month2"); ui.onAllNodes(hasScrollToIndexAction()).onLast().performScrollToIndex(0)
        tap(str(R.string.money_year)); see(str(R.string.money_by_month)); Thread.sleep(300); shot("${p}_year"); tap(str(R.string.money_day)); Thread.sleep(300); shot("${p}_day")
        icon(R.string.money_add); see(str(R.string.money_amount)); Thread.sleep(300); shot("${p}_entry"); tap(str(R.string.money_transfer)); shot("${p}_transfer"); s.onActivity { it.onBackPressedDispatcher.onBackPressed() }; ui.waitForIdle()
        icon(R.string.money_setup); see(str(R.string.money_accounts)); Thread.sleep(300); shot("${p}_setup");
        ui.onAllNodesWithText(str(R.string.money_backup)).onFirst().performScrollTo(); shot("${p}_setup2")
    }
    @Test fun moneyLight() { runBlocking { c.settings.setMoneyRate(4_100) }; money(java.time.LocalDate.now()); start(); moneyTour("money_en") }
    @Test fun moneyKhmerDark() { runBlocking { c.settings.setTheme(ThemeMode.DARK) }; money(java.time.LocalDate.now()); RuntimeEnvironment.setQualifiers("+km"); start(); moneyTour("money_km") }
    @Test fun moneyLargeFont() { runBlocking { c.settings.setFontScale(1.6f) }; money(java.time.LocalDate.now()); RuntimeEnvironment.setQualifiers("+w320dp-h640dp"); start(); moneyTour("money_big") }

    /** With the app in Khmer these pages live in a view of their own. What was typed must survive the way to the camera and back. */
    @Test fun anUnsavedEntrySurvivesTheCamera() {
        RuntimeEnvironment.setQualifiers("+km"); start(); tab(R.string.folders); ui.onAllNodesWithText(str(R.string.money)).onFirst().performScrollTo().performClick(); icon(R.string.money_add); keys("4 2"); ui.onAllNodesWithText("Done").onLast().performClick(); ui.waitForIdle(); tap("Coffee")
        ui.onNodeWithText(str(R.string.money_photo_receipt), substring = true).performScrollTo().performClick(); ui.waitForIdle(); ui.onAllNodesWithText("$ 42").assertCountEquals(0)
        s.onActivity { it.onBackPressedDispatcher.onBackPressed() }; see("$ 42"); see("Coffee")
    }

    /** The way of every day: amount, category, save. */
    @Test fun recordIncomeExpenseAndTransfer() {
        start(); tab(R.string.folders); ui.onAllNodesWithText(str(R.string.money)).onFirst().performScrollTo().performClick(); see(str(R.string.money_empty)); shot("money_empty")
        fun month() = runBlocking { MoneyReport.sums(c.db.money().all()) }
        icon(R.string.money_add); see(str(R.string.money_amount)); keys("1 2 . 5 0 + 3 × 2"); see("= $18.50"); shot("money_sum"); keys("done"); see(str(R.string.c_coffee)); shot("money_categories"); tap(str(R.string.c_coffee))
        ui.onNode(hasSetTextAction() and hasContentDescription(str(R.string.money_note))).performTextInput("Coffee with a friend"); ui.onAllNodesWithText(str(R.string.save)).onLast().performClick(); see("Coffee with a friend"); see("−$18.50"); shot("money_first")
        // Riel have no cents: their pad has 000 in place of the point.
        icon(R.string.money_add); see(str(R.string.money_amount)); ui.onAllNodesWithContentDescription(str(R.string.money_currency) + " KHR").onFirst().performClick(); keys("5 000 done"); tap(str(R.string.c_market)); tap(str(R.string.money_save_next)); see(str(R.string.money_saved))
        assertEquals(mapOf("USD" to 1_850L, "KHR" to 5_000L), month().expense)
        // The next one keeps the currency. Income, then a transfer that is also an exchange.
        keys(""); tap(str(R.string.money_income)); ui.onAllNodesWithContentDescription(str(R.string.money_currency) + " USD").onFirst().performClick(); keys("5 00 done"); tap(str(R.string.c_salary)); tap(str(R.string.money_save_next)); ui.waitForIdle()
        keys(""); tap(str(R.string.money_transfer)); keys("1 0 done"); see(str(R.string.a_bank)); ui.onAllNodesWithText(str(R.string.a_cash)).onLast().performClick(); ui.waitForIdle()
        ui.onAllNodesWithText(str(R.string.save)).onLast().performClick(); see(str(R.string.money_need_two)); s.onActivity { it.onBackPressedDispatcher.onBackPressed() }; ui.waitForIdle()
        tap(str(R.string.money_received)); ui.onAllNodesWithContentDescription(str(R.string.money_currency) + " KHR").onFirst().performClick(); keys("4 1 000 done"); shot("money_exchange"); ui.onAllNodesWithText(str(R.string.save)).onLast().performClick(); see("→ 41,000៛"); shot("money_all")
        assertEquals(mapOf("USD" to 50_000L), month().income); assertEquals(mapOf("USD" to 1_850L, "KHR" to 5_000L), month().expense)
        assertEquals(mapOf("USD" to 47_150L, "KHR" to 36_000L), runBlocking { c.money.observeBalances(java.time.LocalDate.now()).first() }.associate { it.currency to it.amount })
        // Leaving with something typed asks first; deleting asks too.
        icon(R.string.money_add); keys("7"); s.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        shot("money_leave"); see(str(R.string.money_discard))
        ui.onNodeWithText(str(R.string.money_leave)).performClick()
        shot("money_left"); see(str(R.string.money_by_day))
        ui.onAllNodes(hasScrollToIndexAction()).onLast().performScrollToNode(hasText("Coffee with a friend")); ui.onAllNodesWithText("Coffee with a friend").onFirst().performClick(); see(str(R.string.money_category)); shot("money_edit"); icon(R.string.delete); see(str(R.string.money_delete)); ui.onAllNodesWithText(str(R.string.delete)).onLast().performClick(); ui.waitForIdle(); see(str(R.string.money_by_day))
        assertEquals(mapOf("KHR" to 5_000L), month().expense)
        // Search looks through everything and adds up what it finds.
        icon(R.string.money_search); ui.onAllNodes(hasSetTextAction()).onFirst().performTextInput("market"); see(app.getString(R.string.money_found, 1)); shot("money_search")
    }

    @Test fun emptyApp() { start(); shot("empty_home"); ui.onAllNodesWithText("Study").assertCountEquals(0) }

    @Test fun placesAndSmartFolders() {
        runBlocking {
            val a = c.notes.create("Exam plan", Markdown.parse("Read chapter 3 #exam #MK310\n- [ ] Slides")); val b = c.notes.create("Old project", Markdown.parse("Done #exam"))
            c.notes.archive(listOf(b.id), true); c.notes.create("Groceries", Markdown.parse("Rice")); c.notes.viewed(a.id)
            c.notes.attach(a.id, c.files.stage(picture(600, 400).inputStream()), "board.png", "image/png", 600, 400)
        }
        start(); see("Exam plan"); ui.onAllNodesWithText("Old project").assertCountEquals(0); shot("places")
        tapScroll("#exam"); see("Exam plan"); ui.onAllNodesWithText("Groceries").assertCountEquals(0); shot("tag"); icon(R.string.back)
        tab(R.string.folders); tapScroll(str(R.string.archive)); see("Old project"); shot("archive"); icon(R.string.back)
        tapScroll(str(R.string.attachments)); see("board.png"); shot("files"); icon(R.string.back)
        tapScroll(str(R.string.all_tags)); see("Exam plan"); ui.onAllNodesWithText("Groceries").assertCountEquals(0); icon(R.string.back); tab(R.string.notes_tab)
        tap(str(R.string.new_folder)); tap(str(R.string.new_smart_folder)); see(str(R.string.smart_body)); shot("smart_edit")
        ui.onNodeWithText(str(R.string.folder_name)).performTextInput("To do"); tapScroll(str(R.string.unfinished)); shot("smart_edit2"); tapScroll(str(R.string.save))
        see("To do"); tap("To do"); see("Exam plan"); ui.onAllNodesWithText("Groceries").assertCountEquals(0); shot("smart"); icon(R.string.back)
        icon(R.string.sort); shot("sort"); tap(str(R.string.sort_manual)); see(str(R.string.all_notes))
        ui.onAllNodesWithText("Groceries").onFirst().performTouchInput { longClick() }; see("1 selected"); icon(R.string.more); see(str(R.string.edit_tags)); tap(str(R.string.duplicate))
        // The tag dialog itself is checked on a device: a focused field in a dialog never counts as idle here.
        runBlocking { c.notes.changeTags(listOf(c.notes.active.first().first { it.title == "Groceries" }.id), listOf("home"), emptyList()) }; see("#home")
        tap(str(R.string.search_hint)); tap(str(R.string.photos)); see("Exam plan"); shot("search_filter")
    }

    @Test fun iconsPagesFolderTreeAndToDo() {
        val (work, inner) = runBlocking { val w = c.folders.create("Work", null, 2); val i = c.folders.create("Plans", w.id, 3); c.folders.update(w.id) { it.copy(icon = "\uD83D\uDCBC") }; w.id to i.id }
        val n = runBlocking { c.notes.create("My projects", Markdown.parse("Everything I work on\n- [ ] Call the printer\n- [x] Pay rent"), work).also { c.notes.setIcon(it.id, "\uD83D\uDE80") } }
        start(); tap("My projects"); fields()
        s.onActivity { val f = find(it.window.decorView)!!; assertEquals("\uD83D\uDE80", f.icon.text.toString()); assertEquals(android.view.View.VISIBLE, f.icon.visibility) }
        see(app.resources.getQuantityString(R.plurals.n_characters, 44, 44))
        icon(R.string.attach); tap(str(R.string.new_page)); ui.waitUntil(15_000) { runBlocking { c.notes.active.first().size == 2 } }
        ui.waitUntil(15_000) { ui.waitForIdle(); var f = false; s.onActivity { f = find(it.window.decorView)?.title?.text?.isEmpty() == true }; f }; ui.waitForIdle()
        s.onActivity { find(it.window.decorView)!!.title.setText("First page") }
        icon(R.string.back); see("First page"); assertTrue(runBlocking { c.notes.active.first().any { it.title == "First page" && it.folderId == work } }); shot("pages")
        val doc = runBlocking { c.notes.load(n.id)!!.doc }; val page = runBlocking { c.notes.active.first().first { it.title == "First page" }.id }
        assertEquals("note:$page", doc.blocks.single { it.embed != null }.embed!!.url)
        icon(R.string.back); tab(R.string.folders); see("Work"); ui.onAllNodesWithText("Plans").assertCountEquals(0)
        icon(R.string.show_subfolders); see("Plans"); shot("tree"); tapScroll(str(R.string.uncategorized)); ui.onAllNodesWithText("My projects").assertCountEquals(0); icon(R.string.back)
        tapScroll("Plans"); see(str(R.string.empty_folder)); icon(R.string.back)
        tab(R.string.todo); see("Call the printer"); ui.onAllNodesWithText("Pay rent").assertCountEquals(0); tap("Call the printer")
        ui.waitUntil(15_000) { runBlocking { c.notes.load(n.id)!!.doc.checkDone == 2 } }
        ui.onNode(hasSetTextAction()).performTextInput("Buy paper"); icon(R.string.add); see("Buy paper"); shot("todo")
        assertEquals(listOf("Buy paper"), runBlocking { c.notes.todos().first().flatMap { it.items }.filter { !it.done }.map { it.text } })
        assertTrue(inner.isNotEmpty())
    }

    @Test fun subfoldersAreAList() {
        RuntimeEnvironment.setQualifiers("+night")
        val top = runBlocking {
            val t = c.folders.create("Workspace", null, 1)
            listOf("Shared documents for the whole team and its partners" to 3, "Inbox" to 0, "គំនិតអាជីវកម្ម" to 5, "Plans" to 4).forEachIndexed { i, (n, col) -> val f = c.folders.create(n, t.id, col); repeat(i * 4) { c.notes.create("$n $it", Markdown.parse("x"), f.id) } }
            c.notes.create("Rules", Markdown.parse("Read this page before you work here."), t.id); c.notes.create("Guide", Markdown.parse("How to use it every day."), t.id); t.id
        }
        // A folder with folders starts as titles only; the list with cards is one of the other views.
        start(); tap("Workspace"); see("Rules"); ui.onAllNodesWithText("How to use it every day.").assertCountEquals(0); icon(R.string.view_change); tap(str(R.string.view_list))
        see("Rules"); see("Inbox"); see("12"); shot("subfolders")
        // One below the other, over the whole width, and the number of notes at the end of the row.
        fun at(t: String) = ui.onNodeWithText(t, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertTrue(at("Inbox").bottom < at("Plans").top); assertEquals(at("Inbox").left, at("Plans").left, 1f); assertTrue(at("12").left > at("Plans").right)
        // Closed, the notes come up; it stays closed the next time.
        val before = at("Rules").top; icon(R.string.collapse); ui.waitUntil(10_000) { ui.onAllNodesWithText("Inbox").fetchSemanticsNodes().isEmpty() }; assertTrue(at("Rules").top < before); shot("subfolders_closed")
        icon(R.string.back); tap("Workspace"); see("Rules"); ui.onAllNodesWithText("Inbox").assertCountEquals(0)
        icon(R.string.expand); see("Inbox"); ui.onNodeWithText("Plans").performTouchInput { longClick() }; see(str(R.string.move_up)); shot("subfolders_menu"); tap(str(R.string.move_up))
        ui.waitUntil(10_000) { runBlocking { c.folders.currentTree().childrenOf(top).map { it.name }.take(2) == listOf("Plans", "Inbox") } }
        tap("Plans"); see("Plans 11"); icon(R.string.back); see("Rules")
    }

    @Test fun titlesOnly() {
        RuntimeEnvironment.setQualifiers("+night")
        val inner = runBlocking {
            val t = c.folders.create("Workspace", null, 1); val d = c.folders.create("3. Shared documents", t.id, 3); c.folders.create("Inbox", t.id, 3)
            for (n in listOf("10. Archive", "4. Guide for the team", "Workspace", "2. Shared knowledge", "1. Rules for everybody")) c.notes.create(n, Markdown.parse("What stands inside is not shown."), t.id)
            c.notes.setIcon(c.notes.create("Marketing", Markdown.parse("x"), t.id).id, "\uD83D\uDE80"); c.notes.create("In documents", Markdown.parse("Text below."), d.id); d.id
        }
        start(); tap("Workspace"); see("1. Rules for everybody"); shot("titles")
        // Only titles: one line each, close together, numbers in their order, folders among the notes.
        val rows = listOf("1. Rules for everybody", "2. Shared knowledge", "3. Shared documents", "4. Guide for the team", "10. Archive", "Inbox", "Marketing")
        fun at(t: String) = ui.onNodeWithText(t).fetchSemanticsNode().boundsInRoot
        val density = app.resources.displayMetrics.density
        rows.zipWithNext { x, y -> assertEquals("$x, $y", 38f, (at(y).top - at(x).top) / density, 1.5f) }
        assertTrue(ui.onAllNodesWithText("Workspace").fetchSemanticsNodes().map { it.boundsInRoot.top }.max() < at(rows[0]).top)
        for (t in listOf("What stands inside", str(R.string.today), str(R.string.folders), "6 ")) ui.onAllNodesWithText(t, substring = true).assertCountEquals(0)
        // Holding a title selects it as in the other lists, a tap opens the note or the folder.
        ui.onNodeWithText("Marketing").performTouchInput { longClick() }; see(app.resources.getQuantityString(R.plurals.n_selected, 1, 1)); tap("10. Archive"); see(app.resources.getQuantityString(R.plurals.n_selected, 2, 2)); shot("titles_selected"); icon(R.string.close)
        tap("4. Guide for the team"); fields(); icon(R.string.back); see("Inbox")
        ui.onNodeWithText("3. Shared documents").performTouchInput { longClick() }; see(str(R.string.new_subfolder)); tap(str(R.string.pin)); ui.waitUntil(10_000) { runBlocking { c.folders.get(inner)!!.pinned } }; ui.waitUntil(10_000) { at("3. Shared documents").top < at("1. Rules for everybody").top }
        // A folder without folders keeps its list; the choice is remembered for each folder.
        tap("3. Shared documents"); see("Text below."); icon(R.string.view_change); tap(str(R.string.view_titles)); ui.waitUntil(10_000) { ui.onAllNodesWithText("Text below.").fetchSemanticsNodes().isEmpty() }; see("In documents")
        runBlocking { val t = c.folders.get(inner)!!.parentId; repeat(12) { c.notes.create("Page $it", Markdown.parse("What stands inside is not shown."), t) } }
        icon(R.string.back); see("Page 1"); icon(R.string.view_change); tap(str(R.string.view_list)); see("What stands inside")
        // The other view starts at its top, where the folders are.
        see(str(R.string.folders)); see("3. Shared documents"); assertEquals(2, runBlocking { c.settings.now() }.titleFolders.size)
        icon(R.string.view_change); tap(str(R.string.view_grid)); ui.waitUntil(10_000) { runBlocking { c.settings.now() }.view.name == "GRID" }
        ui.onAllNodesWithText("Page 11").onFirst().performTouchInput { longClick() }; see(app.resources.getQuantityString(R.plurals.n_selected, 1, 1))
    }

    @Test fun writeANoteFromScratch() {
        start(); icon(R.string.new_note); tap(str(R.string.create_text)); fields()
        s.onActivity { a -> val f = find(a.window.decorView)!!; assertTrue("ready to type", f.body.isFocused); f.title.setText("My first note"); f.body.text.insert(0, "- buy milk\nand eggs") }
        icon(R.string.back); see("My first note")
        val n = runBlocking { c.notes.active.first().single() }; assertEquals("My first note", n.title); assertTrue(n.preview.contains("eggs"))
        // The app is closed and opened again.
        s.close(); start(); tap("My first note"); fields(); s.onActivity { a -> assertTrue(find(a.window.decorView)!!.doc().plainText.contains("eggs")) }
        icon(R.string.more); tap(str(R.string.move_to_trash)); ui.waitUntil(15_000) { runBlocking { c.notes.trash.first().size == 1 } }
        tab(R.string.settings); tapScroll(str(R.string.trash)); tap(str(R.string.restore)); ui.waitUntil(15_000) { runBlocking { c.notes.active.first().size == 1 } }
    }

    @Test fun foldersFromTheUi() {
        // The dialog itself is checked on a device: a focused field in a dialog never counts as idle in Robolectric.
        runBlocking { c.folders.create("សាលារៀន") }; start(); tap("សាលារៀន")
        // Holding the button skips the menu.
        ui.onNodeWithContentDescription(str(R.string.new_note)).performTouchInput { longClick() }; ui.waitForIdle(); fields()
        s.onActivity { find(it.window.decorView)!!.title.setText("Inside") }; icon(R.string.back); see("Inside")
        val f = runBlocking { c.folders.currentTree().folders.single() }; assertEquals(f.id, runBlocking { c.notes.active.first().single().folderId })
    }


    /** Waits until the note is loaded. */
    private fun fields() = ui.waitUntil(15_000) { ui.waitForIdle(); var f = false; s.onActivity { f = find(it.window.decorView) != null }; f }
    private fun find(v: android.view.View): EditorFields? { if (v is EditorFields) return v; if (v is android.view.ViewGroup) for (i in 0 until v.childCount) find(v.getChildAt(i))?.let { return it }; return null }
}
