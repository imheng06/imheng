package app.mynotes

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.mynotes.ai.LinkState
import app.mynotes.domain.Markdown
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.TimeUnit

/** The app's own connection code against a real relay. Needs one: see docs/CLAUDE-INTEGRATION.md. */
@RunWith(AndroidJUnit4::class)
class RelayTest {
    private val c = app.container
    private val url = System.getProperty("relay.url")
    private fun client(code: String, vararg more: String): String {
        val p = ProcessBuilder(listOf("node", "test/connect.mjs", url!!, code) + more).directory(File("../relay")).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText(); p.waitFor(5, TimeUnit.MINUTES); println(out.lines().joinToString("\n") { "SHOT $it" }); return out
    }

    @Test fun fromCodeToRevoke() = test {
        assumeTrue(url != null)
        val s = c.folders.create("Study"); c.notes.create("Marketing lecture", Markdown.parse("- STP means segmentation, targeting, positioning\n- Exam on Friday"), s.id)
        c.settings.setRelay(url!!, System.getProperty("relay.key")!!); c.settings.setAiWrite(true); c.settings.setAi(true)
        val job = c.relay.launchIn(c.scope)
        withTimeout(20_000) { c.relay.state.first { it == LinkState.ONLINE } }
        assertTrue(client("00000000").contains("not accepted"))
        val code = c.relay.startPairing().code
        val claude = System.getProperty("relay.claude") != null
        val out = withContext(Dispatchers.IO) { if (claude) client(code, "--claude") else client(code) }
        assertTrue(out, out.contains("TOOLS 12") && out.contains("OK search_notes") && !out.contains("REFUSED"))
        val n = c.notes.active.first(); assertTrue(n.any { it.title == "From the connection test" && it.checkTotal == 1 })
        if (claude) assertTrue(n.any { it.title == "Summary by Claude" && it.folderId == s.id && it.checkTotal == 2 })
        assertNull("a code works once", c.relay.pairing.value)
        c.settings.setAi(false); withTimeout(10_000) { c.relay.state.first { it == LinkState.OFF } }
        job.cancelAndJoin()
    }
}
