package app.mynotes.ui.editor

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import android.view.ViewGroup
import app.mynotes.domain.Embed

/** The text with everything that lies in it: tables, pictures, recordings, graphs. */
@SuppressLint("ViewConstructor")
class NoteBody(context: Context, val edit: RichEditText, private val make: (Embed, (Embed) -> Unit, () -> Unit) -> Item) : ViewGroup(context) {
    /** A view that can be pointed at new content without losing its state. */
    interface Item { val view: View; /** False if this view cannot show [e]. */ fun show(e: Embed): Boolean }

    private class Slot(var span: ObjectSpan, val item: Item)
    private var slots = listOf<Slot>()
    /** 0 plain, 1 lines, 2 grid */
    var paper = 0; set(v) { if (field != v) { field = v; invalidate() } }
    private val ink = Paint()

    init { setWillNotDraw(false); addView(edit); edit.onObjects = ::sync; edit.onFind = { q, now, r, c, at -> for (s in slots) (s.item.view as? TableView)?.find(q, if (s.span === now) Triple(r, c, at) else null) } }

    /** Matches views to the objects in the text again, keeping as many views as possible. */
    fun sync() {
        val now = edit.objects(); val old = slots.toMutableList()
        val taken = HashMap<ObjectSpan, Slot>()
        fun claim(o: ObjectSpan, ok: (Slot) -> Boolean) { if (o !in taken) old.firstOrNull(ok)?.let { old.remove(it); taken[o] = it } }
        now.forEach { o -> claim(o) { it.span === o } }
        now.forEach { o -> claim(o) { it.span.embed?.file != null && it.span.embed?.file == o.embed?.file } }
        now.forEach { o -> if (o.embed?.file == null) claim(o) { it.span.embed == o.embed } }
        // Undo inside a table rebuilds the text; the same table keeps its view and its cursor.
        now.forEach { o -> if (o.embed?.table != null) claim(o) { it.span.embed?.table != null } }
        slots = now.map { o ->
            val s = taken[o]
            if (s != null && s.item.show(o.embed!!)) s.also { it.span = o }
            else {
                if (s != null) old.add(s)
                lateinit var slot: Slot
                slot = Slot(o, make(o.embed!!, { e -> slot.span = edit.updateObject(slot.span, e); if (!slot.item.show(e)) sync() else requestLayout() }, { edit.removeObject(slot.span) }))
                slot.item.show(o.embed); addView(slot.item.view); slot
            }
        }
        old.forEach { removeView(it.item.view) }
        requestLayout()
    }

    fun viewOf(ref: String): View? = slots.firstOrNull { it.span.embed?.file == ref }?.item?.view
    fun <T : View> lastOf(type: Class<T>): T? = slots.map { it.item.view }.filterIsInstance(type).lastOrNull()
    fun leave(v: View) { slots.firstOrNull { it.item.view === v }?.let { edit.leaveObject(it.span) } }
    fun remove(v: View) { slots.firstOrNull { it.item.view === v }?.let { edit.removeObject(it.span) } }
    fun update(v: View, f: (Embed) -> Embed) { slots.firstOrNull { it.item.view === v }?.let { s -> s.span = edit.updateObject(s.span, f(s.span.embed!!)); s.item.show(s.span.embed!!); requestLayout() } }

    override fun onMeasure(ws: Int, hs: Int) {
        val w = MeasureSpec.getSize(ws); val inner = w - edit.paddingLeft - edit.paddingRight
        for (s in slots) {
            s.item.view.visibility = if (s.span.hidden) GONE else VISIBLE
            if (s.span.hidden) continue
            s.item.view.measure(MeasureSpec.makeMeasureSpec(inner.coerceAtLeast(0), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            edit.setHeight(s.span, s.item.view.measuredHeight)
        }
        edit.minHeight = if (MeasureSpec.getMode(hs) == MeasureSpec.UNSPECIFIED) 0 else MeasureSpec.getSize(hs)
        edit.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        setMeasuredDimension(w, maxOf(edit.measuredHeight, edit.minHeight))
    }

    override fun onLayout(c: Boolean, l: Int, t: Int, r: Int, b: Int) {
        edit.layout(0, 0, r - l, b - t)
        for (s in slots) { val y = edit.topOf(s.span) ?: continue; val v = s.item.view; v.layout(edit.paddingLeft, y, edit.paddingLeft + v.measuredWidth, y + v.measuredHeight) }
    }

    override fun onDraw(c: Canvas) {
        if (paper == 0) return
        val step = edit.lineHeight.toFloat().coerceAtLeast(12f); val clip = c.clipBounds
        ink.color = edit.look.line; ink.strokeWidth = resources.displayMetrics.density * 0.8f
        var y = step; while (y < height) { if (y >= clip.top - 1 && y <= clip.bottom + 1) c.drawLine(0f, y, width.toFloat(), y, ink); y += step }
        if (paper == 2) { var x = step / 2; while (x < width) { c.drawLine(x, clip.top.toFloat(), x, clip.bottom.toFloat(), ink); x += step } }
    }
}
