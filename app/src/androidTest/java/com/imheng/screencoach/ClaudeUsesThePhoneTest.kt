package com.imheng.screencoach

import android.app.UiAutomation
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** A fake relay asks for what Claude would ask for. [PracticeActivity] is the app that Claude uses for the user. */
@RunWith(AndroidJUnit4::class)
class ClaudeUsesThePhoneTest : PhoneTest() {
    private val relay = MockWebServer()
    private val answers = LinkedBlockingQueue<JSONObject>()
    private val connections = LinkedBlockingQueue<WebSocket>()
    private lateinit var socket: WebSocket
    private var lastId = 0L

    @Before fun connectToTheRelay() {
        repeat(3) {
            relay.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) = connections.put(webSocket)
                override fun onMessage(webSocket: WebSocket, text: String) = answers.put(JSONObject(text))
            }))
        }
        relay.start()
        Relay.address = "127.0.0.1:${relay.port}"
        Settings(app).connected = true
        openApp()
        start()
        socket = requireNotNull(connections.poll(20 * slow, TimeUnit.SECONDS)) { "the phone did not connect" }
        assertEquals("/phone/${Settings(app).key}", relay.takeRequest().path)
        waitUntil("not shown as connected") { EyeService.state.value.linked }
    }

    @After fun stopTheRelay() {
        stop()
        device.executeShellCommand("settings delete secure enabled_accessibility_services")
        relay.shutdown()
    }

    @Test fun claudeSeesTheScreenAndTheLastSeconds() {
        device.pressHome()
        val now = ask("look_at_screen", "seconds_back" to 0)
        assertEquals(1, now.pictures().size)
        assertTrue("not in detail", maxOf(now.pictures()[0].width, now.pictures()[0].height) >= 1000)

        // Something happens, then the user asks what it was.
        openApp()
        Thread.sleep(9_000)
        val before = ask("look_at_screen", "seconds_back" to 10)
        assertTrue("only ${before.pictures().size} pictures", before.pictures().size in 2..Recent.MOST)
        assertTrue(before.text(), before.text().contains("seconds ago, oldest first"))
        assertTrue("too big for Claude: ${before.toString().length}", before.toString().length < 150_000)

        // Paused means that Claude sees nothing, also nothing from before.
        instrumentation.runOnMainSync { EyeService.current!!.onPauseClicked() }
        assertTrue(ask("look_at_screen", "seconds_back" to 10).getString("error").contains("paused"))
        instrumentation.runOnMainSync { EyeService.current!!.onPauseClicked() }
        assertEquals("kept pictures from before the pause", 1, ask("look_at_screen", "seconds_back" to 12).pictures().size)

        // The relay goes away for a moment: the phone comes back by itself.
        socket.close(1001, "restart")
        assertNotNull("it does not connect again", connections.poll(30 * slow, TimeUnit.SECONDS))
        stop()
    }

    @Test fun claudeUsesAnAppWithinTheRules() {
        assertTrue("control must be off at first", ask("open_app", "name" to "Practice").getString("error").contains("off"))
        Settings(app).control = true
        assertTrue(ask("press", "button" to "home").getString("error").contains("accessibility switch"))
        device.executeShellCommand("settings put secure enabled_accessibility_services ${app.packageName}/${Hands::class.java.name}")
        device.executeShellCommand("settings put secure accessibility_enabled 1")
        waitUntil("the hands are not switched on") { Hands.current != null }

        assertTrue(ask("open_app", "name" to "practice").text().contains("Practice"))
        find("control_stop")
        shot("claude_1_control")
        val screen = ask("read_screen").text()
        assertTrue(screen, screen.contains("[button] Next page") && screen.contains("[password field]"))
        assertTrue("it reads passwords", !screen.contains("hunter2"))

        val field = screen.lines().first { it.contains("[field] Your message") }.substringBefore(" ").toInt()
        ask("type_text", "text" to "Hello from Claude", "number" to field).text()
        waitForText("Hello from Claude")
        ask("tap", "text" to "next page").text()
        waitForText("Next page was tapped")

        // Sending needs the user, on the phone itself.
        ask("tap", "text" to "Send") { find("refuse").also { shot("claude_2_question") }.click() }
            .let { assertTrue(it.toString(), it.getString("error").contains("did not allow")) }
        assertTrue("it was sent without permission", !device.hasObject(By.textStartsWith("Sent:")))
        ask("tap", "text" to "Send") { find("allow").click() }.text()
        waitForText("Sent: Hello from Claude")

        ask("scroll", "direction" to "down").text()
        waitUntil("it does not scroll") { !device.hasObject(By.text("Line 1")) }
        ask("press", "button" to "home").text()
        waitUntil("the home button does nothing") { !device.hasObject(By.text("Next page")) }

        // The emergency stop is there while Claude controls the phone, even with the eye hidden.
        instrumentation.runOnMainSync { EyeService.current!!.showOrHideEye() }
        ask("press", "button" to "home").text()
        find("control_stop").click()
        waitUntil("the emergency stop does nothing") { !EyeService.state.value.running }
    }

    private fun ask(tool: String, vararg args: Pair<String, Any>, meanwhile: () -> Unit = {}): JSONObject {
        val question = JSONObject().put("id", ++lastId).put("tool", tool).put("args", JSONObject(args.toMap()))
        assertTrue(socket.send(question.toString()))
        meanwhile()
        val answer = answers.poll(25 * slow, TimeUnit.SECONDS)
        assertNotNull("no answer to $tool", answer)
        assertEquals(lastId, answer!!.getLong("id"))
        return answer
    }

    private fun JSONObject.text(): String = if (has("text")) getString("text") else throw AssertionError("refused: ${optString("error")}")

    private fun JSONObject.pictures() = getJSONArray("images").let { all ->
        List(all.length()) {
            val jpeg = Base64.decode(all.getJSONObject(it).getString("data"), Base64.DEFAULT)
            requireNotNull(BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)) { "not a picture" }
        }
    }

    private companion object {
        init {
            // Otherwise Android switches Claude's hands off while a test is looking at the screen.
            androidx.test.uiautomator.Configurator.getInstance().uiAutomationFlags =
                UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES
        }
    }
}
