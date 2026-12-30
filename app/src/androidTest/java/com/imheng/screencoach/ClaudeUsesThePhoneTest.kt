package com.imheng.screencoach

import android.app.UiAutomation
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Claude's eyes and hands. [PracticeActivity] is the app that Claude uses for the user. */
@RunWith(AndroidJUnit4::class)
class ClaudeUsesThePhoneTest : LinkedPhoneTest() {
    @After fun switchHandsOff() {
        device.executeShellCommand("settings delete secure enabled_accessibility_services")
    }

    @Test fun claudeSeesTheScreen() {
        device.pressHome()
        val now = ask("look_at_screen", "seconds_back" to 0)
        assertEquals(1, now.pictures().size)
        assertTrue("not in detail", maxOf(now.pictures()[0].width, now.pictures()[0].height) >= 1000)

        // Paused means that Claude sees nothing.
        instrumentation.runOnMainSync { EyeService.current!!.onPauseClicked() }
        assertTrue(ask("look_at_screen").getString("error").contains("paused"))
        instrumentation.runOnMainSync { EyeService.current!!.onPauseClicked() }
        assertEquals(1, ask("look_at_screen").pictures().size)

        // Input that the phone does not expect is answered too.
        assertTrue(ask("dance").getString("error").contains("does not know dance"))

        // The relay goes away for a moment: the phone comes back by itself.
        socket.close(1001, "restart")
        socket = nextConnection()
        waitUntil("not shown as connected") { EyeService.state.value.linked }
        assertEquals(1, ask("look_at_screen").pictures().size)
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
        assertTrue(screen, screen.contains("[button] Next page", ignoreCase = true) && screen.contains("[password field]"))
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
        waitUntil("the home button does nothing") { !device.hasObject(By.text("Sent: Hello from Claude")) }

        // The emergency stop is there while Claude controls the phone, even with the eye hidden.
        instrumentation.runOnMainSync { EyeService.current!!.showOrHideEye() }
        ask("press", "button" to "home").text()
        find("control_stop").click()
        waitUntil("the emergency stop does nothing") { !EyeService.state.value.running }
    }

    private companion object {
        init {
            // Otherwise Android switches Claude's hands off while a test is looking at the screen.
            androidx.test.uiautomator.Configurator.getInstance().uiAutomationFlags =
                UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES
        }
    }
}
