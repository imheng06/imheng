package com.imheng.screencoach

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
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

    fun open(address: String) {
        socket = http.newWebSocket(Request.Builder().url(address).build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) = onMain {
                waitMs = FIRST_WAIT_MS
                onConnected(true)
            }

            override fun onMessage(webSocket: WebSocket, text: String) = onMain {
                val question = JSONObject(text)
                val reply = answer(question.getString("tool"), question.optJSONObject("args") ?: JSONObject())
                webSocket.send(reply.toJson(question.getLong("id")).toString())
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = lost(address)

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = lost(address)
        })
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

    fun close() {
        closed = true
        retry?.cancel()
        socket?.close(1000, null)
        http.dispatcher.executorService.shutdown()
    }

    private fun Answer.toJson(id: Long) = JSONObject().put("id", id).putOpt("text", text).putOpt("error", error)
        .put("images", JSONArray(pictures.map { JSONObject().put("data", it) }))

    private companion object {
        const val FIRST_WAIT_MS = 2_000L
        const val LONGEST_WAIT_MS = 60_000L
    }
}
