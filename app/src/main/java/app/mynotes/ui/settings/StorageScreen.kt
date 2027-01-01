package app.mynotes.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.mynotes.R
import app.mynotes.container
import app.mynotes.data.StorageUse
import app.mynotes.domain.FileKind
import app.mynotes.media.Speech
import app.mynotes.ui.common.Body
import app.mynotes.ui.common.ConfirmDialog
import app.mynotes.ui.common.Group
import app.mynotes.ui.common.LocalSnackbar
import app.mynotes.ui.common.ScrollPage
import app.mynotes.ui.common.SettingRow
import app.mynotes.ui.common.fileSize
import app.mynotes.ui.editor.KhmerModel
import app.mynotes.ui.home.kindNames
import app.mynotes.ui.theme.chartColor
import kotlinx.coroutines.launch
import app.mynotes.ui.theme.danger

/** What takes space, and the ways to get some back. */
@Composable
fun StorageScreen(back: () -> Unit, go: (String) -> Unit) = ScrollPage(stringResource(R.string.storage), back) {
    val c = LocalContext.current.container; val scope = rememberCoroutineScope(); val snackbar = LocalSnackbar.current; val res = LocalResources.current
    var use by remember { mutableStateOf<StorageUse?>(null) }; var round by remember { mutableIntStateOf(0) }; var confirm by remember { mutableStateOf(false) }
    val model by c.speech.khmer.collectAsStateWithLifecycle()
    LaunchedEffect(round, model is Speech.Model.Ready) { use = StorageUse.read(c) }
    val u = use ?: return@ScrollPage
    val parts = buildList {
        add(Triple(stringResource(R.string.storage_notes), u.notes, 0))
        kindNames.forEachIndexed { i, (k, n) -> u.files[k]?.let { add(Triple("${stringResource(n)} (${it.second})", it.first, i + 1)) } }
        if (u.model > 0) add(Triple(stringResource(R.string.khmer_model), u.model, 7))
        add(Triple(stringResource(R.string.storage_cache), u.cache, -1))
    }
    Text(stringResource(R.string.storage_of, fileSize(u.total)), style = MaterialTheme.typography.headlineSmall)
    Body(stringResource(R.string.storage_free_n, fileSize(u.free)))
    if (u.low) Text(stringResource(R.string.storage_low), Modifier.padding(top = 8.dp), MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
    @Composable fun tint(i: Int) = if (i < 0) MaterialTheme.colorScheme.outline else chartColor(i)
    Row(Modifier.fillMaxWidth().padding(vertical = 14.dp).height(14.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant), Arrangement.spacedBy(1.dp)) {
        parts.filter { it.second > u.total / 200 }.forEach { (_, b, i) -> Box(Modifier.weight(b.toFloat()).fillMaxHeight().background(tint(i))) }
    }
    Group {
        parts.forEach { (n, b, i) ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 11.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                Box(Modifier.size(12.dp).background(tint(i), CircleShape)); Text(n, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge); Text(fileSize(b), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
    Spacer(Modifier.height(16.dp))
    Group {
        SettingRow(stringResource(R.string.storage_large), R.drawable.ic_attach) { go("files?large=true") }
        SettingRow(stringResource(R.string.storage_trash), R.drawable.ic_trash, fileSize(u.trash)) { go("trash") }
        SettingRow(stringResource(R.string.storage_cache), R.drawable.ic_eraser, stringResource(R.string.storage_cache_body), trailing = {
            TextButton({ scope.launch { StorageUse.clearCache(c); round++; snackbar.showSnackbar(res.getString(R.string.cache_cleared)) } }, enabled = u.cache > 0) { Text(stringResource(R.string.clear)) }
        })
    }
    Spacer(Modifier.height(16.dp))
    Group {
        SettingRow(stringResource(R.string.khmer_model), R.drawable.ic_mic, stringResource(R.string.khmer_model_body))
        Column(Modifier.padding(16.dp, 0.dp, 16.dp, 12.dp)) { if (model is Speech.Model.Ready) TextButton({ confirm = true }) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.danger) } else KhmerModel(model) {} }
    }
    Body(stringResource(R.string.storage_never), Modifier.padding(vertical = 16.dp))
    if (confirm) ConfirmDialog(stringResource(R.string.khmer_model), stringResource(R.string.khmer_model_body), stringResource(R.string.delete), dismiss = { confirm = false }) { confirm = false; c.speech.deleteModel(); round++ }
}
