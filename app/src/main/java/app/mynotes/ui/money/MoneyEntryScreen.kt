package app.mynotes.ui.money

import androidx.compose.runtime.MutableState
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import kotlinx.coroutines.delay
import androidx.compose.foundation.background
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.text.TextAutoSize
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import app.mynotes.ui.common.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDialog
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.mynotes.AppContainer
import app.mynotes.R
import app.mynotes.container
import app.mynotes.data.db.MoneyEntry
import app.mynotes.data.db.MoneyName
import app.mynotes.data.files.LowStorageException
import app.mynotes.domain.Amount
import app.mynotes.domain.Currency
import app.mynotes.domain.Every
import app.mynotes.domain.MoneyKind
import app.mynotes.ui.common.AppIcon
import app.mynotes.ui.common.BarButton
import app.mynotes.ui.common.ConfirmDialog
import app.mynotes.ui.common.Page
import app.mynotes.ui.theme.LocalFill
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID
import app.mynotes.ui.common.Pane
import app.mynotes.ui.theme.LocalGlass
import androidx.compose.foundation.shape.RoundedCornerShape

/** What is on the screen but not stored yet. Kept as text, so it survives the app being closed by the system. */
@Serializable
data class Draft(
    val id: String, val isNew: Boolean, val kind: MoneyKind = MoneyKind.EXPENSE, val amount: String = "", val currency: Currency = Currency.USD, val received: String = "", val toCurrency: Currency = Currency.USD,
    val category: String? = null, val account: String, val toAccount: String? = null, val day: Int, val minute: Int, val note: String = "", val description: String = "", val tags: String = "",
    val photo: String? = null, val favorite: Boolean = false, val every: Every? = null, val repeatId: String? = null,
) {
    val exchanges get() = received.isNotEmpty() || toCurrency != currency

    fun with(k: MoneyKind) = if (k == kind) this else copy(kind = k, category = null, toAccount = if (k == MoneyKind.TRANSFER) toAccount else null, received = "", toCurrency = currency)

    fun entry(): MoneyEntry? {
        val a = Amount.value(amount, currency) ?: return null; val move = kind == MoneyKind.TRANSFER
        val b = if (move && exchanges) Amount.value(received, toCurrency) ?: return null else null
        return MoneyEntry(id, kind.ordinal, a, currency.name, if (move) null else category, account, if (move) toAccount else null, b, if (b != null) toCurrency.name else null, day, minute, note.trim(), description.trim(),
            tags.split(' ').filter { it.isNotBlank() }.distinct().joinToString(" "), photo, favorite, repeatId, 0, 0)
    }

    companion object {
        fun of(e: MoneyEntry, every: Every?): Draft { val c = Currency.of(e.currency); val t = Currency.of(e.toCurrency ?: e.currency)
            return Draft(e.id, false, e.type, Amount.text(e.amount, c), c, e.toAmount?.let { Amount.text(it, t) }.orEmpty(), t, e.category, e.account, e.toAccount, e.day, e.minute, e.note, e.description, e.tags, e.photo, e.favorite, every, e.repeatId) }
        val saver = Saver<Draft?, String>({ d -> d?.let { Json.encodeToString(serializer(), it) } }, { Json.decodeFromString(serializer(), it) })
    }
}

enum class Pad { AMOUNT, RECEIVED, CATEGORY, ACCOUNT, TO }
private fun nowMinute() = LocalTime.now().let { it.hour * 60 + it.minute }

/** What is typed. It is kept outside of [InEnglish], because that view goes away while the camera is open. */
class EntryForm(draft: MutableState<Draft?>, first: MutableState<Draft?>, pad: MutableState<Pad?>) { var draft by draft; /** As it was when the page opened. */ var first by first; var pad by pad }

@Composable
fun rememberEntryForm() = EntryForm(rememberSaveable(stateSaver = Draft.saver) { mutableStateOf(null) }, rememberSaveable(stateSaver = Draft.saver) { mutableStateOf(null) }, rememberSaveable { mutableStateOf(null) })

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MoneyEntryScreen(id: String, startDay: Int?, form: EntryForm, back: () -> Unit, camera: () -> Unit, setup: () -> Unit) {
    val c = LocalContext.current.container; val scope = rememberCoroutineScope(); val focus = LocalFocusManager.current
    val names = names(c.money.observeNames().collectAsStateWithLifecycle(emptyList()).value); val favorites by c.money.observeFavorites().collectAsStateWithLifecycle(emptyList())
    var draft by form::draft; var first by form::first; var pad by form::pad; var ask by remember { mutableStateOf<String?>(null) }; var busy by remember { mutableStateOf(false) }

    suspend fun fresh(k: MoneyKind = MoneyKind.EXPENSE, day: Int? = startDay): Draft { val s = c.settings.money.first(); return Draft(UUID.randomUUID().toString(), true, k, currency = s.currency, toCurrency = s.currency, account = s.account, day = day ?: LocalDate.now().toEpochDay().toInt(), minute = nowMinute()) }
    LaunchedEffect(id) {
        if (draft != null) return@LaunchedEffect
        c.money.open()
        val e = if (id == "new") null else c.money.get(id) ?: return@LaunchedEffect back()
        val d = if (e == null) fresh() else Draft.of(e, e.repeatId?.let { c.money.repeat(it)?.rule }); first = d; draft = d; if (e == null) pad = Pad.AMOUNT
    }
    val d = draft
    // Said above the form: a message at the bottom would cover the keys and the save buttons.
    var said by remember { mutableStateOf<Pair<Int, Long>?>(null) }; fun say(t: Int) { said = t to System.nanoTime() }
    LaunchedEffect(said) { if (said != null) { delay(4_000); said = null } }
    fun set(x: Draft) { draft = x }
    fun show(p: Pad?) { focus.clearFocus(); pad = p }
    /** A photo that was added but never saved belongs to nothing. */
    fun leave() { val p = draft?.photo; if (p != null && p != first?.photo) c.scope.launch { c.money.dropPhoto(p) }; back() }
    // An unsaved entry of which nothing but the time is filled in is not worth a question.
    fun quit() { if (pad != null && pad != Pad.AMOUNT) pad = null else if (d == null || d == first || d.isNew && d.amount.isEmpty() && d.note.isBlank() && d.description.isBlank() && d.photo == null) leave() else ask = "leave" }
    BackHandler { quit() }

    fun picture(p: String?) { val x = draft ?: return; val old = x.photo; draft = x.copy(photo = p); if (old != null && old != first?.photo) c.scope.launch { c.money.dropPhoto(old) } }
    suspend fun take(f: suspend () -> String?) { busy = true; try { f()?.let(::picture) ?: say(R.string.picture_failed) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: LowStorageException) { say(R.string.err_storage) } catch (e: Exception) { say(R.string.picture_failed) } finally { busy = false } }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { u: Uri? -> if (u != null) scope.launch { take { c.importer.stageAttachment(u, false, true)?.takeIf { it.mime.startsWith("image/") }?.let { c.files.commit(it.staged) } } } }
    val shot by c.money.shot.collectAsStateWithLifecycle()
    LaunchedEffect(shot, d != null) { val f = shot; if (f != null && d != null) { c.money.shot.value = null; scope.launch { take { c.importer.stageFile(f, "receipt.jpg", "image/jpeg", false, true)?.let { c.files.commit(it.staged) } } } } }

    fun save(next: Boolean) {
        val x = d ?: return; if (busy) return
        if (Amount.value(x.amount, x.currency) == null) { show(Pad.AMOUNT); return say(R.string.money_need_amount) }
        if (x.kind == MoneyKind.TRANSFER) {
            if (x.toAccount == null || x.toAccount == x.account && x.toCurrency == x.currency) { show(Pad.TO); return say(R.string.money_need_two) }
            if (x.exchanges && Amount.value(x.received, x.toCurrency) == null) { show(Pad.RECEIVED); return say(R.string.money_need_amount) }
        } else if (x.category == null) { show(Pad.CATEGORY); return say(R.string.money_need_category) }
        val e = x.entry() ?: return; busy = true
        scope.launch {
            c.money.save(e, x.every); c.settings.setMoneyLast(x.currency, x.account); busy = false
            if (next) { val n = fresh(x.kind, x.day); first = n; draft = n; pad = Pad.AMOUNT; say(R.string.money_saved) } else back()
        }
    }

    Page(d?.let { stringResource(it.kind.label()) }.orEmpty(), ::quit, {
        if (d != null) {
            BarButton(if (d.favorite) R.drawable.ic_star_on else R.drawable.ic_star, if (d.favorite) R.string.money_unfavorite else R.string.money_favorite, tint = if (d.favorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface) { set(d.copy(favorite = !d.favorite)) }
            if (!d.isNew) BarButton(R.drawable.ic_trash, R.string.delete) { ask = "delete" }
        }
    }) { p ->
        if (d == null) return@Page
        Column(Modifier.fillMaxSize().padding(p)) {
            Row(Modifier.fillMaxWidth().padding(16.dp, 4.dp), Arrangement.spacedBy(10.dp)) { listOf(MoneyKind.INCOME, MoneyKind.EXPENSE, MoneyKind.TRANSFER).forEach { k ->
                val on = k == d.kind; val line = if (!on) MaterialTheme.colorScheme.outlineVariant else when (k) { MoneyKind.INCOME -> incomeColor; MoneyKind.EXPENSE -> expenseColor; else -> MaterialTheme.colorScheme.onSurface }
                Pane(Modifier.weight(1f).selectable(on, role = Role.Tab) { set(d.with(k)) }, MaterialTheme.shapes.medium, if (on && LocalGlass.current != null) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow, border = BorderStroke(if (on) 1.5.dp else 1.dp, line)) { Text(stringResource(k.label()), Modifier.padding(6.dp, 10.dp), if (on) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, maxLines = 1, softWrap = false, autoSize = TextAutoSize.StepBased(9.sp, 14.sp, 0.5.sp), style = MaterialTheme.typography.titleSmall) }
            } }
            said?.let { (t, _) -> Text(stringResource(t), Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerHigh).semantics { liveRegion = LiveRegionMode.Polite }.padding(16.dp, 8.dp), style = MaterialTheme.typography.bodyMedium) }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp, 4.dp)) {
                val quick = favorites.filter { it.type == d.kind }
                if (d.isNew && quick.isNotEmpty() && d.amount.isEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()).padding(bottom = 4.dp), Arrangement.spacedBy(8.dp)) { quick.forEach { f ->
                    SuggestionChip({ set(Draft.of(f, null).copy(id = d.id, isNew = true, day = d.day, minute = d.minute, photo = null, favorite = false, repeatId = null)); show(null) }, { Text(names.icon(f.category) + " " + f.note.ifBlank { names.of(f.category) } + "  " + Currency.of(f.currency).format(f.amount), maxLines = 1) })
                } }
                var picking by remember { mutableStateOf<String?>(null) }
                Field(R.string.money_date, false, { focus.clearFocus(); pad = null; picking = "date" }) {
                    Text(day(LocalDate.ofEpochDay(d.day.toLong()), "EEEdMMMy"), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                    val time = "%d:%02d".format(java.util.Locale.ROOT, d.minute / 60, d.minute % 60); val t = stringResource(R.string.money_time)
                    Text(time, Modifier.clip(MaterialTheme.shapes.small).clickable { focus.clearFocus(); pad = null; picking = "time" }.semantics { contentDescription = "$t $time" }.padding(10.dp, 8.dp), style = MaterialTheme.typography.bodyLarge)
                }
                Field(R.string.money_amount, pad == Pad.AMOUNT, { show(Pad.AMOUNT) }) { Money(d.amount, d.currency, true) }
                if (d.kind == MoneyKind.TRANSFER) {
                    Field(R.string.money_from, pad == Pad.ACCOUNT, { show(Pad.ACCOUNT) }) { Named(names, d.account) }
                    Field(R.string.money_to, pad == Pad.TO, { show(Pad.TO) }) { Named(names, d.toAccount) }
                    Field(R.string.money_received, pad == Pad.RECEIVED, { show(Pad.RECEIVED) }) { if (d.exchanges) Money(d.received, d.toCurrency, false) else Text(stringResource(R.string.money_same), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge) }
                } else {
                    Field(R.string.money_category, pad == Pad.CATEGORY, { show(Pad.CATEGORY) }) { Named(names, d.category) }
                    Field(R.string.money_account, pad == Pad.ACCOUNT, { show(Pad.ACCOUNT) }) { Named(names, d.account) }
                }
                Words(R.string.money_note, d.note, null, true, { pad = null }) { set(d.copy(note = it.take(200))) }
                Box { Field(R.string.money_repeat, false, { focus.clearFocus(); pad = null; picking = "every" }) { Text(stringResource(d.every.label()), Modifier.weight(1f), if (d.every == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyLarge); AppIcon(R.drawable.ic_repeat, null, Modifier.size(20.dp), MaterialTheme.colorScheme.onSurfaceVariant) }
                    DropdownMenu(picking == "every", { picking = null }) { (listOf<Every?>(null) + Every.entries).forEach { e -> DropdownMenuItem({ Text(stringResource(e.label())) }, { set(d.copy(every = e)); picking = null }, trailingIcon = if (e == d.every) { { AppIcon(R.drawable.ic_done, null, Modifier.size(18.dp)) } } else null) } } }
                Words(R.string.tag, d.tags, R.string.money_tag_hint, true, { pad = null }) { set(d.copy(tags = it.replace("#", "").replace(',', ' ').take(200))) }
                Words(R.string.money_description, d.description, null, false, { pad = null }) { set(d.copy(description = it.take(4000))) }
                Row(Modifier.fillMaxWidth().padding(top = 10.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                    if (d.photo != null) Receipt(c, d.photo) { picture(null) }
                    TextButton({ show(null); camera() }, enabled = !busy) { AppIcon(R.drawable.ic_camera, null, Modifier.size(20.dp), MaterialTheme.colorScheme.primary); Text("  " + stringResource(R.string.money_photo_receipt), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    BarButton(R.drawable.ic_image, R.string.photos, !busy) { show(null); c.lock.expectResult(); gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
                }
                when (picking) {
                    "date" -> { val s = rememberDatePickerState(d.day * 86_400_000L); DatePickerDialog({ picking = null }, { TextButton({ s.selectedDateMillis?.let { set(d.copy(day = Math.floorDiv(it, 86_400_000L).toInt())) }; picking = null }) { Text(stringResource(R.string.done)) } }, dismissButton = { TextButton({ picking = null }) { Text(stringResource(R.string.cancel)) } }) { DatePicker(s) } }
                    "time" -> { val s = rememberTimePickerState(d.minute / 60, d.minute % 60); TimePickerDialog({ picking = null }, { TextButton({ set(d.copy(minute = s.hour * 60 + s.minute)); picking = null }) { Text(stringResource(R.string.done)) } }, { Text(stringResource(R.string.money_time)) }, dismissButton = { TextButton({ picking = null }) { Text(stringResource(R.string.cancel)) } }) { TimePicker(s) } }
                }
            }
            val money = pad == Pad.AMOUNT || pad == Pad.RECEIVED
            if (money) { val got = pad == Pad.RECEIVED; val cur = if (got) d.toCurrency else d.currency; val text = if (got) d.received else d.amount
                fun amount(s: String) = set(if (got) d.copy(received = s) else d.copy(amount = s))
                NumberPad(if (got) R.string.money_received_as else R.string.money_amount, cur, { x -> val kept = Amount.text(Amount.value(text, cur) ?: 0, cur).takeIf { text.isNotEmpty() }?.substringBefore('.').orEmpty().takeIf { it != "0" }.orEmpty()
                    set(if (got) d.copy(toCurrency = x, received = kept) else d.copy(currency = x, amount = if (x.digits == 0) kept else d.amount, toCurrency = if (d.exchanges) d.toCurrency else x)) }, { pad = null }, { k -> amount(Amount.type(text, k, cur)) }) {
                    // The result stands where the sum was. Then comes what is still missing.
                    Amount.value(text, cur)?.let { amount(Amount.text(it, cur)) }
                    pad = when { d.kind == MoneyKind.TRANSFER && d.toAccount == null -> Pad.TO; d.kind != MoneyKind.TRANSFER && d.category == null -> Pad.CATEGORY; else -> null }
                }
            } else if (pad != null) { val type = if (pad == Pad.CATEGORY) (if (d.kind == MoneyKind.INCOME) MoneyName.INCOME else MoneyName.EXPENSE) else MoneyName.ACCOUNT
                Choices(names, type, when (pad) { Pad.CATEGORY -> d.category; Pad.TO -> d.toAccount; else -> d.account }, { pad = null }, setup) { x -> set(when (pad) { Pad.CATEGORY -> d.copy(category = x); Pad.TO -> d.copy(toAccount = x); else -> d.copy(account = x) }); pad = null }
            } else Row(Modifier.fillMaxWidth().padding(16.dp, 10.dp), Arrangement.spacedBy(12.dp)) {
                if (d.isNew) OutlinedButton({ save(true) }, Modifier.weight(1.3f), !busy) { Text(stringResource(R.string.money_save_next), maxLines = 2, textAlign = TextAlign.Center) }
                Button({ save(false) }, Modifier.weight(1f), !busy) { Text(stringResource(R.string.save)) }
            }
        }
    }
    when (ask) {
        "leave" -> ConfirmDialog(stringResource(R.string.money_discard), stringResource(R.string.money_discard_body), stringResource(R.string.money_leave), dismiss = { ask = null }, confirm = ::leave)
        "delete" -> ConfirmDialog(stringResource(R.string.money_delete), stringResource(R.string.money_delete_body), stringResource(R.string.delete), dismiss = { ask = null }) { val x = d; if (x != null) { c.scope.launch { c.money.delete(x.id); x.photo?.let { c.money.dropPhoto(it) } }; back() } }
    }
}

/** A line of the form: what it is, and what is chosen, with a line below that shows where one is. */
@Composable
private fun Field(label: Int, on: Boolean, click: (() -> Unit)?, content: @Composable RowScope.() -> Unit) = Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).then(if (click != null) Modifier.clickable(onClick = click) else Modifier).heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
    Text(stringResource(label), Modifier.width(108.dp).padding(end = 8.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
    Column(Modifier.weight(1f)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 50.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically, content)
        HorizontalDivider(thickness = if (on) 2.dp else 1.dp, color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant)
    }
}

@Composable
private fun RowScope.Money(s: String, c: Currency, big: Boolean) = Column(Modifier.weight(1f)) {
    val style = if (big) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.bodyLarge
    if (s.isEmpty()) Text(c.symbol, color = MaterialTheme.colorScheme.outline, style = style)
    else Text(if (c == Currency.KHR || c == Currency.VND) Amount.pretty(s) + " " + c.symbol else c.symbol + " " + Amount.pretty(s), style = style)
    if (Amount.hasSum(s)) Amount.value(s, c)?.let { Text("= " + c.format(it), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium) }
}

@Composable private fun Named(names: Names, id: String?) { if (id != null) { Text(names.icon(id), style = MaterialTheme.typography.bodyLarge); Text(names.of(id), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge) } }

@Composable
private fun Words(label: Int, value: String, hint: Int?, single: Boolean, focused: () -> Unit, change: (String) -> Unit) { var on by remember { mutableStateOf(false) }; val name = stringResource(label)
    Field(label, on, null) {
        BasicTextField(value, change, Modifier.fillMaxWidth().onFocusChanged { on = it.isFocused; if (it.isFocused) focused() }.semantics { contentDescription = name }.padding(vertical = 10.dp), textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
            singleLine = single, cursorBrush = SolidColor(MaterialTheme.colorScheme.primary), keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = if (single) ImeAction.Next else ImeAction.Default)) { inner -> Box { if (value.isEmpty() && hint != null) Text(stringResource(hint), color = MaterialTheme.colorScheme.outline, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge); inner() } }
    }
}

@Composable
private fun PadFrame(title: Int, close: () -> Unit, middle: @Composable RowScope.() -> Unit = {}, content: @Composable () -> Unit) = Pane(Modifier.fillMaxWidth(), if (LocalGlass.current != null) RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp) else androidx.compose.ui.graphics.RectangleShape, MaterialTheme.colorScheme.surfaceContainerLow, soft = 1f) { Column {
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) { Text(stringResource(title), Modifier.weight(1f), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.titleSmall); middle(); BarButton(R.drawable.ic_close, R.string.close, onClick = close) }
    content()
} }

@Composable
private fun NumberPad(title: Int, c: Currency, currency: (Currency) -> Unit, close: () -> Unit, key: (String) -> Unit, done: () -> Unit) = PadFrame(title, close, {
    var open by remember { mutableStateOf(false) }; val label = stringResource(R.string.money_currency)
    // The two that are used every day are one tap away.
    listOf(Currency.USD, Currency.KHR).plus(if (c != Currency.USD && c != Currency.KHR) listOf(c) else emptyList()).forEach { x ->
        Pane(Modifier.padding(horizontal = 3.dp).selectable(x == c, role = Role.RadioButton) { currency(x) }.semantics { contentDescription = "$label ${x.name}" }, MaterialTheme.shapes.small, if (x == c) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh) { Text(x.symbol, Modifier.padding(16.dp, 7.dp), if (x == c) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.titleMedium) }
    }
    Box { BarButton(R.drawable.ic_globe, R.string.money_currency) { open = true }; DropdownMenu(open, { open = false }) { Currency.entries.forEach { x -> DropdownMenuItem({ Text("${x.symbol}  ${x.name}") }, { currency(x); open = false }) } } }
}) {
    val haptic = LocalHapticFeedback.current; val fill = LocalFill.current
    // A low window, such as a phone held sideways, gets lower keys, so that the form stays visible.
    val high = with(LocalDensity.current) { (LocalWindowInfo.current.containerSize.height.toDp() / 15).coerceIn(30.dp, 52.dp) }
    fun press(k: String) { haptic.performHapticFeedback(HapticFeedbackType.VirtualKey); if (k == "✓") done() else key(k) }
    @Composable fun Key(k: String, m: Modifier, tall: Boolean = false) = Pane({ press(k) }, m.padding(3.dp).height(if (tall) high * 2 + 6.dp else high), shape = MaterialTheme.shapes.medium,
        color = when (k) { "✓" -> fill.first; "+", "−", "×", "÷", "⌫" -> MaterialTheme.colorScheme.surfaceContainerHighest; else -> MaterialTheme.colorScheme.surfaceContainerHigh }) {
        Box(contentAlignment = Alignment.Center) { when (k) { "⌫" -> AppIcon(R.drawable.ic_backspace, stringResource(R.string.money_backspace)); "✓" -> Text(stringResource(R.string.done), color = if (LocalGlass.current != null) MaterialTheme.colorScheme.onSurface else fill.second, maxLines = 1, softWrap = false, autoSize = TextAutoSize.StepBased(9.sp, 14.sp, 0.5.sp), style = MaterialTheme.typography.titleSmall); else -> Text(k, style = MaterialTheme.typography.titleLarge) } }
    }
    Row(Modifier.fillMaxWidth().padding(8.dp, 0.dp, 8.dp, 8.dp)) {
        Column(Modifier.weight(4f)) { listOf(listOf("7", "8", "9", "÷"), listOf("4", "5", "6", "×"), listOf("1", "2", "3", "−"), listOf(if (c.digits == 0) "00" else ".", "0", if (c.digits == 0) "000" else "00", "+")).forEach { r -> Row(Modifier.fillMaxWidth()) { r.forEach { Key(it, Modifier.weight(1f)) } } } }
        Column(Modifier.weight(1f)) { Key("⌫", Modifier.fillMaxWidth(), true); Key("✓", Modifier.fillMaxWidth(), true) }
    }
}

@Composable
private fun Choices(names: Names, type: Int, now: String?, close: () -> Unit, setup: () -> Unit, pick: (String) -> Unit) = PadFrame(if (type == MoneyName.ACCOUNT) R.string.money_account else R.string.money_category, close, { BarButton(R.drawable.ic_edit, R.string.money_setup, onClick = setup) }) {
    // One that was removed is still offered to the entry that uses it.
    val l = names.choices(type) + listOfNotNull(names.get(now)?.takeIf { it.hidden && it.type == type })
    LazyVerticalGrid(GridCells.Fixed(4), Modifier.fillMaxWidth().heightIn(max = 300.dp).padding(8.dp, 0.dp, 8.dp, 8.dp)) { items(l, { it.id }) { n ->
        Column(Modifier.clip(MaterialTheme.shapes.medium).selectable(n.id == now, role = Role.RadioButton) { pick(n.id) }.then(if (n.id == now) Modifier.padding(0.dp) else Modifier).padding(4.dp, 8.dp), Arrangement.spacedBy(4.dp), Alignment.CenterHorizontally) {
            Emoji(n.icon); Text(names.of(n.id), color = if (n.id == now) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
        }
    } }
}

private suspend fun decode(c: AppContainer, name: String, px: Int): Bitmap? = withContext(Dispatchers.IO) { runCatching { ImageDecoder.decodeBitmap(ImageDecoder.createSource(c.files.file(name))) { d, i, _ -> d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE; val s = px.toFloat() / maxOf(i.size.width, i.size.height); if (s < 1f) d.setTargetSize((i.size.width * s).toInt().coerceAtLeast(1), (i.size.height * s).toInt().coerceAtLeast(1)) } }.getOrNull() }

@Composable
private fun Receipt(c: AppContainer, name: String, remove: () -> Unit) { var big by remember { mutableStateOf(false) }
    val small by produceState<Bitmap?>(null, name) { value = decode(c, name, 256) }; val label = stringResource(R.string.money_photo_receipt)
    Surface({ big = true }, Modifier.size(64.dp), shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.surfaceContainerHigh) { small?.let { Image(it.asImageBitmap(), label, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) } }
    if (big) Dialog({ big = false }, DialogProperties(usePlatformDefaultWidth = false)) { val b by produceState<Bitmap?>(null, name) { value = decode(c, name, 2000) }
        Surface(Modifier.fillMaxSize(), color = androidx.compose.ui.graphics.Color.Black) { Column {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) { BarButton(R.drawable.ic_close, R.string.close, tint = androidx.compose.ui.graphics.Color.White) { big = false }; BarButton(R.drawable.ic_trash, R.string.money_photo_remove, tint = androidx.compose.ui.graphics.Color.White) { big = false; remove() } }
            Box(Modifier.fillMaxWidth().weight(1f), Alignment.Center) { b?.let { Image(it.asImageBitmap(), label, Modifier.fillMaxSize().fillMaxHeight(), contentScale = ContentScale.Fit) } }
        } }
    }
}
