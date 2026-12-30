package com.imheng.screencoach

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
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.IBinder
import android.os.SystemClock
import android.provider.Settings.canDrawOverlays
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.IntentCompat
import java.io.IOException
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
    /** Claude's app can use this phone at the moment. */
    val linked: Boolean = false,
)

/**
 * Keeps the green eye on top of other apps from Start to Stop, and shows the notification that Android requires. It goes
 * on while the eye is hidden.
 *
 * A tap on the eye takes one picture of the screen and hands it to the user's Claude app. Once the user has connected
 * Claude, the last seconds are also kept in memory, and Claude can look at them when the user talks to it.
 */
class EyeService : Service(), Overlay.Actions, PhoneTools.Phone {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    internal var grabber: ScreenGrabber? = null

    /** Null until the user allows it. Without the eye, the notification is the place to tap. */
    private var overlay: Overlay? = null
    private var asking: Job? = null

    private var link: Link? = null
    private var frame: ControlFrame? = null
    private val tools = PhoneTools(this)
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
        ServiceCompat.startForeground(
            this, RUNNING_ID, runningNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION,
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
        say(readyText())
        connect()
    } catch (e: RuntimeException) {
        Toast.makeText(this, getString(R.string.err_other, e.message ?: e.javaClass.simpleName), Toast.LENGTH_LONG).show()
        stopSelf()
    }

    override fun onDestroy() {
        current = null
        _state.value = EyeState()
        scope.cancel()
        link?.close()
        frame?.remove()
        overlay?.remove()
        grabber?.stop()
        super.onDestroy()
    }

    // Controls, from the card next to the eye, the notification and the main screen.

    override fun onStopClicked() = stopSelf()

    override fun onHideClicked() = showOrHideEye()

    /** Claude's voice mode is the voice of this app. The user starts it there, and goes back to the game. */
    override fun onTalkClicked() {
        val open = ClaudeApp.voice(this) ?: return say(getString(R.string.claude_app_text))
        startActivity(open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        Toast.makeText(this, R.string.talk_help, Toast.LENGTH_LONG).show()
    }

    override fun onEyeHeld() {
        overlay?.showText(getString(if (state.value.paused) R.string.paused else R.string.controls), Overlay.CONTROLS_MS)
    }

    /** While paused no picture can be taken, whatever the user taps. */
    override fun onPauseClicked() {
        val paused = !state.value.paused
        if (paused) asking?.cancel()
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
            change(state.value.copy(eyeShown = true))
            say(if (state.value.paused) getString(R.string.paused) else readyText())
        }
    }

    private fun change(new: EyeState) {
        _state.value = new
        overlay?.setPaused(new.paused)
        notifications().notify(RUNNING_ID, runningNotification())
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // Pictures need nothing here: each one takes the size that the screen has at that moment.
        overlay?.place()
    }

    // One tap, one picture.

    override fun onEyeTapped() {
        if (asking?.isActive == true) return
        asking = scope.launch {
            val picture = pictureForClaude() ?: return@launch
            val before = SendToClaudeActivity.timesOpened
            openActivity(SendToClaudeActivity.intent(this@EyeService, picture))
            // Some phones silently refuse to open anything for an app that is in the background.
            repeat(15) {
                delay(200)
                if (SendToClaudeActivity.timesOpened != before) return@launch
            }
            val send = PendingIntent.getActivity(
                this@EyeService, 3, SendToClaudeActivity.intent(this@EyeService, picture),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val notification = builder(R.string.tap_to_send, URGENT_CHANNEL).setContentIntent(send).setAutoCancel(true)
            notifications().notify(SEND_ID, notification.build())
            say(getString(R.string.open_blocked))
        }
    }

    /** Null after telling the user why there is no picture. */
    suspend fun pictureForClaude(): Uri? {
        val screen = takePicture() ?: return null
        val settings = Settings(this)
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
        val settings = Settings(this)
        val relay = settings.relay ?: return
        if (link != null) return
        link = Link(scope, { change(state.value.copy(linked = it)) }) { tool, args ->
            settings.claudeWasHere = true
            tools.answer(tool, args)
        }.apply { open(relay.forPhone(settings.key)) }
        scope.launch { rememberLastSeconds() }
    }

    private suspend fun rememberLastSeconds() {
        val keyguard = getSystemService(KeyguardManager::class.java)
        while (true) {
            delay(Recent.EVERY_MS)
            if (!state.value.linked || paused || keyguard.isKeyguardLocked) continue
            val picture = capture(hideEye = false).first ?: continue
            val small = withContext(Dispatchers.Default) { Recent.small(picture) }
            picture.recycle()
            if (!paused) recent.add(small, SystemClock.elapsedRealtime())
        }
    }

    override val context get() = this

    override val paused get() = state.value.paused

    /** Without the permission to float over other apps the user could not see and stop what Claude does. */
    override val controlAllowed get() = Settings(this).control && canDrawOverlays(this)

    override suspend fun look(): Pair<Bitmap?, String> =
        capture(hideEye = true).let { (picture, problem) -> picture to problem?.let(::getString).orEmpty() }

    override fun showControl() = controlFrame().show()

    override suspend fun ask(question: String) = controlFrame().ask(question)

    private fun controlFrame() = frame ?: ControlFrame(this, onStop = ::stopSelf).also { frame = it }

    fun pictureWasSent() = notifications().cancel(SEND_ID)

    // What the user sees.

    private fun say(text: String) {
        val o = overlay
        if (o != null && o.isShown) o.showText(text) else Toast.makeText(this, text, Toast.LENGTH_LONG).show()
    }

    private fun readyText() = getString(if (state.value.eyeShown) R.string.ready else R.string.ready_no_eye)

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
        val ask = PendingIntent.getActivity(
            this, 2, SendToClaudeActivity.intent(this, picture = null), PendingIntent.FLAG_IMMUTABLE,
        )
        fun control(request: Int, action: String) = PendingIntent.getService(
            this, request, Intent(this, EyeService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE,
        )
        val title = when {
            now.paused -> R.string.running_paused
            now.eyeShown -> R.string.running
            // Without the eye, the notification itself is the place to tap.
            else -> R.string.running_no_eye
        }
        return builder(title, CHANNEL)
            .setContentText(getString(if (now.linked) R.string.linked else R.string.only_when_tapped).takeUnless { now.paused })
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(if (title == R.string.running_no_eye) ask else open)
            .apply {
                if (canDrawOverlays(this@EyeService)) {
                    addAction(0, getString(if (now.eyeShown) R.string.hide_eye else R.string.show_eye), control(5, ACTION_EYE))
                } else {
                    addAction(0, getString(R.string.ask_claude), ask)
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
        private const val EXTRA_CONSENT = "consent"

        private val _state = MutableStateFlow(EyeState())
        val state: StateFlow<EyeState> = _state.asStateFlow()

        /** The running service. Main thread only. Cleared when it stops. */
        @SuppressLint("StaticFieldLeak")
        var current: EyeService? = null
            private set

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
