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

/** Runs while the AI is watching. Shows the required notification for the whole time. */
class WatchService : Service(), Overlay.Actions {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var settings: Settings
    private var grabber: ScreenGrabber? = null
    private var overlay: Overlay? = null
    private var coach: Coach? = null
    private lateinit var model: CoachModel
    private var tts: TextToSpeech? = null
    private var ttsReady = false

    private var lookJob: Job? = null
    private var paused = false
    private var looks = 0
    private var autoLooks = 0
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
            Toast.makeText(this, getString(R.string.err_start, e.message ?: e.javaClass.simpleName), Toast.LENGTH_LONG).show()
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
        val provider = settings.model.provider
        val key = requireNotNull(settings.apiKey(provider)) { getString(R.string.need_key, provider.label) }
        model = settings.model
        coach = Coach.create(provider, key, testBaseUrl)

        val consent = requireNotNull(IntentCompat.getParcelableExtra(intent, EXTRA_CONSENT, Intent::class.java))
        val projection = getSystemService(MediaProjectionManager::class.java)
            .getMediaProjection(Activity.RESULT_OK, consent)
        val (width, height) = screenSize()
        grabber = ScreenGrabber(this, projection) { stopSelf() }.apply { start(width, height) }

        overlay = Overlay(this, this).apply { show(); setPaused(false) }
        showUsage()
        if (settings.speak) startVoice()
        if (settings.intervalSeconds > 0) startAutoLoop(settings.intervalSeconds)
        _running.value = true
    }

    private fun startAutoLoop(seconds: Int) = scope.launch {
        while (isActive) {
            delay(seconds * 1000L)
            if (paused || overlay?.isAsking == true || lookJob?.isActive == true) continue
            if (autoLooks >= MAX_AUTO_LOOKS) {
                val done = autoLooks
                autoLooks = 0
                setPaused(true)
                overlay?.showText(getString(R.string.limit, done))
                continue
            }
            look(question = null, automatic = true)
        }
    }

    override fun onLook() {
        if (paused) overlay?.showText(getString(R.string.paused)) else look(question = null, automatic = false)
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
        // What the user asked for replaces an automatic look that is still running.
        lookJob?.cancel()
        lookJob = scope.launch {
            // Give the keyboard time to close so it is not in the picture.
            if (question != null) delay(400)
            val frame = grabWithoutCard()
            if (frame == null) {
                if (!automatic) overlay?.showText(getString(R.string.err_no_frame))
                return@launch
            }
            if (FrameMath.isBlack(frame.luma)) {
                if (!automatic) overlay?.showText(getString(R.string.err_black))
                return@launch
            }
            if (automatic && FrameMath.isSame(lastLuma, frame.luma)) return@launch
            if (!automatic) overlay?.showText(getString(R.string.looking))
            lastLuma = frame.luma
            looks++
            if (automatic) autoLooks++

            val request = LookRequest(
                frame.jpeg, settings.mode, settings.goal, settings.language, model,
                tips.toList(), question, automatic,
            )
            val c = coach ?: return@launch
            val result = withContext(Dispatchers.IO) { c.look(request) }
            dollars += result.dollars
            showUsage()
            show(result, automatic)
        }
    }

    /** The advice card would hide part of the game, so take it away for a moment. */
    private suspend fun grabWithoutCard(): Frame? {
        val o = overlay
        if (o == null || !o.isCardOpen) return grabber?.grab()
        o.setHidden(true)
        try {
            delay(300)
            return grabber?.grab()
        } finally {
            o.setHidden(false)
        }
    }

    private suspend fun show(result: LookResult, automatic: Boolean) {
        // Do not cover a question the user started typing meanwhile.
        if (automatic && overlay?.isAsking == true) return
        when (result) {
            is LookResult.Tip -> {
                tips.addLast(result.text)
                while (tips.size > 3) tips.removeFirst()
                // Longer advice stays longer.
                overlay?.showText(result.text, if (automatic) 8_000L + result.text.length * 60L else 0)
                speak(result.text)
            }
            is LookResult.Silent -> if (!automatic) overlay?.showText(getString(R.string.nothing))
            is LookResult.Failed -> {
                overlay?.showText(failureText(result), if (automatic) 8_000 else 0)
                when (result.reason) {
                    // Trying again would fail the same way, so stop spending the user's time.
                    Failure.AUTH, Failure.BILLING, Failure.MODEL -> if (automatic) {
                        paused = true
                        overlay?.setPaused(true)
                    }
                    // Still counts as busy, so the automatic loop waits too.
                    Failure.RATE, Failure.BUSY -> if (automatic) delay(30_000)
                    else -> Unit
                }
            }
        }
    }

    private fun failureText(f: LookResult.Failed) = when (f.reason) {
        Failure.AUTH -> getString(R.string.err_auth)
        Failure.BILLING -> getString(R.string.err_billing)
        Failure.MODEL -> getString(R.string.err_model)
        Failure.RATE -> getString(R.string.err_rate)
        Failure.BUSY -> getString(R.string.err_busy)
        Failure.NETWORK -> getString(R.string.err_network)
        Failure.REFUSED -> getString(R.string.err_refused)
        Failure.OTHER -> getString(R.string.err_other, f.detail)
    }

    private fun showUsage() {
        overlay?.setUsage(
            if (model.provider == Provider.GEMINI) getString(R.string.usage_free, looks)
            else getString(R.string.usage, looks, String.format(Locale.US, "%.3f", dollars)),
        )
    }

    private fun startVoice() {
        tts = TextToSpeech(this) { status ->
            // Runs later on the main thread, once the engine is connected.
            val result = if (status == TextToSpeech.SUCCESS) {
                tts?.setLanguage(Locale.forLanguageTag(settings.language.tag)) ?: TextToSpeech.ERROR
            } else {
                TextToSpeech.ERROR
            }
            ttsReady = result >= TextToSpeech.LANG_AVAILABLE
            if (!ttsReady) Toast.makeText(this, R.string.err_tts, Toast.LENGTH_LONG).show()
        }
    }

    private fun speak(text: String) {
        if (ttsReady) tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "tip")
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
        val (width, height) = screenSize()
        grabber?.resize(width, height)
        overlay?.keepOnScreen()
    }

    override fun onDestroy() {
        _running.value = false
        scope.cancel()
        overlay?.remove()
        grabber?.stop()
        tts?.shutdown()
        // Closing may touch the network, which is not allowed on the main thread.
        coach?.let { c -> Thread { c.close() }.start() }
        super.onDestroy()
    }

    private fun notification(): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.channel), NotificationManager.IMPORTANCE_LOW),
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

        /** Protects the user's money if they forget it is on. */
        private const val MAX_AUTO_LOOKS = 100

        private val _running = MutableStateFlow(false)
        val running: StateFlow<Boolean> = _running.asStateFlow()

        /** Set only by the automated test, to use a fake AI server. */
        @Volatile internal var testBaseUrl: String? = null

        fun start(context: Context, consent: Intent) {
            context.startForegroundService(Intent(context, WatchService::class.java).putExtra(EXTRA_CONSENT, consent))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, WatchService::class.java))
        }
    }
}
