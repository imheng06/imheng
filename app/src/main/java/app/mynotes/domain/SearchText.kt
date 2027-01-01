package app.mynotes.domain

import java.text.Normalizer

/**
 * Makes text comparable for search. Khmer text often contains invisible zero-width spaces that mark word
 * boundaries; a person typing a search does not know where they are, so they are removed on both sides.
 */
object SearchText {
    private fun ignored(c: Char) = c in '\u200B'..'\u200F' || c == '\u2060' || c == '\uFEFF' || c == '\u00AD'

    /** Lower case without Latin accents, so "cafe" finds "Café". Khmer vowel signs are letters and stay. */
    private fun fold(c: Char): Char = when (c) {
        in '\u00C0'..'\u024F', in '\u1E00'..'\u1EFF' -> Normalizer.normalize(c.toString(), Normalizer.Form.NFD)[0].lowercaseChar()
        else -> c.lowercaseChar()
    }

    fun normalize(s: String): String {
        val nfc = if (Normalizer.isNormalized(s, Normalizer.Form.NFC)) s else Normalizer.normalize(s, Normalizer.Form.NFC)
        val sb = StringBuilder(nfc.length)
        var space = true
        for (c in nfc) {
            if (ignored(c)) continue
            if (c.isWhitespace()) { if (!space) sb.append(' '); space = true } else { sb.append(fold(c)); space = false }
        }
        return sb.toString().trimEnd()
    }

    /** Every word must match, in any order. */
    fun terms(query: String): List<String> = normalize(query).split(' ').filter { it.isNotEmpty() }.distinct().take(8)

    /** Escapes a term for `LIKE … ESCAPE '\'`. */
    fun likePattern(term: String) =
        "%" + term.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"

    /** Where [term] occurs in the original text, allowing for characters that [normalize] removes. */
    fun find(text: String, term: String, from: Int = 0): IntRange? {
        if (term.isEmpty()) return null
        var start = from
        while (start < text.length) {
            if (fold(text[start]) == term[0]) {
                var i = start; var j = 0
                while (i < text.length && j < term.length) {
                    val c = text[i]
                    if (ignored(c)) { i++; continue }
                    if (fold(c) != term[j]) break
                    i++; j++
                }
                if (j == term.length) return start until i
            }
            start++
        }
        return null
    }

    /** The parts of [text] around the [terms], at most [max] characters; a text that is short enough comes whole. */
    fun passages(text: String, terms: List<String>, max: Int): String {
        if (text.length <= max) return text.trim()
        val size = (max / 5).coerceIn(150, 700); val spots = ArrayList<IntRange>()
        // The beginning tells what the text is about.
        spots.add(0 until minOf(size / 2, text.length))
        for (t in terms) { var from = 0; for (n in 0 until 3) { val r = find(text, t, from) ?: break; spots.add((r.first - size / 2).coerceAtLeast(0) until (r.last + size / 2).coerceAtMost(text.length)); from = r.last + size / 2; if (from >= text.length) break } }
        var left = max; val chosen = ArrayList<IntRange>()
        for (s in spots) { if (left <= 0) break; if (chosen.any { s.first >= it.first && s.last <= it.last }) continue; chosen.add(s); left -= s.count() }
        if (chosen.size == 1) return text.take(max).trim() + "…"
        val out = StringBuilder(); var end = -1
        for (s in chosen.sortedBy { it.first }) {
            val a = maxOf(s.first, end); if (a > s.last) continue
            if (a > end && end >= 0) out.append(" … ")
            out.append(text, a, s.last + 1); end = s.last + 1
        }
        return out.toString().trim().take(max) + if (end < text.length) "…" else ""
    }

    /** A short piece of [text] around the first match, on one line. */
    fun snippet(text: String, terms: List<String>, radius: Int = 48): String {
        val hit = terms.firstNotNullOfOrNull { find(text, it) } ?: return text.take(radius * 3).replace('\n', ' ').trim()
        val from = (hit.first - radius).coerceAtLeast(0)
        val to = (hit.last + radius * 2).coerceAtMost(text.length)
        return (if (from > 0) "…" else "") + text.substring(from, to).replace('\n', ' ').trim() + (if (to < text.length) "…" else "")
    }
}
