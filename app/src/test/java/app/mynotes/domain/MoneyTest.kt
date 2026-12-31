package app.mynotes.domain

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class MoneyTest {
    private fun pad(keys: String, c: Currency = Currency.USD): String { var s = ""; for (k in keys.split(' ')) s = Amount.type(s, k, c); return s }

    @Test fun amountsAreShownTheWayTheyAreWritten() {
        assertEquals("$1,234.50", Currency.USD.format(123_450)); assertEquals("−$0.05", Currency.USD.format(-5)); assertEquals("+$3.00", Currency.USD.format(300, true)); assertEquals("$0.00", Currency.USD.format(0, true))
        // Riel has no cents, although Java believes so.
        assertEquals("50,000៛", Currency.KHR.format(50_000)); assertEquals("−1,250,000៛", Currency.KHR.format(-1_250_000)); assertEquals("12.50", Currency.USD.plain(1250)); assertEquals("999៛", Currency.KHR.format(999))
    }

    @Test fun theNumberPadOnlyBuildsAmountsThatMakeSense() {
        assertEquals("12.5", pad("1 2 . 5")); assertEquals("0.5", pad(". 5")); assertEquals("1.25", pad("1 . 2 5 9")); assertEquals("1.2", pad("1 . 2 .")); assertEquals("5", pad("0 0 5")); assertEquals("", pad("+ ×"))
        assertEquals("5000", pad("5 000", Currency.KHR)); assertEquals("5", pad("5 .", Currency.KHR)); assertEquals("", pad("000", Currency.KHR))
        assertEquals("3×", pad("3 + ×")); assertEquals("3+4", pad("3 . + 4")); assertEquals("100×1.125", pad("1 0 0 × 1 . 1 2 5")); assertEquals("1", pad("1 2 ⌫")); assertEquals("", pad("⌫")); assertEquals("0.5", pad("0 . 5"))
        assertEquals("123456789012", pad("1 2 3 4 5 6 7 8 9 0 1 2 3")); assertTrue(pad(List(80) { if (it % 2 == 0) "9" else "+" }.joinToString(" ")).length <= 40)
        assertEquals("1,234,567.5 + 20", Amount.pretty("1234567.5+20"))
    }

    @Test fun sumsAreExact() {
        fun v(s: String, c: Currency = Currency.USD) = Amount.value(s, c)
        assertEquals(1250L, v("12.5")); assertEquals(30L, v("0.1+0.2")); assertEquals(101L, v("1.005")); assertEquals(1850L, v("12.50+3×2")); assertEquals(333L, v("10÷3")); assertEquals(500L, v("5+"))
        assertEquals(20_500L, v("5×4100", Currency.KHR)); assertEquals(3L, v("10÷3", Currency.KHR))
        for (bad in listOf("", "0", "0.00", "5−5", "3−8", "5÷0", "999999999999×999999")) assertNull(bad, v(bad))
        assertEquals("12.50", Amount.text(1250, Currency.USD)); assertEquals("100", Amount.text(10_000, Currency.USD)); assertEquals("5000", Amount.text(5000, Currency.KHR))
        for (m in listOf(1L, 99, 100, 123_456_789, 1_000_000_000_000)) assertEquals(m, v(Amount.text(m, Currency.USD)))
    }

    @Test fun periodsEndWhereTheNextOneBegins() {
        val d = LocalDate.of(2024, 2, 29)
        val m = Period(Span.MONTH, d); assertEquals(LocalDate.of(2024, 2, 1), m.start); assertTrue(d in m); assertFalse(LocalDate.of(2024, 3, 1) in m); assertEquals(LocalDate.of(2024, 3, 1), m.move(1).start); assertEquals(LocalDate.of(2023, 12, 1), m.move(-2).start)
        val y = Period(Span.YEAR, d); assertTrue(LocalDate.of(2024, 12, 31) in y); assertFalse(LocalDate.of(2025, 1, 1) in y); assertFalse(LocalDate.of(2023, 12, 31) in y)
        val day = Period(Span.DAY, d); assertTrue(d in day); assertEquals(LocalDate.of(2024, 3, 1), day.move(1).start)
        // Looking closer shows today if possible, otherwise the beginning.
        assertEquals(Period(Span.DAY, d), y.to(Span.DAY, d)); assertEquals(LocalDate.of(2023, 1, 1), Period(Span.YEAR, LocalDate.of(2023, 5, 5)).to(Span.MONTH, d).start); assertEquals(m, day.to(Span.MONTH, LocalDate.of(2026, 1, 1)))
    }

    @Test fun currenciesAreNotMixedAndTransfersDoNotCount() {
        class E(val k: MoneyKind, val c: String, val a: Long)
        val s = Sums.of(listOf(E(MoneyKind.INCOME, "USD", 50_000), E(MoneyKind.EXPENSE, "USD", 1_250), E(MoneyKind.EXPENSE, "KHR", 20_500), E(MoneyKind.EXPENSE, "KHR", 4_100), E(MoneyKind.TRANSFER, "USD", 99_999), E(MoneyKind.BALANCE, "USD", -7_777)), { it.k }, { it.c }, { it.a })
        assertEquals(mapOf("USD" to 50_000L), s.income); assertEquals(mapOf("USD" to 1_250L, "KHR" to 24_600L), s.expense); assertEquals(mapOf("USD" to 48_750L, "KHR" to -24_600L), s.left); assertEquals(listOf(Currency.USD, Currency.KHR), s.currencies)
        assertEquals(1_250L, Shown(Currency.USD).of(s.expense)); assertEquals(24_600L, Shown(Currency.KHR).of(s.expense))
        // Only the user's own rate puts them together: 24,600 riel at 4,100 are 6 dollars.
        val both = Shown(Currency.USD, 4100); assertEquals(1_850L, both.of(s.expense)); assertEquals("≈ $18.50", both.format(1_850)); assertTrue(both.covers("KHR")); assertFalse(both.covers("THB")); assertFalse(Shown(Currency.USD).covers("KHR"))
    }

    @Test fun theLastDayOfTheMonthStaysTheLastDay() {
        val d = LocalDate.of(2026, 1, 31)
        assertEquals(listOf(LocalDate.of(2026, 2, 28), LocalDate.of(2026, 3, 31), LocalDate.of(2026, 4, 30)), (1L..3L).map { Every.MONTH.after(d, it) })
        assertEquals(LocalDate.of(2025, 2, 28), Every.YEAR.after(LocalDate.of(2024, 2, 29), 1)); assertEquals(LocalDate.of(2028, 2, 29), Every.YEAR.after(LocalDate.of(2024, 2, 29), 4))
    }
}
