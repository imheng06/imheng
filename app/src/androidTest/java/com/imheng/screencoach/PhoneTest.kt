package com.imheng.screencoach

import android.app.NotificationManager
import android.app.UiAutomation
import android.graphics.Rect
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import java.io.ByteArrayOutputStream
import java.util.regex.Pattern
import kotlin.math.abs
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before

/**
 * Uses the real app on a phone the way a person does. Only the Claude app is fake: [FakeClaudeActivity] stands in for it.
 */
abstract class PhoneTest {
    protected val instrumentation = InstrumentationRegistry.getInstrumentation()
    protected val app = instrumentation.targetContext
    protected val device = UiDevice.getInstance(instrumentation)

    /** Slow machines can pass -e slow 10 to make every wait ten times longer. */
    protected val slow = InstrumentationRegistry.getArguments().getString("slow")?.toLong() ?: 1L

    @Before fun setUp() {
        stop()
        ClaudeApp.packageName = instrumentation.context.packageName
        device.executeShellCommand("appops set ${app.packageName} SYSTEM_ALERT_WINDOW allow")
        device.executeShellCommand("pm grant ${app.packageName} android.permission.POST_NOTIFICATIONS")
        device.executeShellCommand("dumpsys deviceidle whitelist +${app.packageName}")
        app.getSharedPreferences("settings", 0).edit().clear().commit()
        // Never the user's own relay, whose address can be built into the app: it belongs to the first phone it sees.
        Settings(app).relay = null
        device.executeShellCommand("cmd statusbar collapse")
        device.pressHome()
    }

    @After fun tearDown() {
        stop()
        device.setOrientationNatural()
        device.unfreezeRotation()
        device.pressHome()
    }

    // What a person does and sees.

    protected fun shot(name: String) {
        device.executeShellCommand("mkdir -p $SHOTS")
        device.executeShellCommand("screencap -p $SHOTS/$name.png")
    }

    /** UiAutomator can keep an outdated copy of floating windows, also of ones that are gone. This makes it forget. */
    protected fun lookAgain() {
        // With other flags than UiAutomator's, Android would connect anew each time, and turn the phone back.
        instrumentation.getUiAutomation(Configurator.getInstance().uiAutomationFlags).run { serviceInfo = serviceInfo }
    }

    protected fun isOnScreen(id: String): Boolean {
        lookAgain()
        return device.hasObject(By.res(app.packageName, id))
    }

    protected fun waitFor(what: String, seconds: Int, selector: BySelector): UiObject2 {
        val end = System.currentTimeMillis() + seconds * 1000 * slow
        while (System.currentTimeMillis() < end) {
            lookAgain()
            device.findObject(selector)?.let { return it }
            Thread.sleep(250)
        }
        shot("missing_$what")
        throw AssertionError("not on screen: $what, but ${wordsOnScreen()}")
    }

    private fun wordsOnScreen(): String {
        val screen = ByteArrayOutputStream().also(device::dumpWindowHierarchy).toString()
        return Regex(" text=\"([^\"]+)\"").findAll(screen).joinToString(" | ") { it.groupValues[1] }.take(700)
    }

    protected fun find(id: String) = waitFor(id, 10, By.res(app.packageName, id))

    protected fun openControls() {
        if (!isOnScreen("controls")) find("eye").longClick()
        waitUntil("the controls cover the eye") { !Rect.intersects(find("card").visibleBounds, find("eye").visibleBounds) }
    }

    /** Presses one of the eye's controls. They close by themselves, so on a slow phone they may have to be opened again. */
    protected fun control(id: String) = press(id) { if (!isOnScreen("controls")) find("eye").longClick() }

    /** Finds and presses it, once more if the screen changed in between. */
    protected fun press(id: String, before: () -> Unit = {}) {
        repeat(5) {
            before()
            try {
                return find(id).click()
            } catch (e: StaleObjectException) {
                Log.i("Evidence", "$id moved while it was pressed")
            }
        }
        throw AssertionError("cannot press $id")
    }

    /** On the main screen, which is longer than some phones. */
    protected fun scrollTo(id: String, direction: Direction) {
        val wanted = By.res(app.packageName, id)
        waitFor("the main screen", 10, By.scrollable(true)).takeUnless { device.hasObject(wanted) }
            ?.scrollUntil(direction, Until.findObject(wanted))
        find(id)
    }

    protected fun waitForText(text: String) =
        waitFor("text", 15, By.text(Pattern.compile(".*" + Pattern.quote(text) + ".*", Pattern.CASE_INSENSITIVE or Pattern.DOTALL)))

    /** Exactly what tapping the app's icon does. */
    protected fun openApp() = app.startActivity(app.packageManager.getLaunchIntentForPackage(app.packageName)!!)

    protected fun start() {
        press("start")
        answerSharingQuestion()
    }

    /** The microphone, only once, and then Android's question about sharing the screen, which no app can skip. */
    protected fun answerSharingQuestion() {
        val yes = Pattern.compile("(while using the app|start now|start recording|start|share screen|next)", Pattern.CASE_INSENSITIVE)
        val dialogs = Pattern.compile(".*(systemui|permissioncontroller)")
        var questions = 0
        waitUntil("it did not start") {
            lookAgain()
            device.findObject(By.pkg(dialogs).clickable(true).text(yes))?.let {
                shot("consent_${++questions}")
                it.click()
                Thread.sleep(1_000 * slow)
            }
            EyeService.state.value.running
        }
        waitUntil("still in the way") { !isOnScreen("goal") }
    }

    protected fun stop() {
        EyeService.stop(app)
        waitUntil("it did not stop") { !EyeService.state.value.running }
    }

    protected fun waitUntil(otherwise: String, condition: () -> Boolean) = waitUntil({ otherwise }, condition)

    protected fun waitUntil(otherwise: () -> String, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + 20_000 * slow
        while (!condition()) {
            if (System.currentTimeMillis() > end) throw AssertionError(otherwise())
            Thread.sleep(250)
        }
    }

    protected fun turnPhone(landscape: Boolean) {
        repeat(5) {
            if (landscape) device.setOrientationLeft() else device.setOrientationNatural()
            Thread.sleep(2000 * slow)
            if ((device.displayWidth > device.displayHeight) == landscape) return
        }
        throw AssertionError("the phone did not turn")
    }

    protected fun tapInNotification(button: String) {
        assertTrue("not started", hasNotification(EyeService.RUNNING_ID))
        device.openNotification()
        val title = app.getSystemService(NotificationManager::class.java).activeNotifications
            .first { it.id == EyeService.RUNNING_ID }.notification.extras.getCharSequence("android.title").toString()
        val row = waitFor(title, 10, By.text(title)).visibleCenter.y
        // Not just the text: the card next to the eye has buttons with the same names.
        val action = By.res("android", "action0").text(Pattern.compile(button, Pattern.CASE_INSENSITIVE))
        if (!device.hasObject(action)) {
            // Android folds notifications that are not the first one. The arrow in the same row opens this one.
            device.findObjects(By.res("android", "expand_button")).minByOrNull { abs(it.visibleCenter.y - row) }?.click()
        }
        waitFor(button, 10, action).also { shot("notification_$button") }.click()
        device.executeShellCommand("cmd statusbar collapse")
    }

    // What happens behind the screen.

    protected class Arrived(val showsEye: Boolean, val question: String)

    /** What the stand-in for the Claude app received, once a picture of this shape is there. */
    protected fun arrivedInClaudeApp(shape: String): Arrived {
        val size = if (shape == "landscape") "1\\d{3}x\\d{3}" else "\\d{3}x1\\d{3}"
        val text = waitFor(shape, 15, By.text(Pattern.compile("Fake Claude got $size.*", Pattern.DOTALL))).text
        return Arrived(text.contains("with the eye in it"), text.substringAfter(" and: "))
    }

    protected fun hasNotification(id: Int, seconds: Int = 10): Boolean {
        val end = System.currentTimeMillis() + seconds * 1000 * slow
        while (System.currentTimeMillis() < end) {
            val manager = app.getSystemService(NotificationManager::class.java)
            if (manager.activeNotifications.any { it.id == id }) return true
            Thread.sleep(250)
        }
        return false
    }

    /** ON while Android copies the screen for the app, OFF otherwise. */
    protected fun isCopyingScreen(): Boolean {
        val line = device.executeShellCommand("dumpsys display").lines()
            .first { it.contains("DisplayDeviceInfo{\"ScreenCoach\"") }
        return Regex("state (\\w+)").find(line)!!.groupValues[1] != "OFF"
    }

    protected companion object {
        const val SHOTS = "/sdcard/Download/shots"

        init {
            // Otherwise Android switches Claude's hands off while a test is looking at the screen.
            Configurator.getInstance().uiAutomationFlags = UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES
        }
    }
}
