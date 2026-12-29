package com.imheng.screencoach

import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CoachTest {
    private val server = MockWebServer().apply { start() }
    private val coach = Coach("sk-ant-test", server.url("/").toString().trimEnd('/'))

    @After fun tearDown() = server.shutdown()

    private fun request(question: String? = null, automatic: Boolean = false) =
        LookRequest(byteArrayOf(1, 2, 3), "chess", true, listOf("old tip"), question, automatic)

    private fun answers(text: String, stop: String = "end_turn") = server.enqueue(
        MockResponse().setHeader("content-type", "application/json").setBody(
            """{"id":"msg_1","type":"message","role":"assistant","model":"claude-opus-5-6",
            "content":[{"type":"thinking","thinking":"","signature":"x"},{"type":"text","text":"$text"}],
            "stop_reason":"$stop","stop_sequence":null,"usage":{"input_tokens":1000,"output_tokens":100}}""",
        ),
    )

    private fun fails(status: Int, message: String = "x", code: String? = null) {
        val details = if (code == null) "" else ""","details":{"error_code":"$code"}"""
        server.enqueue(
            MockResponse().setResponseCode(status).setHeader("content-type", "application/json")
                .setHeader("x-should-retry", "false")
                .setBody("""{"type":"error","error":{"type":"some_error","message":"$message"$details}}"""),
        )
    }

    private fun sent() = JSONObject(server.takeRequest().body.readUtf8())

    @Test fun `a tap asks the best Claude and returns the tip and its cost`() {
        answers("ការពារស្ដេច")
        assertEquals(LookResult.Tip("ការពារស្ដេច", 0.006), coach.look(request(question = "why?")))

        val http = server.takeRequest()
        assertEquals("/v1/messages", http.path!!.substringBefore('?'))
        assertEquals("Bearer sk-ant-test", http.getHeader("Authorization"))
        assertTrue(http.getHeader("anthropic-beta")!!.contains("server-side-fallback-2026-07-01"))
        val body = JSONObject(http.body.readUtf8())
        assertEquals("claude-opus-5-6", body.getString("model"))
        assertEquals("default", body.getString("fallbacks"))
        assertTrue(body.get("system").toString().contains("Khmer"))
        val content = body.getJSONArray("messages").getJSONObject(0).getJSONArray("content")
        assertEquals("AQID", content.getJSONObject(0).getJSONObject("source").getString("data"))
        val prompt = content.getJSONObject(1).getString("text")
        assertTrue(prompt, prompt.contains("chess") && prompt.contains("old tip") && prompt.contains("My question: why?"))
    }

    @Test fun `automatic looks use the small Claude, cost less and may stay silent`() {
        answers("NOTHING.")
        assertEquals(LookResult.Silent(0.00015), coach.look(request(automatic = true)))
        val body = sent()
        assertEquals("claude-haiku-5-5", body.getString("model"))
        assertFalse("the API rejects fallbacks for Haiku", body.has("fallbacks"))
        assertTrue(body.toString().contains(Prompts.SILENT))

        answers("ok")
        coach.look(request())
        assertFalse("a tap must be answered", sent().toString().contains(Prompts.SILENT))
    }

    @Test fun `connecting tries the key with the small Claude`() {
        answers("hi")
        assertNull(coach.check())
        assertEquals("claude-haiku-5-5", sent().getString("model"))
        fails(401)
        assertEquals(Failure.KEY, coach.check()!!.reason)
        fails(400, "Your credit balance is too low to access the Anthropic API.")
        assertEquals(Failure.CREDIT, coach.check()!!.reason)
    }

    @Test fun `failures are explained by kind`() {
        fun reason(status: Int, message: String = "x", code: String? = null): Failure {
            fails(status, message, code)
            return (coach.look(request()) as LookResult.Failed).reason
        }
        answers("", stop = "refusal")
        assertEquals(Failure.REFUSED, (coach.look(request()) as LookResult.Failed).reason)
        assertEquals(Failure.KEY, reason(401))
        assertEquals(Failure.CREDIT, reason(429, code = "enforced_spend_limit_reached"))
        assertEquals(Failure.LIMIT, reason(429))
        assertEquals(Failure.BUSY, reason(529))
        fails(400, "Bad picture")
        assertEquals(LookResult.Failed(Failure.OTHER, "400 Bad picture"), coach.look(request()))
        server.shutdown()
        assertEquals(LookResult.Failed(Failure.NETWORK), coach.look(request()))
    }

    @Test fun `wrong pastes are caught`() {
        assertTrue(Coach.looksLikeKey("sk-ant-api03-1234567890"))
        for (bad in listOf("", "hello", "sk-ant-", "sk-ant-api03 1234567890", "AIzaSyA1234567890123456")) {
            assertFalse(bad, Coach.looksLikeKey(bad))
        }
    }
}
