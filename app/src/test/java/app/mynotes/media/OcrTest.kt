package app.mynotes.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OcrTest {
    /** A white page with grey lines of writing in the given columns. */
    private fun page(w: Int, h: Int, vararg cols: IntRange) = ByteArray(w * h) { 255.toByte() }.also { for (c in cols) for (y in 20 until h - 20) if (y % 40 < 20) for (x in c) if (x % 7 < 4) it[y * w + x] = 30 }

    @Test fun columnsAreFoundOnlyWhereThePageHasThem() {
        assertEquals(listOf(0..999), Ocr.columns(page(1000, 600, 50..940), 1000, 600))
        val two = Ocr.columns(page(1000, 600, 50..450, 550..940), 1000, 600); assertEquals(2, two.size); assertEquals(0, two[0].first); assertEquals(two[0].last + 1, two[1].first); assertEquals(999, two[1].last); assertTrue(two[0].last in 451..549)
        assertEquals(3, Ocr.columns(page(1200, 600, 50..350, 450..750, 850..1150), 1200, 600).size)
        // Numbers in front of the lines and an empty picture are no columns.
        assertEquals(1, Ocr.columns(page(1000, 600, 40..60, 120..940), 1000, 600).size); assertEquals(1, Ocr.columns(ByteArray(1000 * 600) { -1 }, 1000, 600).size)
    }

    @Test fun unsureLinesStayIfTheyAreLong() {
        val l = Ocr.parse("0\t0\t9\t9\t90\tsure\n0\t0\t9\t9\t12\tការប្រជុំថ្ងៃច័ន្ទ\n0\t0\t9\t9\t12\tx~\n\n0\t0\t9\t9\t80\tnext\n")
        assertEquals(listOf("sure", "ការប្រជុំថ្ងៃច័ន្ទ", "next"), l.map { it.text })
    }
}
