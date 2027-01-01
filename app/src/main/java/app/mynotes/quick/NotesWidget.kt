package app.mynotes.quick

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import app.mynotes.AppContainer
import app.mynotes.MainActivity
import app.mynotes.R
import app.mynotes.container
import app.mynotes.data.NoteItem
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import app.mynotes.quick.AppWidget.Companion.dress

/**
 * The widget: buttons for new notes and the notes used last. Private notes never appear on it, and with
 * the app lock on it shows no notes at all, because everybody holding the phone can see the home screen.
 */
class NotesWidget : AppWidgetProvider() {
    // Kept apart from the newer widgets, so that one placed on a home screen before stays as it is.
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val pending = goAsync(); val c = context.container
        c.scope.launch { try { val r = rows(c); val g = c.settings.now().glass; ids.forEach { manager.updateAppWidget(it, views(context, r, g)) } } finally { pending.finish() } }
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle?) = onUpdate(context, manager, intArrayOf(id))

    class Row(val id: String, val title: String, val text: String)
    /** Null if notes must not be shown. */
    class Rows(val list: List<Row>?)

    companion object {
        private const val COUNT = 20

        fun pick(notes: List<NoteItem>, locked: Boolean, max: Int = COUNT): Rows = if (locked) Rows(null) else Rows(
            notes.filter { !it.isPrivate && !it.archived && it.deletedAt == null }.sortedWith(compareByDescending<NoteItem> { it.pinned }.thenByDescending { it.updatedAt }).take(max)
                .map { Row(it.id, listOf(it.icon, it.heading).filter(String::isNotBlank).joinToString(" "), it.below.replace('\n', ' ').take(160)) },
        )

        private suspend fun rows(c: AppContainer) = pick(c.notes.active.first(), c.settings.settings.first().appLock)

        @OptIn(FlowPreview::class)
        fun keepCurrent(c: AppContainer) {
            val m = c.app.getSystemService(AppWidgetManager::class.java) ?: return; val me = ComponentName(c.app, NotesWidget::class.java)
            c.scope.launch {
                combine(c.notes.active, c.settings.settings.map { it.appLock to it.glass }.distinctUntilChanged()) { n, (l, g) -> pick(n, l) to g }.debounce(1_500).collect { (r, g) ->
                    val ids = m.getAppWidgetIds(me); if (ids.isNotEmpty()) m.updateAppWidget(ids, views(c.app, r, g))
                }
            }
        }

        private fun open(c: Context, code: Int, what: String) = PendingIntent.getActivity(c, code, Intent(c, MainActivity::class.java).setAction(Intent.ACTION_VIEW).putExtra(MainActivity.EXTRA_OPEN, what).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

        internal fun row(c: Context, n: Row, glass: Boolean) = RemoteViews(c.packageName, R.layout.widget_row).apply {
            setTextViewText(R.id.name, n.title.ifBlank { c.getString(R.string.untitled) }); setTextViewText(R.id.text, n.text); setViewVisibility(R.id.text, if (n.text.isBlank()) View.GONE else View.VISIBLE)
            setColor(R.id.text, "setTextColor", TodoWidget.soft(glass)); setOnClickFillInIntent(R.id.row, Intent().putExtra(MainActivity.EXTRA_NOTE, n.id))
        }

        fun views(c: Context, r: Rows, glass: Boolean = false): RemoteViews = RemoteViews(c.packageName, R.layout.widget).apply {
            dress(c, glass, R.id.scan, R.id.audio, R.id.check, R.id.quick)
            setOnClickPendingIntent(R.id.quick, PendingIntent.getActivity(c, 1, QuickNoteActivity.intent(c), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            setOnClickPendingIntent(R.id.check, open(c, 2, "checklist")); setOnClickPendingIntent(R.id.audio, open(c, 3, "audio")); setOnClickPendingIntent(R.id.scan, open(c, 4, "scan")); setOnClickPendingIntent(R.id.title, open(c, 5, "home"))
            val list = r.list
            setViewVisibility(R.id.list, if (list.isNullOrEmpty()) View.GONE else View.VISIBLE); setViewVisibility(R.id.empty, if (list.isNullOrEmpty()) View.VISIBLE else View.GONE)
            setTextViewText(R.id.empty, c.getString(if (list == null) R.string.widget_locked else R.string.widget_empty))
            if (!list.isNullOrEmpty()) {
                val b = RemoteViews.RemoteCollectionItems.Builder().setViewTypeCount(1)
                list.forEachIndexed { i, n -> b.addItem(i.toLong(), row(c, n, glass)) }
                setRemoteAdapter(R.id.list, b.build())
                // Rows add their own note to this intent, so it has to be changeable; it names its target.
                setPendingIntentTemplate(R.id.list, PendingIntent.getActivity(c, 6, Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            }
        }
    }
}
