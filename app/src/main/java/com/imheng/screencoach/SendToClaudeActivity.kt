package com.imheng.screencoach

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.core.content.IntentCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Invisible step between the game and the Claude app. Android lets a notification open another app only through an
 * activity. It also shows [EyeService] whether the phone allows opening something from the background at all.
 */
class SendToClaudeActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        timesOpened++
        lifecycleScope.launch {
            if (intent.getBooleanExtra(CALL, false)) return@launch call()
            val picture = IntentCompat.getParcelableExtra(intent, PICTURE, Uri::class.java) ?: takePictureNow()
            if (picture != null) sendTo(picture)
            finish()
        }
    }

    /** From the notification: the picture must not show the notification shade, which is still closing. */
    private suspend fun takePictureNow(): Uri? {
        delay(1_000)
        val service = EyeService.current
        if (service == null) Toast.makeText(this, R.string.stopped, Toast.LENGTH_LONG).show()
        return service?.pictureForClaude()
    }

    private fun sendTo(picture: Uri) = openClaude { ClaudeApp.open(this, picture, Question.text(it.goal, it.inKhmer)) }

    private fun call() {
        openClaude { ClaudeApp.call(this, Question.call(it.goal, it.inKhmer)) }
        finish()
    }

    private fun openClaude(open: (Settings) -> Unit) {
        EyeService.current?.claudeWasOpened()
        try {
            open(Settings(this))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, R.string.claude_app_text, Toast.LENGTH_LONG).show()
        }
    }

    companion object {
        private const val PICTURE = "picture"
        private const val CALL = "call"

        /** Main thread only. */
        var timesOpened = 0
            private set

        /** Without a [picture], one is taken when the activity opens. */
        fun intent(context: Context, picture: Uri?): Intent =
            Intent(context, SendToClaudeActivity::class.java).putExtra(PICTURE, picture)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        /** Opens Claude with the message that starts a spoken call. */
        fun callIntent(context: Context): Intent = intent(context, picture = null).putExtra(CALL, true)
    }
}
