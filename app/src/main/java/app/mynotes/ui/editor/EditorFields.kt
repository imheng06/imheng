package app.mynotes.ui.editor

import android.content.Context
import android.graphics.Rect
import android.graphics.Typeface
import android.text.InputFilter
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionContext
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.core.content.res.ResourcesCompat
import androidx.core.view.doOnLayout
import androidx.core.widget.addTextChangedListener
import app.mynotes.R
import app.mynotes.data.AttachmentItem
import app.mynotes.data.NoteRepository
import app.mynotes.domain.Embed
import app.mynotes.domain.RichDoc

/** Title and body as native views in one scroll view, which keeps the cursor visible above the keyboard. */
class EditorFields(context: Context, private val vm: EditorViewModel, phoneFont: Boolean) : ScrollView(context), EditorSource {
    private val face: Typeface = if (phoneFont) Typeface.DEFAULT else ResourcesCompat.getFont(context, R.font.note_font)!!
    private val d = resources.displayMetrics.density
    private var filling = false
    var files by mutableStateOf(emptyMap<String, AttachmentItem>())
    /** What a file inside the note looks like. Set by the screen before it is shown. */
    var card by mutableStateOf<(@Composable (Embed, (Embed) -> Unit, () -> Unit) -> Unit)?>(null)
    var parentContext: CompositionContext? = null
    var onGraphMenu: (View) -> Unit = {}
    /** The table that has the cursor, if any. */
    private val tables = ArrayList<TableView>(); private val graphs = ArrayList<GraphView>()

    /** The emoji of this note. */
    val icon = TextView(context).apply { textSize = 44f; setPadding((18 * d).toInt(), 0, (18 * d).toInt(), 0); visibility = View.GONE; includeFontPadding = false; contentDescription = context.getString(R.string.icon) }
    fun showIcon(s: String) { icon.text = s; icon.visibility = if (s.isEmpty()) View.GONE else View.VISIBLE }

    val title = EditText(context).apply {
        background = null; setPadding((20 * d).toInt(), 0, (20 * d).toInt(), 0); typeface = Typeface.create(face, Typeface.BOLD); isFallbackLineSpacing = true
        setText(""); setHint(R.string.title_hint)
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT
        // Long titles wrap, but Enter goes on to the text.
        setHorizontallyScrolling(false); maxLines = 6
        imeOptions = EditorInfo.IME_ACTION_NEXT or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        filters = arrayOf(InputFilter.LengthFilter(NoteRepository.MAX_TITLE))
        addTextChangedListener { if (!filling) vm.edited() }
        setOnEditorActionListener { _, a, _ -> if (a == EditorInfo.IME_ACTION_NEXT) { body.requestFocus(); true } else false }
    }
    val header = ComposeView(context)
    val body: RichEditText = RichEditText(context).apply { typeface = face; setHint(R.string.body_hint); gravity = Gravity.TOP or Gravity.START; setLineSpacing(0f, 1.18f); onEdited = { vm.edited() } }
    val content = NoteBody(context, body, ::item)
    private var version = -1
    private val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

    init {
        isFillViewport = true
        clipToPadding = false
        // On a tablet the text keeps a readable width.
        addOnLayoutChangeListener { _, l, _, r, _, _, _, _, _ -> val p = maxOf(0, ((r - l) - (760 * d).toInt()) / 2); if (column.paddingLeft != p) column.post { column.setPadding(p, (4 * d).toInt(), p, (48 * d).toInt()) } }
        column.setPadding(0, (4 * d).toInt(), 0, (48 * d).toInt())
        column.addView(icon, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        column.addView(title, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        column.addView(header, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        column.addView(content, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        addView(column, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        body.onReveal = { y -> post { smoothScrollTo(0, (content.top + y - height / 3).coerceAtLeast(0)) } }
    }

    // --- Things inside the text --------------------------------------------------------------------------

    private var textColor = 0; private var textSize = 0f; private var page = 0; private var palette = IntArray(7)

    private fun item(e: Embed, update: (Embed) -> Unit, remove: () -> Unit): NoteBody.Item = when {
        e.table != null -> object : NoteBody.Item {
            override val view = TableView(context, body.look).also { v -> tables.add(v); v.style(textSize * 0.95f, textColor, face); v.onChange = { update(e.copy(table = it)) }; v.onRemove = { tables.remove(v); remove() }; v.onLeave = { content.leave(v) } }
            override fun show(e: Embed): Boolean { view.bind(e.table ?: return false); return true }
        }
        e.graph != null -> object : NoteBody.Item {
            private val box = object : LinearLayout(context) {}
            private val graph = GraphView(context).also { graphs.add(it); dress(it); it.setOnLongClickListener { onGraphMenu(box); true } }
            init { box.setPadding(0, (6 * d).toInt(), 0, (6 * d).toInt()); box.addView(graph, LinearLayout.LayoutParams(MATCH_PARENT, (230 * d).toInt())) }
            override val view get() = box
            override fun show(e: Embed): Boolean { graph.show(e.graph ?: return false, body.toDoc().blocks.map { if (it.type.hasText) it.text else "" }); return true }
        }
        else -> object : NoteBody.Item {
            private var now by mutableStateOf(e)
            override val view = ComposeView(context).apply { parentContext?.let(::setParentCompositionContext); setContent { card?.invoke(now, update, remove) } }
            override fun show(e: Embed): Boolean { if (e.table != null || e.graph != null) return false; now = e; return true }
        }
    }

    private fun dress(g: GraphView) { g.axis = body.look.line; g.text = textColor; g.colors = palette; g.page = body.look.mono; g.invalidate() }

    fun insertTable() { body.insertObject(Embed(table = app.mynotes.domain.Table.empty())); post { content.lastOf(TableView::class.java); tables.lastOrNull { it.isAttachedToWindow }?.focusFirst() } }

    // --- Keeping the cursor in view ----------------------------------------------------------------------

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        // The keyboard opened: keep the line being written in view.
        if (h < oh && body.isFocused) post { showCursor() }
    }

    private fun showCursor() {
        val l = body.layout ?: return
        val line = l.getLineForOffset(body.selectionEnd.coerceAtLeast(0))
        body.requestRectangleOnScreen(Rect(0, l.getLineTop(line), 1, l.getLineBottom(line) + (24 * d).toInt()), true)
    }

    fun fill(p: EditorPhase.Ready) {
        if (version == p.version) return
        filling = true
        title.setText(p.title)
        if (version == -1) body.setDoc(p.doc) else body.reset(p.doc)
        filling = false
        version = p.version
    }

    class Look(val text: Int, val muted: Int, val accent: Int, val select: Int, val line: Int, val mono: Int, val error: Int, val page: Int, val colors: IntArray, val marks: IntArray, val dark: Boolean, val glass: Boolean = false)

    fun look(k: Look, sp: Float) {
        for (v in listOf(title, body)) { v.setTextColor(k.text); v.setHintTextColor(k.muted); v.highlightColor = k.select; v.textCursorDrawable?.mutate()?.let { it.setTint(k.accent); v.textCursorDrawable = it } }
        val l = body.look
        l.accent = k.accent; l.muted = k.muted; l.line = k.line; l.mono = k.mono; l.error = k.error; l.colors = k.colors; l.highlights = k.marks; l.glass = k.glass
        l.find = if (k.dark) 0xFF5E5210.toInt() else 0xFFFFF0A3.toInt(); l.findNow = if (k.dark) 0xFFB07800.toInt() else 0xFFFFC53D.toInt()
        textColor = k.text; page = k.page; palette = k.colors; textSize = 16.5f * sp
        title.setTextSize(TypedValue.COMPLEX_UNIT_PX, 25 * sp); body.setTextSize(TypedValue.COMPLEX_UNIT_PX, textSize)
        tables.forEach { it.style(textSize * 0.95f, textColor, face) }; graphs.forEach(::dress)
        body.invalidate()
    }

    override fun title() = title.text.toString()
    override fun doc(): RichDoc = body.toDoc()

    /** Works only once the view is on screen, so it waits for the first layout. */
    fun focusBody() = doOnLayout { post { if (body.requestFocus()) body.post { keyboard(true) } } }
    fun keyboard(on: Boolean) { val m = context.getSystemService(InputMethodManager::class.java); if (on) m.showSoftInput(body, 0) else m.hideSoftInputFromWindow(windowToken, 0) }
}
