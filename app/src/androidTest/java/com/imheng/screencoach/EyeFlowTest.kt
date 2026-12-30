package com.imheng.screencoach

import android.app.ActivityManager
import android.app.NotificationManager
import android.content.pm.PackageManager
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

/**
 * Uses the real app on a phone the way a person does. Only the Claude app is fake: [FakeClaudeActivity] stands in for it.
 */
@RunWith(AndroidJUnit4::class)
class EyeFlowTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext
    private val device = UiDevice.getInstance(instrumentation)

    /** Slow machines can pass -e slow 10 to make every wait ten times longer. */
    private val slow = InstrumentationRegistry.getArguments().getString("slow")?.toLong() ?: 1L

    @Before fun setUp() {
        stop()
        ClaudeApp.packageName = instrumentation.context.packageName
        device.executeShellCommand("appops set ${app.packageName} SYSTEM_ALERT_WINDOW allow")
        device.executeShellCommand("pm grant ${app.packageName} android.permission.POST_NOTIFICATIONS")
        device.executeShellCommand("dumpsys deviceidle whitelist +${app.packageName}")
        app.getSharedPreferences("settings", 0).edit().clear().commit()
        device.executeShellCommand("cmd statusbar collapse")
        device.pressHome()
    }

    @After fun tearDown() {
        stop()
        device.setOrientationNatural()
        device.unfreezeRotation()
        device.pressHome()
    }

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
        assertTrue(portrait.question, portrait.question.contains("testing") && portrait.question.contains("ភាសាខ្មែរ"))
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
        assertTrue("the eye is still there", device.wait(Until.gone(By.res(app.packageName, "eye")), 10_000 * slow))
        assertEquals(false, EyeService.running.value)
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
        waitUntil("Stop in the notification does nothing") { !EyeService.running.value }

        // Android ends the sharing, as when the phone is locked: the user is told, with one tap to start again.
        openApp()
        find("start").click()
        waitForText("Skip").let { device.findObject(By.res("android", "button2")) }.click()
        answerSharingQuestion()
        instrumentation.runOnMainSync { EyeService.current!!.grabber!!.projection.stop() }
        assertTrue("nobody told the user", hasNotification(EyeService.STOPPED_ID))
        waitUntil("it goes on without screen sharing") { !EyeService.running.value }
    }

    @Test fun costsNothingAndStaysLight() {
        val permissions = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_PERMISSIONS)
            .requestedPermissions!!.toList()
        assertTrue("it could use paid services: $permissions", permissions.none { it.endsWith(".INTERNET") })

        openApp()
        start()
        find("eye")
        device.wait(Until.gone(By.res(app.packageName, "card")), 30_000 * slow)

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

    // What a person does and sees.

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

    private fun waitForText(text: String) =
        waitFor("text", 15, By.text(Pattern.compile(".*" + Pattern.quote(text) + ".*", Pattern.CASE_INSENSITIVE or Pattern.DOTALL)))

    /** Exactly what tapping the app's icon does. */
    private fun openApp() = app.startActivity(app.packageManager.getLaunchIntentForPackage(app.packageName)!!)

    private fun start() {
        find("start").click()
        answerSharingQuestion()
    }

    /** Android asks this itself, every time. No app can skip it. */
    private fun answerSharingQuestion() {
        val allow = Pattern.compile("(start now|start recording|start|share screen|next)", Pattern.CASE_INSENSITIVE)
        val button = device.wait(Until.findObject(By.pkg("com.android.systemui").clickable(true).text(allow)), 10_000 * slow)
        shot("consent")
        button?.click()
        waitUntil("it did not start") { EyeService.running.value }
        assertTrue("still in the way", device.wait(Until.gone(By.res(app.packageName, "goal")), 15_000 * slow))
    }

    private fun stop() {
        EyeService.stop(app)
        waitUntil("it did not stop") { !EyeService.running.value }
    }

    private fun waitUntil(otherwise: String, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + 15_000 * slow
        while (!condition()) {
            if (System.currentTimeMillis() > end) throw AssertionError(otherwise)
            Thread.sleep(250)
        }
    }

    private fun turnPhone(landscape: Boolean) {
        repeat(5) {
            if (landscape) device.setOrientationLeft() else device.setOrientationNatural()
            Thread.sleep(2000 * slow)
            if ((device.displayWidth > device.displayHeight) == landscape) return
        }
        throw AssertionError("the phone did not turn")
    }

    private fun tapInNotification(button: String) {
        assertTrue("not started", hasNotification(EyeService.RUNNING_ID))
        device.openNotification()
        val title = app.getSystemService(NotificationManager::class.java).activeNotifications
            .first { it.id == EyeService.RUNNING_ID }.notification.extras.getCharSequence("android.title").toString()
        val row = waitFor(title, 10, By.text(title)).visibleCenter.y
        val label = Pattern.compile(button, Pattern.CASE_INSENSITIVE)
        if (!device.hasObject(By.text(label))) {
            // Android folds notifications that are not the first one. The arrow in the same row opens this one.
            device.findObjects(By.res("android", "expand_button")).minByOrNull { abs(it.visibleCenter.y - row) }?.click()
        }
        waitFor(button, 10, By.text(label)).also { shot("notification_$button") }.click()
        device.executeShellCommand("cmd statusbar collapse")
    }

    // What happens behind the screen.

    private class Arrived(val showsEye: Boolean, val question: String)

    /** What the stand-in for the Claude app received, once a picture of this shape is there. */
    private fun arrivedInClaudeApp(shape: String): Arrived {
        val size = if (shape == "landscape") "1\\d{3}x\\d{3}" else "\\d{3}x1\\d{3}"
        val text = waitFor(shape, 15, By.text(Pattern.compile("Fake Claude got $size.*", Pattern.DOTALL))).text
        return Arrived(text.contains("with the eye in it"), text.substringAfter(" and: "))
    }

    private fun hasNotification(id: Int, seconds: Int = 10): Boolean {
        val end = System.currentTimeMillis() + seconds * 1000 * slow
        while (System.currentTimeMillis() < end) {
            val manager = app.getSystemService(NotificationManager::class.java)
            if (manager.activeNotifications.any { it.id == id }) return true
            Thread.sleep(250)
        }
        return false
    }

    /** ON while Android copies the screen for the app, OFF otherwise. */
    private fun isCopyingScreen(): Boolean {
        val line = device.executeShellCommand("dumpsys display").lines()
            .first { it.contains("DisplayDeviceInfo{\"ScreenCoach\"") }
        return Regex("state (\\w+)").find(line)!!.groupValues[1] != "OFF"
    }

    private companion object {
        const val SHOTS = "/sdcard/Download/shots"
    }
}
