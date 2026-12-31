package com.imheng.screencoach

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Telegram without a call and without sharing the screen. [FakeTelegramActivity] stands in for Telegram. */
@RunWith(AndroidJUnit4::class)
class ClaudeHelpsWithTelegramTest : LinkedPhoneTest() {
    private val telegram = instrumentation.context.packageName
    private val listener = "${app.packageName}/${TelegramNews::class.java.name}"
    private val realPackages = Telegram.packages
    private val realLauncher = TelegramTools.launcher

    override fun beforeStart() {
        Telegram.packages = setOf(telegram)
        TelegramTools.launcher = { _, name -> Intent().setClassName(name, FakeTelegramActivity::class.java.name) }
        device.executeShellCommand("pm grant $telegram android.permission.POST_NOTIFICATIONS")
        device.executeShellCommand("cmd notification disallow_listener $listener")
        switchHandsOn()
    }

    /** The switch in the app. It asks for what is still missing by itself. */
    override fun goOnline() {
        scrollTo("telegram", Direction.DOWN)
        press("telegram")
        waitForText("New messages too")
        shot("telegram_1_setup")
        assertTrue("Claude's hands are not allowed yet", Settings(app).control)
        socket = nextConnection()
        waitUntil("not connected") { QuietLink.linked.value }
        device.pressBack()
        waitForText("Connected. Ask Claude about your chats")
        shot("telegram_2_connected")
        device.pressHome()
    }

    @After fun forgetTelegram() {
        device.executeShellCommand("cmd notification disallow_listener $listener")
        device.executeShellCommand("settings delete secure enabled_accessibility_services")
        device.executeShellCommand("am force-stop $telegram")
        Telegram.packages = realPackages
        TelegramTools.launcher = realLauncher
    }

    private fun open(name: String) {
        val found = ask("search_telegram", "query" to name).text()
        val row = found.lines().first { it.contains(" $name, ") }
        ask("tap", "number" to row.substringBefore(" ").toInt()).text()
    }

    @Test fun claudeReadsAndAnswersWithPermission() {
        assertFalse("the screen is shared", EyeService.state.value.running)
        assertTrue(ask("read_screen").getString("error").contains("only Telegram"))
        assertTrue(ask("talk", "say" to "Hello").getString("error").contains("not in a call"))

        open("Dara")
        val chat = ask("read_chat", "screens" to 4).text()
        shot("telegram_3_chat")
        assertTrue(chat, chat.contains(FakeTelegramActivity.LONG) && chat.contains("ស្អែកជួបគ្នាម៉ោង ៩"))
        assertTrue("codes are not for Claude", chat.contains("My bank code is ${Safety.HIDDEN}") && !chat.contains("482913"))
        val numbers = Regex("Message (\\d+)").findAll(chat).map { it.groupValues[1].toInt() }.toList()
        assertEquals("something is missing, doubled or not in order", (numbers.first()..40).filter { it !in 37..39 }, numbers)
        assertTrue("it did not scroll: $numbers", numbers.first() < 28)

        // The very first message is reached, and then it stops.
        val all = ask("read_chat", "screens" to 15).text()
        assertTrue(all, all.contains("Message 1\n") && all.contains("nothing older"))

        // The user sees the whole message and the name before anything is sent.
        val answer = "បាទ ខ្ញុំមក។ See you at nine!"
        ask("type_text", "text" to answer).text()
        ask("tap", "text" to "Send") {
            waitForText(answer)
            assertTrue(find("question").text.contains("Dara"))
            shot("telegram_4_question")
            find("refuse").click()
        }.let { assertTrue(it.toString(), it.getString("error").contains("did not allow")) }
        waitForText("Nothing sent")
        ask("tap", "text" to "Send") { find("allow").click() }.text()
        waitForText("Sent to Dara: $answer")

        ask("tap", "text" to "Leave Group") { find("refuse").click() }
            .let { assertTrue(it.toString(), it.getString("error").contains("did not allow")) }
        assertFalse("it left without permission", device.hasObject(By.text("You left")))

        // The emergency stop ends the connection, and it stays off.
        ask("read_screen").text()
        find("control_stop").click()
        waitUntil("still connected") { !QuietLink.linked.value }
        assertFalse(Settings(app).telegram)
    }

    @Test fun codesForSigningInStayPrivate() {
        ask("open_app", "name" to "Practice").text()
        assertTrue(ask("search_telegram", "query" to "nobody").text().contains("found nothing"))
        open("Telegram")
        for (tool in listOf("read_chat", "read_screen")) {
            assertTrue(tool, ask(tool).getString("error").contains("codes for signing in"))
        }

        // Also not in a picture, once the user shares the screen for a call. That connection replaces this one.
        openApp()
        scrollTo("start", Direction.UP)
        startSharing()
        assertFalse(QuietLink.linked.value)
        open("Telegram")
        ask("look_at_screen").let { assertTrue(it.toString(), it.getString("error").contains("private")) }
        ask("press", "button" to "back").text()
        waitForText("Dara.")
        val list = ask("read_screen").text()
        assertTrue(list, list.contains(Safety.HIDDEN) && !list.contains("12345"))
        ask("look_at_screen").let { assertTrue(it.toString(), it.getString("error").contains("private")) }
    }

    @Test fun claudeTellsWhatIsNew() {
        assertTrue(ask("new_messages").getString("error").contains("may not read notifications"))
        device.executeShellCommand("cmd notification allow_listener $listener")
        waitUntil("notifications cannot be read") { TelegramNews.current != null }
        assertTrue(ask("new_messages").text().contains("no new Telegram messages"))
        ask("search_telegram", "query" to "Dara").text()
        device.pressHome()
        val news = ask("new_messages").text()
        assertTrue(news, news.contains("Football") && news.contains("Sokha: តើអ្នកមកទេ?"))
        assertFalse(news, news.contains("12345") || news.contains("Chat \"Telegram\""))
        assertFalse("other apps' notifications", news.contains("Screen Coach"))
    }
}
