package com.imheng.screencoach

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RelayTest {
    @Test fun `only a plain address is taken from a link`() {
        assertEquals("screen-coach.someone.workers.dev", Relay.addressIn("screencoach://relay/screen-coach.someone.workers.dev"))
        for (bad in listOf(null, "", "https://a.dev", "screencoach://relay/", "screencoach://relay/a.dev/x", "screencoach://relay/a.dev:80",
            "screencoach://relay/user@a.dev", "screencoach://relay/127.0.0.1", "screencoach://other/a.dev")) {
            assertNull("$bad", Relay.addressIn(bad))
        }
    }

    @Test fun `the phone and Claude use the same key`() {
        val relay = Relay("screen-coach.someone.workers.dev")
        assertEquals("wss://screen-coach.someone.workers.dev/phone/abc", relay.forPhone("abc"))
        assertEquals("https://screen-coach.someone.workers.dev/mcp/abc", relay.forClaude("abc"))
    }
}
