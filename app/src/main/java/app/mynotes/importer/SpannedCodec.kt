package app.mynotes.importer

import android.graphics.Typeface
import android.text.Html
import android.text.Spanned
import android.text.style.BulletSpan
import android.text.style.StyleSpan
import android.text.style.UnderlineSpan
import app.mynotes.domain.Block
import app.mynotes.domain.BlockType
import app.mynotes.domain.RichDoc
import app.mynotes.domain.Run

/** Turns formatted text from other apps (HTML or a copied Spanned) into a [RichDoc]. */
object SpannedCodec {
    private val formatting = Regex("<(b|i|u|strong|em|ul|ol|li|h[1-6])[\\s>]", RegexOption.IGNORE_CASE)

    fun hasFormatting(html: String) = formatting.containsMatchIn(html)

    fun fromHtml(html: String): RichDoc {
        // Scripts and styles would otherwise show up as text.
        val clean = html.replace(Regex("(?is)<(script|style|head|title)[^>]*>.*?</\\1>"), "")
        return compact(fromSpanned(Html.fromHtml(markNumbered(clean), Html.FROM_HTML_MODE_COMPACT)))
    }

    /** Android shows items of numbered lists as bullets, so they get an invisible mark first. */
    private fun markNumbered(html: String): String {
        val open = ArrayDeque<Boolean>()
        return Regex("(?i)<(/?)(ol|ul|li)\\b[^>]*>").replace(html) { m ->
            val tag = m.groupValues[2].lowercase()
            if (tag != "li") { if (m.groupValues[1].isEmpty()) open.addLast(tag == "ol") else open.removeLastOrNull() }
            if (tag == "li" && m.groupValues[1].isEmpty() && open.lastOrNull() == true) m.value + NUMBERED else m.value
        }
    }

    private const val NUMBERED = "\uE000"

    /** HTML paragraphs often become several empty lines; one is enough. */
    private fun compact(d: RichDoc): RichDoc {
        val out = ArrayList<Block>()
        for (b in d.blocks) if (b.text.isNotBlank() || out.lastOrNull()?.text?.isNotBlank() == true) out.add(b)
        while (out.lastOrNull()?.text?.isBlank() == true) out.removeAt(out.size - 1)
        return RichDoc(blocks = out)
    }

    fun fromSpanned(s: Spanned): RichDoc {
        val blocks = ArrayList<Block>()
        var start = 0
        while (start <= s.length) {
            var end = s.indexOf('\n', start)
            if (end < 0) end = s.length
            val runs = ArrayList<Run>()
            var p = start
            while (p < end) {
                val q = s.nextSpanTransition(p, end, Any::class.java)
                var b = false; var i = false
                for (st in s.getSpans(p, q, StyleSpan::class.java)) {
                    if (st.style and Typeface.BOLD != 0) b = true
                    if (st.style and Typeface.ITALIC != 0) i = true
                }
                // U+FFFC stands for a picture that is not part of the text.
                val t = s.subSequence(p, q).toString().replace("\uFFFC", "").replace(NUMBERED, "").replace('\u00A0', ' ')
                if (t.isNotEmpty()) runs.add(Run(t, b, i, s.getSpans(p, q, UnderlineSpan::class.java).isNotEmpty()))
                p = q
            }
            val bullet = end > start && s.getSpans(start, end, BulletSpan::class.java).isNotEmpty()
            blocks.add(Block(if (bullet && s.subSequence(start, end).contains(NUMBERED)) BlockType.NUMBERED else if (bullet) BlockType.BULLET else BlockType.PARAGRAPH, runs = runs))
            start = end + 1
        }
        return RichDoc(blocks = blocks).normalized()
    }
}
