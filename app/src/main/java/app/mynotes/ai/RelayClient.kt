package app.mynotes.ai

import android.net.ConnectivityManager
import android.net.Network
import app.mynotes.data.AiGrant
import app.mynotes.data.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.TimeUnit

enum class LinkState { OFF, CONNECTING, ONLINE, WRONG_KEY, UNREACHABLE }

/** A one-time code that the user types into the page Claude opens. */
data class PairingCode(val code: String, val expiresAt: Long, val attemptsLeft: Int = 5)

/**
 * Keeps one outgoing connection to the user's own relay while Claude Integration is on. The phone never
 * listens for incoming connections. Nothing is sent except answers to permitted requests.
 */
class RelayClient(
    private val settings: SettingsStore, private val tools: AiTools, private val connectivity: ConnectivityManager?,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val _state = MutableStateFlow(LinkState.OFF)
    val state: StateFlow<LinkState> = _state
    private val _pairing = MutableStateFlow<PairingCode?>(null)
    val pairing: StateFlow<PairingCode?> = _pairing

    // The ping keeps mobile networks from dropping the idle connection and detects a dead one.
    private val http by lazy { OkHttpClient.Builder().pingInterval(4, TimeUnit.MINUTES).connectTimeout(20, TimeUnit.SECONDS).build() }
    private val wake = Channel<Unit>(Channel.CONFLATED)

    fun startPairing(): PairingCode = PairingCode("%08d".format(SecureRandom().nextInt(100_000_000)), now() + 5 * 60_000).also { _pairing.value = it }
    fun cancelPairing() { _pairing.value = null }

    /** Runs until cancelled; reconnects with growing pauses, or at once when a network appears. */
    fun launchIn(scope: CoroutineScope): Job = scope.launch {
        val cb = object : ConnectivityManager.NetworkCallback() { override fun onAvailable(network: Network) { wake.trySend(Unit) } }
        connectivity?.registerDefaultNetworkCallback(cb)
        try {
            settings.ai.map { Triple(it.enabled && it.configured, it.relayUrl, it.relayKey) }.distinctUntilChanged().collectLatest { (on, url, key) ->
                if (!on) { _state.value = LinkState.OFF; return@collectLatest }
                var pause = 1_000L
                while (true) {
                    _state.value = LinkState.CONNECTING
                    val started = now()
                    val wrongKey = session(url, key)
                    _state.value = if (wrongKey) LinkState.WRONG_KEY else LinkState.UNREACHABLE
                    if (now() - started > 60_000) pause = 1_000
                    while (wake.tryReceive().isSuccess) Unit
                    if (wrongKey) delay(5 * 60_000) else withTimeoutOrNull(pause) { wake.receive() }
                    pause = (pause * 2).coerceAtMost(5 * 60_000)
                }
            }
        } finally {
            connectivity?.unregisterNetworkCallback(cb)
            _state.value = LinkState.OFF
            _pairing.value = null
        }
    }

    /** One connection from start to end. Returns true if the relay rejected the key. */
    private suspend fun session(url: String, key: String): Boolean {
        val incoming = Channel<String>(Channel.UNLIMITED)
        var rejected = false
        val request = Request.Builder().url(url.trimEnd('/') + "/device").header("Authorization", "Bearer $key").build()
        val ws = http.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { incoming.trySend("") }
            override fun onMessage(webSocket: WebSocket, text: String) { incoming.trySend(text) }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null); incoming.close() }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { incoming.close() }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { rejected = response?.code == 401; incoming.close() }
        })
        val scope = CoroutineScope(kotlin.coroutines.coroutineContext + Job(kotlin.coroutines.coroutineContext[Job]))
        try {
            for (m in incoming) {
                if (m.isEmpty()) {
                    _state.value = LinkState.ONLINE
                    // Sent again whenever a connection is revoked, so the relay forgets its tokens too.
                    scope.launch { settings.ai.map { it.grants }.distinctUntilChanged().collectLatest { ws.send(hello(it)) } }
                } else scope.launch { handle(m)?.let { ws.send(it) } }
            }
        } finally {
            scope.coroutineContext[Job]?.cancel()
            ws.close(1000, null)
            ws.cancel()
        }
        return rejected
    }

    private fun hello(grants: List<AiGrant>) = buildJsonObject {
        put("t", "hello"); put("v", 1)
        putJsonArray("grants") { grants.forEach { add(it.id) } }
        put("tools", AiTools.definitions)
    }.toString()

    internal suspend fun handle(message: String): String? {
        val m = try { Json.parseToJsonElement(message).jsonObject } catch (e: IllegalArgumentException) { return null }
        fun s(k: String) = m[k]?.jsonPrimitive?.content.orEmpty()
        return when (s("t")) {
            "call" -> {
                val r = tools.call(s("grant"), s("tool"), m["args"] as? JsonObject ?: JsonObject(emptyMap()))
                buildJsonObject { put("t", "result"); put("id", s("id")); put("ok", r.ok); put("text", r.text) }.toString()
            }
            "pair" -> {
                val grant = pair(s("code"), s("client"))
                buildJsonObject { put("t", "result"); put("id", s("id")); put("ok", grant != null); put("text", grant.orEmpty()) }.toString()
            }
            else -> null
        }
    }

    private suspend fun pair(code: String, client: String): String? {
        val p = _pairing.value ?: return null
        if (now() > p.expiresAt || p.attemptsLeft <= 0) { _pairing.value = null; return null }
        if (!MessageDigest.isEqual(code.filter { it.isDigit() }.encodeToByteArray(), p.code.encodeToByteArray())) {
            _pairing.value = if (p.attemptsLeft <= 1) null else p.copy(attemptsLeft = p.attemptsLeft - 1)
            return null
        }
        _pairing.value = null
        val g = AiGrant(UUID.randomUUID().toString(), client.filter { !it.isISOControl() }.take(60).ifBlank { "Claude" }, now())
        settings.addGrant(g)
        return g.id
    }

    companion object {
        /** Reads a connection code of the form `https://relay-address#key`. Null if it is not one. */
        fun parseConnection(s: String, allowPlainHttp: Boolean = false): Pair<String, String>? {
            val t = s.trim()
            val key = t.substringAfter('#', "")
            val url = t.substringBefore('#').trimEnd('/').toHttpUrlOrNull() ?: return null
            if (key.length < 32 || !(url.isHttps || allowPlainHttp)) return null
            return url.toString().trimEnd('/') to key
        }
    }
}
