package com.imheng.screencoach

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SafetyTest {
    @Test
    fun onlyTheUserChangesScreenCoachItself() {
        assertTrue("Only the user" in Safety.whyNotTouch("com.imheng.screencoach", "Screen Coach", false).orEmpty())
    }

    @Test fun `bank payment and password apps are private`() {
        for (app in listOf("ABA Mobile", "ACLEDA mobile", "Wing Bank", "TrueMoney", "PayPal", "Google Pay", "Bitwarden", "Authenticator")) {
            assertTrue(app, Safety.isPrivate("com.example", app))
        }
        assertTrue(Safety.isPrivate("com.paygo24.ibank", "ABA"))
        for (app in listOf("YouTube", "Chrome", "Messenger", "Telegram", "Drawing Pad", "Display")) {
            assertFalse(app, Safety.isPrivate("com.example", app))
        }
    }

    @Test fun `games settings and private apps are never touched`() {
        assertNotNull(Safety.whyNotTouch("com.mobile.legends", "Mobile Legends", isGame = true))
        assertNotNull(Safety.whyNotTouch("com.android.settings", "Settings", isGame = false))
        assertNotNull(Safety.whyNotTouch("com.paygo24.ibank", "ABA Mobile", isGame = false))
        assertNull(Safety.whyNotTouch("com.google.android.youtube", "YouTube", isGame = false))
    }

    @Test fun `serious buttons need the user`() {
        for (button in listOf("Send", "Send message", "Buy now", "PAY", "Delete", "Subscribe", "ផ្ញើ", "ទិញឥឡូវ")) {
            assertTrue(button, Safety.needsPermission(button))
        }
        for (button in listOf("Search", "Home", "Play", "Next", "Resend later?".take(2), "Settings", "Shorts")) {
            assertFalse(button, Safety.needsPermission(button))
        }
    }

    @Test fun `pictures are spread over the time and end with the newest`() {
        assertEquals(listOf(2, 4, 6), FrameMath.spread((1..6).toList(), 3))
        assertEquals(listOf(1, 2), FrameMath.spread(listOf(1, 2), 5))
    }
}
