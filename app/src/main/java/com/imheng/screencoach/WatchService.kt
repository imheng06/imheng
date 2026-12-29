package com.imheng.screencoach

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.media.projection.MediaProjectionManager
import android.os.IBinder
import android.speech.tts.TextToSpeech
import android.view.Display
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.IntentCompat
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
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Runs in the background while Claude is watching, and shows the notification that Android requires. */
class WatchService : Service(), Overlay.Actions {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var settings: Settings
    private var coach: Coach? = null
    private var grabber: ScreenGrabber? = null
    private var overlay: Overlay? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false

    private var lookJob: Job? = null
    private var lookIsAutomatic = false
    private var paused = false
    private var looks = 0
    private var automaticLooks = 0
    private var dollars = 0.0
    private var lastLuma: IntArray? = null
    private val tips = ArrayDeque<String>()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (grabber != null) return START_NOT_STICKY
        try {
            startWatching(requireNotNull(intent))
        } catch (e: RuntimeException) {
            Toast.makeText(this, getString(R.string.err_other, e.message ?: e.javaClass.simpleName), Toast.LENGTH_LONG).show()
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun startWatching(intent: Intent) {
        // Android requires the notification to be showing before capture begins.
        ServiceCompat.startForeground(
            this, NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION,
        )
        settings = Settings(this)
        coach = Coach(requireNotNull(settings.apiKey) { getString(R.string.key_hint) })

        val consent = requireNotNull(IntentCompat.getParcelableExtra(intent, EXTRA_CONSENT, Intent::class.java))
        val projection = getSystemService(MediaProjectionManager::class.java)
            .getMediaProjection(Activity.RESULT_OK, consent)
        grabber = ScreenGrabber(this, projection) { stopSelf() }

        overlay = Overlay(this, this).apply {
            show()
            showText(getString(R.string.ready))
        }
        if (settings.speak) startVoice()
        if (settings.automatic) watchAutomatically()
        _running.value = true
    }

    private fun watchAutomatically() = scope.launch {
        while (isActive) {
            delay(LOOK_EVERY_MS)
            // While a card is open the user is reading or typing.
            if (paused || overlay?.isCardOpen != false || lookJob?.isActive == true) continue
            if (automaticLooks >= MAX_AUTOMATIC_LOOKS) {
                automaticLooks = 0
                setPaused(true)
                overlay?.showText(getString(R.string.limit), stay = true)
                continue
            }
            look(question = null, automatic = true)
        }
    }

    override fun onEyeTapped() {
        when {
            paused -> overlay?.showText(getString(R.string.paused))
            // A second tap while waiting would only cost more.
            lookJob?.isActive == true && !lookIsAutomatic -> Unit
            else -> look(question = null, automatic = false)
        }
    }

    override fun onAsk(question: String) {
        if (paused) overlay?.showText(getString(R.string.paused)) else look(question, automatic = false)
    }

    override fun onPauseToggle() {
        setPaused(!paused)
        overlay?.showText(getString(if (paused) R.string.paused else R.string.ready))
    }

    override fun onStopClicked() = stopSelf()

    private fun setPaused(value: Boolean) {
        paused = value
        overlay?.setPaused(value)
        if (value) {
            lookJob?.cancel()
            tts?.stop()
        }
    }

    private fun look(question: String?, automatic: Boolean) {
        // What the user asks for replaces an automatic look that is still running.
        lookJob?.cancel()
        lookIsAutomatic = automatic
        lookJob = scope.launch {
            // Give the keyboard time to close so it is not in the picture.
            if (question != null) delay(400)
            val frame = takePicture()
            val problem = when {
                frame == null -> R.string.err_no_picture
                FrameMath.isBlack(frame.luma) -> R.string.err_black
                else -> null
            }
            if (frame == null || problem != null) {
                if (!automatic && problem != null) overlay?.showText(getString(problem))
                return@launch
            }
            if (automatic && FrameMath.isSame(lastLuma, frame.luma)) return@launch
            if (!automatic) overlay?.showText(getString(R.string.looking), stay = true)
            lastLuma = frame.luma
            looks++
            if (automatic) automaticLooks++

            val request = LookRequest(frame.jpeg, settings.goal, settings.inKhmer, tips.toList(), question, automatic)
            val c = coach ?: return@launch
            val result = withContext(Dispatchers.IO) { c.look(request) }
            dollars += result.dollars
            overlay?.setUsage(getString(R.string.usage, looks, String.format(Locale.US, "%.3f", dollars)))
            // Do not cover what the user opened meanwhile.
            if (!automatic || overlay?.isCardOpen == false) show(result, automatic)
        }
    }

    /** The advice card would hide part of the game, so take it away for a moment. */
    private suspend fun takePicture(): Frame? {
        val (width, height) = screenSize()
        val o = overlay
        if (o == null || !o.isCardOpen) return grabber?.grab(width, height)
        o.setHidden(true)
        try {
            delay(300)
            return grabber?.grab(width, height)
        } finally {
            o.setHidden(false)
        }
    }

    private suspend fun show(result: LookResult, automatic: Boolean) {
        when (result) {
            is LookResult.Tip -> {
                tips.addLast(result.text)
                while (tips.size > 3) tips.removeFirst()
                overlay?.showText(result.text)
                if (ttsReady) tts?.speak(result.text, TextToSpeech.QUEUE_FLUSH, null, "tip")
            }
            is LookResult.Silent -> if (!automatic) overlay?.showText(getString(R.string.nothing))
            is LookResult.Failed -> {
                overlay?.showText(result.message(this))
                if (automatic) when (result.reason) {
                    // Trying again would fail the same way, so stop disturbing the user.
                    Failure.KEY, Failure.CREDIT -> setPaused(true)
                    Failure.REFUSED -> Unit
                    // This look still counts as running, so the next automatic look waits.
                    else -> delay(60_000)
                }
            }
        }
    }

    private fun startVoice() {
        tts = TextToSpeech(this) { status ->
            // Runs later on the main thread, once the engine is connected.
            val voice = Locale.forLanguageTag(if (settings.inKhmer) "km-KH" else "en-US")
            val result = if (status == TextToSpeech.SUCCESS) tts?.setLanguage(voice) else null
            ttsReady = result != null && result >= TextToSpeech.LANG_AVAILABLE
            if (!ttsReady) Toast.makeText(this, R.string.err_voice, Toast.LENGTH_LONG).show()
        }
    }

    /** The full screen size, including the areas behind the system bars. */
    @Suppress("DEPRECATION") // The replacement needs an Activity; this works from a service on every version.
    private fun screenSize(): Pair<Int, Int> {
        val p = Point()
        getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).getRealSize(p)
        return p.x to p.y
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        overlay?.keepOnScreen()
    }

    override fun onDestroy() {
        _running.value = false
        scope.cancel()
        overlay?.remove()
        grabber?.stop()
        tts?.shutdown()
        super.onDestroy()
    }

    private fun notification(): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.app_name), NotificationManager.IMPORTANCE_LOW),
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, WatchService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_eye)
            .setContentTitle(getString(R.string.notification))
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(0, getString(R.string.stop), stop)
            .build()
    }

    companion object {
        private const val CHANNEL = "watching"
        private const val NOTIFICATION_ID = 1
        private const val ACTION_STOP = "stop"
        private const val EXTRA_CONSENT = "consent"

        /** The texts "automatic" and "limit" name these: every 30 seconds, for one hour. */
        private const val LOOK_EVERY_MS = 30_000L
        private const val MAX_AUTOMATIC_LOOKS = 120

        private val _running = MutableStateFlow(false)
        val running: StateFlow<Boolean> = _running.asStateFlow()

        fun start(context: Context, consent: Intent) {
            context.startForegroundService(Intent(context, WatchService::class.java).putExtra(EXTRA_CONSENT, consent))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, WatchService::class.java))
        }
    }
}
