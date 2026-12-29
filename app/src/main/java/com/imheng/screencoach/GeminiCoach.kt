package com.imheng.screencoach

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Base64
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Google's Gemini API, which has a free tier. */
class GeminiCoach(private val apiKey: String, private val baseUrl: String = GOOGLE) : Coach {

    override fun look(request: LookRequest): LookResult {
        var connection: HttpURLConnection? = null
        return try {
            connection = URL("$baseUrl/v1beta/models/${request.model.id}:generateContent").openConnection() as HttpURLConnection
            connection.requestMethod = "POST"
            connection.connectTimeout = 15_000
            connection.readTimeout = 60_000
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.setRequestProperty("x-goog-api-key", apiKey)
            connection.outputStream.use { it.write(body(request).toString().toByteArray()) }

            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (status in 200..299) read(JSONObject(text)) else LookResult.Failed(classify(status, text), "HTTP $status")
        } catch (e: IOException) {
            LookResult.Failed(Failure.NETWORK, e.javaClass.simpleName)
        } catch (e: JSONException) {
            LookResult.Failed(Failure.OTHER, "unreadable answer")
        } finally {
            connection?.disconnect()
        }
    }

    override fun close() = Unit

    private fun body(r: LookRequest): JSONObject {
        val image = JSONObject().put("mime_type", "image/jpeg").put("data", Base64.getEncoder().encodeToString(r.jpeg))
        val parts = JSONArray().put(JSONObject().put("inline_data", image)).put(JSONObject().put("text", Prompts.user(r)))
        val system = JSONArray().put(JSONObject().put("text", Prompts.system(r.mode, r.language)))
        return JSONObject()
            .put("systemInstruction", JSONObject().put("parts", system))
            .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", parts)))
            .put("generationConfig", JSONObject().put("maxOutputTokens", 8000))
    }

    private fun read(json: JSONObject): LookResult {
        if (json.optJSONObject("promptFeedback")?.has("blockReason") == true) return refused()
        val candidate = json.optJSONArray("candidates")?.optJSONObject(0)
        val parts = candidate?.optJSONObject("content")?.optJSONArray("parts") ?: JSONArray()
        val text = (0 until parts.length()).map { parts.getJSONObject(it) }
            .filterNot { it.optBoolean("thought") }
            .joinToString("") { it.optString("text") }
        if (text.isBlank() && candidate?.optString("finishReason") in BLOCKED) return refused()
        return Prompts.read(text, 0.0)
    }

    private fun refused() = LookResult.Failed(Failure.REFUSED, "blocked")

    companion object {
        const val GOOGLE = "https://generativelanguage.googleapis.com"
        private val BLOCKED = setOf("SAFETY", "PROHIBITED_CONTENT", "BLOCKLIST", "SPII", "RECITATION")

        internal fun classify(status: Int, body: String): Failure = when {
            // Google answers a wrong key with 400, not 401.
            status == 401 || status == 403 || body.contains("API key", ignoreCase = true) -> Failure.AUTH
            status == 429 -> Failure.RATE
            status == 404 -> Failure.MODEL
            status >= 500 -> Failure.BUSY
            else -> Failure.OTHER
        }
    }
}
