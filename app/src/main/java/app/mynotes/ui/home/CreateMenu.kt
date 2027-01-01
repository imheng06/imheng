package app.mynotes.ui.home

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.mynotes.R
import app.mynotes.ui.common.AppIcon
import app.mynotes.ui.common.Sheet
import app.mynotes.ui.theme.LocalFill
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.remember
import app.mynotes.ui.theme.LocalGlass
import app.mynotes.ui.theme.glass
import app.mynotes.ui.theme.squeeze
import app.mynotes.ui.common.Drop
import app.mynotes.ui.common.LocalBelow
import app.mynotes.ui.common.Pane

/** The ways to begin a note. [start] is what the editor opens with; null is an empty page. */
private enum class Create(val start: String?, val icon: Int, val label: Int) {
    TEXT(null, R.drawable.ic_text, R.string.create_text), LIST("checklist", R.drawable.ic_check, R.string.checklist), DICTATE("dictate", R.drawable.ic_dictate, R.string.create_dictate), VOICE("audio", R.drawable.ic_mic, R.string.create_voice),
    PHOTO("camera", R.drawable.ic_camera, R.string.photo), PICTURE("picture", R.drawable.ic_textscan, R.string.create_picture), SCAN("scan", R.drawable.ic_scan, R.string.create_scan), DRAWING("drawing", R.drawable.ic_pen, R.string.drawing),
}

/** The pencil button. It shows the ways to begin a note; holding it starts an empty note at once. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CreateButton(new: (String?) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    val haptic = LocalHapticFeedback.current; val fill = LocalFill.current; val shape = MaterialTheme.shapes.large
    val begin = { haptic.performHapticFeedback(HapticFeedbackType.LongPress); new(null) }
    if (LocalGlass.current != null) {
        val source = remember { MutableInteractionSource() }; val round = RoundedCornerShape(percent = 36)
        Box(Modifier.squeeze(source, 0.88f).glass(round, 0.1f, true, below = LocalBelow.current).clip(round).combinedClickable(source, LocalIndication.current, role = Role.Button, onLongClickLabel = stringResource(R.string.create_text), onLongClick = begin) { open = true }.size(60.dp), Alignment.Center) { AppIcon(R.drawable.ic_edit, stringResource(R.string.new_note), Modifier.size(28.dp)) }
    } else Surface(shape = shape, color = fill.first, shadowElevation = 6.dp) {
        Box(Modifier.clip(shape).combinedClickable(role = Role.Button, onLongClickLabel = stringResource(R.string.create_text), onLongClick = begin) { open = true }.size(56.dp), Alignment.Center) { AppIcon(R.drawable.ic_edit, stringResource(R.string.new_note), tint = fill.second) }
    }
    if (open) Sheet({ open = false }, true) {
        Column(Modifier.padding(horizontal = 12.dp), Arrangement.spacedBy(14.dp)) {
            Text(stringResource(R.string.new_note), Modifier.padding(horizontal = 8.dp), style = MaterialTheme.typography.titleMedium)
            Create.entries.chunked(4).forEach { row -> Row(Modifier.fillMaxWidth()) { row.forEach { c ->
                Column(Modifier.weight(1f).clip(MaterialTheme.shapes.medium).clickable(role = Role.Button) { open = false; new(c.start) }.padding(4.dp, 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
                    if (LocalGlass.current != null) Drop(size = 56.dp) { AppIcon(c.icon, null) } else Box(Modifier.size(56.dp).background(MaterialTheme.colorScheme.surfaceContainerHigh, CircleShape), Alignment.Center) { AppIcon(c.icon, null) }
                    Text(stringResource(c.label), textAlign = TextAlign.Center, maxLines = 2, style = MaterialTheme.typography.labelMedium)
                }
            } } }
            // Not a note: it goes to the money book.
            Pane({ open = false; new("money") }, Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerHigh) { Row(Modifier.padding(16.dp, 14.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) { AppIcon(R.drawable.ic_money, null); Text(stringResource(R.string.money_add), style = MaterialTheme.typography.bodyLarge) } }
            Text(stringResource(R.string.create_tip), Modifier.fillMaxWidth().padding(8.dp, 2.dp), MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, style = MaterialTheme.typography.labelMedium)
        }
    }
}
