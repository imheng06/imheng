package app.mynotes.quick

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Paint
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import app.mynotes.AppContainer
import app.mynotes.MainActivity
import app.mynotes.R
import app.mynotes.container
import app.mynotes.data.FolderTree
import app.mynotes.data.NoteItem
import app.mynotes.data.Todo
import app.mynotes.data.TodoList
import app.mynotes.data.db.FolderEntity
import app.mynotes.ui.home.countsIn
import app.mynotes.ui.home.notesIn
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import androidx.compose.ui.graphics.toArgb
import app.mynotes.ui.theme.folderTint

/**
 * What the widgets have in common. Everybody who holds the phone can see the home screen: private notes never
 * appear there, and while the app has a lock no note, no to-do and no folder name does.
 */
abstract class AppWidget : AppWidgetProvider() {
    protected abstract suspend fun draw(c: AppContainer, ids: IntArray): (Int) -> RemoteViews

    suspend fun draw(c: AppContainer) {
        val m = c.app.getSystemService(AppWidgetManager::class.java) ?: return
        val ids = m.getAppWidgetIds(ComponentName(c.app, javaClass)); if (ids.isNotEmpty()) { val v = draw(c, ids); ids.forEach { m.updateAppWidget(it, v(it)) } }
    }

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val pending = goAsync(); val c = context.container
        c.scope.launch { try { val v = draw(c, ids); ids.forEach { manager.updateAppWidget(it, v(it)) } } finally { pending.finish() } }
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle?) = onUpdate(context, manager, intArrayOf(id))

    companion object {
        /** Redraws the widgets on the home screen soon after something that they show has changed. */
        @OptIn(FlowPreview::class)
        fun keepCurrent(c: AppContainer) {
            val all = listOf(TodoWidget(), FolderWidget(), FoldersWidget())
            c.scope.launch { merge(c.notes.active.map { }, c.folders.tree.map { }, c.settings.settings.map { it.appLock to it.glass }.distinctUntilChanged().map { }).debounce(1_500).collect { all.forEach { runCatching { it.draw(c) } } } }
        }

        /** Asks the home screen to place a widget. False if it cannot be asked; then it is placed by hand. */
        fun place(c: Context, widget: Class<out AppWidgetProvider>): Boolean = runCatching { val m = c.getSystemService(AppWidgetManager::class.java); m.isRequestPinAppWidgetSupported && m.requestPinAppWidget(ComponentName(c, widget), null, null) }.getOrDefault(false)

        internal const val FIXED = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        // Rows add what they stand for to this intent, so it has to be changeable; it names its target.
        internal const val OPEN = PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        internal fun main(c: Context) = Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        internal fun start(c: Context, code: Int, i: Intent, flags: Int = FIXED) = PendingIntent.getActivity(c, code, i.takeIf { it.action != null } ?: i.setAction(Intent.ACTION_VIEW), flags)

        /** Clear glass without colour, or the plain look, as in the app. */
        internal fun RemoteViews.dress(c: Context, glass: Boolean, vararg buttons: Int) {
            if (!glass) return
            val p = (11 * c.resources.displayMetrics.density).toInt()
            setInt(android.R.id.background, "setBackgroundResource", R.drawable.widget_glass); setColor(R.id.empty, "setTextColor", R.color.widget_glass_soft)
            buttons.forEach { setInt(it, "setBackgroundResource", R.drawable.widget_drop); setViewPadding(it, p, p, p, p); setColor(it, "setColorFilter", R.color.widget_text) }
        }

        /** Shows [rows], or [why] there are none. */
        internal fun RemoteViews.fill(rows: List<RemoteViews>, why: String) {
            setViewVisibility(R.id.list, if (rows.isEmpty()) View.GONE else View.VISIBLE); setViewVisibility(R.id.empty, if (rows.isEmpty()) View.VISIBLE else View.GONE); setTextViewText(R.id.empty, why)
            if (rows.isNotEmpty()) setRemoteAdapter(R.id.list, RemoteViews.RemoteCollectionItems.Builder().setViewTypeCount(1).apply { rows.forEachIndexed { i, r -> addItem(i.toLong(), r) } }.build())
        }
    }
}

/** What is still to do, from the checklists of all notes. A line is ticked off right on the home screen. */
class TodoWidget : AppWidget() {
    class Row(val note: String, val from: String, val t: Todo)
    /** [rows] is null if nothing may be shown. */
    class Look(val rows: List<Row>?, val left: Int, val glass: Boolean)

    override suspend fun draw(c: AppContainer, ids: IntArray): (Int) -> RemoteViews { val l = look(c); return { views(c.app, l) } }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != TICK) return super.onReceive(context, intent)
        val id = intent.getStringExtra(NOTE) ?: return; val t = Todo(intent.getIntExtra(AT, -1), intent.getStringExtra(TEXT) ?: return, false, 0); val on = intent.getBooleanExtra(RemoteViews.EXTRA_CHECKED, false)
        val pending = goAsync(); val c = context.container
        c.scope.launch { try { tick(c, id, t, on) } finally { pending.finish() } }
    }

    companion object {
        internal const val TICK = "app.mynotes.TICK"; internal const val NOTE = "note"; internal const val AT = "at"; internal const val TEXT = "text"
        private const val OPEN_ROWS = 40; private const val DONE_ROWS = 6
        private var later: Job? = null

        suspend fun tick(c: AppContainer, id: String, t: Todo, on: Boolean) {
            val n = c.notes.item(id)
            if (n != null && !n.isPrivate && !c.settings.now().appLock) c.notes.tick(id, t, on)
            // The phone draws the tick by itself. The list is sorted anew only when no other line is being ticked.
            synchronized(this) { later?.cancel(); later = c.scope.launch { delay(900); TodoWidget().draw(c) } }
        }

        /** What is open comes first; a few finished lines stay at the end, so that a wrong tick can be taken back. */
        fun pick(lists: List<TodoList>, locked: Boolean, glass: Boolean = false): Look {
            if (locked) return Look(null, 0, glass)
            val shown = lists.filter { !it.note.isPrivate && !it.note.archived && it.note.deletedAt == null }; val many = shown.size > 1
            val all = shown.flatMap { l -> l.items.map { Row(l.note.id, if (many) l.note.heading else "", it) } }; val (done, open) = all.partition { it.t.done }
            return Look(open.take(OPEN_ROWS) + done.take(DONE_ROWS), open.size, glass)
        }

        private suspend fun look(c: AppContainer): Look { val s = c.settings.now(); return if (s.appLock) Look(null, 0, s.glass) else pick(c.notes.todos().first(), false, s.glass) }

        fun views(c: Context, l: Look): RemoteViews = RemoteViews(c.packageName, R.layout.widget_todo).apply {
            dress(c, l.glass, R.id.add)
            setTextViewText(R.id.title, c.getString(R.string.todo) + if (l.left > 0) "  ${l.left}" else "")
            setOnClickPendingIntent(R.id.title, start(c, 11, main(c).putExtra(MainActivity.EXTRA_OPEN, "todo"))); setOnClickPendingIntent(R.id.add, start(c, 12, QuickNoteActivity.intent(c, true)))
            setOnClickPendingIntent(R.id.empty, start(c, 11, main(c).putExtra(MainActivity.EXTRA_OPEN, "todo")))
            fill(l.rows.orEmpty().map { r ->
                RemoteViews(c.packageName, R.layout.widget_todo_row).apply {
                    setTextViewText(R.id.tick, r.t.text.take(200)); setCompoundButtonChecked(R.id.tick, r.t.done); setInt(R.id.tick, "setPaintFlags", Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or if (r.t.done) Paint.STRIKE_THRU_TEXT_FLAG else 0)
                    setColor(R.id.tick, "setTextColor", if (r.t.done) soft(l.glass) else R.color.widget_text)
                    setTextViewText(R.id.text, r.from); setColor(R.id.text, "setTextColor", soft(l.glass)); setViewVisibility(R.id.text, if (r.from.isBlank()) View.GONE else View.VISIBLE)
                    setOnCheckedChangeResponse(R.id.tick, RemoteViews.RemoteResponse.fromFillInIntent(Intent().putExtra(NOTE, r.note).putExtra(AT, r.t.index).putExtra(TEXT, r.t.text)))
                }
            }, c.getString(if (l.rows == null) R.string.widget_locked else R.string.todo_empty))
            setPendingIntentTemplate(R.id.list, PendingIntent.getBroadcast(c, 13, Intent(c, TodoWidget::class.java).setAction(TICK), OPEN))
        }

        internal fun soft(glass: Boolean) = if (glass) R.color.widget_glass_soft else R.color.widget_soft
    }
}

/** The notes of one folder, chosen when the widget is placed. */
class FolderWidget : AppWidget() {
    class Look(val folder: FolderEntity?, val chosen: Boolean, /** Null if nothing may be shown. */ val rows: List<NotesWidget.Row>?, val glass: Boolean)

    override suspend fun draw(c: AppContainer, ids: IntArray): (Int) -> RemoteViews {
        val s = c.settings.now(); val tree = c.folders.currentTree(); val notes = if (s.appLock) emptyList() else c.notes.active.first(); val app = c.app
        return { id -> views(app, id, pick(notes, tree, chosen(app, id), s.appLock, s.glass)) }
    }

    override fun onDeleted(context: Context, ids: IntArray) { store(context).edit().apply { ids.forEach { remove(it.toString()) } }.apply() }

    override fun onRestored(context: Context, old: IntArray, new: IntArray) { val s = store(context); val was = old.map { s.getString(it.toString(), null) }; s.edit().apply { old.forEach { remove(it.toString()) }; new.forEachIndexed { i, id -> putString(id.toString(), was.getOrNull(i)) } }.apply() }

    companion object {
        private const val COUNT = 30
        private fun store(c: Context) = c.getSharedPreferences("widgets", Context.MODE_PRIVATE)
        fun chosen(c: Context, widget: Int): String? = store(c).getString(widget.toString(), null)
        suspend fun choose(c: AppContainer, widget: Int, folder: String) { store(c.app).edit().putString(widget.toString(), folder).apply(); FolderWidget().draw(c) }

        fun pick(notes: List<NoteItem>, tree: FolderTree, id: String?, locked: Boolean, glass: Boolean = false): Look {
            if (locked) return Look(null, id != null, null, glass)
            val f = tree.byId[id] ?: return Look(null, id != null, emptyList(), glass)
            return Look(f, true, NotesWidget.pick(notesIn(notes, tree, f), false, COUNT).list, glass)
        }

        fun views(c: Context, widget: Int, l: Look): RemoteViews = RemoteViews(c.packageName, R.layout.widget_folder).apply {
            dress(c, l.glass, R.id.change, R.id.add)
            val choose = PendingIntent.getActivity(c, widget, FolderWidgetActivity.intent(c, widget), FIXED); val f = l.folder
            setTextViewText(R.id.title, if (f == null) c.getString(if (l.rows == null) R.string.app_name else R.string.widget_folder_name) else listOf(f.icon, f.name).filter(String::isNotBlank).joinToString(" "))
            setOnClickPendingIntent(R.id.title, if (f != null) start(c, 1000 + widget, main(c).putExtra(MainActivity.EXTRA_FOLDER, f.id)) else if (l.rows == null) start(c, 5, main(c)) else choose); setOnClickPendingIntent(R.id.change, choose)
            // A smart folder collects notes by rules, so a new note cannot be put into it.
            setViewVisibility(R.id.add, if (f == null || f.rule != null) View.GONE else View.VISIBLE); setViewVisibility(R.id.change, if (l.rows == null) View.GONE else View.VISIBLE)
            if (f != null) setOnClickPendingIntent(R.id.add, start(c, 100_000 + widget, main(c).putExtra(MainActivity.EXTRA_OPEN, "new").putExtra(MainActivity.EXTRA_FOLDER, f.id)))
            fill(l.rows.orEmpty().map { NotesWidget.row(c, it, l.glass) }, c.getString(when { l.rows == null -> R.string.widget_locked; f != null -> R.string.widget_folder_empty; l.chosen -> R.string.widget_folder_gone; else -> R.string.widget_choose }))
            setOnClickPendingIntent(R.id.empty, if (l.rows != null && f == null) choose else start(c, 5, main(c)))
            setPendingIntentTemplate(R.id.list, PendingIntent.getActivity(c, 6, main(c), OPEN))
        }
    }
}

/** All folders, each one tap away. */
class FoldersWidget : AppWidget() {
    class Row(val folder: FolderEntity, val depth: Int, val count: Int)

    override suspend fun draw(c: AppContainer, ids: IntArray): (Int) -> RemoteViews {
        val s = c.settings.now(); val v = views(c.app, pick(if (s.appLock) emptyList() else c.notes.active.first(), c.folders.currentTree(), s.appLock), s.glass); return { v }
    }

    companion object {
        private const val COUNT = 60
        fun pick(notes: List<NoteItem>, tree: FolderTree, locked: Boolean): List<Row>? { if (locked) return null; val n = countsIn(notes.filter { !it.isPrivate }, tree); return tree.flattened().take(COUNT).map { (f, d) -> Row(f, d, n[f.id] ?: 0) } }

        fun views(c: Context, rows: List<Row>?, glass: Boolean = false): RemoteViews = RemoteViews(c.packageName, R.layout.widget_folders).apply {
            dress(c, glass, R.id.add)
            setOnClickPendingIntent(R.id.title, start(c, 21, main(c).putExtra(MainActivity.EXTRA_OPEN, "folders"))); setOnClickPendingIntent(R.id.empty, start(c, 21, main(c).putExtra(MainActivity.EXTRA_OPEN, "folders"))); setOnClickPendingIntent(R.id.add, start(c, 22, main(c).putExtra(MainActivity.EXTRA_OPEN, "new")))
            fill(rows.orEmpty().map { r ->
                RemoteViews(c.packageName, R.layout.widget_folders_row).apply {
                    val d = c.resources.displayMetrics.density; setViewPadding(R.id.row, ((8 + minOf(r.depth, 4) * 18) * d).toInt(), 0, (10 * d).toInt(), 0)
                    val own = r.folder.icon.isNotBlank(); setViewVisibility(R.id.icon, if (own) View.GONE else View.VISIBLE); setTextViewText(R.id.emoji, r.folder.icon); setImageViewResource(R.id.icon, if (r.folder.rule != null) R.drawable.ic_smart else R.drawable.ic_folder)
                    if (glass) {
                        fun tint(dark: Boolean) = folderTint(r.folder.color, r.folder.rule != null, dark)?.toArgb()
                        val day = tint(false); val night = tint(true)
                        if (day != null && night != null) setColorInt(R.id.icon, "setColorFilter", day, night) else setColor(R.id.icon, "setColorFilter", R.color.widget_text)
                    }
                    setTextViewText(R.id.name, r.folder.name); setTextViewText(R.id.count, r.count.toString()); setColor(R.id.count, "setTextColor", TodoWidget.soft(glass))
                    setOnClickFillInIntent(R.id.row, Intent().putExtra(MainActivity.EXTRA_FOLDER, r.folder.id))
                }
            }, c.getString(if (rows == null) R.string.widget_locked else R.string.widget_no_folders))
            setPendingIntentTemplate(R.id.list, PendingIntent.getActivity(c, 23, main(c), OPEN))
        }
    }
}
