package com.imheng.screencoach

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.os.PowerManager
import android.provider.Settings.canDrawOverlays
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Keeps Claude connected for Telegram without a call and without sharing the screen. It lives in [Hands], which Android
 * itself keeps running. Only while the screen is on, to save the battery. During a call, [EyeService] has the
 * connection instead, because the relay talks to one phone only. Main thread only.
 */
class QuietLink(private val hands: Hands) : PhoneTools.Phone {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val settings = Settings(hands)
    private val tools = PhoneTools(this)
    private var link: Link? = null
    private var address = ""
    private var work: Job? = null
    private var frame: ControlFrame? = null

    private val screen = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = update()
    }

    fun start() {
        val changes = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
        }
        ContextCompat.registerReceiver(hands, screen, changes, ContextCompat.RECEIVER_NOT_EXPORTED)
        scope.launch { EyeService.state.map { it.running }.distinctUntilChanged().collect { update() } }
    }

    fun stop() {
        hands.unregisterReceiver(screen)
        disconnect()
        scope.cancel()
    }

    /** Connects or disconnects, whichever fits now. */
    fun update() {
        val relay = settings.relay
        val wanted = relay != null && telegramAllowed && !EyeService.state.value.running &&
            hands.getSystemService(PowerManager::class.java).isInteractive
        if (!wanted) return disconnect()
        val now = requireNotNull(relay).forPhone(settings.key)
        if (link != null && address == now) return
        disconnect()
        address = now
        TelegramNews.wake(hands)
        val job = SupervisorJob(scope.coroutineContext[Job]).also { work = it }
        link = Link(CoroutineScope(scope.coroutineContext + job), { _linked.value = it }) { tool, args ->
            settings.claudeWasHere = true
            if (hands.getSystemService(KeyguardManager::class.java).isKeyguardLocked) {
                Answer(error = "The phone is locked. The user has to unlock it first.")
            } else {
                tools.answer(tool, args)
            }
        }.apply { open(address) }
    }

    private fun disconnect() {
        link?.close()
        link = null
        // Also ends what Claude is doing at this moment.
        work?.cancel()
        work = null
        frame?.remove()
        _linked.value = false
    }

    override val context: Context get() = hands
    override val paused get() = false
    override val controlAllowed get() = settings.control && canDrawOverlays(hands)
    override val telegramAllowed get() = settings.telegram && controlAllowed
    override val onlyTelegram get() = true
    override val recent = Recent()

    override suspend fun talk(say: String, hangUp: Boolean) =
        Answer(error = "The user is not in a call. For talking they have to tap Start in Screen Coach.")

    override suspend fun look(hideEye: Boolean): Pair<Bitmap?, String> =
        null to "Pictures need screen sharing: the user has to tap Start in Screen Coach. read_screen and read_chat work without it."

    override fun showControl() = controlFrame().show()

    override suspend fun ask(question: String) = controlFrame().ask(question)

    private fun controlFrame() = frame ?: ControlFrame(hands, onStop = {
        settings.telegram = false
        disconnect()
    }).also { frame = it }

    companion object {
        private val _linked = MutableStateFlow(false)

        /** Claude can use Telegram on this phone right now, without a call. */
        val linked: StateFlow<Boolean> = _linked.asStateFlow()
    }
}
