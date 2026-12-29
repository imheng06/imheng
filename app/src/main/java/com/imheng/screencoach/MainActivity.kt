package com.imheng.screencoach

import android.Manifest
import android.content.Intent
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS
import android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION
import android.provider.Settings.canDrawOverlays
import android.view.View
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.net.toUri
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Connect Claude once, then one Start button. */
class MainActivity : AppCompatActivity() {
    private lateinit var settings: Settings
    private var overlayHelp: AlertDialog? = null

    private val askNotifications = registerForActivityResult(RequestPermission()) {
        // The app works without it; Android then only hides the notification.
        askForScreen()
    }

    private val askScreen = registerForActivityResult(StartActivityForResult()) { result ->
        val data = result.data
        if (result.resultCode == RESULT_OK && data != null) {
            WatchService.start(this, data)
            // Out of the way: the user wants their game, not this screen.
            moveTaskToBack(true)
        } else {
            Toast.makeText(this, R.string.consent_denied, Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        settings = Settings(this)

        find<View>(R.id.connect).setOnClickListener { connect() }
        find<View>(R.id.get_key).setOnClickListener { startActivity(Intent(Intent.ACTION_VIEW, KEYS_PAGE.toUri())) }
        find<View>(R.id.disconnect).setOnClickListener {
            WatchService.stop(this)
            settings.apiKey = null
            showConnected()
        }

        find<EditText>(R.id.goal).setText(settings.goal)
        find<CompoundButton>(R.id.automatic).isChecked = settings.automatic
        find<CompoundButton>(R.id.khmer).isChecked = settings.inKhmer
        find<CompoundButton>(R.id.speak).isChecked = settings.speak
        showConnected()

        val start = find<MaterialButton>(R.id.start)
        start.setOnClickListener { if (WatchService.running.value) WatchService.stop(this) else begin() }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                WatchService.running.collect { start.setText(if (it) R.string.stop else R.string.start) }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (overlayHelp?.isShowing != true) return
        lifecycleScope.launch {
            // Android can take a moment to report the permission the user just gave.
            repeat(5) {
                if (canDrawOverlays(this@MainActivity)) {
                    overlayHelp?.dismiss()
                    return@launch begin()
                }
                delay(400)
            }
        }
    }

    override fun onPause() {
        super.onPause()
        saveChoices()
    }

    private fun showConnected() {
        val connected = settings.apiKey != null
        find<View>(R.id.connect_group).isVisible = !connected
        find<View>(R.id.ready_group).isVisible = connected
    }

    /** Tries the key with a tiny question, so that a problem shows here and not in the middle of a game. */
    private fun connect() {
        val field = find<EditText>(R.id.key)
        val layout = find<TextInputLayout>(R.id.key_layout)
        val button = find<MaterialButton>(R.id.connect)
        val key = field.text.toString().trim()
        if (!Coach.looksLikeKey(key)) {
            layout.error = getString(R.string.key_bad)
            return
        }

        layout.error = null
        button.isEnabled = false
        button.setText(R.string.checking)
        lifecycleScope.launch {
            val failure = withContext(Dispatchers.IO) { Coach(key).check() }
            button.isEnabled = true
            button.setText(R.string.connect)
            // When Claude is only busy, the key itself was accepted.
            if (failure == null || failure.reason == Failure.LIMIT || failure.reason == Failure.BUSY) {
                settings.apiKey = key
                field.text.clear()
                showConnected()
            } else {
                layout.error = failure.message(this@MainActivity)
            }
        }
    }

    private fun saveChoices() {
        settings.goal = find<EditText>(R.id.goal).text.toString()
        settings.automatic = find<CompoundButton>(R.id.automatic).isChecked
        settings.inKhmer = find<CompoundButton>(R.id.khmer).isChecked
        settings.speak = find<CompoundButton>(R.id.speak).isChecked
    }

    private fun begin() {
        saveChoices()
        when {
            !canDrawOverlays(this) -> askForOverlay()
            Build.VERSION.SDK_INT >= 33 -> askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
            else -> askForScreen()
        }
    }

    /** Stays open while the user visits Android's settings; [onResume] continues once the permission is given. */
    private fun askForOverlay() {
        // Android 15 refuses this permission to apps installed from a file until the user allows it in App info.
        val restricted = Build.VERSION.SDK_INT >= 35
        val builder = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.overlay_title)
            .setMessage(if (restricted) R.string.overlay_help_restricted else R.string.overlay_help)
            .setPositiveButton(R.string.open_settings, null)
            .setNegativeButton(R.string.cancel, null)
        if (restricted) builder.setNeutralButton(R.string.open_app_info, null)
        overlayHelp = builder.show().apply {
            // Set here, not in the builder, because builder listeners close the dialog.
            getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { openSettings(ACTION_MANAGE_OVERLAY_PERMISSION) }
            getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener { openSettings(ACTION_APPLICATION_DETAILS_SETTINGS) }
        }
    }

    private fun openSettings(action: String) = startActivity(Intent(action, "package:$packageName".toUri()))

    private fun askForScreen() {
        val manager = getSystemService(MediaProjectionManager::class.java)
        askScreen.launch(
            // Android 14+ can offer "one app only"; Claude needs the whole screen.
            if (Build.VERSION.SDK_INT >= 34) {
                manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
            } else {
                manager.createScreenCaptureIntent()
            },
        )
    }

    private fun <T : View> find(id: Int): T = findViewById(id)

    private companion object {
        const val KEYS_PAGE = "https://platform.claude.com/keys/api-keys"
    }
}
