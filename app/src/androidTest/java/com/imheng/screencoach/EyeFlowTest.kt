package com.imheng.screencoach

import android.app.ActivityManager
import android.app.NotificationManager
import android.content.pm.PackageManager
import android.graphics.Rect
import android.os.Debug
import android.os.Process
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import java.util.regex.Pattern
import kotlin.math.abs
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** The eye, its controls and the handover of a picture to the Claude app. */
@RunWith(AndroidJUnit4::class)
class EyeFlowTest : PhoneTest() {
    @Test fun tapTheEyeAndClaudeOpens() {
        ClaudeApp.packageName = "not.installed"
        openApp()
        find("start").also { shot("1_open") }.click()
        waitForText("Install the Claude app first").also { shot("2_no_claude_app") }
        device.pressBack()

        ClaudeApp.packageName = instrumentation.context.packageName
        find("goal").text = "testing"
        start()
        find("eye")
        shot("3_ready")

        // One tap: the Claude app opens with the picture and the question. Also after the own screen was cleared away.
        app.getSystemService(ActivityManager::class.java).appTasks.forEach { it.finishAndRemoveTask() }
        Thread.sleep(1000 * slow)
        assertTrue("the screen must not be copied before a tap", !isCopyingScreen())
        find("eye").click()
        val portrait = arrivedInClaudeApp("portrait")
        shot("4_claude_app")
        assertTrue(portrait.question, portrait.question.startsWith("I am doing: testing"))
        assertTrue("the eye is in the picture", !portrait.showsEye)
        assertTrue("the screen must not be copied after the picture", !isCopyingScreen())

        // The next one, with the phone turned as for a game.
        turnPhone(landscape = true)
        find("eye").click()
        assertTrue("the eye is in the picture", !arrivedInClaudeApp("landscape").showsEye)
        shot("5_landscape")
        turnPhone(landscape = false)

        // A phone that silently blocks opening other apps: the notification at the top does it instead.
        device.pressHome()
        instrumentation.runOnMainSync { EyeService.current!!.openActivity = {} }
        find("eye").click()
        waitForText("did not let me open Claude")
        shot("6_blocked")
        assertTrue("no notification to tap", hasNotification(EyeService.SEND_ID))
        // After a moment Android bundles notifications that have no group. A tap on the bundle would open the wrong app.
        Thread.sleep(3_000)
        val bundle = "${app.packageName}|g:ranker_group"
        assertTrue("bundled", !device.executeShellCommand("dumpsys notification").contains(bundle))
        device.openNotification()
        waitForText("Tap to open Claude with the picture").click()
        arrivedInClaudeApp("portrait")
        assertTrue("the notification must go away", !hasNotification(EyeService.SEND_ID, seconds = 1))

        // Stop ends everything.
        openApp()
        find("start").click()
        waitUntil("Stop in the app does nothing") { !EyeService.state.value.running }
        waitUntil("the eye is still there") { !isOnScreen("eye") }
        assertTrue("the notification is still there", !hasNotification(EyeService.RUNNING_ID, seconds = 1))
        assertTrue("screen sharing goes on", !device.executeShellCommand("dumpsys display").contains("\"ScreenCoach\""))
    }

    @Test fun useTheNotificationInsteadOfTheEye() {
        device.executeShellCommand("appops set ${app.packageName} SYSTEM_ALERT_WINDOW ignore")
        openApp()
        find("start").click()
        waitForText("Show the green eye")
        shot("skip_1_question")
        waitForText("Skip").let { device.findObject(By.res("android", "button2")) }.click()
        answerSharingQuestion()

        tapInNotification("Ask Claude")
        arrivedInClaudeApp("portrait")
        shot("skip_3_claude_app")
        tapInNotification("Stop")
        waitUntil("Stop in the notification does nothing") { !EyeService.state.value.running }

        // Android ends the sharing, as when the phone is locked: the user is told, with one tap to start again.
        openApp()
        find("start").click()
        waitForText("Skip").let { device.findObject(By.res("android", "button2")) }.click()
        answerSharingQuestion()
        instrumentation.runOnMainSync { EyeService.current!!.grabber!!.projection.stop() }
        assertTrue("nobody told the user", hasNotification(EyeService.STOPPED_ID))
        waitUntil("it goes on without screen sharing") { !EyeService.state.value.running }
    }

    @Test fun controlTheEye() {
        openApp()
        start()
        device.pressHome()

        // Hold the eye for its controls: bigger, smaller, and dragged to the right edge, where it stays when turned.
        val normal = find("eye").visibleBounds.width()
        repeat(2) { control("bigger") }
        waitUntil("it does not grow") { find("eye").visibleBounds.width() > normal * 5 / 4 }
        shot("eye_1_bigger")
        repeat(8) { control("smaller") }
        waitUntil("it does not shrink") { find("eye").visibleBounds.width() < normal * 3 / 4 }
        find("eye").visibleBounds.let {
            device.swipe(it.centerX(), it.centerY(), device.displayWidth - 1, device.displayHeight * 2 / 3, 20)
        }
        waitUntil("it does not move") { find("eye").visibleBounds.right > device.displayWidth * 9 / 10 }
        openControls()
        shot("eye_2_moved")
        val place = find("eye").visibleBounds
        // Many home screens do not turn, but apps and games do.
        openApp()
        find("goal")
        turnPhone(landscape = true)
        waitUntil("it left its edge") { find("eye").visibleBounds.right > device.displayWidth * 9 / 10 }
        openControls()
        shot("eye_3_turned")
        turnPhone(landscape = false)

        // Hidden: only the eye is gone. The notification still asks Claude, and brings the eye back to its place.
        control("hide")
        waitUntil("the eye is still there") { !isOnScreen("eye") }
        assertEquals(EyeState(running = true), EyeService.state.value)
        device.openNotification()
        waitForText("Tap here to ask Claude about your screen").click()
        arrivedInClaudeApp("portrait")
        device.pressHome()
        tapInNotification("Show the eye")
        assertEquals("it came back elsewhere", place, find("eye").visibleBounds)

        // Paused: no picture, whatever the user taps. The card next to the eye resumes and stops.
        tapInNotification("Pause")
        waitUntil("it does not pause") { EyeService.state.value.paused }
        find("eye").click()
        waitForText("I take no pictures")
        shot("eye_4_paused")
        Thread.sleep(3_000 * slow)
        assertTrue("a picture was taken while paused", !device.hasObject(By.textStartsWith("Fake Claude")))
        control("pause")
        waitUntil("it does not resume") { !EyeService.state.value.paused }
        find("eye").click()
        arrivedInClaudeApp("portrait")
        control("stop")
        waitUntil("Stop next to the eye does nothing") { !EyeService.state.value.running }
        waitUntil("the eye is still there") { !isOnScreen("eye") }
    }

    @Test fun costsNothingAndStaysLight() {
        val permissions = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_PERMISSIONS)
            .requestedPermissions!!.toList()
        assertTrue("it could use paid services: $permissions", permissions.none { it.endsWith(".INTERNET") })

        openApp()
        start()
        find("eye")
        waitUntil("the message does not close") { !isOnScreen("card") }

        // Waiting for a tap takes no work.
        val cpuBefore = Process.getElapsedCpuTime()
        Thread.sleep(20_000)
        val idle = Process.getElapsedCpuTime() - cpuBefore
        assertTrue("the screen must not be copied while waiting", !isCopyingScreen())

        // Many pictures leave nothing behind.
        lateinit var grabber: ScreenGrabber
        instrumentation.runOnMainSync { grabber = EyeService.current!!.grabber!! }
        val (width, height) = device.displayWidth to device.displayHeight
        fun take(pictures: Int) = repeat(pictures) { runBlocking { grabber.grab(width, height) }!!.recycle() }
        take(10)
        Thread.sleep(3_000)
        val memoryBefore = Debug.getPss()
        val started = System.nanoTime()
        take(50)
        val perPicture = (System.nanoTime() - started) / 50_000_000
        Thread.sleep(3_000)
        val memoryAfter = Debug.getPss()
        Log.i(
            "Evidence",
            "waiting 20 s took $idle ms of CPU time; one picture takes $perPicture ms here; " +
                "memory before and after 50 pictures: ${memoryBefore / 1024} and ${memoryAfter / 1024} MB",
        )
        assertTrue("busy while waiting: $idle ms in 20 s", idle < 150 * slow)
        assertTrue("memory grew from $memoryBefore to $memoryAfter KB", memoryAfter - memoryBefore < 15_000)
        assertTrue("the screen must not be copied afterwards", !isCopyingScreen())
    }
}
