package com.imheng.screencoach

import android.content.ClipboardManager
import android.content.ComponentName
import android.os.Process
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The spoken call. [FakeEars] and [FakeMouth] stand in for the phone's speech services, and the fake relay for Claude. */
@RunWith(AndroidJUnit4::class)
class ClaudeTalksTest : LinkedPhoneTest() {
    /** The setup, with the button that the user presses once. */
    override fun beforeStart() {
        // This stand-in for Claude waits longer than the real one, because emulators are slow.
        Conversation.waitMs = 180_000
        Conversation.glanceMs = 600_000
        Voice.ears = ComponentName(instrumentation.context.packageName, FakeEars::class.java.name)
        Voice.mouth = instrumentation.context.packageName
        device.executeShellCommand("pm grant ${instrumentation.context.packageName} android.permission.RECORD_AUDIO")
        scrollTo("copy_link", Direction.DOWN)
        shot("talk_1_setup")
        press("copy_link")
        nextConnection()
        waitUntil("the link is not ready") { Settings(app).linkCopied }
        val link = app.getSystemService(ClipboardManager::class.java).primaryClip!!.getItemAt(0).text
        assertTrue("$link", link.startsWith("https://127.0.0.1:") && link.endsWith("/mcp/${Settings(app).key}"))
        scrollTo("start", Direction.UP)
    }

    @After fun normalTimes() {
        Conversation.waitMs = 47_000
        Conversation.sentenceMs = 8_000
        Conversation.glanceMs = 45_000
        Conversation.comesBackMs = 90_000
    }

    @Test fun aCallLikeWithAFriend() {
        // Start opens Claude with the message for the call. The user only sends it and goes back to the game.
        waitForText("Be my Screen Coach now")
        waitForText("Model: ${BuildConfig.MODEL.ifEmpty { "null" }}")
        shot("talk_2_claude_opens")
        device.pressHome()

        // Claude greets, the phone listens by itself, and Claude gets the words with a picture.
        hears("What should I do now")
        val greeting = send("talk", "say" to "Hello, I can see your screen")
        waitForCall(Call.SPEAKING)
        shot("talk_3_speaking")
        waitForCall(Call.LISTENING)
        shot("talk_4_listening")
        val first = answerTo(greeting)!!
        assertTrue(first.text(), first.text().contains("The user says: \"What should I do now\""))
        assertTrue(first.pictures().isNotEmpty())
        assertEquals(Call.THINKING, call())
        assertTrue(spoken(), spoken().contains("eng says: Hello, I can see your screen"))

        // A user who does not answer at once taps the eye later. By then Claude also sees what happened just before.
        hears("nothing")
        val advice = send("talk", "say" to "Go to the left side")
        waitForCall(Call.LISTENING)
        waitForCall(Call.READY)
        waitForText("Tap the green eye when you want to speak")
        shot("talk_5_ready")

        // The user speaks, but the phone cannot hear it: it says why, and what helps.
        for ((trouble, help) in listOf(
            "nothing" to "I did not understand you", "silence" to "I hear only silence", "no permission" to "may not use the microphone",
        )) {
            hears(trouble)
            find("eye").click()
            waitForText(help)
            waitForCall(Call.READY)
        }
        hears("Is that safe")
        find("eye").click()
        val second = answerTo(advice)!!
        assertTrue(second.text(), second.text().contains("Is that safe") && second.text().contains("seconds ago, then right now"))
        assertEquals(2, second.pictures().size)
        assertTrue("too big for Claude: ${second.toString().length}", second.toString().length < 150_000)

        // Claude does not wait for ever. What the user says at the end comes with its next call.
        Conversation.waitMs = 0
        Conversation.sentenceMs = 0
        hears("Wait for me")
        val early = ask("talk", "say" to "Go on").text()
        assertTrue(early, early.contains("still speaking"))
        Conversation.waitMs = 180_000
        val rest = ask("talk").text()
        assertTrue(rest, rest.contains("Wait for me"))

        // A tap interrupts a long speech, and another one says "I have finished".
        hears("nothing")
        val long = send("talk", "say" to "This is a very long story. ".repeat(20))
        waitForCall(Call.SPEAKING)
        find("eye").click()
        waitForCall(Call.LISTENING)
        waitUntil("Claude goes on speaking") { spoken().trim().endsWith("interrupted") }
        find("eye").click()
        assertTrue(answerTo(long)!!.text().contains("I stopped early"))

        // With the eye hidden, the notification is the place to tap.
        instrumentation.runOnMainSync { EyeService.current!!.showOrHideEye() }
        val hidden = send("talk")
        waitForCall(Call.READY)
        hears("I am still here")
        device.openNotification()
        waitForText("Tap here to speak").also { shot("talk_6_notification") }.click()
        assertTrue(answerTo(hidden)!!.text().contains("I am still here"))
        device.executeShellCommand("cmd statusbar collapse")
        instrumentation.runOnMainSync { EyeService.current!!.showOrHideEye() }

        // Goodbye: the phone says it and does not listen any more.
        val bye = ask("talk", "say" to "Goodbye", "hang_up" to true)
        assertTrue(bye.text(), bye.text().contains("ended"))
        assertTrue(spoken(), spoken().contains("eng says: Goodbye"))
        assertEquals(Call.AWAY, call())
    }

    @Test fun claudeAlsoLooksByItself() {
        device.pressHome()
        Conversation.glanceMs = 4_000
        hears("nothing")
        waitUntil("the message does not close") { !isOnScreen("card") }
        assertTrue(ask("talk").text().contains("Speak only if something important"))
        val quiet = send("talk")
        assertNull("nothing had changed", answerTo(quiet, seconds = 10))
        openApp()
        val look = answerTo(quiet)!!
        assertTrue(look.text(), look.text().contains("Speak only if something important"))
        assertTrue(look.pictures().isNotEmpty())

        // What happened in the last seconds, for a user who asks about it.
        val before = ask("look_at_screen", "seconds_back" to 10)
        assertTrue("only ${before.pictures().size} pictures", before.pictures().size in 2..Recent.MOST)
        assertTrue(before.text(), before.text().contains("seconds ago, oldest first"))
        assertTrue("too big for Claude: ${before.toString().length}", before.toString().length < 150_000)

        // The price of a call for the phone, while it watches.
        Conversation.glanceMs = 600_000
        val waiting = send("talk")
        val cpuBefore = Process.getElapsedCpuTime()
        Thread.sleep(20_000)
        Log.i("Evidence", "20 s of a call took ${Process.getElapsedCpuTime() - cpuBefore} ms of CPU time")
        assertNull(answerTo(waiting, seconds = 0))

        // Paused: nothing is seen, heard or said, and nothing is kept.
        Conversation.waitMs = 6_000
        instrumentation.runOnMainSync { EyeService.current!!.onPauseClicked() }
        hears("a secret")
        find("eye").click()
        waitForText("nothing until you tap Resume")
        shot("talk_7_paused")
        assertEquals(Call.READY, call())
        val paused = ask("talk", "say" to "This must stay silent")
        assertTrue(paused.text(), paused.text().contains("paused") && paused.pictures().isEmpty())
        assertTrue(ask("look_at_screen", "seconds_back" to 10).getString("error").contains("paused"))
        assertTrue(spoken(), !spoken().contains("silent"))
        control("pause")
        waitUntil("it does not resume") { !EyeService.state.value.paused }
        assertEquals("kept pictures from before the pause", 1, ask("look_at_screen", "seconds_back" to 1).pictures().size)
    }

    @Test fun claudeDoesNotComeBack() {
        waitForText("Be my Screen Coach now")
        device.pressHome()
        // Before Claude has arrived, a tap must not open its app a second time.
        find("eye").click()
        waitForText("Claude is starting")
        Thread.sleep(2_000 * slow)
        assertTrue("opened again", !device.hasObject(By.textStartsWith("Fake Claude")))

        // In Khmer, if the user prefers that.
        Settings(app).inKhmer = true
        hears("Are you there")
        val question = ask("talk", "say" to "Hello").text()
        assertTrue(question, question.contains("Are you there") && question.contains("Answer in Khmer"))
        assertTrue(spoken(), spoken().contains("khm says: Hello"))

        Conversation.comesBackMs = 3_000
        hears("One more question")
        ask("talk", "say" to "Yes").text()
        waitForText("Claude did not answer")
        shot("talk_8_lost")
        waitForCall(Call.AWAY)
        find("eye").click()
        waitForText("Be my Screen Coach now")
    }

    private fun call() = EyeService.state.value.call

    private fun waitForCall(call: Call) = waitUntil({ "not ${call.name}, but ${call().name}" }) { call() == call }

    /** What the user says when the phone listens next. */
    private fun hears(words: String) {
        device.executeShellCommand("setprop ${FakeEars.HEARS} ${words.replace(' ', '_')}")
    }

    /** What the phone has said so far. */
    private fun spoken(): String = device.executeShellCommand("logcat -d -v raw -s ${FakeMouth.TAG}:I")
}
