package app.mynotes.cloud

import app.mynotes.security.Vault
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.IOException
import java.util.concurrent.TimeUnit

/** The cloud answered, but not with what was asked for. [code] is one of the words in cloud/src/workspace.js. */
class CloudException(val code: String) : IOException("Cloud: $code")

@Serializable data class CloudItem(val key: String, val ver: Long, val data: String? = null)
@Serializable data class Changes(val items: List<CloudItem>, val more: Boolean, val seq: Long, /** Large changes by the AI that wait for the user. */ val held: Int = 0)
@Serializable data class PushResult(val key: String? = null, val status: String, val ver: Long = 0, val data: String? = null)
@Serializable data class CloudDevice(val id: String, val name: String, val created: Long, val seen: Long, val current: Boolean)
@Serializable data class CloudInfo(val seq: Long, val bytes: Long, val notes: Int, val files: Long, val devices: List<CloudDevice>, val fileBytes: Long = 0, val fileSpace: Long = 0)
@Serializable data class AiConnection(val id: String, val client: String, val created: Long, val seen: Long, val write: Boolean, val folders: List<String>? = null)
@Serializable data class AiAction(val id: Long, val at: Long, val client: String, val tool: String, val summary: String, val ok: Boolean, val undoable: Boolean, val undone: Boolean, /** The one note it was about. */ val note: String? = null)
/** A change to many notes at once. Nothing happens until the user allows it. */
@Serializable data class AiRequest(val id: Long, val at: Long, val client: String, val tool: String, val summary: String, val count: Int)
@Serializable data class AiAnswer(val done: Boolean, val message: String? = null)
@Serializable internal data class AiHistory(val log: List<AiAction>)
@Serializable data class AiInfo(val on: Boolean, val grants: List<AiConnection>, val log: List<AiAction>, val held: List<AiRequest> = emptyList())
@Serializable data class AiCode(val code: String, val seconds: Int)
/** What the assistant wrote. [cut] means that it stopped at the longest allowed answer; [used] of [limit] is today's use. */
@Serializable data class AssistReply(val text: String, val cut: Boolean = false, val used: Int = 0, val limit: Int = 0)
@Serializable internal data class Hello(val app: String, val api: Int, val account: Boolean)
@Serializable internal data class Session(val token: String, val device: String)
@Serializable internal data class Missing(val missing: List<String>)
@Serializable internal data class Pushed(val results: List<PushResult>, val seq: Long)
@Serializable internal data class Undone(val copies: Int)
@Serializable private data class Problem(val error: String = "server")

/** Talks to the user's own cloud server. Holds no state besides the address and the sign-in of this phone. */
class CloudApi(private val http: OkHttpClient, val url: String, private val token: String? = null) {
    private val json = Json { ignoreUnknownKeys = true }

    private suspend fun raw(method: String, path: String, body: RequestBody? = null): Response = withContext(Dispatchers.IO) {
        val b = Request.Builder().url("$url/api/$path").method(method, body ?: if (method == "GET") null else ByteArray(0).toRequestBody())
        if (token != null) b.header("Authorization", "Bearer $token")
        val r = runInterruptible { http.newCall(b.build()).execute() }
        if (!r.isSuccessful) r.use { throw CloudException(try { json.decodeFromString(Problem.serializer(), it.body.string()).error } catch (e: IllegalArgumentException) { "server" }) }
        r
    }

    private suspend fun <T> call(method: String, path: String, s: KSerializer<T>, body: JsonObject? = null): T =
        raw(method, path, body?.toString()?.toRequestBody(JSON)).use { r ->
            val t = withContext(Dispatchers.IO) { r.body.string() }
            try { json.decodeFromString(s, t) } catch (e: IllegalArgumentException) { throw CloudException("server") }
        }
    private suspend fun send(method: String, path: String, body: JsonObject? = null) { raw(method, path, body?.toString()?.toRequestBody(JSON)).close() }

    /** True if this server has an account already. */
    suspend fun hasAccount(): Boolean = try { call("GET", "hello", Hello.serializer()).let { if (it.app != "mynotes" || it.api != 1) throw CloudException("not_mynotes"); it.account } } catch (e: CloudException) { throw CloudException("not_mynotes") }
    internal suspend fun create(setup: String, password: String, device: String): Session = call("POST", "account", Session.serializer(), buildJsonObject { put("setup", setup.trim()); put("auth", derive(password)); put("name", device) })
    internal suspend fun login(password: String, device: String): Session = call("POST", "login", Session.serializer(), buildJsonObject { put("auth", derive(password)); put("name", device) })
    suspend fun changePassword(new: String) = send("POST", "password", buildJsonObject { put("auth", derive(new)) })
    suspend fun erase(password: String) = send("POST", "erase", buildJsonObject { put("auth", derive(password)) })
    suspend fun info(): CloudInfo = call("GET", "account", CloudInfo.serializer())
    suspend fun signOut(device: String = "current") = send("DELETE", "devices/$device")

    suspend fun changes(since: Long): Changes = call("GET", "changes?since=$since", Changes.serializer())
    suspend fun push(list: List<Triple<String, Long, String?>>): List<PushResult> = call("POST", "push", Pushed.serializer(), buildJsonObject {
        put("changes", JsonArray(list.map { (k, base, data) -> buildJsonObject { put("key", k); put("base", base); put("data", data?.let(::JsonPrimitive) ?: JsonNull) } }))
    }).results
    suspend fun missing(hashes: List<String>): Set<String> = call("POST", "files", Missing.serializer(), buildJsonObject { put("hashes", JsonArray(hashes.map(::JsonPrimitive))) }).missing.toSet()
    suspend fun upload(hash: String, part: Int, parts: Int, size: Long, data: ByteArray, length: Int) = send2("file/$hash/$part?parts=$parts&size=$size", data.toRequestBody(BYTES, 0, length))
    private suspend fun send2(path: String, body: RequestBody) { raw("PUT", path, body).close() }
    /** One part of a file and the number of parts it has. */
    suspend fun download(hash: String, part: Int): Pair<ByteArray, Int> = raw("GET", "file/$hash/$part").use { r -> withContext(Dispatchers.IO) { r.body.bytes() } to (r.header("x-parts")?.toIntOrNull() ?: throw CloudException("server")) }

    suspend fun ai(): AiInfo = call("GET", "ai", AiInfo.serializer())
    suspend fun setAi(on: Boolean) = send("POST", "ai", buildJsonObject { put("on", on) })
    suspend fun aiCode(): AiCode = call("POST", "ai/code", AiCode.serializer())
    suspend fun allow(id: String, write: Boolean, folders: List<String>?) = send("POST", "ai/grants/$id", buildJsonObject { put("write", write); put("folders", folders?.let { l -> JsonArray(l.map(::JsonPrimitive)) } ?: JsonNull) })
    suspend fun revoke(id: String) = send("DELETE", "ai/grants/$id")
    /** What the AI read or changed in one note. */
    suspend fun history(noteId: String): List<AiAction> = call("GET", "ai/note/$noteId", AiHistory.serializer()).log
    /** [free] also lets this connection make large changes for the next ten minutes. */
    suspend fun decide(id: Long, allow: Boolean, free: Boolean = false): AiAnswer = call("POST", "ai/held/$id", AiAnswer.serializer(), buildJsonObject { put("allow", allow); if (free) put("minutes", 10) })
    suspend fun undo(id: Long): Int = call("POST", "ai/undo/$id", Undone.serializer()).copies
    /** Long texts and pictures take the AI up to a minute or two. */
    internal suspend fun assist(kind: String, body: JsonObject): AssistReply = CloudApi(patient, url, token).call("POST", "assist/$kind", AssistReply.serializer(), body)
    private val patient by lazy { http.newBuilder().readTimeout(180, TimeUnit.SECONDS).build() }
    suspend fun clearLog() = send("DELETE", "ai/log")

    fun live(l: WebSocketListener): WebSocket = http.newWebSocket(Request.Builder().url("$url/api/live").header("Authorization", "Bearer $token").build(), l)

    /** What proves the password to the server. The password itself stays on the phone. */
    private suspend fun derive(password: String): String = withContext(Dispatchers.Default) {
        Vault.derive(password, "mynotes-cloud:${url.toHttpUrlOrNull()!!.host}".toByteArray(), 600_000).joinToString("") { "%02x".format(it) }
    }

    companion object {
        private val JSON = "application/json".toMediaType()
        private val BYTES = "application/octet-stream".toMediaType()

        fun client(): OkHttpClient = OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).writeTimeout(120, TimeUnit.SECONDS).pingInterval(4, TimeUnit.MINUTES).followRedirects(false).build()

        /** Turns what the user typed into a server address, or null. */
        fun address(s: String, allowPlainHttp: Boolean = false): String? {
            val t = s.trim().trimEnd('/')
            val u: HttpUrl = (if ("://" in t) t else "https://$t").toHttpUrlOrNull() ?: return null
            if (!(u.isHttps || allowPlainHttp) || '.' !in u.host || u.username.isNotEmpty()) return null
            return u.newBuilder().encodedPath("/").query(null).fragment(null).build().toString().trimEnd('/')
        }
    }
}
