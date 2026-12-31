package com.imheng.screencoach

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.provider.Settings.canDrawOverlays
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.IntentCompat
import java.io.IOException
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** What the main screen, the eye and the notification show. */
data class EyeState(
    val running: Boolean = false,
    val paused: Boolean = false,
    val eyeShown: Boolean = false,
    /** The connection to the relay stands, so Claude's app can use this phone. */
    val linked: Boolean = false,
    val call: Call = Call.AWAY,
)

/**
 * Keeps the green eye on top of other apps from Start to Stop, and shows the notification that Android requires. It goes
 * on while the eye is hidden.
 *
 * Once the user has connected Claude, a tap on the eye means speaking with it, and during the call the last seconds of the
 * screen are kept in memory for it. Before that, a tap takes one picture and hands it to the user's Claude app.
 */
class EyeService : Service(), Overlay.Actions, PhoneTools.Phone, Conversation.Host {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    internal var grabber: ScreenGrabber? = null

    /** Null until the user allows it. Without the eye, the notification is the place to tap. */
    private var overlay: Overlay? = null
    private var asking: Job? = null

    private var link: Link? = null
    private var frame: ControlFrame? = null
    private val tools = PhoneTools(this)
    private val voice by lazy { Voice(this) }
    private val conversation by lazy { Conversation(scope, voice, this) }
    private val settings by lazy { Settings(this) }
    private val capturing = Mutex()
    override val recent = Recent()

    /** Replaced only by the on-device test, to act like a phone that blocks this. */
    internal var openActivity: (Intent) -> Unit = ::startActivity

    // Start, stop and recovery.

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when {
            intent?.action == ACTION_START -> if (grabber == null) start(intent)
            intent?.action == ACTION_PAUSE && grabber != null -> onPauseClicked()
            intent?.action == ACTION_EYE && grabber != null -> showOrHideEye()
            intent?.action == ACTION_TALK && grabber != null -> conversation.onTap()
            else -> {
                // Stop, or Android ended the app to free memory and now starts it again. The eye cannot simply come
                // back then: Android wants a new permission to see the screen, so the user is told.
                if (intent == null) tellStopped()
                stopSelf()
            }
        }
        return START_STICKY
    }

    private fun start(intent: Intent) = try {
        createChannels()
        // Android requires the notification to be showing before capture begins.
        // The microphone is used only while the eye is red. Android lets only a service that says so hear the user in a game.
        val microphone = if (Build.VERSION.SDK_INT >= 30 && canHear(this)) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0
        ServiceCompat.startForeground(
            this, RUNNING_ID, runningNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION or microphone,
        )
        notifications().cancel(STOPPED_ID)
        ClaudeApp.forgetPictures(this)

        val consent = requireNotNull(IntentCompat.getParcelableExtra(intent, EXTRA_CONSENT, Intent::class.java))
        val projection = getSystemService(MediaProjectionManager::class.java)
            .getMediaProjection(Activity.RESULT_OK, consent)
        grabber = ScreenGrabber(this, projection) {
            // For example because the phone was locked: newer Android versions then end screen sharing.
            tellStopped()
            stopSelf()
        }

        if (canDrawOverlays(this)) overlay = Overlay(this, this).apply { show() }
        current = this
        change(EyeState(running = true, eyeShown = overlay != null))
        connect()
        if (settings.canCall) call() else say(readyText())
    } catch (e: RuntimeException) {
        Toast.makeText(this, getString(R.string.err_other, e.message ?: e.javaClass.simpleName), Toast.LENGTH_LONG).show()
        stopSelf()
    }

    override fun onDestroy() {
        current = null
        _state.value = EyeState()
        scope.cancel()
        link?.close()
        voice.close()
        frame?.remove()
        overlay?.remove()
        grabber?.stop()
        super.onDestroy()
    }

    // Controls, from the card next to the eye, the notification and the main screen.

    override fun onStopClicked() = stopSelf()

    override fun onHideClicked() = showOrHideEye()

    override fun onTalkClicked() = when {
        state.value.paused -> onEyeHeld()
        !settings.canCall -> startActivity(MainActivity.openIntent(this))
        conversation.isHere -> conversation.onTap()
        else -> call()
    }

    override fun onEyeHeld() {
        overlay?.showControls(getString(if (state.value.paused) R.string.paused else R.string.controls))
    }

    /** While paused no picture can be taken, whatever the user taps. */
    override fun onPauseClicked() {
        val paused = !state.value.paused
        if (paused) {
            asking?.cancel()
            conversation.hush()
        }
        recent.forget()
        change(state.value.copy(paused = paused))
        say(if (paused) getString(R.string.paused) else readyText())
    }

    fun showOrHideEye() {
        if (state.value.eyeShown) {
            overlay?.remove()
            change(state.value.copy(eyeShown = false))
            say(getString(R.string.eye_hidden))
        } else if (canDrawOverlays(this)) {
            (overlay ?: Overlay(this, this).also { overlay = it }).show()
            overlay?.showState(state.value)
            change(state.value.copy(eyeShown = true))
            say(if (state.value.paused) getString(R.string.paused) else readyText())
        }
    }

    private fun change(new: EyeState) {
        if (new == state.value) return
        _state.value = new
        overlay?.showState(new)
        notifications().notify(RUNNING_ID, runningNotification())
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // Pictures need nothing here: each one takes the size that the screen has at that moment.
        overlay?.place()
    }

    override fun onEyeTapped() = when {
        state.value.paused -> onEyeHeld()
        !settings.canCall -> sendPicture()
        conversation.isHere || state.value.call == Call.LISTENING -> conversation.onTap()
        // Claude needs a moment to start. Opening its app again would only be in the way.
        SystemClock.elapsedRealtime() - calledAt < CLAUDE_STARTS_MS -> say(getString(R.string.call_starting))
        else -> call()
    }

    /** Opens the Claude app with the message that starts a spoken call. Only the user can send it. */
    private fun call() {
        calledAt = SystemClock.elapsedRealtime()
        openInClaude(R.string.tap_to_call, SendToClaudeActivity.callIntent(this))
        say(getString(R.string.call_help))
    }

    private var calledAt = -CLAUDE_STARTS_MS

    // Without a call: one tap, one picture.

    private fun sendPicture() {
        if (asking?.isActive == true) return
        asking = scope.launch {
            val picture = pictureForClaude() ?: return@launch
            openInClaude(R.string.tap_to_send, SendToClaudeActivity.intent(this@EyeService, picture))
        }
    }

    private fun openInClaude(title: Int, intent: Intent) {
        scope.launch {
            val before = SendToClaudeActivity.timesOpened
            openActivity(intent)
            // Some phones silently refuse to open anything for an app that is in the background.
            repeat(15) {
                delay(200)
                if (SendToClaudeActivity.timesOpened != before) return@launch
            }
            val send = PendingIntent.getActivity(
                this@EyeService, 3, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val notification = builder(title, URGENT_CHANNEL).setContentIntent(send).setAutoCancel(true)
            notifications().notify(SEND_ID, notification.build())
            say(getString(R.string.open_blocked))
        }
    }

    /** Null after telling the user why there is no picture. */
    suspend fun pictureForClaude(): Uri? {
        val screen = takePicture() ?: return null
        val question = Question.text(settings.goal, settings.inKhmer)
        return try {
            withContext(Dispatchers.IO) { ClaudeApp.save(this@EyeService, screen, question) }
        } catch (e: IOException) {
            // Most likely the phone's memory is full.
            say(getString(R.string.err_other, e.message))
            null
        }
    }

    /** After a tap. Null after telling the user why there is no picture. */
    private suspend fun takePicture(): Bitmap? {
        val (picture, problem) = capture(hideEye = true)
        if (problem != null) say(getString(problem))
        return picture
    }

    /** The only place that takes pictures: after a tap, or while Claude is connected. Never while paused. */
    private suspend fun capture(hideEye: Boolean): Pair<Bitmap?, Int?> = capturing.withLock {
        if (paused) return null to R.string.paused
        if (hideEye) overlay?.setInvisible(true)
        val picture = try {
            if (hideEye) delay(300)
            val size = screenSize(this)
            grabber?.grab(size.x, size.y)
        } finally {
            if (hideEye) overlay?.setInvisible(false)
        }
        when {
            paused -> null to R.string.paused
            picture == null -> null to R.string.err_no_picture
            isBlack(picture) -> null to R.string.err_black
            else -> picture to null
        }
    }

    // Claude's app uses the phone, through the user's own relay.

    /** Does nothing until the user has set up the connection in the app. */
    fun connect() {
        val relay = settings.relay ?: return
        if (link != null) return
        link = Link(scope, { change(state.value.copy(linked = it)) }) { tool, args ->
            settings.claudeWasHere = true
            conversation.claudeIsBusy()
            tools.answer(tool, args)
        }.apply { open(relay.forPhone(settings.key)) }
        scope.launch { rememberLastSeconds() }
    }

    private suspend fun rememberLastSeconds() {
        val keyguard = getSystemService(KeyguardManager::class.java)
        while (true) {
            delay(Recent.EVERY_MS)
            val watching = state.value.linked && conversation.isHere && !paused
            if (!watching || keyguard.isKeyguardLocked || tools.privateApp() != null) continue
            val picture = capture(hideEye = false).first ?: continue
            val small = withContext(Dispatchers.Default) { Recent.small(picture) }
            picture.recycle()
            if (!paused) recent.add(small, SystemClock.elapsedRealtime())
        }
    }

    override val context get() = this

    override val paused get() = state.value.paused

    /** Without the permission to float over other apps the user could not see and stop what Claude does. */
    override val controlAllowed get() = settings.control && canDrawOverlays(this)

    override val telegramAllowed get() = settings.telegram && controlAllowed
    override val onlyTelegram get() = false

    override suspend fun look(hideEye: Boolean): Pair<Bitmap?, String> =
        capture(hideEye).let { (picture, problem) -> picture to problem?.let(::getString).orEmpty() }

    override suspend fun talk(say: String, hangUp: Boolean) = conversation.talk(say, hangUp)

    override fun showControl() = controlFrame().show()

    override suspend fun ask(question: String) = controlFrame().ask(question)

    private fun controlFrame() = frame ?: ControlFrame(this, onStop = ::stopSelf).also { frame = it }

    fun claudeWasOpened() = notifications().cancel(SEND_ID)

    // The spoken call.

    override val liveTips get() = settings.liveTips

    override val language: Locale get() = if (settings.inKhmer) Locale.forLanguageTag("km-KH") else Locale.US

    override fun onCall(call: Call) {
        if (call != Call.AWAY) calledAt = -CLAUDE_STARTS_MS
        change(state.value.copy(call = call))
    }

    override fun showWords(text: String) {
        overlay?.showText(text)
    }

    override fun showProblem(text: Int) = say(getString(text))

    override suspend fun glance(live: Boolean) = tools.glance(live)

    // What the user sees.

    private fun say(text: String) {
        val o = overlay
        if (o != null && o.isShown) o.showText(text) else Toast.makeText(this, text, Toast.LENGTH_LONG).show()
    }

    private fun readyText() = getString(
        when {
            settings.canCall -> R.string.ready_call
            state.value.eyeShown -> R.string.ready
            else -> R.string.ready_no_eye
        },
    )

    private fun notifications() = getSystemService(NotificationManager::class.java)

    private fun createChannels() = notifications().createNotificationChannels(
        listOf(
            NotificationChannel(CHANNEL, getString(R.string.app_name), NotificationManager.IMPORTANCE_LOW),
            // Appears at the top of the screen, for phones that block opening the Claude app directly.
            NotificationChannel(URGENT_CHANNEL, getString(R.string.tap_to_send), NotificationManager.IMPORTANCE_HIGH),
        ),
    )

    private fun builder(title: Int, channel: String) =
        NotificationCompat.Builder(this, channel).setSmallIcon(R.drawable.ic_eye).setContentTitle(getString(title))
            .setPriority(if (channel == URGENT_CHANNEL) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_LOW)
            // Otherwise Android bundles this app's notifications, and a tap on the bundle only opens the app.
            .setGroup(channel)
            // Android 15 hides the text and buttons of other notifications while the screen is shared.
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)

    private fun runningNotification(): Notification {
        val now = state.value
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val inCall = now.call != Call.AWAY
        val ask = PendingIntent.getActivity(
            this, 2, if (settings.canCall) SendToClaudeActivity.callIntent(this) else SendToClaudeActivity.intent(this, picture = null),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        fun control(request: Int, action: String) = PendingIntent.getService(
            this, request, Intent(this, EyeService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE,
        )
        val title = when {
            now.paused -> R.string.running_paused
            now.call == Call.LISTENING -> R.string.listening
            inCall -> if (now.eyeShown) R.string.on_call else R.string.on_call_no_eye
            settings.canCall -> R.string.not_on_call
            now.eyeShown -> R.string.running
            else -> R.string.running_no_eye
        }
        // Without the eye, the notification itself is the place to tap.
        val tap = when {
            now.eyeShown || now.paused -> open
            inCall -> control(7, ACTION_TALK)
            else -> ask
        }
        return builder(title, CHANNEL)
            .setContentText(getString(if (inCall) R.string.watching else R.string.only_when_tapped).takeUnless { now.paused })
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(tap)
            .apply {
                if (canDrawOverlays(this@EyeService)) {
                    addAction(0, getString(if (now.eyeShown) R.string.hide_eye else R.string.show_eye), control(5, ACTION_EYE))
                } else {
                    addAction(0, getString(if (inCall) R.string.speak else R.string.ask_claude), tap)
                }
            }
            .addAction(0, getString(if (now.paused) R.string.resume else R.string.pause), control(6, ACTION_PAUSE))
            .addAction(0, getString(R.string.stop), control(1, ACTION_STOP))
            .build()
    }

    private fun tellStopped() {
        createChannels()
        val again = PendingIntent.getActivity(this, 4, MainActivity.startIntent(this), PendingIntent.FLAG_IMMUTABLE)
        notifications().notify(STOPPED_ID, builder(R.string.stopped, CHANNEL).setContentIntent(again).setAutoCancel(true).build())
    }

    companion object {
        private const val CHANNEL = "watching"
        private const val URGENT_CHANNEL = "send"
        internal const val RUNNING_ID = 1
        internal const val STOPPED_ID = 2
        internal const val SEND_ID = 3
        private const val ACTION_START = "start"
        private const val ACTION_STOP = "stop"
        private const val ACTION_PAUSE = "pause"
        private const val ACTION_EYE = "eye"
        private const val ACTION_TALK = "talk"
        private const val EXTRA_CONSENT = "consent"
        private const val CLAUDE_STARTS_MS = 60_000L

        private val _state = MutableStateFlow(EyeState())
        val state: StateFlow<EyeState> = _state.asStateFlow()

        /** The running service. Main thread only. Cleared when it stops. */
        @SuppressLint("StaticFieldLeak")
        var current: EyeService? = null
            private set

        fun canHear(context: Context) =
            context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

        fun start(context: Context, consent: Intent) {
            context.startForegroundService(
                Intent(context, EyeService::class.java).setAction(ACTION_START).putExtra(EXTRA_CONSENT, consent),
            )
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, EyeService::class.java))
        }
    }
}
