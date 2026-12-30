package app.mynotes.cloud

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import app.mynotes.container
import app.mynotes.data.CloudAccount
import app.mynotes.data.SettingsStore
import app.mynotes.data.db.AppDatabase
import app.mynotes.data.files.LowStorageException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.IOException

enum class CloudStatus { OFF, WAITING, SYNCING, DONE, OFFLINE, SIGNED_OUT, FULL, PHONE_FULL, FAILED }

data class CloudState(val status: CloudStatus = CloudStatus.OFF, val report: SyncReport = SyncReport(), /** Changes still to be sent. */ val dirty: Int = 0, val done: Int = 0, val total: Int = 0) {
    /** Without the files that wait for Wi-Fi. */
    val toSend get() = (dirty - report.held).coerceAtLeast(0)
}

/**
 * Decides when to synchronise: soon after a change, at once when the cloud reports something while the app is
 * open, and with a job of Android when the app is closed. Off, and without any connection, until the user
 * sets it up.
 */
class Cloud(
    private val app: Context, private val settings: SettingsStore, private val db: AppDatabase, private val engine: SyncEngine,
    private val scope: CoroutineScope, private val now: () -> Long = System::currentTimeMillis,
) {
    private val http by lazy { CloudApi.client() }
    private val network: ConnectivityManager? = app.getSystemService(ConnectivityManager::class.java)
    private val _state = MutableStateFlow(CloudState())
    val state: StateFlow<CloudState> = _state
    private val visible = MutableStateFlow(false)
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private val one = Mutex()
    private var running: Job? = null

    fun api(a: CloudAccount) = CloudApi(http, a.url, a.token)
    fun setVisible(on: Boolean) { visible.value = on }

    fun start() {
        if (running != null) return
        running = scope.launch {
            launch { db.sync().observeDirty().collect { n -> _state.value = _state.value.copy(dirty = n) } }
            settings.cloud.map { it?.let { a -> a.url to a.token } }.distinctUntilChanged().collectLatest { at ->
                val a = settings.cloudNow()
                if (at == null || a == null) { if (_state.value.status != CloudStatus.SIGNED_OUT) _state.value = CloudState(dirty = _state.value.dirty); cancelJobs(); return@collectLatest }
                _state.value = _state.value.copy(status = CloudStatus.WAITING)
                schedule(PERIODIC)
                // Whatever is written while the app is closing is sent by a job, even if the app is stopped.
                launch { db.sync().observeDirty().map { it > 0 }.distinctUntilChanged().collect { if (it) schedule(ONCE) } }
                visible.collectLatest { v -> if (v) follow(a) }
            }
        }
    }

    /** While the app is open: listens to the cloud and sends changes shortly after they were made. */
    private suspend fun follow(a: CloudAccount): Unit = kotlinx.coroutines.coroutineScope {
        val cb = object : ConnectivityManager.NetworkCallback() { override fun onAvailable(network: Network) { wake.trySend(Unit) } }
        network?.registerDefaultNetworkCallback(cb)
        val lost = Channel<Unit>(Channel.CONFLATED); var socket: WebSocket? = null
        try {
            launch { db.sync().observeDirty().combine(settings.cloud.map { it?.wifiOnly }.distinctUntilChanged()) { n, _ -> n }.collectLatest { if (it > 0) { delay(2_500); wake.trySend(Unit) } } }
            launch {
                var pause = 2_000L
                while (true) {
                    socket = api(a).live(object : WebSocketListener() {
                        override fun onMessage(webSocket: WebSocket, text: String) { pause = 2_000; wake.trySend(Unit) }
                        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null); lost.trySend(Unit) }
                        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { lost.trySend(Unit) }
                    })
                    lost.receive(); delay(pause); pause = (pause * 2).coerceAtMost(5 * 60_000)
                }
            }
            launch { var wait = 5_000L; while (true) { val ok = sync(); if (ok) { wait = 5_000; wake.receive() } else { withTimeoutOrNull(wait) { wake.receive() }; delay(1_000); wait = (wait * 2).coerceAtMost(5 * 60_000) } } }
            awaitCancellation()
        } finally { network?.unregisterNetworkCallback(cb); socket?.cancel() }
    }

    private fun unmetered(): Boolean = network?.getNetworkCapabilities(network.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) ?: true

    /** One complete round. False if it has to be tried again later. */
    suspend fun sync(): Boolean = one.withLock {
        val a = settings.cloudNow() ?: return true
        _state.value = _state.value.copy(status = CloudStatus.SYNCING, done = 0, total = 0)
        val (status, report) = try {
            val r = engine.run(api(a), !a.wifiOnly || unmetered()) { d, t -> _state.value = _state.value.copy(done = d, total = t) }
            settings.setLastSync(now()); CloudStatus.DONE to r
        } catch (e: CancellationException) { _state.value = _state.value.copy(status = CloudStatus.WAITING); throw e
        } catch (e: CloudException) {
            when (e.code) { "signed_out" -> CloudStatus.SIGNED_OUT; "full" -> CloudStatus.FULL; else -> CloudStatus.FAILED } to _state.value.report
        } catch (e: LowStorageException) { CloudStatus.PHONE_FULL to _state.value.report
        } catch (e: IOException) { CloudStatus.OFFLINE to _state.value.report
        } catch (e: IllegalArgumentException) { CloudStatus.FAILED to _state.value.report }
        _state.value = _state.value.copy(status = status, report = report)
        if (status == CloudStatus.SIGNED_OUT) settings.clearCloud()
        status == CloudStatus.DONE || status == CloudStatus.SIGNED_OUT
    }

    fun syncSoon() { wake.trySend(Unit) }

    /** [setup] is needed only to create the account. Throws [CloudException] or [IOException] in words the screen understands. */
    suspend fun signIn(url: String, password: String, setup: String?) {
        val api = CloudApi(http, url); val name = listOf(Build.MANUFACTURER, Build.MODEL).joinToString(" ").trim().ifEmpty { "Android" }
        val s = if (setup != null) api.create(setup, password, name) else api.login(password, name)
        // Everything is compared once, so notes that exist on both sides are not doubled.
        engine.reset()
        settings.setCloud(url, s.token)
        _state.value = _state.value.copy(status = CloudStatus.WAITING)
    }
    suspend fun hasAccount(url: String): Boolean = CloudApi(http, url).hasAccount()

    /** The notes stay on this phone and in the cloud; they only stop following each other. */
    suspend fun signOut() {
        val a = settings.cloudNow()
        settings.clearCloud(); _state.value = CloudState()
        if (a != null) try { withTimeoutOrNull(10_000) { api(a).signOut() } } catch (e: IOException) { /* the server forgets the phone when it is removed from the list */ }
    }

    suspend fun erase(password: String) { settings.cloudNow()?.let { api(it).erase(password) }; settings.clearCloud(); _state.value = CloudState() }

    private fun schedule(id: Int) {
        val js = app.getSystemService(JobScheduler::class.java) ?: return
        if (js.getPendingJob(id) != null) return
        val b = JobInfo.Builder(id, ComponentName(app, SyncJob::class.java)).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
        js.schedule(if (id == PERIODIC) b.setPeriodic(6 * 3600_000L).setRequiresBatteryNotLow(true).build() else b.setMinimumLatency(15_000).setBackoffCriteria(60_000, JobInfo.BACKOFF_POLICY_EXPONENTIAL).build())
    }
    private fun cancelJobs() { app.getSystemService(JobScheduler::class.java)?.run { cancel(PERIODIC); cancel(ONCE) } }

    private companion object { const val PERIODIC = 1; const val ONCE = 2 }
}

/** Synchronises when the app is closed. Android starts it when there is a network. */
class SyncJob : JobService() {
    private var job: Job? = null
    override fun onStartJob(p: JobParameters): Boolean {
        val c = container
        job = c.scope.launch { val ok = c.cloud.sync(); jobFinished(p, !ok) }
        return true
    }
    override fun onStopJob(p: JobParameters): Boolean { job?.cancel(); return true }
}
