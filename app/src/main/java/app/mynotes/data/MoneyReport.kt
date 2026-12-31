package app.mynotes.data

import app.mynotes.data.db.MoneyEntry
import app.mynotes.domain.Currency
import app.mynotes.domain.MoneyKind
import app.mynotes.domain.Period
import app.mynotes.domain.Shown
import app.mynotes.domain.Span
import app.mynotes.domain.Sums
import java.time.LocalDate

/** One column of the chart: a day of the month or a month of the year. */
class MoneyBar(val period: Period, val income: Long, val expense: Long)
class MoneyPart(val category: String?, val amount: Long, val share: Float)

/** Everything the overview says about one period, worked out from its entries. */
class MoneyReport(val entries: List<MoneyEntry>, val period: Period, val shown: Shown) {
    val sums = sums(entries)
    val bars: List<MoneyBar> by lazy {
        val by = entries.groupBy { if (period.span == Span.YEAR) it.date.monthValue else it.date.dayOfMonth }
        fun bar(p: Period, k: Int) = sums(by[k].orEmpty()).let { MoneyBar(p, shown.of(it.income), shown.of(it.expense)) }
        when (period.span) {
            Span.DAY -> emptyList()
            Span.MONTH -> (1..period.start.lengthOfMonth()).map { bar(Period(Span.DAY, period.start.withDayOfMonth(it)), it) }
            Span.YEAR -> (1..12).map { bar(Period(Span.MONTH, period.start.withMonth(it)), it) }
        }
    }

    fun parts(kind: MoneyKind): List<MoneyPart> {
        val l = entries.filter { it.type == kind && shown.covers(it.currency) }.groupBy { it.category }.mapValues { (_, l) -> shown.of(l.groupBy { it.currency }.mapValues { (_, x) -> x.sumOf { it.amount } }) }
        val all = l.values.sum().coerceAtLeast(1)
        return l.map { (c, a) -> MoneyPart(c, a, a.toFloat() / all) }.sortedByDescending { it.amount }
    }

    /** Spending per day of a month, or per month of a year. The time before the [first] entry and what has not come yet are left out. */
    fun average(today: LocalDate, first: LocalDate?): Long? {
        val n = bars.count { it.period.start <= today && (first == null || it.period.end > first) }
        return if (n == 0) null else shown.of(sums.expense) / n
    }

    companion object {
        fun sums(l: List<MoneyEntry>) = Sums.of(l, { it.type }, { it.currency }, { it.amount })

        /** All ways to look at the totals: every currency that occurs, and dollars with riel if the user gave a rate. */
        fun choices(s: Sums, rate: Int): List<Shown> = s.currencies.map { Shown(it) } + if (rate > 0 && s.currencies.containsAll(listOf(Currency.USD, Currency.KHR))) listOf(Shown(Currency.USD, rate)) else emptyList()

        /** A table for spreadsheets. The first character tells Excel that the text is UTF-8, which Khmer needs. */
        fun csv(l: List<MoneyEntry>, head: List<String>, kind: (MoneyKind) -> String, name: (String?) -> String): String {
            fun cell(s: String): String {
                // Text that begins like a formula must not be run by the spreadsheet.
                val t = if (s.firstOrNull() in setOf('=', '+', '-', '@', '\t', '\r')) "'$s" else s
                return if (t.any { it in ",\"\n\r" }) "\"" + t.replace("\"", "\"\"") + "\"" else t
            }
            val rows = l.map { e ->
                val sign = if (e.type == MoneyKind.EXPENSE || e.type == MoneyKind.TRANSFER) -1 else 1
                listOf(e.date.toString(), "%02d:%02d".format(java.util.Locale.ROOT, e.minute / 60, e.minute % 60), cell(kind(e.type)), Currency.of(e.currency).plain(sign * e.amount), e.currency, cell(name(e.category)), cell(name(e.account)), cell(name(e.toAccount)),
                    if (e.type == MoneyKind.TRANSFER) Currency.of(e.toCurrency ?: e.currency).plain(e.toAmount ?: e.amount) else "", if (e.type == MoneyKind.TRANSFER) e.toCurrency ?: e.currency else "", cell(e.note), cell(e.description), cell(e.tags))
            }
            return "\uFEFF" + (listOf(head.map(::cell)) + rows).joinToString("\r\n") { it.joinToString(",") } + "\r\n"
        }
    }
}
