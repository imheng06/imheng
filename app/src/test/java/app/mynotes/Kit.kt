package app.mynotes

import androidx.test.core.app.ApplicationProvider
import app.mynotes.data.db.AppDatabase
import app.mynotes.domain.Block
import app.mynotes.domain.BlockType
import app.mynotes.domain.RichDoc
import app.mynotes.domain.Run
import app.mynotes.security.SecretBox
import kotlinx.coroutines.runBlocking
import org.robolectric.Shadows.shadowOf
import android.os.Looper

/** The Android Keystore does not exist on a computer. It is tested on a device instead. */
object FakeBox : SecretBox {
    override fun seal(s: String) = s.reversed()
    override fun open(s: String) = s.reversed()
}

class TestApp : MyNotesApp() {
    override val container by lazy { AppContainer(this, AppDatabase.open(this, "mynotes.db"), FakeBox) }
}

val app: MyNotesApp get() = ApplicationProvider.getApplicationContext()

fun text(vararg lines: String) = RichDoc(blocks = lines.map { Block(BlockType.PARAGRAPH, false, listOf(Run(it))) })

fun waitUntil(ms: Long = 10_000, what: String = "condition", f: () -> Boolean) {
    val end = System.currentTimeMillis() + ms
    while (!f()) { shadowOf(Looper.getMainLooper()).idle(); if (System.currentTimeMillis() > end) throw AssertionError("Timed out: $what"); Thread.sleep(5) }
}

fun test(f: suspend kotlinx.coroutines.CoroutineScope.() -> Unit) { runBlocking { f() } }
