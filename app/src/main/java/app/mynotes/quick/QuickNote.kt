package app.mynotes.quick

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.service.quicksettings.TileService
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.mynotes.MainActivity
import app.mynotes.R
import app.mynotes.container
import app.mynotes.data.AppSettings
import app.mynotes.domain.Block
import app.mynotes.domain.BlockType
import app.mynotes.domain.RichDoc
import app.mynotes.domain.Run
import app.mynotes.ui.theme.MyNotesTheme
import kotlinx.coroutines.launch
import java.util.UUID
import app.mynotes.ui.common.Pane

/**
 * A small window over any app for one thought. It only ever adds a note and shows none, so it also works
 * while the app is locked. Leaving it saves what was typed; only Discard throws it away.
 */
class QuickNoteActivity : ComponentActivity() {
    internal var text by mutableStateOf("")
    internal var finished = false
    /** What is typed becomes a to-do instead of a note. */
    private val todo get() = intent.getBooleanExtra(TODO, false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        text = savedInstanceState?.getString("text").orEmpty()
        setContent {
            val s by container.settings.settings.collectAsStateWithLifecycle(AppSettings())
            MyNotesTheme(s.theme, s.fontScale, s.phoneFont, s.black, s.accent, s.glass) { QuickNote(todo, text, { text = it }, { finished = true; finish() }, { more() }) { save(); finish() } }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) { super.onSaveInstanceState(outState); outState.putString("text", text) }

    override fun onStop() { super.onStop(); if (!isChangingConfigurations) { save(); if (!isFinishing) finish() } }

    private fun save(): String? {
        if (finished || text.isBlank()) return null
        finished = true
        val id = UUID.randomUUID().toString(); val doc = document(text); val app = applicationContext
        val c = container; val t = text; val title = getString(R.string.todo)
        c.scope.launch { if (todo) { c.todos.add(t, title); TodoWidget().draw(c) } else c.notes.create("", doc, id = id) }
        Toast.makeText(app, R.string.quick_saved, Toast.LENGTH_SHORT).show()
        return id
    }

    /** Continues in the full editor. */
    private fun more() {
        val t = text; finished = true
        lifecycleScopeLaunch { val id = UUID.randomUUID().toString(); if (t.isNotBlank()) container.notes.create("", document(t), id = id); startActivity(Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_NOTE, id).putExtra(MainActivity.EXTRA_OPEN, if (t.isBlank()) "new" else null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); finish() }
    }
    private fun lifecycleScopeLaunch(f: suspend () -> Unit) { container.scope.launch(kotlinx.coroutines.Dispatchers.Main) { f() } }

    companion object {
        fun document(t: String) = RichDoc(blocks = t.trim().lines().map { Block(BlockType.PARAGRAPH, false, if (it.isEmpty()) emptyList() else listOf(Run(it))) }).normalized()
        private const val TODO = "todo"
        fun intent(c: Context, todo: Boolean = false): Intent = Intent(c, QuickNoteActivity::class.java).setAction(Intent.ACTION_VIEW).putExtra(TODO, todo).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
    }
}

@Composable
private fun QuickNote(todo: Boolean, text: String, change: (String) -> Unit, discard: () -> Unit, more: () -> Unit, save: () -> Unit) = Pane(Modifier.fillMaxWidth(), soft = 1f, shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainerLow) {
    val focus = remember { FocusRequester() }
    Column(Modifier.padding(20.dp, 18.dp, 20.dp, 14.dp), Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) { Text(stringResource(if (todo) R.string.add_todo else R.string.quick_note), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium); if (!todo) TextButton(more) { Text(stringResource(R.string.quick_more)) } }
        OutlinedTextField(text, change, Modifier.fillMaxWidth().heightIn(if (todo) 56.dp else 120.dp, 260.dp).focusRequester(focus), placeholder = { Text(stringResource(R.string.quick_hint)) }, keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences))
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp, Alignment.End)) { TextButton(discard) { Text(stringResource(R.string.quick_discard)) }; Button(save, enabled = text.isNotBlank()) { Text(stringResource(R.string.save)) } }
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
}

/** The button in the quick settings above the notifications. */
class QuickNoteTile : TileService() {
    @SuppressLint("StartActivityAndCollapseDeprecated")
    override fun onClick() {
        val open = { val i = QuickNoteActivity.intent(this); if (android.os.Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_IMMUTABLE)) else @Suppress("DEPRECATION") startActivityAndCollapse(i) }
        if (isLocked) unlockAndRun { open() } else open()
    }
}
