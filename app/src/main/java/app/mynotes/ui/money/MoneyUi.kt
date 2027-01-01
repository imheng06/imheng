package app.mynotes.ui.money

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.mynotes.AppContainer
import app.mynotes.R
import app.mynotes.data.MoneyReport
import app.mynotes.data.MoneySettings
import app.mynotes.data.db.Balance
import app.mynotes.data.db.MoneyEntry
import app.mynotes.data.db.MoneyName
import app.mynotes.data.db.MoneyRepeat
import app.mynotes.domain.Currency
import app.mynotes.domain.Every
import app.mynotes.domain.MoneyKind
import app.mynotes.domain.Period
import app.mynotes.domain.SearchText
import app.mynotes.domain.Shown
import app.mynotes.domain.Span
import app.mynotes.ui.theme.LocalDark
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import app.mynotes.ui.theme.LocalGlass

// Two colours that stay apart for every kind of colour blindness and on both backgrounds (checked, not guessed).
val incomeColor: Color @Composable get() = if (LocalGlass.current != null) MaterialTheme.colorScheme.onSurface else Color(if (LocalDark.current) 0xFF3987E5 else 0xFF2A78D6)
val expenseColor: Color @Composable get() = if (LocalGlass.current != null) Color(if (LocalDark.current) 0xFF7E8085 else 0xFF8E9095) else Color(if (LocalDark.current) 0xFFE2614D else 0xFFD9503F)

/** The names that come with the app, in the language of the app. */
private val usual = mapOf(
    "e-food" to R.string.c_food, "e-coffee" to R.string.c_coffee, "e-market" to R.string.c_market, "e-transport" to R.string.c_transport, "e-home" to R.string.c_home, "e-bills" to R.string.c_bills, "e-phone" to R.string.c_phone,
    "e-study" to R.string.c_study, "e-health" to R.string.c_health, "e-clothes" to R.string.c_clothes, "e-fun" to R.string.c_fun, "e-family" to R.string.c_family, "e-gift" to R.string.c_gift, "e-other" to R.string.c_other,
    "i-salary" to R.string.c_salary, "i-business" to R.string.c_business, "i-side" to R.string.c_side, "i-family" to R.string.c_family, "i-gift" to R.string.c_gift, "i-interest" to R.string.c_interest, "i-other" to R.string.c_other,
    "a-cash" to R.string.a_cash, "a-bank" to R.string.a_bank, "a-wallet" to R.string.a_wallet,
)

class Names(l: List<MoneyName>, private val res: android.content.res.Resources) {
    private val byId = l.associateBy { it.id }
    val all = l
    fun get(id: String?) = byId[id]
    fun of(id: String?): String = byId[id]?.let { n -> n.name.ifEmpty { usual[n.id]?.let(res::getString) } }.orEmpty()
    fun icon(id: String?) = byId[id]?.icon.orEmpty()
    fun choices(type: Int) = all.filter { it.type == type && !it.hidden }
}
@Composable fun names(l: List<MoneyName>): Names { val res = LocalResources.current; return remember(l, res, res.configuration.locales) { Names(l, res) } }

fun MoneyKind.label() = when (this) { MoneyKind.INCOME -> R.string.money_income; MoneyKind.EXPENSE -> R.string.money_expense; MoneyKind.TRANSFER -> R.string.money_transfer; MoneyKind.BALANCE -> R.string.money_balance }
fun Span.label() = when (this) { Span.DAY -> R.string.money_day; Span.MONTH -> R.string.money_month; Span.YEAR -> R.string.money_year }
fun Every?.label() = when (this) { null -> R.string.money_never; Every.DAY -> R.string.money_every_day; Every.WEEK -> R.string.money_every_week; Every.MONTH -> R.string.money_every_month; Every.YEAR -> R.string.money_every_year }

/** A date in the app's language, made of the parts that [skeleton] names. */
@Composable
fun day(d: LocalDate, skeleton: String): String {
    val locale = LocalResources.current.configuration.locales[0]
    return remember(d, skeleton, locale) { DateTimeFormatter.ofPattern(android.text.format.DateFormat.getBestDateTimePattern(locale, skeleton), locale).format(d) }
}
@Composable fun title(p: Period) = day(p.start, when (p.span) { Span.DAY -> "EEEdMMMy"; Span.MONTH -> "LLLLy"; Span.YEAR -> "y" })

@Composable
fun Dot(c: Color) = Box(Modifier.size(9.dp).background(c, CircleShape))

/** The emoji of a category or account on a quiet circle. */
@Composable
fun Emoji(icon: String, modifier: Modifier = Modifier) = Box(modifier.size(40.dp).background(MaterialTheme.colorScheme.surfaceContainerHigh, CircleShape), Alignment.Center) { Text(icon.ifEmpty { "•" }, style = MaterialTheme.typography.titleMedium, maxLines = 1, softWrap = false) }

class MoneyPage(val report: MoneyReport, val names: List<MoneyName>, val choices: List<Shown>, val today: LocalDate, /** The day of the oldest entry. */ val first: LocalDate?)

@OptIn(ExperimentalCoroutinesApi::class)
class MoneyViewModel(private val c: AppContainer) : ViewModel() {
    private val today = MutableStateFlow(LocalDate.now())
    val period = MutableStateFlow<Period?>(null)
    /** Null while nobody searches. */
    val query = MutableStateFlow<String?>(null)
    private val pick = MutableStateFlow<Shown?>(null)
    val names = c.money.observeNames().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val settings = c.settings.money.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val balances = today.flatMapLatest { c.money.observeBalances(it) }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList<Balance>())
    val repeats = c.money.observeRepeats().map { l -> l.mapNotNull { r -> c.money.latest(r.id)?.let { r to it } } }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList<Pair<MoneyRepeat, MoneyEntry>>())

    val page = combine(period.flatMapLatest { p -> if (p == null) MutableStateFlow(null) else c.money.observe(p).map { p to it } }, pick, today, c.settings.money.combine(c.money.observeFirst()) { s, f -> s to f }, names) { x, s, day, (set, first), n -> x?.let { (p, l) -> page(l, p, s, day, set, n, first) } }
        .flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private fun page(l: List<MoneyEntry>, p: Period, s: Shown?, day: LocalDate, set: MoneySettings, n: List<MoneyName>, first: LocalDate?): MoneyPage {
        val c = MoneyReport.choices(MoneyReport.sums(l), set.rate)
        // Shown together only if the user asks for it, because that total is not exact.
        val shown = s?.takeIf { it in c } ?: c.firstOrNull { it.currency == set.currency && !it.together } ?: c.firstOrNull() ?: Shown(set.currency)
        return MoneyPage(MoneyReport(l, p, shown), n, c, day, first)
    }

    fun found(q: String, names: Names) = c.money.observeAll().map { l ->
        val words = SearchText.normalize(q).split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty()) emptyList() else l.filter { e -> val t = SearchText.normalize(listOf(e.note, e.description, e.tags, names.of(e.category), names.of(e.account), names.of(e.toAccount), Currency.of(e.currency).plain(e.amount)).joinToString(" ")); words.all { it in t } }
    }.flowOn(Dispatchers.Default)

    init { viewModelScope.launch { val s = c.settings.money.first().span; if (period.value == null) period.value = Period(s, LocalDate.now()) } }

    /** Called whenever the screen comes back: the day may have changed, and entries may have become due. */
    fun wake() { today.value = LocalDate.now(); viewModelScope.launch { c.money.open() } }
    fun show(s: Shown) { pick.value = s }
    fun go(p: Period) { period.value = p }
    fun span(s: Span) { period.value = period.value?.to(s, today.value) ?: Period(s, today.value); viewModelScope.launch { c.settings.setMoneySpan(s) } }
    fun delete(id: String) = viewModelScope.launch { c.money.delete(id) }
    fun stop(id: String) = viewModelScope.launch { c.money.stop(id) }
    fun setRate(v: Int) = viewModelScope.launch { c.settings.setMoneyRate(v) }
    fun saveName(id: String?, type: Int, name: String, icon: String) = viewModelScope.launch { c.money.saveName(id, type, name, icon) }
    fun removeName(id: String) = viewModelScope.launch { c.money.removeName(id) }
    fun setBalance(account: String, cur: Currency, now: Long, was: Long) = viewModelScope.launch { c.money.setBalance(account, cur, now, was) }
    suspend fun csv(head: List<String>, kind: (MoneyKind) -> String, names: Names) = MoneyReport.csv(c.money.observeAll().first().asReversed(), head, kind, names::of)
}
