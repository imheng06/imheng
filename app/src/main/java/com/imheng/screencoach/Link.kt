package com.imheng.screencoach

import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** What goes back to Claude: words, pictures (JPEG, base64) or the reason why something is not possible. */
class Answer(val text: String? = null, val pictures: List<String> = emptyList(), val error: String? = null)

/**
 * The connection to the user's own relay, through which Claude's app can use this phone as a tool. It is the only place
 * in the app that uses the internet. Main thread only.
 */
class Link(
    private val scope: CoroutineScope,
    private val onConnected: (Boolean) -> Unit,
    private val answer: suspend (tool: String, args: JSONObject) -> Answer,
) {
    private val http = OkHttpClient.Builder().readTimeout(0, TimeUnit.SECONDS).pingInterval(40, TimeUnit.SECONDS).build()
    private var socket: WebSocket? = null
    private var retry: Job? = null
    private var waitMs = FIRST_WAIT_MS
    private var closed = false

    /** What Claude waits for at the moment, by the id of the question. */
    private val answering = mutableMapOf<String, Job>()

    fun open(address: String) {
        socket = http.newWebSocket(Request.Builder().url(address).build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) = onMain {
                waitMs = FIRST_WAIT_MS
                onConnected(true)
            }

            override fun onMessage(webSocket: WebSocket, text: String) = onMain {
                val message = JSONObject(text)
                if (message.has("cancel")) answering[message.getString("cancel")]?.cancel() else reply(webSocket, message)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = lost(address)

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = lost(address)
        })
    }

    private fun reply(webSocket: WebSocket, question: JSONObject) {
        val id = question.getString("id")
        answering[id] = scope.launch {
            val reply = try {
                answer(question.getString("tool"), question.optJSONObject("args") ?: JSONObject())
            } catch (e: CancellationException) {
                Answer(error = "This call was replaced by a newer one.")
            } catch (e: JSONException) {
                Answer(error = "This input does not fit: ${e.message}")
            }
            webSocket.send(reply.toJson(id).toString())
            answering.remove(id)
        }
    }

    private fun onMain(action: suspend () -> Unit) {
        scope.launch { action() }
    }

    /** Tries again, first quickly and then less and less often, to save the battery. */
    private fun lost(address: String) = onMain {
        if (closed || retry?.isActive == true) return@onMain
        onConnected(false)
        retry = scope.launch {
            delay(waitMs)
            waitMs = minOf(waitMs * 2, LONGEST_WAIT_MS)
            if (!closed) open(address)
        }
    }

    /** Connects once, so that the relay knows its phone before Claude comes. False if that is not possible now. */
    suspend fun introduce(address: String): Boolean = suspendCancellableCoroutine { done ->
        closed = true
        socket = http.newWebSocket(Request.Builder().url(address).build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.close(1000, null)
                if (done.isActive) done.resume(true)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (done.isActive) done.resume(false)
            }
        })
    }

    fun close() {
        closed = true
        retry?.cancel()
        socket?.close(1000, null)
        http.dispatcher.executorService.shutdown()
    }

    private fun Answer.toJson(id: String) = JSONObject().put("id", id).putOpt("text", text).putOpt("error", error)
        .put("images", JSONArray(pictures.map { JSONObject().put("data", it) }))

    private companion object {
        const val FIRST_WAIT_MS = 2_000L
        const val LONGEST_WAIT_MS = 60_000L
    }
}
