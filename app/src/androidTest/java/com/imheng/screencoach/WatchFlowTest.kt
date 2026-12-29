package com.imheng.screencoach

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Uses the real app on a phone the way a person does. Only Claude is fake: it knows one key and gives one answer. */
@RunWith(AndroidJUnit4::class)
class WatchFlowTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext
    private val device = UiDevice.getInstance(instrumentation)
    private val server = MockWebServer()

    /** Slow machines can pass -e slow 10 to make every wait ten times longer. */
    private val slow = InstrumentationRegistry.getArguments().getString("slow")?.toLong() ?: 1L

    @Before fun setUp() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val known = request.getHeader("Authorization") == "Bearer $KEY"
                return MockResponse().setHeader("content-type", "application/json").setResponseCode(if (known) 200 else 401)
                    .setBody(
                        if (known) {
                            """{"id":"m","type":"message","role":"assistant","model":"claude-opus-5-6",
                            "content":[{"type":"text","text":"$TIP"}],"stop_reason":"end_turn","stop_sequence":null,
                            "usage":{"input_tokens":1000,"output_tokens":100}}"""
                        } else {
                            """{"type":"error","error":{"type":"authentication_error","message":"invalid x-api-key"}}"""
                        },
                    )
            }
        }
        server.start()
        Coach.testBaseUrl = "http://127.0.0.1:${server.port}"
        device.executeShellCommand("appops set ${app.packageName} SYSTEM_ALERT_WINDOW allow")
        device.executeShellCommand("pm grant ${app.packageName} android.permission.POST_NOTIFICATIONS")
        app.getSharedPreferences("settings", 0).edit().clear().commit()
    }

    @After fun tearDown() {
        WatchService.stop(app)
        device.setOrientationNatural()
        device.unfreezeRotation()
        server.shutdown()
    }

    private fun shot(name: String) {
        device.executeShellCommand("mkdir -p $SHOTS")
        device.executeShellCommand("screencap -p $SHOTS/$name.png")
    }

    /** Polls with a fresh view of the screen: UiAutomator can keep an outdated copy of floating windows. */
    private fun waitFor(what: String, seconds: Int, selector: BySelector): UiObject2 {
        val end = System.currentTimeMillis() + seconds * 1000 * slow
        while (System.currentTimeMillis() < end) {
            instrumentation.uiAutomation.serviceInfo = instrumentation.uiAutomation.serviceInfo
            device.findObject(selector)?.let { return it }
            Thread.sleep(250)
        }
        shot("missing_$what")
        throw AssertionError("not on screen: $what")
    }

    private fun find(id: String) = waitFor(id, 10, By.res(app.packageName, id))

    private fun waitForText(text: String) = waitFor("text", 15, By.textContains(text))

    /** The message under the key field, which UiAutomator cannot see. */
    private fun waitForKeyError(text: String) {
        val end = System.currentTimeMillis() + 15_000 * slow
        var shown = ""
        while (!shown.contains(text) && System.currentTimeMillis() < end) {
            Thread.sleep(250)
            instrumentation.runOnMainSync {
                val activity = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).firstOrNull()
                val id = app.resources.getIdentifier("textinput_error", "id", app.packageName)
                shown = activity?.findViewById<TextView>(id)?.text?.toString().orEmpty()
            }
        }
        assertTrue("shown: $shown", shown.contains(text))
    }

    private class Look(val model: String, val picture: Bitmap, val prompt: String)

    private fun nextLook(seconds: Int = 15): Look {
        val request = server.takeRequest(seconds * slow, TimeUnit.SECONDS)
        assertNotNull("nothing was sent to Claude", request)
        val body = JSONObject(request!!.body.readUtf8())
        val content = body.getJSONArray("messages").getJSONObject(0).getJSONArray("content")
        val bytes = Base64.decode(content.getJSONObject(0).getJSONObject("source").getString("data"), Base64.DEFAULT)
        val picture = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        assertNotNull("not a valid picture", picture)
        return Look(body.getString("model"), picture, content.getJSONObject(1).getString("text"))
    }

    private fun openApp() = app.startActivity(
        Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
    )

    private fun start() {
        find("start").click()
        // Android's own screen-sharing question. It does not come back once it was answered on some versions.
        val allow = Pattern.compile("(start now|start recording|start|share screen|next)", Pattern.CASE_INSENSITIVE)
        val button = device.wait(Until.findObject(By.pkg("com.android.systemui").clickable(true).text(allow)), 10_000 * slow)
        shot("consent")
        button?.click()
        find("eye")
    }

    private fun turnPhone(landscape: Boolean) {
        repeat(5) {
            if (landscape) device.setOrientationLeft() else device.setOrientationNatural()
            Thread.sleep(2000 * slow)
            if ((device.displayWidth > device.displayHeight) == landscape) return
        }
        throw AssertionError("the phone did not turn")
    }

    /** ON while Android copies the screen for the app, OFF otherwise. */
    private fun isCopyingScreen(): Boolean {
        val line = device.executeShellCommand("dumpsys display").lines()
            .first { it.contains("DisplayDeviceInfo{\"ScreenCoach\"") }
        return Regex("state (\\w+)").find(line)!!.groupValues[1] != "OFF"
    }

    @Test fun connectThenPlay() {
        openApp()
        find("key").text = "sk-ant-wrong-1234567890"
        find("connect").click()
        waitForKeyError("did not accept")
        shot("1_wrong_key")
        find("key").text = KEY
        find("connect").click()
        find("start")
        shot("2_connected")
        assertTrue(!app.getSharedPreferences("settings", 0).all.toString().contains(KEY))
        repeat(2) { assertNotNull(server.takeRequest(1, TimeUnit.SECONDS)) }

        find("goal").text = "testing"
        find("automatic").click()
        start()

        // The app moved out of the way by itself. One tap on the eye is one look.
        assertTrue("still in the way", device.wait(Until.gone(By.res(app.packageName, "start")), 10_000 * slow))
        find("eye").click()
        val portrait = nextLook()
        assertEquals(CoachModel.BEST.id, portrait.model)
        assertTrue("expected a portrait picture", portrait.picture.height > portrait.picture.width)
        assertTrue(portrait.prompt.contains("testing"))
        waitForText(TIP)
        shot("3_tip")
        assertTrue("the screen must not be copied between looks", !isCopyingScreen())

        // Turn the phone, as for a game: the picture must follow.
        openApp()
        find("goal")
        turnPhone(landscape = true)
        find("eye").click()
        val landscape = nextLook()
        shot("4_landscape")
        assertTrue("expected a landscape picture", landscape.picture.width > landscape.picture.height)
        turnPhone(landscape = false)

        if (device.findObject(By.res(app.packageName, "ask")) == null) {
            find("eye").click()
            nextLook()
        }
        find("ask").click()
        find("question").text = "why did I lose?"
        shot("5_ask")
        find("send").click()
        assertTrue(nextLook().prompt.contains("why did I lose?"))
        waitForText(TIP)

        // Paused means nothing is sent.
        find("pause").click()
        find("eye").click()
        assertNull(server.takeRequest(3, TimeUnit.SECONDS))
        waitForText("Paused")
        shot("6_paused")

        find("stop").click()
        assertTrue(device.wait(Until.gone(By.res(app.packageName, "eye")), 10_000 * slow))
        assertEquals(false, WatchService.running.value)
    }

    @Test fun watchesByItself() {
        Settings(app).apiKey = KEY
        openApp()
        start()
        val look = nextLook(seconds = 60)
        assertEquals(CoachModel.SMALL.id, look.model)
        assertTrue(look.prompt.contains("automatic look"))
        waitForText(TIP)
        shot("7_automatic")
    }

    private companion object {
        const val TIP = "Protect your king"
        const val KEY = "sk-ant-test-1234567890"
        const val SHOTS = "/sdcard/Download/shots"
    }
}
