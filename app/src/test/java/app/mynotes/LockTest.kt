package app.mynotes

import androidx.lifecycle.LifecycleOwner
import app.mynotes.security.LockController
import app.mynotes.security.VaultState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(application = TestApp::class)
class LockTest {
    @Test fun leavingLocksTheAppAndThePrivateNotes() = test {
        val c = app.container; val scope = CoroutineScope(Dispatchers.Default)
        val owner = object : LifecycleOwner { override val lifecycle get() = throw UnsupportedOperationException() }
        c.settings.setAppLock(true); c.settings.setLockAfter(30_000)
        val l = LockController(c.settings, c.vault, scope); assertNull("nothing is shown before the setting is known", l.locked.value)
        l.attach(); waitUntil { l.locked.value == true }
        c.vault.load(); c.vault.create("correct horse"); l.unlocked()
        fun away(s: Long) { l.onStop(owner); ShadowSystemClock.advanceBy(Duration.ofSeconds(s)); l.onStart(owner) }
        away(10); assertEquals(false, l.locked.value); assertEquals(VaultState.UNLOCKED, c.vault.state.value)
        // Choosing a photo in another app may take longer, but only that one time.
        l.expectResult(); away(120); assertEquals(false, l.locked.value)
        away(31); assertEquals(true, l.locked.value); assertEquals(VaultState.LOCKED, c.vault.state.value)
        scope.cancel()
    }
}
