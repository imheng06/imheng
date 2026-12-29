package com.imheng.screencoach

import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GeminiCoachTest {
    private val server = MockWebServer().apply { start() }
    private val coach = GeminiCoach("AIzaTest", server.url("/").toString().trimEnd('/'))

    @After fun tearDown() = server.shutdown()

    private fun look(status: Int, body: String): LookResult {
        server.enqueue(MockResponse().setResponseCode(status).setBody(body))
        return coach.look(
            LookRequest(
                byteArrayOf(1, 2, 3), CoachMode.TASK, "chess", AnswerLanguage.KHMER, CoachModel.GEMINI_SMART,
                emptyList(), "why?", false,
            ),
        )
    }

    private fun answer(text: String) =
        """{"candidates":[{"content":{"parts":[{"text":"secret","thought":true},{"text":"$text"}]},"finishReason":"STOP"}]}"""

    @Test fun `sends picture and question and returns the tip without thoughts`() {
        assertEquals(LookResult.Tip("ការពារស្ដេច", 0.0), look(200, answer("ការពារស្ដេច")))
        val sent = server.takeRequest()
        assertEquals("/v1beta/models/gemini-3.8-flash:generateContent", sent.path)
        assertEquals("AIzaTest", sent.getHeader("x-goog-api-key"))
        val parts = JSONObject(sent.body.readUtf8()).getJSONArray("contents").getJSONObject(0).getJSONArray("parts")
        assertEquals("AQID", parts.getJSONObject(0).getJSONObject("inline_data").getString("data"))
        assertTrue(parts.getJSONObject(1).getString("text").contains("My question: why?"))
    }

    @Test fun `silent answer`() = assertEquals(LookResult.Silent(0.0), look(200, answer("NOTHING")))

    @Test fun `failures are explained by kind`() {
        fun reason(status: Int, body: String) = (look(status, body) as LookResult.Failed).reason
        assertEquals(Failure.AUTH, reason(400, """{"error":{"message":"API key not valid."}}"""))
        assertEquals(Failure.OTHER, reason(400, """{"error":{"message":"Bad picture"}}"""))
        assertEquals(Failure.MODEL, reason(404, "{}"))
        assertEquals(Failure.RATE, reason(429, "{}"))
        assertEquals(Failure.BUSY, reason(503, "{}"))
        assertEquals(Failure.REFUSED, reason(200, """{"promptFeedback":{"blockReason":"SAFETY"}}"""))
        assertEquals(Failure.OTHER, reason(200, "<html>"))
        assertEquals(Failure.OTHER, reason(200, "{}"))
    }

    @Test fun `pasted keys are recognised`() {
        assertEquals(Provider.GEMINI, Settings.providerOf("AIzaSyA1234567890123456"))
        assertEquals(Provider.CLAUDE, Settings.providerOf("sk-ant-api03-1234567890"))
        assertNull(Settings.providerOf("hello"))
        assertNull(Settings.providerOf("AIzaSyA1234 567890123456"))
    }
}
