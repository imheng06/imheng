package app.mynotes.ui

import android.view.WindowManager
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.mynotes.R
import app.mynotes.container
import app.mynotes.data.AppSettings
import app.mynotes.data.ThemeMode
import app.mynotes.security.Fingerprint
import app.mynotes.security.VaultState
import app.mynotes.ui.common.AppIcon
import app.mynotes.ui.common.LocalSnackbar
import app.mynotes.ui.common.activity
import app.mynotes.ui.theme.MyNotesTheme
import app.mynotes.ui.theme.water
import kotlinx.coroutines.launch

/** Theme, messages and the lock screen, shared by all activities. */
@Composable
fun AppFrame(content: @Composable () -> Unit) {
    val activity = LocalContext.current.activity()!!
    val c = activity.container
    val s by c.settings.settings.collectAsStateWithLifecycle(AppSettings())
    val locked by c.lock.locked.collectAsStateWithLifecycle()
    val vault by c.vault.state.collectAsStateWithLifecycle()
    val dark = when (s.theme) { ThemeMode.SYSTEM -> isSystemInDarkTheme(); ThemeMode.DARK -> true; ThemeMode.LIGHT -> false }
    // Keep protected content out of screenshots, screen recordings and the recent apps preview.
    val secret = s.appLock || vault == VaultState.UNLOCKED
    SideEffect {
        WindowCompat.getInsetsController(activity.window, activity.window.decorView).run { isAppearanceLightStatusBars = !dark; isAppearanceLightNavigationBars = !dark }
        if (secret) activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE) else activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }
    MyNotesTheme(s.theme, s.fontScale, s.phoneFont, s.black, s.accent, s.glass) {
        CompositionLocalProvider(LocalSnackbar provides remember { SnackbarHostState() }) {
            Surface(Modifier.fillMaxSize().water(), color = MaterialTheme.colorScheme.background) {
                when (locked) { null -> {}; true -> LockScreen(); false -> content() }
            }
        }
    }
}

@Composable
private fun LockScreen() {
    val activity = LocalContext.current.activity()!!
    val c = activity.container
    val scope = rememberCoroutineScope()
    val res = LocalResources.current
    suspend fun ask() {
        // If the user removed the phone's screen lock there is nothing left to check against.
        if (!activity.getSystemService(android.app.KeyguardManager::class.java).isDeviceSecure || Fingerprint.confirm(activity, res.getString(R.string.app_locked))) c.lock.unlocked()
    }
    LaunchedEffect(Unit) { ask() }
    Box(Modifier.fillMaxSize(), Alignment.Center) {
        Column(Modifier.padding(32.dp), Arrangement.spacedBy(20.dp), Alignment.CenterHorizontally) {
            AppIcon(R.drawable.ic_lock, null, tint = MaterialTheme.colorScheme.primary)
            Text(stringResource(R.string.app_locked), style = MaterialTheme.typography.titleLarge)
            Button({ scope.launch { ask() } }) { Text(stringResource(R.string.unlock)) }
        }
    }
}
