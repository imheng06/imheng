package com.imheng.screencoach

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before

/** A phone that is connected to a fake relay, which asks for what Claude would ask for. */
abstract class LinkedPhoneTest : PhoneTest() {
    private val relay = MockWebServer()
    private val answers = LinkedBlockingQueue<JSONObject>()
    protected val connections = LinkedBlockingQueue<WebSocket>()
    protected lateinit var socket: WebSocket
    private var lastId = 0

    @Before fun connectToTheRelay() {
        repeat(4) {
            relay.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) = connections.put(webSocket)
                override fun onMessage(webSocket: WebSocket, text: String) = answers.put(JSONObject(text))
                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    webSocket.close(1000, null)
                }
            }))
        }
        relay.start()
        Settings(app).relay = Relay("127.0.0.1:${relay.port}")
        openApp()
        beforeStart()
        goOnline()
    }

    protected open fun goOnline() = startSharing()

    protected fun startSharing() {
        start()
        socket = nextConnection()
        waitUntil("not shown as connected") { EyeService.state.value.linked }
    }

    protected fun switchHandsOn() {
        device.executeShellCommand("settings put secure enabled_accessibility_services ${app.packageName}/${Hands::class.java.name}")
        device.executeShellCommand("settings put secure accessibility_enabled 1")
        waitUntil("the hands are not switched on") { Hands.current != null }
    }

    protected open fun beforeStart() = Unit

    @After fun stopTheRelay() {
        stop()
        relay.shutdown()
    }

    /** Only with the key of this phone. */
    protected fun nextConnection(): WebSocket {
        val connection = requireNotNull(connections.poll(30 * slow, TimeUnit.SECONDS)) { "the phone did not connect" }
        assertEquals("/phone/${Settings(app).key}", relay.takeRequest().path)
        return connection
    }

    /** Claude calls a tool. Returns at once. */
    protected fun send(tool: String, vararg args: Pair<String, Any>): String {
        val id = "question ${++lastId}"
        assertTrue(socket.send(JSONObject().put("id", id).put("tool", tool).put("args", JSONObject(args.toMap())).toString()))
        return id
    }

    /** Null if there is no answer yet. */
    protected fun answerTo(id: String, seconds: Long = 25): JSONObject? {
        val end = System.currentTimeMillis() + seconds * 1000 * slow
        while (true) {
            val answer = answers.poll(maxOf(0, end - System.currentTimeMillis()), TimeUnit.MILLISECONDS) ?: return null
            if (answer.getString("id") == id) return answer
        }
    }

    protected fun ask(tool: String, vararg args: Pair<String, Any>, meanwhile: () -> Unit = {}): JSONObject {
        val id = send(tool, *args)
        meanwhile()
        return answerTo(id) ?: throw AssertionError("no answer to $tool")
    }

    protected fun JSONObject.text(): String = if (has("text")) getString("text") else throw AssertionError("refused: ${optString("error")}")

    protected fun JSONObject.pictures(): List<Bitmap> = getJSONArray("images").let { all ->
        List(all.length()) {
            val jpeg = Base64.decode(all.getJSONObject(it).getString("data"), Base64.DEFAULT)
            requireNotNull(BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)) { "not a picture" }
        }
    }
}
