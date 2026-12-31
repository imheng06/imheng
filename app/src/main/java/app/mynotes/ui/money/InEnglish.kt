package app.mynotes.ui.money

import android.content.res.Configuration
import android.view.ContextThemeWrapper
import android.view.View
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.viewinterop.AndroidView
import app.mynotes.R
import java.util.Locale

/**
 * The pages for income and expenses are in English, whatever language the rest of the app has: words, dates, calendar and table.
 * They get a view of their own for it, because dialogs and menus take their language from the view they belong to.
 */
@Composable
fun InEnglish(content: @Composable () -> Unit) {
    if (LocalConfiguration.current.locales[0].language == "en") return content()
    val now by rememberUpdatedState(content); val density by rememberUpdatedState(LocalDensity.current)
    // What is typed has to be kept by the page, not by this view, which goes away while the camera is open.
    val kept = LocalSaveableStateRegistry.current
    AndroidView({ c ->
        val english = ContextThemeWrapper(c, R.style.Theme_MyNotes).apply { applyOverrideConfiguration(Configuration().apply { setLocale(Locale.US) }) }
        ComposeView(english).apply { id = View.generateViewId(); setContent { CompositionLocalProvider(LocalDensity provides density, LocalSaveableStateRegistry provides kept) { now() } } }
    }, Modifier.fillMaxSize())
}
