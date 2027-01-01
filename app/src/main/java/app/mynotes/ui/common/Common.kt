package app.mynotes.ui.common

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.mynotes.R
import app.mynotes.container
import app.mynotes.data.FolderTree
import app.mynotes.ui.theme.LocalDark
import app.mynotes.ui.theme.folderColor
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.runtime.CompositionLocalProvider
import app.mynotes.ui.theme.LocalGlass
import app.mynotes.ui.theme.LocalDrops
import app.mynotes.ui.theme.squeeze
import app.mynotes.ui.theme.danger
import app.mynotes.ui.theme.rememberBackdrop
import app.mynotes.ui.theme.backdrop

/** Shows short messages from any screen. */
val LocalSnackbar = compositionLocalOf { SnackbarHostState() }

fun Context.activity(): Activity? { var c: Context? = this; while (c is ContextWrapper) { if (c is Activity) return c; c = c.baseContext }; return null }

@Composable
fun AppIcon(@DrawableRes id: Int, label: String?, modifier: Modifier = Modifier, tint: Color = MaterialTheme.colorScheme.onSurface) =
    Icon(painterResource(id), label, modifier.size(24.dp), tint)

@Composable
fun BarButton(@DrawableRes id: Int, label: Int, enabled: Boolean = true, tint: Color = MaterialTheme.colorScheme.onSurface, onClick: () -> Unit) {
    val shade = if (enabled) tint else tint.copy(alpha = 0.35f)
    if (LocalGlass.current == null || !LocalDrops.current) IconButton(onClick, enabled = enabled) { AppIcon(id, stringResource(label), tint = shade) }
    else {
        val source = remember { MutableInteractionSource() }
        Box(Modifier.size(48.dp).squeeze(source, 0.86f).clickable(source, null, enabled, role = Role.Button, onClick = onClick), Alignment.Center) { Drop { AppIcon(id, stringResource(label), Modifier.size(22.dp), shade) } }
    }
}

/** Frame of all secondary screens. */
@Composable
fun Page(title: String, back: (() -> Unit)?, actions: @Composable () -> Unit = {}, fab: @Composable () -> Unit = {}, content: @Composable (PaddingValues) -> Unit) {
    val below = rememberBackdrop()
    Scaffold(
    topBar = {
        TopAppBar(
            title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleLarge) },
            navigationIcon = { if (back != null) BarButton(R.drawable.ic_back, R.string.back, onClick = back) },
            actions = { actions() },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background, scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer),
        )
    },
    floatingActionButton = { CompositionLocalProvider(LocalBelow provides below, content = fab) },
    snackbarHost = { SnackbarHost(LocalSnackbar.current) },
    contentWindowInsets = pageInsets(),
    containerColor = MaterialTheme.colorScheme.background,
    ) { p -> Box(Modifier.fillMaxSize().backdrop(below)) { content(p) } }
}

/** The free part of the screen: inside the system bars, and above the bar of the app where that floats. */
@Composable
fun pageInsets(): WindowInsets { val bar = LocalBarSpace.current; return if (bar == 0.dp) WindowInsets.safeDrawing else WindowInsets.safeDrawing.union(WindowInsets.navigationBars.add(WindowInsets(bottom = bar))) }

/** A scrolling page whose content stays readable on wide screens. */
@Composable
fun ScrollPage(title: String, back: (() -> Unit)?, actions: @Composable () -> Unit = {}, fab: @Composable () -> Unit = {}, content: @Composable ColumnScope.() -> Unit) = Page(title, back, actions, fab) { p ->
    // The space below the title bar scrolls, not the space behind it, so nothing focused can end up hidden there.
    val top = p.calculateTopPadding()
    Box(Modifier.fillMaxSize().padding(top = top).consumeWindowInsets(PaddingValues(top = top)).verticalScroll(rememberScrollState()).padding(bottom = p.calculateBottomPadding()), Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), content = content)
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier.padding(top = 20.dp, bottom = 8.dp).semantics { heading() }, MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleSmall)

@Composable
fun Body(text: String, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) =
    Text(text, modifier, color, style = MaterialTheme.typography.bodyMedium)

/** Rows that belong together, on one surface. */
@Composable
fun Group(content: @Composable ColumnScope.() -> Unit) = Pane(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) { Column(Modifier.fillMaxWidth().padding(vertical = 6.dp), content = content) }

@Composable
fun SettingRow(title: String, @DrawableRes icon: Int? = null, body: String? = null, danger: Boolean = false, enabled: Boolean = true, trailing: @Composable (() -> Unit)? = null, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) {
    val c = (if (danger) MaterialTheme.colorScheme.danger else MaterialTheme.colorScheme.onSurface).copy(alpha = if (enabled) 1f else 0.45f)
    Row(
        (if (onClick != null && enabled) modifier.clickable(role = Role.Button, onClick = onClick) else modifier).fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 10.dp),
        Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
    ) {
        if (icon != null) AppIcon(icon, null, tint = if (danger) c else MaterialTheme.colorScheme.primary.copy(alpha = c.alpha))
        Column(Modifier.weight(1f)) {
            Text(title, color = c, style = MaterialTheme.typography.bodyLarge)
            if (body != null) Body(body)
        }
        trailing?.invoke()
    }
}

@Composable
fun SwitchRow(title: String, checked: Boolean, @DrawableRes icon: Int? = null, body: String? = null, enabled: Boolean = true, onChange: (Boolean) -> Unit) =
    SettingRow(title, icon, body, enabled = enabled, modifier = Modifier.toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onChange), trailing = { Switch(checked, null, enabled = enabled) })

@Composable
fun <T> ChoiceDialog(title: String, options: List<Pair<T, String>>, selected: T, dismiss: () -> Unit, pick: (T) -> Unit) = AlertDialog(
    onDismissRequest = dismiss, title = { Text(title) }, confirmButton = { TextButton(dismiss) { Text(stringResource(R.string.cancel)) } },
    text = { Column(Modifier.verticalScroll(rememberScrollState())) { options.forEach { (v, l) -> RadioRow(l, v == selected) { pick(v); dismiss() } } } },
)

@Composable
fun RadioRow(label: String, selected: Boolean, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).selectable(selected, role = Role.RadioButton, onClick = onClick).heightIn(min = 48.dp).padding(vertical = 4.dp),
    Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
) { RadioButton(selected, null); Text(label, style = MaterialTheme.typography.bodyLarge) }

@Composable
fun ConfirmDialog(title: String, body: String, action: String, danger: Boolean = true, dismiss: () -> Unit, confirm: () -> Unit) = AlertDialog(
    onDismissRequest = dismiss, title = { Text(title) }, text = { Text(body) },
    confirmButton = { TextButton({ dismiss(); confirm() }, colors = ButtonDefaults.textButtonColors(contentColor = if (danger) MaterialTheme.colorScheme.danger else MaterialTheme.colorScheme.primary)) { Text(action) } },
    dismissButton = { TextButton(dismiss) { Text(stringResource(R.string.cancel)) } },
)

@Composable
fun PasswordField(value: String, label: String, error: String? = null, modifier: Modifier = Modifier, onChange: (String) -> Unit) {
    var show by remember { mutableStateOf(false) }
    OutlinedTextField(
        value, onChange, modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true, isError = error != null, supportingText = error?.let { { Text(it) } },
        visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
        trailingIcon = { IconButton({ show = !show }) { AppIcon(if (show) R.drawable.ic_eye_off else R.drawable.ic_eye, stringResource(R.string.password_show)) } },
    )
}

@Composable
fun FolderPicker(tree: FolderTree, title: String, selected: String?, exclude: Set<String> = emptySet(), dismiss: () -> Unit, create: (() -> Unit)? = null, pick: (String?) -> Unit) = AlertDialog(
    onDismissRequest = dismiss, title = { Text(title) },
    confirmButton = { TextButton(dismiss) { Text(stringResource(R.string.cancel)) } },
    dismissButton = create?.let { { TextButton(it) { Text(stringResource(R.string.new_folder)) } } },
    text = {
        LazyColumn(Modifier.heightIn(max = 420.dp)) {
            item { RadioRow(stringResource(R.string.no_folder), selected == null) { pick(null); dismiss() } }
            items(tree.flattened().filter { it.first.id !in exclude && it.first.rule == null }, { it.first.id }) { (f, depth) ->
                Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).selectable(f.id == selected, role = Role.RadioButton) { pick(f.id); dismiss() }.heightIn(min = 48.dp).padding(start = (minOf(depth, 5) * 18).dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    RadioButton(f.id == selected, null)
                    FolderIcon(f)
                    Text(f.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
    },
)

@Composable
fun EmptyState(@DrawableRes icon: Int, title: String, body: String? = null, modifier: Modifier = Modifier) = Column(modifier.fillMaxWidth().padding(32.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
    Box(Modifier.size(72.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape), Alignment.Center) { AppIcon(icon, null, Modifier.size(32.dp), MaterialTheme.colorScheme.onPrimaryContainer) }
    Text(title, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleMedium, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    if (body != null) Text(body, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
}

/** A picture or first PDF page, decoded at [px] pixels. */
@Composable
fun Thumbnail(id: String, px: Int, label: String?, modifier: Modifier = Modifier, scale: ContentScale = ContentScale.Crop, key: Any? = null) {
    val t = LocalContext.current.container.thumbnails
    val dark = LocalDark.current
    val b by produceState<Bitmap?>(t.cached(id, px, dark, key), id, px, dark, key) { value = t.load(id, px, dark, key) }
    Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = if (b == null) 1f else 0f))) { b?.let { Image(it.asImageBitmap(), label, Modifier.fillMaxSize(), contentScale = scale) } }
}

/** "14:05" today, otherwise a short date, in the app's language. */
@Composable
fun shortDate(at: Long): String {
    val locale = LocalResources.current.configuration.locales[0]
    return remember(at, locale) {
        val z = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault())
        if (DateUtils.isToday(at)) DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale).format(z)
        else DateTimeFormatter.ofPattern(android.text.format.DateFormat.getBestDateTimePattern(locale, if (z.year == java.time.Year.now().value) "dMMM" else "dMMMy"), locale).format(z)
    }
}

@Composable
fun longDate(at: Long): String {
    val locale = LocalResources.current.configuration.locales[0]
    return remember(at, locale) { DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withLocale(locale).format(Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault())) }
}

@Composable fun fileSize(b: Long): String = Formatter.formatShortFileSize(LocalContext.current, b)

/** Date and time for names of photos and recordings, short and without characters that file names cannot hold. */
fun stamp(context: Context, at: Long): String = java.text.SimpleDateFormat("yyyy-MM-dd HH.mm", java.util.Locale.ROOT).format(java.util.Date(at))

/** For a phone whose home screen does not let an app place its widgets. */
@Composable
fun WidgetHelp(dismiss: () -> Unit) = AlertDialog(dismiss, { TextButton(dismiss) { Text(stringResource(R.string.done)) } }, title = { Text(stringResource(R.string.add_widget)) }, text = { Text(stringResource(R.string.widget_how)) })
