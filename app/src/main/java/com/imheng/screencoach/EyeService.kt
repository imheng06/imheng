package com.imheng.screencoach

import android.annotation.SuppressLint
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
import android.graphics.Bitmap
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.IBinder
import android.provider.Settings.canDrawOverlays
import android.view.Display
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
import kotlinx.coroutines.withContext

/**
 * Keeps the green eye on top of other apps from Start to Stop, and shows the notification that Android requires.
 *
 * It waits without doing anything until the user taps. Then it takes one picture of the screen and hands it to the
 * user's Claude app.
 */
class EyeService : Service(), Overlay.Actions {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    internal var grabber: ScreenGrabber? = null

    /** Null when the user skipped the eye and uses the notification. */
    private var overlay: Overlay? = null
    private var asking: Job? = null

    /** Replaced only by the on-device test, to act like a phone that blocks this. */
    internal var openActivity: (Intent) -> Unit = ::startActivity

    // Start, stop and recovery.

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_START) {
            if (grabber == null) start(intent)
        } else {
            // Stop, or Android ended the app to free memory and now starts it again. The eye cannot simply come back
            // then: Android wants a new permission to see the screen, so the user is told.
            if (intent == null) tellStopped()
            stopSelf()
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
        _running.value = true
        say(getString(if (overlay == null) R.string.ready_no_eye else R.string.ready))
    } catch (e: RuntimeException) {
        Toast.makeText(this, getString(R.string.err_other, e.message ?: e.javaClass.simpleName), Toast.LENGTH_LONG).show()
        stopSelf()
    }

    override fun onDestroy() {
        current = null
        _running.value = false
        scope.cancel()
        overlay?.remove()
        grabber?.stop()
        super.onDestroy()
    }

    override fun onStopClicked() = stopSelf()

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // Pictures need nothing here: each one takes the size that the screen has at that moment.
        overlay?.keepOnScreen()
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

    /** The only place that takes pictures, and it runs only after a tap. */
    private suspend fun takePicture(): Bitmap? {
        val size = Point()
        // The replacement needs an Activity; this works from a service on every version.
        @Suppress("DEPRECATION")
        getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).getRealSize(size)
        // Without the eye and its message in the picture.
        overlay?.setHidden(true)
        val picture = try {
            delay(300)
            grabber?.grab(size.x, size.y)
        } finally {
            overlay?.setHidden(false)
        }
        val problem = when {
            picture == null -> R.string.err_no_picture
            isBlack(picture) -> R.string.err_black
            else -> return picture
        }
        say(getString(problem))
        return null
    }

    fun pictureWasSent() = notifications().cancel(SEND_ID)

    // What the user sees.

    private fun say(text: String) {
        overlay?.showText(text) ?: Toast.makeText(this, text, Toast.LENGTH_LONG).show()
    }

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
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val ask = PendingIntent.getActivity(
            this, 2, SendToClaudeActivity.intent(this, picture = null), PendingIntent.FLAG_IMMUTABLE,
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, EyeService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE,
        )
        // Without the eye, the notification itself is the place to tap.
        val hasEye = canDrawOverlays(this)
        return builder(if (hasEye) R.string.running else R.string.running_no_eye, CHANNEL)
            .setContentText(getString(R.string.only_when_tapped))
            .setOngoing(true)
            .setContentIntent(if (hasEye) open else ask)
            .addAction(0, getString(R.string.ask_claude), ask)
            .addAction(0, getString(R.string.stop), stop)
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
        private const val EXTRA_CONSENT = "consent"

        private val _running = MutableStateFlow(false)
        val running: StateFlow<Boolean> = _running.asStateFlow()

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
