package com.imheng.screencoach

import android.content.Intent
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import java.io.File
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Drives the real app on a device: start, consent, look, rotate, ask, pause, stop. Only the AI is fake. */
@RunWith(AndroidJUnit4::class)
class WatchFlowTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext
    private val device = UiDevice.getInstance(instrumentation)
    private val server = MockWebServer()

    @Before fun setUp() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = MockResponse()
                .setHeader("content-type", "application/json")
                .setBody(
                    """{"id":"m","type":"message","role":"assistant","model":"claude-opus-5-6",
                    "content":[{"type":"text","text":"$TIP"}],"stop_reason":"end_turn","stop_sequence":null,
                    "usage":{"input_tokens":1000,"output_tokens":100}}""",
                )
        }
        server.start()
        WatchService.testBaseUrl = "http://127.0.0.1:${server.port}"
        device.executeShellCommand("appops set ${app.packageName} SYSTEM_ALERT_WINDOW allow")
        device.executeShellCommand("pm grant ${app.packageName} android.permission.POST_NOTIFICATIONS")
        Settings(app).apply {
            saveApiKey(Provider.CLAUDE, "sk-ant-test")
            model = CoachModel.OPUS
            goal = "testing"
            intervalSeconds = 0
        }
    }

    @After fun tearDown() {
        WatchService.stop(app)
        device.setOrientationNatural()
        device.unfreezeRotation()
        server.shutdown()
    }

    private fun shot(name: String) {
        val dir = File("/sdcard/Download/shots")
        device.executeShellCommand("mkdir -p $dir")
        device.executeShellCommand("screencap -p $dir/$name.png")
    }

    private fun find(id: String): UiObject2 {
        val found = device.wait(Until.findObject(By.res(app.packageName, id)), 10_000)
        if (found == null) shot("missing_$id")
        assertNotNull("missing $id", found)
        return found
    }

    private fun waitForText(text: String) =
        assertTrue("no text: $text", device.wait(Until.hasObject(By.textContains(text)), 15_000))

    /** Returns the picture size and prompt the app sent. */
    private fun sentLook(): Triple<Int, Int, String> {
        val request = server.takeRequest(15, TimeUnit.SECONDS)
        assertNotNull("nothing was sent to the AI", request)
        val content = JSONObject(request!!.body.readUtf8()).getJSONArray("messages").getJSONObject(0).getJSONArray("content")
        val bytes = Base64.decode(content.getJSONObject(0).getJSONObject("source").getString("data"), Base64.DEFAULT)
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        assertNotNull("not a valid picture", bitmap)
        return Triple(bitmap.width, bitmap.height, content.getJSONObject(1).getString("text"))
    }

    @Test fun apiKeyIsStoredEncrypted() {
        assertEquals("sk-ant-test", Settings(app).apiKey(Provider.CLAUDE))
        val raw = app.getSharedPreferences("settings", 0).getString("key_CLAUDE", null)!!
        assertTrue(!raw.contains("sk-ant"))
    }

    @Test fun watchLookRotateAskPauseStop() {
        app.startActivity(
            app.packageManager.getLaunchIntentForPackage(app.packageName)!!
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
        )
        find("goal")
        shot("1_main")
        while (!device.hasObject(By.res(app.packageName, "start"))) {
            device.swipe(device.displayWidth / 2, device.displayHeight * 3 / 4, device.displayWidth / 2, device.displayHeight / 4, 20)
        }
        shot("2_main_bottom")
        find("start").click()

        // Android's own screen-sharing question.
        val allow = Pattern.compile("(start now|start recording|start|share screen|next)", Pattern.CASE_INSENSITIVE)
        val button = device.wait(Until.findObject(By.pkg("com.android.systemui").clickable(true).text(allow)), 10_000)
        shot("3_consent")
        button?.click()
        find("bubble")

        // Look now, on the home screen, over another app.
        device.pressHome()
        find("bubble").click()
        find("look").click()
        val portrait = sentLook()
        assertTrue("expected a portrait picture: $portrait", portrait.second > portrait.first)
        assertTrue(portrait.third.contains("testing"))
        waitForText(TIP)
        shot("4_tip")

        // Rotate inside an app that supports it: the picture must follow.
        app.startActivity(
            Intent(android.provider.Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        device.setOrientationLeft()
        device.waitForIdle()
        Thread.sleep(2000)
        find("look").click()
        val landscape = sentLook()
        shot("5_landscape")
        assertTrue("expected a landscape picture: $landscape", landscape.first > landscape.second)
        device.setOrientationNatural()
        Thread.sleep(2000)

        // Ask a question.
        find("ask").click()
        find("question").text = "why did I lose?"
        shot("6_ask")
        find("send").click()
        assertTrue(sentLook().third.contains("why did I lose?"))
        waitForText(TIP)

        // Paused means nothing is sent.
        find("pause").click()
        find("look").click()
        assertEquals(null, server.takeRequest(3, TimeUnit.SECONDS))
        shot("7_paused")

        find("stop").click()
        assertTrue(device.wait(Until.gone(By.res(app.packageName, "bubble")), 10_000))
        assertEquals(false, WatchService.running.value)
    }

    private companion object {
        const val TIP = "Protect your king"
    }
}
