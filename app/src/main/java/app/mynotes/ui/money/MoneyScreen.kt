package app.mynotes.ui.money

import androidx.compose.ui.draw.rotate
import androidx.compose.material3.IconButton
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.TextAutoSize
import app.mynotes.ui.common.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.mynotes.R
import app.mynotes.data.MoneyBar
import app.mynotes.data.MoneyReport
import app.mynotes.data.db.MoneyEntry
import app.mynotes.domain.Currency
import app.mynotes.domain.MoneyKind
import app.mynotes.domain.Period
import app.mynotes.domain.Shown
import app.mynotes.domain.Span
import app.mynotes.domain.Sums
import app.mynotes.ui.common.AppIcon
import app.mynotes.ui.common.BarButton
import app.mynotes.ui.common.Body
import app.mynotes.ui.common.ConfirmDialog
import app.mynotes.ui.common.EmptyState
import app.mynotes.ui.common.Page
import app.mynotes.ui.theme.LocalFill
import java.time.LocalDate
import app.mynotes.ui.common.Pane
import app.mynotes.ui.common.LocalBelow
import app.mynotes.ui.common.clear
import app.mynotes.ui.theme.LocalGlass
import app.mynotes.ui.theme.glass

/** The money book: what came in and went out in one day, month or year. */
@Composable
fun MoneyScreen(vm: MoneyViewModel, back: () -> Unit, go: (String) -> Unit) {
    val page by vm.page.collectAsStateWithLifecycle(); val query by vm.query.collectAsStateWithLifecycle()
    LifecycleResumeEffect(vm) { vm.wake(); onPauseOrDispose {} }
    var only by rememberSaveable { mutableStateOf<String?>(null) }; var kind by rememberSaveable { mutableStateOf(MoneyKind.EXPENSE) }; var fix by remember { mutableStateOf<MoneyEntry?>(null) }
    BackHandler(query != null || only != null) { if (query != null) vm.query.value = null else only = null }
    val open = { e: MoneyEntry -> if (e.type == MoneyKind.BALANCE) fix = e else go("money/entry/${e.id}") }
    Page(stringResource(R.string.money), back, {
        BarButton(R.drawable.ic_search, R.string.money_search) { vm.query.value = if (query == null) "" else null }
        BarButton(R.drawable.ic_settings, R.string.money_setup) { go("money/setup") }
    }, {
        val fill = LocalFill.current; val day = page?.report?.period?.takeIf { it.span == Span.DAY }?.start
        Pane(soft = 0.1f, spot = true, below = LocalBelow.current, onClick = { go("money/entry/new" + if (day != null && day != page?.today) "?day=${day.toEpochDay()}" else "") }, shape = MaterialTheme.shapes.large, color = fill.first, shadowElevation = 6.dp) { Box(Modifier.size(56.dp), Alignment.Center) { AppIcon(R.drawable.ic_add, stringResource(R.string.money_add), Modifier.size(28.dp), if (LocalGlass.current != null) MaterialTheme.colorScheme.onSurface else fill.second) } }
    }) { pad ->
        val p = page ?: return@Page; val names = names(p.names); val r = p.report
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, pad.calculateTopPadding(), 16.dp, pad.calculateBottomPadding() + 96.dp)) {
            if (query != null) { item(key = "q") { SearchField(query!!) { vm.query.value = it } } } else item(key = "p") { Picker(r.period, p.today, vm) }
            if (query != null) return@LazyColumn found(vm, query!!, names, p.today, open)
            if (r.entries.isEmpty()) return@LazyColumn item(key = "e") { EmptyState(R.drawable.ic_money, stringResource(R.string.money_empty), stringResource(R.string.money_empty_body)) }
            item(key = "s") { Totals(r.sums, p.choices, r.shown, vm::show) }
            if (r.period.span != Span.DAY && r.sums.currencies.isNotEmpty()) item(key = "c") { Chart(r, p.today, p.first) { vm.go(it) } }
            val parts = r.parts(kind)
            if (r.sums.currencies.isNotEmpty()) item(key = "k") { Parts(r, kind, { kind = it; only = null }, names, only) { only = if (only == it) null else it } }
            val some = only?.takeIf { o -> parts.any { (it.category ?: "") == o } }
            if (some != null) item(key = "o") { InputChip(true, { only = null }, { Text(names.icon(some.ifEmpty { null }) + " " + names.of(some.ifEmpty { null }).ifEmpty { stringResource(R.string.money_no_category) }) }, Modifier.padding(top = 12.dp), trailingIcon = { AppIcon(R.drawable.ic_close, stringResource(R.string.clear), Modifier.size(16.dp)) }) }
            if (r.period.span == Span.YEAR && some == null) months(r, p.today) { vm.go(it) }
            else days(if (some == null) r.entries else r.entries.filter { it.type == kind && (it.category ?: "") == some }, names, p.today, r.period.span != Span.DAY, open)
        }
    }
    fix?.let { e -> ConfirmDialog(stringResource(R.string.money_delete), stringResource(R.string.money_delete_body), stringResource(R.string.delete), dismiss = { fix = null }) { vm.delete(e.id) } }
}

@Composable
private fun SearchField(q: String, change: (String) -> Unit) {
    val focus = remember { FocusRequester() }; LaunchedEffect(Unit) { focus.requestFocus() }
    OutlinedTextField(q, { change(it.take(100)) }, Modifier.fillMaxWidth().padding(bottom = 8.dp).focusRequester(focus), placeholder = { Text(stringResource(R.string.money_search)) }, singleLine = true, shape = MaterialTheme.shapes.large,
        leadingIcon = { AppIcon(R.drawable.ic_search, null) }, trailingIcon = if (q.isEmpty()) null else { { BarButton(R.drawable.ic_close, R.string.clear) { change("") } } })
}

private fun LazyListScope.found(vm: MoneyViewModel, q: String, names: Names, today: LocalDate, open: (MoneyEntry) -> Unit) = item(key = "f") {
    val l by produceState<List<MoneyEntry>?>(null, q, names) { vm.found(q, names).collect { value = it } }
    val hits = l ?: return@item
    if (q.isBlank()) return@item
    Column {
        Body(stringResource(R.string.money_found, hits.size), Modifier.padding(vertical = 6.dp))
        if (hits.isEmpty()) return@Column
        val s = remember(hits) { MoneyReport.sums(hits) }; if (s.currencies.isNotEmpty()) Totals(s, emptyList(), null) {}
        // The newest ones; the totals above count all of them.
        hits.take(200).groupBy { it.day }.forEach { (_, d) -> DayHead(d.first().date, d, today); Panel { d.forEachIndexed { i, e -> if (i > 0) Line(); EntryRow(e, names) { open(e) } } } }
    }
}

@Composable
private fun Picker(p: Period, today: LocalDate, vm: MoneyViewModel) = Column(Modifier.fillMaxWidth()) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) { Span.entries.forEachIndexed { i, s -> SegmentedButton(p.span == s, { vm.span(s) }, SegmentedButtonDefaults.itemShape(i, 3), icon = {}) { Text(stringResource(s.label()), maxLines = 1) } } }
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton({ vm.go(p.move(-1)) }) { AppIcon(R.drawable.ic_chevron, stringResource(R.string.money_earlier), Modifier.rotate(180f)) }
        Text(title(p), Modifier.weight(1f).semantics { heading() }, textAlign = TextAlign.Center, style = MaterialTheme.typography.titleMedium)
        if (today !in p) TextButton({ vm.go(Period(p.span, today)) }) { Text(stringResource(R.string.today)) }
        BarButton(R.drawable.ic_chevron, R.string.money_later) { vm.go(p.move(1)) }
    }
}

@Composable internal fun Panel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) = Pane(modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) { Column(content = content) }
@Composable internal fun Line() = HorizontalDivider(Modifier.padding(start = 68.dp), color = MaterialTheme.colorScheme.outlineVariant)

/** One line for each currency. They are added together only at the user's own rate, and that line says so. */
@Composable
private fun Totals(s: Sums, choices: List<Shown>, shown: Shown?, show: (Shown) -> Unit) = Column {
    Panel { Column(Modifier.padding(16.dp, 14.dp), Arrangement.spacedBy(6.dp)) {
        Row { Head(R.string.money_income, Modifier.weight(1f)) { Dot(incomeColor) }; Head(R.string.money_expenses, Modifier.weight(1f)) { Dot(expenseColor) }; Head(R.string.money_left, Modifier.weight(1f)) {} }
        @Composable fun line(x: Shown) = Row(verticalAlignment = Alignment.CenterVertically) { Figure(x, s.income, Modifier.weight(1f)); Figure(x, s.expense, Modifier.weight(1f)); Figure(x, s.left, Modifier.weight(1f)) }
        s.currencies.forEach { line(Shown(it)) }
        choices.firstOrNull { it.together }?.let { x ->
            HorizontalDivider(Modifier.padding(vertical = 2.dp), color = MaterialTheme.colorScheme.outlineVariant); line(x)
            Text(stringResource(R.string.money_together_at, Currency.KHR.format(x.rate.toLong())), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
    } }
    if (choices.size > 1) Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 10.dp), Arrangement.spacedBy(8.dp)) { choices.forEach { x -> FilterChip(x == shown, { show(x) }, { Text(if (x.together) stringResource(R.string.money_together) else x.currency.symbol + " " + x.currency.name) }) } }
}
@Composable private fun Head(t: Int, m: Modifier, dot: @Composable () -> Unit) = Row(m, Arrangement.spacedBy(6.dp), Alignment.CenterVertically) { dot(); Text(stringResource(t), color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium) }
@Composable private fun Figure(x: Shown, m: Map<String, Long>, mod: Modifier) = Text(x.format(x.of(m)), mod.padding(end = 6.dp), maxLines = 1, softWrap = false, autoSize = TextAutoSize.StepBased(9.sp, 17.sp, 0.5.sp), style = MaterialTheme.typography.titleMedium)

/** Round numbers for the scale: at most three lines above zero. */
internal fun scale(max: Long, digits: Int): List<Long> {
    val unit = Math.pow(10.0, digits.toDouble()); val top = (max / unit).coerceAtLeast(if (digits == 0) 100.0 else 1.0); val raw = top / 3; val p = Math.pow(10.0, Math.floor(Math.log10(raw)))
    val step = listOf(1.0, 2.0, 2.5, 5.0, 10.0).map { it * p }.first { it >= raw - 1e-9 }.let { if (it < 1) 1.0 else if (it == 2.5 && p <= 1.0) 5.0 else it }
    return generateSequence(step) { it + step }.takeWhile { it < top + step - 1e-9 }.map { (it * unit).toLong() }.toList()
}
private fun short(v: Long, c: Currency): String {
    val n = v / Math.pow(10.0, c.digits.toDouble()); fun s(x: Double) = java.math.BigDecimal(x).setScale(1, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
    return when { n >= 1e9 -> s(n / 1e9) + "B"; n >= 1e6 -> s(n / 1e6) + "M"; n >= 1e4 -> s(n / 1e3) + "K"; else -> java.text.NumberFormat.getIntegerInstance(java.util.Locale.ROOT).format(n) }
}

/** Expenses of every day of the month, or income and expenses of every month. A finger on a column shows its numbers. */
@Composable
private fun Chart(r: MoneyReport, today: LocalDate, first: LocalDate?, open: (Period) -> Unit) {
    val year = r.period.span == Span.YEAR; val bars = r.bars; val x = r.shown
    var at by remember(r.period) { mutableIntStateOf(-1) }
    val sel = bars.getOrNull(at); val average = r.average(today, first)
    val measure = rememberTextMeasurer(); val small = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant); val grid = MaterialTheme.colorScheme.outlineVariant
    val inC = incomeColor; val outC = expenseColor
    Panel(Modifier.padding(top = 12.dp)) { Column(Modifier.padding(16.dp, 14.dp, 16.dp, 12.dp)) {
        Text(stringResource(if (year) R.string.money_by_month else R.string.money_by_day), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall)
        Row(Modifier.fillMaxWidth().heightIn(min = 40.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            if (sel == null) { if (average != null) Body(stringResource(if (year) R.string.money_avg_month else R.string.money_avg_day, x.format(average))) }
            else {
                Text(if (year) day(sel.period.start, "LLLL") else day(sel.period.start, "EEEdMMM"), style = MaterialTheme.typography.titleSmall)
                if (year) { Dot(inC); Text(x.format(sel.income), style = MaterialTheme.typography.bodyMedium) }
                Dot(outC); Text(x.format(sel.expense), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                TextButton({ open(sel.period) }) { Text(stringResource(R.string.money_open_day)) }
            }
        }
        val top = bars.maxOf { if (year) maxOf(it.income, it.expense) else it.expense }; val marks = remember(top, x) { scale(top, x.currency.digits) }
        val axis = remember(marks, small) { marks.map { measure.measure(short(it, x.currency), small) } }
        val says = (if (year) stringResource(R.string.money_by_month) else stringResource(R.string.money_by_day)) + ": " + x.format(x.of(r.sums.expense))
        Canvas(Modifier.fillMaxWidth().height(150.dp).semantics { contentDescription = says }.pointerInput(bars) {
            val left = axis.maxOf { it.size.width } + 8.dp.toPx(); fun hit(o: Offset) = ((o.x - left) / ((size.width - left) / bars.size)).toInt().takeIf { o.x >= left && it in bars.indices } ?: -1
            detectTapGestures { val h = hit(it); at = if (h == at) -1 else h }
        }.pointerInput(bars) {
            val left = axis.maxOf { it.size.width } + 8.dp.toPx(); detectHorizontalDragGestures { ch, _ -> at = ((ch.position.x - left) / ((size.width - left) / bars.size)).toInt().coerceIn(bars.indices); ch.consume() }
        }) {
            val left = axis.maxOf { it.size.width } + 8.dp.toPx(); val head = axis[0].size.height / 2f; val foot = axis[0].size.height + 4.dp.toPx(); val h = size.height - foot - head; val max = marks.last().toFloat(); val slot = (size.width - left) / bars.size; val gap = 2.dp.toPx()
            fun y(v: Long) = head + h - h * v / max
            marks.forEachIndexed { i, m -> drawLine(grid, Offset(left, y(m)), Offset(size.width, y(m)), 1f); drawText(axis[i], topLeft = Offset(left - 8.dp.toPx() - axis[i].size.width, y(m) - axis[i].size.height / 2f)) }
            drawLine(grid, Offset(left, y(0)), Offset(size.width, y(0)), 1f)
            fun column(from: Float, w: Float, v: Long, c: androidx.compose.ui.graphics.Color, i: Int) {
                if (v <= 0) return; val t = minOf(y(v), y(0) - 2.dp.toPx()); val round = CornerRadius(minOf(4.dp.toPx(), w / 2))
                drawPath(Path().apply { addRoundRect(RoundRect(Rect(from, t, from + w, y(0)), round, round, CornerRadius.Zero, CornerRadius.Zero)) }, c, if (at < 0 || at == i) 1f else 0.35f)
            }
            bars.forEachIndexed { i, b ->
                val from = left + slot * i
                if (year) { val w = minOf((slot - 3 * gap) / 2, 12.dp.toPx()); val s = from + (slot - 2 * w - gap) / 2; column(s, w, b.income, inC, i); column(s + w + gap, w, b.expense, outC, i) }
                else { val w = minOf(slot - gap, 24.dp.toPx()); column(from + (slot - w) / 2, w, b.expense, outC, i) }
                if (year || i % 7 == 0) { val t = measure.measure("${i + 1}", small); drawText(t, topLeft = Offset((from + slot / 2 - t.size.width / 2f).coerceAtMost(size.width - t.size.width), size.height - t.size.height)) }
            }
        }
    } }
}

/** Where the money goes, or comes from. Every bar says its amount and its share. */
@Composable
private fun Parts(r: MoneyReport, kind: MoneyKind, setKind: (MoneyKind) -> Unit, names: Names, only: String?, pick: (String) -> Unit) = Panel(Modifier.padding(top = 12.dp)) {
    val parts = remember(r, kind) { r.parts(kind) }; var all by rememberSaveable { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(16.dp, 8.dp, 12.dp, 0.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Text(stringResource(R.string.money_by_category), Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleSmall)
        FilterChip(kind == MoneyKind.EXPENSE, { setKind(MoneyKind.EXPENSE) }, { Text(stringResource(R.string.money_expenses)) }); FilterChip(kind == MoneyKind.INCOME, { setKind(MoneyKind.INCOME) }, { Text(stringResource(R.string.money_income)) })
    }
    if (parts.isEmpty()) Body(stringResource(R.string.nothing_here), Modifier.padding(16.dp, 8.dp, 16.dp, 16.dp))
    val c = if (kind == MoneyKind.INCOME) incomeColor else expenseColor
    (if (all) parts else parts.take(5)).forEach { p -> val id = p.category ?: ""
        Column(Modifier.fillMaxWidth().clickable(role = Role.Button) { pick(id) }.background(if (only == id) MaterialTheme.colorScheme.surfaceContainerHigh else androidx.compose.ui.graphics.Color.Transparent).padding(16.dp, 8.dp), Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                Text(names.icon(p.category).ifEmpty { "•" }, style = MaterialTheme.typography.bodyLarge)
                Text(names.of(p.category).ifEmpty { stringResource(R.string.money_no_category) }, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
                Text(r.shown.format(p.amount), maxLines = 1, style = MaterialTheme.typography.bodyLarge); Text(if (p.share in 0f..0.005f) "<1%" else "${Math.round(p.share * 100)}%", Modifier.heightIn(min = 0.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            }
            // The longest bar is the largest category, so small ones stay visible next to it.
            Box(Modifier.fillMaxWidth(p.amount.toFloat() / parts.first().amount.coerceAtLeast(1)).height(4.dp).clip(CircleShape).background(c))
        }
    }
    if (parts.size > 5) TextButton({ all = !all }, Modifier.padding(horizontal = 4.dp)) { Text(stringResource(if (all) R.string.show_less else R.string.show_all)) } else Box(Modifier.height(8.dp))
}

private fun LazyListScope.months(r: MoneyReport, today: LocalDate, open: (Period) -> Unit) = item(key = "m") {
    val l = r.bars.filter { b -> b.period.start <= today || r.entries.any { it.date in b.period } }.asReversed(); val by = remember(r) { r.entries.groupBy { it.date.monthValue } }
    Panel(Modifier.padding(top = 12.dp)) { l.forEachIndexed { i, b: MoneyBar -> if (i > 0) HorizontalDivider(Modifier.padding(start = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
        Row(Modifier.fillMaxWidth().clickable { open(b.period) }.heightIn(min = 56.dp).padding(16.dp, 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Text(day(b.period.start, "LLLL"), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            DaySums(remember(r) { MoneyReport.sums(by[b.period.start.monthValue].orEmpty()) }); AppIcon(R.drawable.ic_chevron, null, Modifier.size(18.dp), MaterialTheme.colorScheme.outline)
        } } }
}

/** What came in and went out, currency by currency, for the end of a line. */
@Composable
private fun DaySums(s: Sums) = Column(horizontalAlignment = Alignment.End) {
    s.currencies.forEach { c -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        val i = s.income[c.name] ?: 0; val e = s.expense[c.name] ?: 0
        if (i > 0) { Dot(incomeColor); Text(c.format(i, true), style = MaterialTheme.typography.bodyMedium) }
        if (e > 0) { Dot(expenseColor); Text(c.format(-e), style = MaterialTheme.typography.bodyMedium) }
    } }
}

@Composable
private fun DayHead(d: LocalDate, l: List<MoneyEntry>, today: LocalDate) = Row(Modifier.fillMaxWidth().padding(4.dp, 18.dp, 4.dp, 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
    Text(if (d == today) stringResource(R.string.today) else day(d, if (d.year == today.year) "EEEdMMM" else "EEEdMMMy"), Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleSmall)
    DaySums(remember(l) { MoneyReport.sums(l) })
}

private fun LazyListScope.days(l: List<MoneyEntry>, names: Names, today: LocalDate, heads: Boolean, open: (MoneyEntry) -> Unit) {
    l.groupBy { it.day }.forEach { (k, d) ->
        if (heads) item(key = "h$k") { DayHead(d.first().date, d, today) } else item(key = "h$k") { Box(Modifier.height(12.dp)) }
        items(d, { it.id }) { e ->
            val first = e === d.first(); val last = e === d.last(); val r = if (LocalGlass.current != null) 25.dp else 16.dp
            Surface(Modifier.animateItem().glass(MaterialTheme.shapes.large, 0.45f, first = first, last = last), androidx.compose.foundation.shape.RoundedCornerShape(if (first) r else 0.dp, if (first) r else 0.dp, if (last) r else 0.dp, if (last) r else 0.dp), MaterialTheme.colorScheme.surfaceContainerLow.clear, MaterialTheme.colorScheme.onSurface) { Column { if (!first) Line(); EntryRow(e, names) { open(e) } } }
        }
    }
}

@Composable
private fun EntryRow(e: MoneyEntry, names: Names, open: () -> Unit) = Row(Modifier.fillMaxWidth().clickable(onClick = open).heightIn(min = 60.dp).padding(16.dp, 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
    val c = Currency.of(e.currency); val accounts = if (e.type == MoneyKind.TRANSFER) names.of(e.account) + " → " + names.of(e.toAccount) else names.of(e.account)
    val category = when (e.type) { MoneyKind.TRANSFER, MoneyKind.BALANCE -> stringResource(e.type.label()); else -> names.of(e.category).ifEmpty { stringResource(R.string.money_no_category) } }
    Emoji(when (e.type) { MoneyKind.TRANSFER -> "🔁"; MoneyKind.BALANCE -> "⚖️"; else -> names.icon(e.category) })
    Column(Modifier.weight(1f)) {
        Text(e.note.ifBlank { category }, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text((if (e.note.isBlank()) "" else "$category · ") + accounts, Modifier.weight(1f, false), MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
            if (e.repeatId != null) AppIcon(R.drawable.ic_repeat, stringResource(R.string.money_repeat), Modifier.size(14.dp), MaterialTheme.colorScheme.onSurfaceVariant)
            if (e.photo != null) AppIcon(R.drawable.ic_image, stringResource(R.string.photo), Modifier.size(14.dp), MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    Column(horizontalAlignment = Alignment.End) {
        Text(when (e.type) { MoneyKind.INCOME, MoneyKind.BALANCE -> c.format(e.amount, true); MoneyKind.EXPENSE -> c.format(-e.amount); MoneyKind.TRANSFER -> c.format(e.amount) }, color = if (e.type == MoneyKind.TRANSFER || e.type == MoneyKind.BALANCE) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface, maxLines = 1, style = MaterialTheme.typography.titleMedium)
        if (e.toAmount != null) Text("→ " + Currency.of(e.toCurrency ?: e.currency).format(e.toAmount), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
    }
}
