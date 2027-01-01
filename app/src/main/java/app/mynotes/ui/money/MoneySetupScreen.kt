package app.mynotes.ui.money

import androidx.compose.material3.FilterChipDefaults
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import app.mynotes.ui.common.AlertDialog
import androidx.compose.material3.ButtonDefaults
import app.mynotes.ui.common.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.mynotes.R
import app.mynotes.container
import app.mynotes.data.db.Balance
import app.mynotes.data.db.MoneyEntry
import app.mynotes.data.db.MoneyName
import app.mynotes.data.db.MoneyRepeat
import app.mynotes.domain.Amount
import app.mynotes.domain.Currency
import app.mynotes.ui.common.BarButton
import app.mynotes.ui.common.Body
import app.mynotes.ui.common.ConfirmDialog
import app.mynotes.ui.common.EmojiDialog
import app.mynotes.ui.common.LocalSnackbar
import app.mynotes.ui.common.ScrollPage
import app.mynotes.ui.common.SettingRow
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import app.mynotes.ui.theme.danger

/** Accounts with what is in them, categories, what repeats, and the ways out of the app. */
@Composable
fun MoneySetupScreen(vm: MoneyViewModel, back: () -> Unit, go: (String) -> Unit) {
    val names = names(vm.names.collectAsStateWithLifecycle().value); val balances by vm.balances.collectAsStateWithLifecycle(); val repeats by vm.repeats.collectAsStateWithLifecycle(); val set by vm.settings.collectAsStateWithLifecycle()
    LifecycleResumeEffect(vm) { vm.wake(); onPauseOrDispose {} }
    var edit by remember { mutableStateOf<Pair<MoneyName?, Int>?>(null) }; var stop by remember { mutableStateOf<MoneyRepeat?>(null) }; var rate by remember { mutableStateOf(false) }
    val context = LocalContext.current; val res = LocalResources.current; val scope = rememberCoroutineScope(); val snackbar = LocalSnackbar.current
    ScrollPage(stringResource(R.string.money_setup), back) {
        Title(R.string.money_accounts, R.string.money_new_account) { edit = null to MoneyName.ACCOUNT }
        Panel { val l = names.choices(MoneyName.ACCOUNT) + names.all.filter { n -> n.type == MoneyName.ACCOUNT && n.hidden && balances.any { it.account == n.id && it.amount != 0L } }
            l.forEachIndexed { i, n -> if (i > 0) Line(); NameRow(n, names, balances.filter { it.account == n.id && it.amount != 0L }) { edit = n to n.type } } }
        if (repeats.isNotEmpty()) {
            Title(R.string.money_repeating, null) {}; Body(stringResource(R.string.money_repeating_body), Modifier.padding(bottom = 8.dp))
            Panel { repeats.forEachIndexed { i, (r, e) -> if (i > 0) Line(); RepeatRow(r, e, names) { stop = r } } }
        }
        for ((t, head) in listOf(MoneyName.EXPENSE to R.string.money_cat_expense, MoneyName.INCOME to R.string.money_cat_income)) {
            Title(head, R.string.money_new_category) { edit = null to t }
            Panel { names.choices(t).forEachIndexed { i, n -> if (i > 0) Line(); NameRow(n, names, emptyList()) { edit = n to n.type } } }
        }
        Spacer(Modifier.height(22.dp))
        Panel {
            val on = set?.rate ?: 0
            SettingRow(stringResource(R.string.money_rate), R.drawable.ic_calculator, if (on > 0) stringResource(R.string.money_rate_on, Currency.KHR.format(on.toLong())) else stringResource(R.string.money_rate_off)) { rate = true }
            SettingRow(stringResource(R.string.money_export), R.drawable.ic_table, stringResource(R.string.money_export_body)) { scope.launch {
                val head = listOf(R.string.money_date, R.string.money_time, R.string.money_kind, R.string.money_amount, R.string.money_currency, R.string.money_category, R.string.money_account, R.string.money_to, R.string.money_received, R.string.money_currency, R.string.money_note, R.string.money_description, R.string.tag).map(res::getString)
                try { context.container.exports.shareText(context, res.getString(R.string.money) + " " + LocalDate.now() + ".csv", vm.csv(head, { res.getString(it.label()) }, names), "text/csv") }
                catch (e: java.io.IOException) { snackbar.showSnackbar(res.getString(R.string.err_storage)) }
            } }
            SettingRow(stringResource(R.string.money_backup), R.drawable.ic_shield, stringResource(R.string.money_backup_body)) { go("backup") }
        }
        Spacer(Modifier.height(24.dp))
    }
    edit?.let { (n, type) -> NameDialog(n, type, names, balances.filter { it.account == n?.id }, set?.currency ?: Currency.USD, { edit = null }, vm) }
    stop?.let { r -> ConfirmDialog(stringResource(R.string.money_stop), stringResource(R.string.money_stop_body), stringResource(R.string.money_stop_action), dismiss = { stop = null }) { vm.stop(r.id) } }
    if (rate) RateDialog(set?.rate ?: 0, { rate = false }) { vm.setRate(it) }
}

@Composable
private fun Title(t: Int, add: Int?, f: () -> Unit) = Row(Modifier.fillMaxWidth().padding(top = 18.dp).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
    Text(stringResource(t), Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleMedium); if (add != null) BarButton(R.drawable.ic_add, add, onClick = f)
}

@Composable
private fun NameRow(n: MoneyName, names: Names, b: List<Balance>, click: () -> Unit) = Row(Modifier.fillMaxWidth().clickable(onClick = click).heightIn(min = 56.dp).padding(16.dp, 6.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
    Emoji(n.icon); Text(names.of(n.id), Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
    Column(horizontalAlignment = Alignment.End) { b.sortedBy { Currency.of(it.currency) }.forEach { Text(Currency.of(it.currency).format(it.amount), style = MaterialTheme.typography.titleSmall) } }
}

@Composable
private fun RepeatRow(r: MoneyRepeat, e: MoneyEntry, names: Names, click: () -> Unit) = Row(Modifier.fillMaxWidth().clickable(onClick = click).heightIn(min = 60.dp).padding(16.dp, 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
    Emoji(names.icon(e.category).ifEmpty { "🔁" })
    Column(Modifier.weight(1f)) { Text(e.note.ifBlank { names.of(e.category).ifEmpty { stringResource(e.type.label()) } }, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
        Text(stringResource(r.rule.label()) + ", " + stringResource(R.string.money_next, day(LocalDate.ofEpochDay(r.next.toLong()), "dMMMy")), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall) }
    Text(Currency.of(e.currency).format(e.amount), style = MaterialTheme.typography.titleSmall)
}

/** Makes or changes an account or category. An account can also be told what is really in it. */
@Composable
private fun NameDialog(n: MoneyName?, type: Int, names: Names, balances: List<Balance>, usual: Currency, dismiss: () -> Unit, vm: MoneyViewModel) {
    val shown = n?.let { names.of(it.id) }.orEmpty()
    var name by rememberSaveable { mutableStateOf(shown) }; var icon by rememberSaveable { mutableStateOf(n?.icon ?: if (type == MoneyName.ACCOUNT) "💰" else "🏷️") }; var picking by remember { mutableStateOf(false) }; var removing by remember { mutableStateOf(false) }
    var c by rememberSaveable { mutableStateOf(usual) }; var held by rememberSaveable { mutableStateOf("") }
    if (picking) return EmojiDialog("", { picking = false }) { if (it.isNotEmpty()) icon = it; picking = false }
    if (removing && n != null) return ConfirmDialog(stringResource(R.string.money_remove_name, shown), stringResource(R.string.money_remove_name_body), stringResource(R.string.remove), dismiss = { removing = false }) { vm.removeName(n.id); dismiss() }
    val now = amountOf(held, c); val good = name.isNotBlank() && (held.isBlank() || now != null)
    AlertDialog(dismiss, { TextButton({
        // A name that came with the app keeps following the language until it is really changed.
        if (n == null || name.trim() != shown || icon != n.icon) vm.saveName(n?.id, type, if (n != null && n.name.isEmpty() && name.trim() == shown) "" else name, icon)
        if (n != null && now != null) vm.setBalance(n.id, c, now, balances.firstOrNull { it.currency == c.name }?.amount ?: 0); dismiss()
    }, enabled = good) { Text(stringResource(R.string.save)) } }, dismissButton = { Row { if (n != null && !n.hidden) TextButton({ removing = true }, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.danger)) { Text(stringResource(R.string.remove)) }; TextButton(dismiss) { Text(stringResource(R.string.cancel)) } } },
        title = { Text(if (n != null) shown else stringResource(if (type == MoneyName.ACCOUNT) R.string.money_new_account else R.string.money_new_category)) }, text = { Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(14.dp)) {
            Row(Modifier.fillMaxWidth().clickable { picking = true }, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { Emoji(icon); Text(stringResource(R.string.change_icon), style = MaterialTheme.typography.bodyLarge) }
            OutlinedTextField(name, { name = it.take(40) }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.money_name)) }, singleLine = true, keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences))
            if (n != null && type == MoneyName.ACCOUNT) {
                Text(stringResource(R.string.money_set_balance), style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { (listOf(Currency.USD, Currency.KHR) + balances.map { Currency.of(it.currency) }).distinct().forEach { x -> FilterChip(x == c, { c = x; held = "" }, { Text(x.symbol + " " + x.name) }, colors = FilterChipDefaults.filterChipColors(selectedContainerColor = MaterialTheme.colorScheme.primaryContainer, selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer)) } }
                OutlinedTextField(held, { held = it.take(16) }, Modifier.fillMaxWidth(), placeholder = { Text(c.format(balances.firstOrNull { it.currency == c.name }?.amount ?: 0)) }, singleLine = true, isError = held.isNotBlank() && now == null, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                Body(stringResource(R.string.money_set_balance_body))
            }
        } })
}

/** Reads what was typed on the phone's own keyboard: "1,250.50" or "1250.5". Null if it is not an amount. */
internal fun amountOf(s: String, c: Currency): Long? = runCatching { BigDecimal(s.replace(",", "").replace(" ", "")).setScale(c.digits, RoundingMode.HALF_UP).unscaledValue().longValueExact() }.getOrNull()?.takeIf { it in 0..Amount.MAX }

@Composable
private fun RateDialog(now: Int, dismiss: () -> Unit, save: (Int) -> Unit) { var s by rememberSaveable { mutableStateOf(if (now > 0) "$now" else "") }; val v = if (s.isBlank()) 0 else s.replace(",", "").trim().toIntOrNull()?.takeIf { it in 100..1_000_000 }
    AlertDialog(dismiss, { TextButton({ if (v != null) save(v); dismiss() }, enabled = v != null) { Text(stringResource(R.string.save)) } }, dismissButton = { TextButton(dismiss) { Text(stringResource(R.string.cancel)) } }, title = { Text(stringResource(R.string.money_rate)) }, text = { Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.money_rate_body)); OutlinedTextField(s, { s = it.take(9) }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.money_rate_hint)) }, singleLine = true, isError = v == null, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
    } })
}
