package app.mynotes.ai

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import app.mynotes.MainActivity
import app.mynotes.MyNotesApp
import app.mynotes.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Keeps the connection for Claude open while the user has switched it on. Android shows a notification the
 * whole time, so it can never run unnoticed. It does not exist while the integration is off.
 */
class ClaudeLinkService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var started = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(1, notification(LinkState.CONNECTING), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        if (!started) {
            started = true
            val c = (application as MyNotesApp).container
            c.relay.launchIn(scope)
            scope.launch { c.relay.state.collect { getSystemService(NotificationManager::class.java).notify(1, notification(it)) } }
            scope.launch { c.settings.ai.first { !it.enabled }; stopForeground(STOP_FOREGROUND_REMOVE); stopSelf() }
        }
        return START_STICKY
    }

    override fun onDestroy() { scope.cancel(); super.onDestroy() }

    private fun notification(s: LinkState): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.claude_title), NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_OPEN, "claude"), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_note).setOngoing(true).setContentIntent(open)
            .setContentTitle(getString(R.string.claude_notification)).setContentText(getString(s.label())).build()
    }

    companion object {
        private const val CHANNEL = "claude"
        fun start(c: Context) { c.startForegroundService(Intent(c, ClaudeLinkService::class.java)) }
    }
}

fun LinkState.label(): Int = when (this) {
    LinkState.OFF -> R.string.link_off
    LinkState.CONNECTING -> R.string.link_connecting
    LinkState.ONLINE -> R.string.link_online
    LinkState.WRONG_KEY -> R.string.link_wrong_key
    LinkState.UNREACHABLE -> R.string.link_unreachable
}
