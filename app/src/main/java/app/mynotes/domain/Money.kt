package app.mynotes.domain

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import kotlin.math.abs

/** BALANCE corrects what is in an account, for example after counting the cash. It is neither income nor spending. */
enum class MoneyKind { INCOME, EXPENSE, TRANSFER, BALANCE }

enum class Every { DAY, WEEK, MONTH, YEAR;
    /** The [n]th time after [from]. Counted from the first day, so "the 31st" stays the 31st after a short month. */
    fun after(from: LocalDate, n: Long): LocalDate = when (this) { DAY -> from.plusDays(n); WEEK -> from.plusWeeks(n); MONTH -> from.plusMonths(n); YEAR -> from.plusYears(n) }
}

/** Amounts are whole numbers of the smallest unit: cents, or whole riel. */
enum class Currency(val symbol: String, val digits: Int, private val after: Boolean = false) {
    USD("$", 2), KHR("៛", 0, true), THB("฿", 2), VND("₫", 0, true), CNY("CN¥", 2), JPY("¥", 0), KRW("₩", 0), SGD("S$", 2), MYR("RM", 2), EUR("€", 2), GBP("£", 2), AUD("A$", 2);

    fun format(minor: Long, plus: Boolean = false): String {
        val sign = if (minor < 0) "−" else if (plus && minor > 0) "+" else ""; val v = plain(abs(minor))
        val whole = v.substringBefore('.').reversed().chunked(3).joinToString(",").reversed()
        val n = if (digits == 0) whole else whole + "." + v.substringAfter('.')
        return sign + if (after) n + symbol else symbol + n
    }
    /** "12.50", as a table or a calculation wants it. */
    fun plain(minor: Long): String = BigDecimal.valueOf(minor, digits).toPlainString()

    companion object { fun of(code: String?) = entries.firstOrNull { it.name == code } ?: USD }
}

/** The number pad: a sum such as 12.50+3×2, which is always kept in a form that can be continued. */
object Amount {
    private const val OPS = "+−×÷"
    private const val LONGEST = 40
    const val MAX = 1_000_000_000_000L

    fun hasSum(s: String) = s.any { it in OPS }

    fun type(s: String, key: String, c: Currency): String {
        val n = s.takeLastWhile { it !in OPS }; val head = s.dropLast(n.length)
        return when (key) {
            "⌫" -> s.dropLast(1)
            "+", "−", "×", "÷" -> if (s.isEmpty() || s.length >= LONGEST) s else if (s.last() in OPS) s.dropLast(1) + key else s.trimEnd('.') + key
            "." -> if ('.' in n || s.length >= LONGEST || c.digits == 0 && head.lastOrNull() !in setOf('×', '÷')) s else if (n.isEmpty()) s + "0." else "$s."
            else -> {
                // After × and ÷ stands a number of times, which may be finer than a cent.
                val decimals = if (head.lastOrNull() == '×' || head.lastOrNull() == '÷') 4 else c.digits
                var out = n
                for (d in key) out = when {
                    '.' in out -> if (out.substringAfter('.').length < decimals) out + d else out
                    out == "0" || out.isEmpty() && key.length > 1 -> if (d == '0') out else d.toString()
                    out.length < 12 -> out + d
                    else -> out
                }
                if (s.length >= LONGEST) s else head + out
            }
        }
    }

    /** What the pad shows: thousands are separated. */
    fun pretty(s: String) = Regex("""\d+(\.\d*)?""").replace(s) { m -> m.value.substringBefore('.').reversed().chunked(3).joinToString(",").reversed() + (if ('.' in m.value) "." + m.value.substringAfter('.') else "") }.replace(Regex("[$OPS]"), " $0 ").trim()

    /** The result in the smallest unit; null while there is none that makes sense. */
    fun value(s: String, c: Currency): Long? {
        val t = s.trimEnd('+', '−', '×', '÷', '.'); if (t.isEmpty()) return null
        val d = runCatching { NoteMath.parse(t).eval(Scope()) }.getOrNull()?.takeIf { it.isFinite() && abs(it) < 1e14 } ?: return null
        return BigDecimal.valueOf(d).setScale(c.digits, RoundingMode.HALF_UP).unscaledValue().toLong().takeIf { it in 1..MAX }
    }

    /** An amount as it would have been typed: 12.50, but 12 and not 12.00. */
    fun text(minor: Long, c: Currency) = c.plain(minor).let { s -> val p = s.indexOf('.'); if (p >= 0 && s.drop(p + 1).all { it == '0' }) s.take(p) else s }
}

enum class Span { DAY, MONTH, YEAR }

data class Period(val span: Span, private val any: LocalDate) {
    val start: LocalDate = when (span) { Span.DAY -> any; Span.MONTH -> any.withDayOfMonth(1); Span.YEAR -> any.withDayOfYear(1) }
    /** The first day that no longer belongs to it. */
    val end: LocalDate = move(start, 1)
    private fun move(d: LocalDate, n: Long) = when (span) { Span.DAY -> d.plusDays(n); Span.MONTH -> d.plusMonths(n); Span.YEAR -> d.plusYears(n) }
    fun move(n: Long) = Period(span, move(start, n))
    operator fun contains(d: LocalDate) = d >= start && d < end
    /** The same time seen closer or from further away. [today] is shown if it lies inside. */
    fun to(s: Span, today: LocalDate) = Period(s, if (s < span && today in this) today else start)
}

/** Sums of money by currency. Different currencies are never added to each other here. */
class Sums(val income: Map<String, Long>, val expense: Map<String, Long>) {
    val left: Map<String, Long> = (income.keys + expense.keys).associateWith { (income[it] ?: 0) - (expense[it] ?: 0) }
    val currencies: List<Currency> get() = Currency.entries.filter { it.name in left }

    companion object {
        /** Transfers between own accounts and corrected balances are neither income nor spending. */
        fun <T> of(l: Iterable<T>, kind: (T) -> MoneyKind, currency: (T) -> String, amount: (T) -> Long): Sums {
            fun sum(k: MoneyKind) = l.filter { kind(it) == k }.groupBy(currency).mapValues { (_, x) -> x.sumOf(amount) }
            return Sums(sum(MoneyKind.INCOME), sum(MoneyKind.EXPENSE))
        }
    }
}

/** What a total is shown in: one currency alone, or dollars and riel together at the user's own [rate] (riel for one dollar). */
data class Shown(val currency: Currency, val rate: Int = 0) {
    val together get() = rate > 0
    fun of(m: Map<String, Long>): Long = (m[currency.name] ?: 0) + if (rate > 0) BigDecimal.valueOf(m[Currency.KHR.name] ?: 0).multiply(BigDecimal(100)).divide(BigDecimal(rate), 0, RoundingMode.HALF_UP).toLong() else 0
    fun covers(code: String) = code == currency.name || together && code == Currency.KHR.name
    fun format(minor: Long, plus: Boolean = false) = (if (together) "≈ " else "") + currency.format(minor, plus)
}
