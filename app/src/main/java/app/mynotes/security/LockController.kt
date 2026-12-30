package app.mynotes.security

import android.os.SystemClock
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import app.mynotes.data.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** Decides when the app and the private notes lock again after the user leaves. */
class LockController(private val settings: SettingsStore, private val vault: Vault, private val scope: CoroutineScope) : DefaultLifecycleObserver {
    /** Null until the settings are read, so that no note can flash up before the lock screen. */
    private val _locked = MutableStateFlow<Boolean?>(null)
    val locked: StateFlow<Boolean?> = _locked

    private var leftAt = 0L
    private var limit = 30_000L
    private var appLock = false
    private var timer: Job? = null
    @Volatile private var waitingForResult = false

    fun attach() {
        ProcessLifecycleOwner.get().lifecycle.addObserver(this)
        scope.launch {
            settings.settings.collect {
                limit = it.lockAfterMs; appLock = it.appLock
                if (_locked.value == null) _locked.value = it.appLock
            }
        }
    }

    /** The app itself opens a file or photo picker; allow more time than for really leaving. */
    fun expectResult() { waitingForResult = true }

    fun unlocked() { _locked.value = false }

    private fun allowed() = if (waitingForResult) maxOf(limit, 5 * 60_000L) else limit

    override fun onStop(owner: LifecycleOwner) {
        leftAt = SystemClock.elapsedRealtime()
        timer?.cancel()
        // Also lock while still in the background, so that the key does not stay in memory.
        timer = scope.launch { delay(allowed()); lockAll() }
    }

    override fun onStart(owner: LifecycleOwner) {
        timer?.cancel()
        // The process may have been frozen, in which case the timer never ran.
        if (leftAt != 0L && SystemClock.elapsedRealtime() - leftAt >= allowed()) lockAll()
        waitingForResult = false
    }

    private fun lockAll() {
        vault.lock()
        if (appLock) _locked.value = true
    }
}
