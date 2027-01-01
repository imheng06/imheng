package app.mynotes.quick

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.mynotes.R
import app.mynotes.container
import app.mynotes.ui.AppFrame
import app.mynotes.ui.common.AppIcon
import app.mynotes.ui.common.EmptyState
import app.mynotes.ui.common.FolderIcon
import app.mynotes.ui.common.Page
import app.mynotes.ui.common.Pane
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Asks which folder a [FolderWidget] shows. The lock of the app stands in front of it like everywhere else. */
class FolderWidgetActivity : ComponentActivity() {
    private val widget get() = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState); enableEdgeToEdge()
        // Without an answer the phone does not place the widget.
        setResult(Activity.RESULT_CANCELED, result())
        if (getSystemService(AppWidgetManager::class.java)?.getAppWidgetInfo(widget)?.provider != ComponentName(this, FolderWidget::class.java)) return finish()
        setContent { AppFrame {
            val tree by container.folders.tree.collectAsStateWithLifecycle(null)
            Page(stringResource(R.string.widget_folder_name), ::finish) { pad ->
                val l = tree?.flattened() ?: return@Page
                if (l.isEmpty()) EmptyState(R.drawable.ic_folder, stringResource(R.string.widget_no_folders), stringResource(R.string.no_folders_yet), Modifier.padding(pad).padding(top = 40.dp))
                else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, pad.calculateTopPadding() + 4.dp, 16.dp, pad.calculateBottomPadding() + 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(l, { it.first.id }) { (f, depth) ->
                        Pane({ choose(f.id) }, Modifier.fillMaxWidth().padding(start = (minOf(depth, 4) * 20).dp), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerLow, contentColor = MaterialTheme.colorScheme.onSurface) {
                            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 16.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                                FolderIcon(f); Text(f.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge); AppIcon(R.drawable.ic_chevron, null, tint = MaterialTheme.colorScheme.outline)
                            }
                        }
                    }
                }
            }
        } }
    }

    private fun result() = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widget)
    private fun choose(folder: String) { val c = container; c.scope.launch(Dispatchers.Main) { FolderWidget.choose(c, widget, folder); setResult(Activity.RESULT_OK, result()); finish() } }

    companion object { fun intent(c: Context, widget: Int): Intent = Intent(c, FolderWidgetActivity::class.java).setAction(AppWidgetManager.ACTION_APPWIDGET_CONFIGURE).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widget).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
}
