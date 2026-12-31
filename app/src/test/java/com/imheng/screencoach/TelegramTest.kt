package com.imheng.screencoach

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TelegramTest {
    @Test fun `the bar above a chat tells its name`() {
        assertEquals("Dara, Work", Telegram.header("Dara, Work\nlast seen recently")!!.name)
        assertNull(Telegram.header("Telegram"))
        for (name in listOf("Telegram", "Telegram, Verified")) assertTrue(name, Telegram.header("$name\nservice notifications")!!.isService)
        for (name in listOf("Telegram Tips", "My Telegram", "Dara")) assertFalse(name, Telegram.header("$name\nonline")!!.isService)
    }

    @Test fun `only moving around is free`() {
        fun outside(label: String) = Telegram.isHarmless(label, inList = false, isRow = false, chatIsOpen = true)
        for (label in listOf("Search", "Go back", "More options", "Go to bottom")) assertTrue(label, outside(label))
        for (label in listOf(
            "Send", "ផ្ញើ", "JOIN", "Leave Group", "Delete Chat", "Block user", "Clear history", "Forward", "Pin", "Report", "Archive",
            "Mute", "START", "Call", "Save", "Log Out", "Something new", "", "Search and delete",
        )) assertFalse(label, outside(label))
    }

    @Test fun `a row of the list of chats may be opened, but nothing that other people named`() {
        val row = "Group. Football. 3 new messages. Received at 10:45. Dara. See you"
        assertTrue(Telegram.isHarmless(row, inList = true, isRow = true, chatIsOpen = false))
        assertFalse("inside a chat", Telegram.isHarmless(row, inList = true, isRow = true, chatIsOpen = true))
        assertFalse("a part of a row", Telegram.isHarmless(row, inList = true, isRow = false, chatIsOpen = false))
        assertFalse("a bot's button", Telegram.isHarmless("Go back", inList = true, isRow = false, chatIsOpen = true))
    }

    @Test fun `screens are joined without repeating messages`() {
        assertEquals(listOf("1", "2", "3", "4"), Telegram.join(listOf("1", "2", "3"), listOf("2", "3", "4")))
        assertEquals("the same screen again", listOf("1", "2"), Telegram.join(listOf("1", "2"), listOf("1", "2")))
        assertEquals("at the top", listOf("1", "2", "3"), Telegram.join(listOf("1", "2"), listOf("1", "2", "3")))
        assertEquals(listOf("1", Telegram.GAP, "9"), Telegram.join(listOf("1"), listOf("9")))
        assertEquals(listOf("1"), Telegram.join(emptyList(), listOf("1")))
    }

    @Test fun `the newest messages win when there is not enough room`() {
        assertEquals(listOf("bb", "cc") to true, Telegram.newest(listOf("aa", "bb", "cc"), 6))
        assertEquals(listOf("aa") to false, Telegram.newest(listOf("aa"), 6))
    }
}
