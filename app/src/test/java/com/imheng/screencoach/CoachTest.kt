package com.imheng.screencoach

import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CoachTest {
    private val server = MockWebServer().apply { start() }
    private val coach = ClaudeCoach("sk-ant-test", server.url("/").toString().trimEnd('/'))

    @After fun tearDown() {
        coach.close()
        server.shutdown()
    }

    private fun request(
        model: CoachModel = CoachModel.OPUS, question: String? = null, automatic: Boolean = false,
    ) = LookRequest(
        byteArrayOf(1, 2, 3), CoachMode.GAME, "chess", AnswerLanguage.KHMER, model, listOf("old tip"), question, automatic,
    )

    private fun reply(text: String, stop: String = "end_turn") = MockResponse()
        .setHeader("content-type", "application/json")
        .setBody(
            """{"id":"msg_1","type":"message","role":"assistant","model":"claude-opus-5-6",
            "content":[{"type":"thinking","thinking":"","signature":"x"},{"type":"text","text":"$text"}],
            "stop_reason":"$stop","stop_sequence":null,"usage":{"input_tokens":1000,"output_tokens":100}}""",
        )

    private fun error(status: Int, message: String = "x") = MockResponse().setResponseCode(status)
        .setHeader("content-type", "application/json")
        .setHeader("x-should-retry", "false")
        .setBody("""{"type":"error","error":{"type":"some_error","message":"$message"}}""")

    @Test fun `returns the tip and its cost and sends a valid request`() {
        server.enqueue(reply("ការពារស្ដេច"))
        val result = coach.look(request()) as LookResult.Tip
        assertEquals("ការពារស្ដេច", result.text)
        assertEquals(0.006, result.dollars, 1e-9)

        val sent = server.takeRequest()
        val body = sent.body.readUtf8()
        assertEquals("/v1/messages", sent.path!!.substringBefore('?'))
        assertEquals("Bearer sk-ant-test", sent.getHeader("Authorization"))
        assertTrue(sent.getHeader("anthropic-beta")!!.contains("server-side-fallback-2026-07-01"))
        assertTrue(body, body.contains("\"fallbacks\":\"default\""))
        assertTrue(body, body.contains("\"model\":\"claude-opus-5-6\""))
        assertTrue(body, body.contains("\"data\":\"AQID\"") && body.contains("image/jpeg"))
        assertTrue(body, body.contains("chess") && body.contains("old tip") && body.contains("Khmer"))
    }

    @Test fun `haiku is sent without fallbacks because the API rejects them`() {
        server.enqueue(reply("ok"))
        coach.look(request(CoachModel.HAIKU))
        assertFalse(server.takeRequest().body.readUtf8().contains("fallbacks"))
    }

    @Test fun `automatic look can stay silent`() {
        server.enqueue(reply("NOTHING."))
        assertTrue(coach.look(request(automatic = true)) is LookResult.Silent)
    }

    @Test fun `question is sent and only automatic looks may stay silent`() {
        assertTrue(Prompts.user(request(question = "why?")).contains("My question: why?"))
        assertFalse(Prompts.user(request()).contains(Prompts.SILENT))
        assertTrue(Prompts.user(request(automatic = true)).contains(Prompts.SILENT))
    }

    @Test fun `failures are explained by kind`() {
        fun fail(response: MockResponse): Failure {
            server.enqueue(response)
            return (coach.look(request()) as LookResult.Failed).reason
        }
        assertEquals(Failure.REFUSED, fail(reply("", stop = "refusal")))
        assertEquals(Failure.AUTH, fail(error(401)))
        assertEquals(Failure.BILLING, fail(error(400, "Your credit balance is too low")))
        assertEquals(Failure.RATE, fail(error(429)))
        assertEquals(Failure.BUSY, fail(error(529)))
        assertEquals(Failure.OTHER, fail(error(400)))
    }

    @Test fun `no connection is reported as a network problem`() {
        server.shutdown()
        assertEquals(Failure.NETWORK, (coach.look(request()) as LookResult.Failed).reason)
    }
}
