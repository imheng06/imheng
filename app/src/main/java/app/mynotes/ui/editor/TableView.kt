package app.mynotes.ui.editor

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Editable
import android.text.InputType
import android.text.Spanned
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.PopupMenu
import app.mynotes.R
import app.mynotes.domain.SearchText
import app.mynotes.domain.Table
import kotlin.math.abs

/** A table that is edited in place. Every cell is a text field; the dots beside it change rows and columns. */
@SuppressLint("ViewConstructor")
class TableView(context: Context, private val look: LineLook) : HorizontalScrollView(context) {
    var onChange: (Table) -> Unit = {}
    var onRemove: () -> Unit = {}
    /** Leave the table downwards, for example with Enter in an empty last row. */
    var onLeave: () -> Unit = {}
    var table = Table.empty(); private set
    private val grid = Grid(context)
    private var filling = false
    private var textSize = 0f; private var textColor = 0; private var face: Typeface? = null
    private val d = look.density

    init { isHorizontalScrollBarEnabled = false; isFillViewport = true; addView(grid, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)); build() }

    fun bind(t: Table) { if (t == table) return; table = t.normalized(); build() }
    fun style(size: Float, color: Int, tf: Typeface?) { textSize = size; textColor = color; face = tf; for (c in grid.cells) dress(c); grid.invalidate() }
    fun focusFirst() { grid.cells.firstOrNull()?.requestFocus() }

    private fun dress(c: Cell) { c.setTextSize(TypedValue.COMPLEX_UNIT_PX, textSize.takeIf { it > 0 } ?: (16 * d)); c.setTextColor(textColor); face?.let { c.typeface = it } }

    private inner class Cell(context: Context) : EditText(context) {
        var row = 0; var col = 0
        init {
            background = null; setPadding((9 * d).toInt(), (7 * d).toInt(), (9 * d).toInt(), (7 * d).toInt()); gravity = Gravity.TOP or Gravity.START
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT
            setHorizontallyScrolling(false); maxLines = 50; imeOptions = EditorInfo.IME_ACTION_NEXT or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING; isFallbackLineSpacing = true
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                override fun afterTextChanged(s: Editable) { if (!filling) typed(row, col, s.toString().replace('\n', ' ')) }
            })
            setOnEditorActionListener { _, a, e -> if (a == EditorInfo.IME_ACTION_NEXT || a == EditorInfo.IME_NULL && e?.action == KeyEvent.ACTION_DOWN) { next(); true } else false }
            onFocusChangeListener = OnFocusChangeListener { _, on -> grid.invalidate(); if (on) grid.requestLayout() }
        }
        /** The next cell; behind the last one a new row begins. */
        private fun next() = when { col + 1 < table.columns -> focus(row, col + 1); row + 1 < table.rows.size -> focus(row + 1, 0); table.rows.last().all { it.isBlank() } && table.rows.size > 1 -> onLeave(); else -> { addRow(row + 1); focus(row + 1, 0) } }
        override fun onKeyDown(k: Int, e: KeyEvent): Boolean {
            if (k == KeyEvent.KEYCODE_TAB) { if (e.isShiftPressed) { if (col > 0) focus(row, col - 1) else if (row > 0) focus(row - 1, table.columns - 1) } else next(); return true }
            if (k == KeyEvent.KEYCODE_DPAD_DOWN && layout?.let { it.getLineForOffset(selectionEnd) == it.lineCount - 1 } == true) { if (row + 1 < table.rows.size) focus(row + 1, col) else onLeave(); return true }
            if (k == KeyEvent.KEYCODE_DPAD_UP && row > 0 && layout?.getLineForOffset(selectionStart) == 0) { focus(row - 1, col); return true }
            return super.onKeyDown(k, e)
        }
        override fun onTextContextMenuItem(id: Int): Boolean {
            if (id == android.R.id.paste || id == android.R.id.pasteAsPlainText) {
                val s = context.getSystemService(ClipboardManager::class.java)?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty().trimEnd('\n')
                if ('\t' in s || '\n' in s) paste(row, col, s.lines().map { it.split('\t') }) else super.onTextContextMenuItem(android.R.id.pasteAsPlainText)
                return true
            }
            return super.onTextContextMenuItem(id)
        }
    }

    /** Marks the text that is looked for. [now] is the row, column and place of the current match. */
    fun find(query: String, now: Triple<Int, Int, Int>?) {
        for (c in grid.cells) {
            val t = c.text; t.getSpans(0, t.length, FindSpan::class.java).forEach { t.removeSpan(it) }
            var from = 0
            while (query.isNotEmpty()) { val r = SearchText.find(t.toString(), query, from) ?: break; t.setSpan(FindSpan(look, now == Triple(c.row, c.col, r.first)), r.first, r.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE); from = r.last + 1 }
        }
        if (now != null) grid.cells.getOrNull(now.first * table.columns + now.second)?.let { c -> post { smoothScrollTo((c.left - width / 3).coerceAtLeast(0), 0) } }
    }

    private fun build() {
        filling = true
        val f = focused(); val n = table.rows.size * table.columns
        while (grid.cells.size > n) grid.removeView(grid.cells.removeAt(grid.cells.lastIndex))
        while (grid.cells.size < n) { val c = Cell(context); dress(c); grid.cells.add(c); grid.addView(c) }
        grid.cells.forEachIndexed { i, c ->
            c.row = i / table.columns; c.col = i % table.columns
            val s = table.rows[c.row][c.col]; if (c.text.toString() != s) c.setText(s)
            c.contentDescription = context.getString(R.string.table_cell, c.row + 1, c.col + 1)
        }
        filling = false
        if (f != null) focus(f.first.coerceAtMost(table.rows.size - 1), f.second.coerceAtMost(table.columns - 1))
        grid.requestLayout(); grid.invalidate()
    }

    private fun focused(): Pair<Int, Int>? = grid.cells.firstOrNull { it.isFocused }?.let { it.row to it.col }
    private fun focus(r: Int, c: Int) { grid.cells.getOrNull(r * table.columns + c)?.run { requestFocus(); setSelection(length()) } }
    private fun typed(r: Int, c: Int, s: String) { if (table.rows[r][c] == s) return; table = table.copy(rows = table.rows.mapIndexed { i, x -> if (i == r) x.mapIndexed { j, y -> if (j == c) s else y } else x }); onChange(table); grid.requestLayout() }
    private fun change(t: Table) { table = t.normalized(); build(); onChange(table) }

    // --- Rows and columns ----------------------------------------------------------------------------------

    fun addRow(at: Int) { if (table.rows.size < Table.MAX_ROWS) change(table.copy(rows = table.rows.toMutableList().also { it.add(at, List(table.columns) { "" }) })) }
    fun removeRow(r: Int) { if (table.rows.size == 1) onRemove() else change(table.copy(rows = table.rows.filterIndexed { i, _ -> i != r })) }
    fun moveRow(r: Int, by: Int) { if (r + by in table.rows.indices) { change(table.copy(rows = table.rows.toMutableList().also { it.add(r + by, it.removeAt(r)) })); focus(r + by, focused()?.second ?: 0) } }
    private fun wide() = if (table.widths.isEmpty()) List(table.columns) { 0 } else table.widths
    fun addColumn(at: Int) { if (table.columns < Table.MAX_COLUMNS) change(Table(table.rows.map { it.toMutableList().also { x -> x.add(at, "") } }, wide().toMutableList().also { it.add(at, 0) })) }
    fun removeColumn(c: Int) { if (table.columns == 1) onRemove() else change(Table(table.rows.map { it.filterIndexed { i, _ -> i != c } }, wide().filterIndexed { i, _ -> i != c })) }
    fun moveColumn(c: Int, by: Int) { if (c + by in 0 until table.columns) { change(Table(table.rows.map { it.toMutableList().also { x -> x.add(c + by, x.removeAt(c)) } }, wide().toMutableList().also { it.add(c + by, it.removeAt(c)) })); focus(focused()?.first ?: 0, c + by) } }
    fun resize(c: Int, dp: Int) = change(table.copy(widths = grid.widths.mapIndexed { i, w -> if (i == c) dp.coerceIn(48, 600) else (w / d).toInt() }))
    fun paste(r: Int, c: Int, data: List<List<String>>) {
        val rows = maxOf(table.rows.size, r + data.size).coerceAtMost(Table.MAX_ROWS); val cols = maxOf(table.columns, c + data.maxOf { it.size }).coerceAtMost(Table.MAX_COLUMNS)
        change(Table(List(rows) { i -> List(cols) { j -> data.getOrNull(i - r)?.getOrNull(j - c) ?: table.rows.getOrNull(i)?.getOrNull(j) ?: "" } }, if (table.widths.isEmpty()) emptyList() else List(cols) { table.widths.getOrElse(it) { 0 } }))
    }

    private fun copy(rows: List<List<String>>) = context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Jarvis Note", rows.joinToString("\n") { it.joinToString("\t") }))

    private fun menu(anchor: View, x: Int, row: Boolean) {
        val (r, c) = focused() ?: return
        val p = PopupMenu(context, anchor, Gravity.NO_GRAVITY)
        fun add(label: Int, on: Boolean = true, f: () -> Unit) { if (on) p.menu.add(label).setOnMenuItemClickListener { f(); true } }
        if (row) {
            add(R.string.row_above) { addRow(r) }; add(R.string.row_below) { addRow(r + 1) }; add(R.string.move_up, r > 0) { moveRow(r, -1) }; add(R.string.move_down, r + 1 < table.rows.size) { moveRow(r, 1) }
            add(R.string.copy_row) { copy(listOf(table.rows[r])) }; add(R.string.delete_row) { removeRow(r) }
        } else {
            add(R.string.column_left) { addColumn(c) }; add(R.string.column_right) { addColumn(c + 1) }; add(R.string.move_left, c > 0) { moveColumn(c, -1) }; add(R.string.move_right, c + 1 < table.columns) { moveColumn(c, 1) }
            add(R.string.wider) { resize(c, (grid.widths[c] / d * 1.3f).toInt()) }; add(R.string.narrower) { resize(c, (grid.widths[c] / d / 1.3f).toInt()) }
            add(R.string.copy_column) { copy(table.rows.map { listOf(it[c]) }) }; add(R.string.delete_column) { removeColumn(c) }
        }
        add(R.string.copy_table) { copy(table.rows) }; add(R.string.delete_table) { onRemove() }
        p.show()
    }

    /** Lays out the cells and draws the lines. While a cell is being edited, there are handles above and beside it. */
    private inner class Grid(context: Context) : ViewGroup(context) {
        val cells = ArrayList<Cell>()
        var widths = IntArray(0); private var heights = IntArray(0)
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val head = (22 * d).toInt(); private val side = (22 * d).toInt()
        private val active get() = cells.any { it.isFocused }
        private val rowDots = Dots(context, true); private val colDots = Dots(context, false)
        init { setWillNotDraw(false); addView(rowDots); addView(colDots) }

        inner class Dots(context: Context, val row: Boolean) : View(context) {
            init { contentDescription = context.getString(if (row) R.string.row_options else R.string.column_options); isClickable = true; setOnClickListener { menu(this, 0, row) } }
            override fun onDraw(c: Canvas) { p.style = Paint.Style.FILL; p.color = look.accent; val x = width / 2f; val y = height / 2f; for (i in -1..1) if (row) c.drawCircle(x, y + i * 5 * d, 1.7f * d, p) else c.drawCircle(x + i * 5 * d, y, 1.7f * d, p) }
        }

        override fun onMeasure(ws: Int, hs: Int) {
            val cols = table.columns; val room = (if (MeasureSpec.getMode(ws) == MeasureSpec.UNSPECIFIED) look.width else MeasureSpec.getSize(ws)) - side - (2 * d).toInt()
            val even = maxOf(room / cols, (84 * d).toInt())
            widths = IntArray(cols) { val w = table.widths.getOrElse(it) { 0 }; if (w > 0) (w * d).toInt() else even }
            drag?.let { widths[it.first] = it.second }
            heights = IntArray(table.rows.size) { r ->
                var h = (36 * d).toInt()
                for (c in 0 until cols) { val v = cells[r * cols + c]; v.measure(MeasureSpec.makeMeasureSpec(widths[c], MeasureSpec.EXACTLY), MeasureSpec.UNSPECIFIED); h = maxOf(h, v.measuredHeight) }
                h
            }
            setMeasuredDimension(maxOf(side + widths.sum() + (2 * d).toInt(), MeasureSpec.getSize(ws)), head + heights.sum() + (4 * d).toInt())
        }

        override fun onLayout(ch: Boolean, l: Int, t: Int, r: Int, b: Int) {
            var y = head; val cols = table.columns
            for (i in heights.indices) { var x = side; for (c in 0 until cols) { val v = cells[i * cols + c]; v.measure(MeasureSpec.makeMeasureSpec(widths[c], MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(heights[i], MeasureSpec.EXACTLY)); v.layout(x, y, x + widths[c], y + heights[i]); x += widths[c] }; y += heights[i] }
            val f = cells.firstOrNull { it.isFocused }
            rowDots.visibility = if (f == null) GONE else VISIBLE; colDots.visibility = rowDots.visibility
            if (f != null) { rowDots.layout(0, f.top, side, f.bottom); colDots.layout(f.left, 0, f.right, head) }
        }

        override fun dispatchDraw(c: Canvas) {
            val x0 = side.toFloat(); val x1 = x0 + widths.sum(); val y0 = head.toFloat(); val y1 = y0 + heights.sum()
            p.style = Paint.Style.FILL; p.color = look.mono; c.drawRect(x0, y0, x1, y0 + (heights.firstOrNull() ?: 0), p)
            super.dispatchDraw(c)
            p.style = Paint.Style.STROKE; p.strokeWidth = d; p.color = look.line
            var y = y0; c.drawLine(x0, y, x1, y, p); for (h in heights) { y += h; c.drawLine(x0, y, x1, y, p) }
            var x = x0; c.drawLine(x, y0, x, y1, p); for (w in widths) { x += w; c.drawLine(x, y0, x, y1, p) }
            cells.firstOrNull { it.isFocused }?.let { p.color = look.accent; p.strokeWidth = 2 * d; c.drawRect(it.left.toFloat(), it.top.toFloat(), it.right.toFloat(), it.bottom.toFloat(), p) }
        }

        // Dragging a line between two columns changes the width.
        private var drag: Pair<Int, Int>? = null; private var downX = 0f; private var start = 0
        private fun border(x: Float): Int { var s = side; for (i in widths.indices) { s += widths[i]; if (abs(x - s) < 10 * d) return i }; return -1 }
        override fun onInterceptTouchEvent(e: MotionEvent): Boolean = e.actionMasked == MotionEvent.ACTION_DOWN && active && e.y > head && border(e.x) >= 0
        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { val b = if (active && e.y > head) border(e.x) else -1; if (b < 0) return false; downX = e.x; start = widths[b]; drag = b to start; parent.requestDisallowInterceptTouchEvent(true); performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }
                MotionEvent.ACTION_MOVE -> drag?.let { drag = it.first to (start + e.x - downX).toInt().coerceIn((48 * d).toInt(), (600 * d).toInt()); requestLayout(); invalidate() }
                MotionEvent.ACTION_UP -> drag?.let { drag = null; if (it.second != start) resize(it.first, (it.second / d).toInt()) }
                MotionEvent.ACTION_CANCEL -> { drag = null; requestLayout() }
            }
            return true
        }
    }
}
