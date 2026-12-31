package com.imheng.screencoach

import android.Manifest
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.PersistableBundle
import android.os.PowerManager
import android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS
import android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS
import android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION
import android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS
import android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS
import android.provider.Settings.canDrawOverlays
import android.view.View
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.net.toUri
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Open, Start, talk. After Start this screen is not needed: the green eye stays on top of other apps. */
class MainActivity : AppCompatActivity() {
    private lateinit var settings: Settings
    private var eyeHelp: AlertDialog? = null

    private val askPermissions = registerForActivityResult(RequestMultiplePermissions()) { answers ->
        // The user needs at least one place to tap: the eye or the notification.
        if (answers[Manifest.permission.POST_NOTIFICATIONS] != false || canDrawOverlays(this)) askForBackground() else toast(R.string.need_one)
    }

    // Whatever the answer is, the app can still be used.
    private val askBattery = registerForActivityResult(StartActivityForResult()) { askForScreen() }

    private val askScreen = registerForActivityResult(StartActivityForResult()) { result ->
        val data = result.data
        if (result.resultCode == RESULT_OK && data != null) {
            EyeService.start(this, data)
            // Out of the way: the user wants their game, not this screen.
            moveTaskToBack(true)
        } else {
            toast(R.string.consent_denied)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        settings = Settings(this).apply { forgetPaidKey() }
        find<EditText>(R.id.goal).setText(settings.goal)
        find<CompoundButton>(R.id.khmer).isChecked = settings.inKhmer

        find<View>(R.id.start).setOnClickListener { if (EyeService.state.value.running) EyeService.stop(this) else begin() }
        find<View>(R.id.app_pause).setOnClickListener { EyeService.current?.onPauseClicked() }
        find<View>(R.id.app_eye).setOnClickListener { EyeService.current?.showOrHideEye() }
        find<View>(R.id.copy_link).setOnClickListener { copyLink() }
        find<View>(R.id.open_connectors).setOnClickListener { openInBrowser(CONNECTORS_PAGE) }
        find<CompoundButton>(R.id.live_tips).run {
            isChecked = settings.liveTips
            setOnCheckedChangeListener { _, on -> settings.liveTips = on }
        }
        find<CompoundButton>(R.id.control).run {
            isChecked = settings.control
            setOnCheckedChangeListener { _, on -> setControl(on) }
        }
        find<CompoundButton>(R.id.telegram).run {
            isChecked = settings.telegram
            setOnCheckedChangeListener { _, on -> if (on != settings.telegram) setTelegram(on) }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) { QuietLink.linked.collect { showTelegram(it) } }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) { EyeService.state.collect(::showState) }
        }
        if (savedInstanceState == null) startIfAsked(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        startIfAsked(intent)
    }

    /** Not in [onResume]: after the user declined something, the app must not ask again at once. */
    private fun startIfAsked(intent: Intent) {
        if (intent.getBooleanExtra(START, false) && !EyeService.state.value.running) window.decorView.post { begin() }
        Relay.addressIn(intent.dataString)?.let(::connectRelay)
    }

    private fun showState(state: EyeState) {
        find<TextView>(R.id.start).setText(if (state.running) R.string.stop else R.string.start)
        find<View>(R.id.app_controls).isVisible = state.running
        find<TextView>(R.id.app_pause).setText(if (state.paused) R.string.resume else R.string.pause)
        find<TextView>(R.id.app_eye).setText(if (state.eyeShown) R.string.hide_eye else R.string.show_eye)
        find<View>(R.id.app_eye).isVisible = canDrawOverlays(this)
        val hasRelay = settings.relay != null
        find<TextView>(R.id.how).setText(if (settings.canCall) R.string.how_call else R.string.how)
        find<View>(R.id.link_buttons).isVisible = hasRelay
        find<View>(R.id.control_group).isVisible = hasRelay
        find<TextView>(R.id.link_status).setText(
            when {
                !hasRelay -> R.string.link_create
                !settings.claudeWasHere -> R.string.link_setup
                !state.running -> R.string.link_off
                !state.linked -> R.string.link_waiting
                state.call == Call.AWAY -> R.string.link_on
                else -> R.string.link_call
            },
        )
    }

    // Claude's own app uses this phone, through the user's relay.

    /** Any web page could send an address here, so the user decides. */
    private fun connectRelay(address: String) {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.relay_title)
            .setMessage(getString(R.string.relay_question, address))
            .setPositiveButton(R.string.connect) { _, _ ->
                EyeService.stop(this)
                settings.relay = Relay(address)
                settings.linkCopied = false
                settings.claudeWasHere = false
                Hands.current?.settingsChanged()
                showState(EyeService.state.value)
                toast(R.string.relay_connected)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** The link is the key to this phone, so it goes only into the clipboard, marked as private. */
    private fun copyLink() {
        val relay = settings.relay ?: return
        lifecycleScope.launch {
            // Claude checks the link when it is added, and the relay answers only for a phone that it knows.
            val link = Link(this, {}) { _, _ -> Answer() }
            val known = EyeService.state.value.linked || link.introduce(relay.forPhone(settings.key))
            link.close()
            if (!known) return@launch toast(R.string.no_connection)
            val clip = ClipData.newPlainText(getString(R.string.app_name), relay.forClaude(settings.key))
            clip.description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
            getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
            toast(R.string.link_copied)
            // The next Start asks for the microphone, and opens Claude for the call.
            settings.linkCopied = true
            EyeService.stop(this@MainActivity)
            showState(EyeService.state.value)
        }
    }

    private fun setControl(on: Boolean) {
        settings.control = on
        Hands.current?.settingsChanged()
        if (!on || Hands.current != null) return
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.hands_title)
            .setMessage(R.string.hands_help)
            .setPositiveButton(R.string.open_settings) { _, _ -> startActivity(Intent(ACTION_ACCESSIBILITY_SETTINGS)) }
            .setNeutralButton(R.string.open_app_info) { _, _ -> openSettings(ACTION_APPLICATION_DETAILS_SETTINGS) }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private enum class Missing { FLOAT, CONTROL, NEWS }

    /** What the user was asked for last. After they did it, the next question follows by itself. */
    private var askedFor: Missing? = null

    private fun setTelegram(on: Boolean) {
        settings.telegram = on
        Hands.current?.settingsChanged()
        showTelegram(QuietLink.linked.value)
        if (on) askForMissing() else askedFor = null
    }

    private fun missing() = when {
        !canDrawOverlays(this) -> Missing.FLOAT
        !settings.control || Hands.current == null -> Missing.CONTROL
        !TelegramNews.isAllowed(this) -> Missing.NEWS
        else -> null
    }

    private fun askForMissing() {
        askedFor = missing()
        when (askedFor) {
            Missing.FLOAT -> MaterialAlertDialogBuilder(this).setTitle(R.string.eye_title).setMessage(R.string.eye_help_restricted)
                .setPositiveButton(R.string.open_settings) { _, _ -> openSettings(ACTION_MANAGE_OVERLAY_PERMISSION) }
                .setNeutralButton(R.string.open_app_info) { _, _ -> openSettings(ACTION_APPLICATION_DETAILS_SETTINGS) }
                .setNegativeButton(R.string.cancel, null).show()
            Missing.CONTROL -> {
                val control = find<CompoundButton>(R.id.control)
                if (control.isChecked) setControl(true) else control.isChecked = true
                if (missing() != Missing.CONTROL) askForMissing()
            }
            Missing.NEWS -> MaterialAlertDialogBuilder(this).setTitle(R.string.news_title).setMessage(R.string.news_help)
                .setPositiveButton(R.string.open_settings) { _, _ -> startActivity(Intent(ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
                .setNegativeButton(R.string.skip, null).show()
            null -> Unit
        }
    }

    /** The user comes back, perhaps from Android's settings. */
    private fun continueTelegram() = lifecycleScope.launch {
        // Android can take a moment to report the permission the user just gave.
        delay(600)
        Hands.current?.settingsChanged()
        showTelegram(QuietLink.linked.value)
        if (askedFor != null && missing() != askedFor) askForMissing()
    }

    /** Says what is still missing. STOP on the screen also switches this off, so the switch follows the setting. */
    private fun showTelegram(linked: Boolean) {
        find<CompoundButton>(R.id.telegram).isChecked = settings.telegram
        find<TextView>(R.id.telegram_status).setText(
            when {
                !settings.telegram -> R.string.telegram_note
                missing() == Missing.FLOAT || missing() == Missing.CONTROL -> R.string.telegram_unfinished
                !linked && !EyeService.state.value.linked -> R.string.link_waiting
                !TelegramNews.isAllowed(this) -> R.string.telegram_no_news
                else -> R.string.telegram_ready
            },
        )
    }

    private fun openWeb(address: String, app: String? = null) = try {
        startActivity(Intent(Intent.ACTION_VIEW, address.toUri()).setPackage(app))
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(this, address, Toast.LENGTH_LONG).show()
    }

    /** The Claude app would open its own website's addresses itself, but only the website can add a connector. */
    private fun openInBrowser(address: String) {
        val anyPage = Intent(Intent.ACTION_VIEW, "https://example.com".toUri()).addCategory(Intent.CATEGORY_BROWSABLE)
        openWeb(address, anyPage.resolveActivity(packageManager)?.packageName?.takeIf { it != "android" })
    }

    override fun onResume() {
        super.onResume()
        continueTelegram()
        if (eyeHelp?.isShowing != true) return
        lifecycleScope.launch {
            // Android can take a moment to report the permission the user just gave.
            repeat(5) {
                if (canDrawOverlays(this@MainActivity)) {
                    eyeHelp?.dismiss()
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

    private fun saveChoices() {
        settings.goal = find<EditText>(R.id.goal).text.toString()
        settings.inKhmer = find<CompoundButton>(R.id.khmer).isChecked
    }

    private fun begin(withEye: Boolean = true) {
        saveChoices()
        when {
            !ClaudeApp.acceptsPictures(this) -> askForClaudeApp()
            withEye && !canDrawOverlays(this) -> askForEye()
            else -> askPermissions.launch(
                listOfNotNull(
                    Manifest.permission.POST_NOTIFICATIONS.takeIf { Build.VERSION.SDK_INT >= 33 },
                    Manifest.permission.RECORD_AUDIO.takeIf { settings.canCall },
                ).toTypedArray(),
            )
        }
    }

    private fun askForClaudeApp() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.claude_app_title)
            .setMessage(R.string.claude_app_text)
            .setPositiveButton(R.string.open_play_store) { _, _ -> openWeb(ClaudeApp.PLAY_STORE) }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** Stays open while the user visits Android's settings; [onResume] continues once the permission is given. */
    private fun askForEye() {
        // Android 15 refuses this permission to apps installed from a file until the user allows it in App info.
        val restricted = Build.VERSION.SDK_INT >= 35
        val help = getString(if (restricted) R.string.eye_help_restricted else R.string.eye_help)
        val builder = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.eye_title)
            .setMessage(help + "\n\n" + getString(R.string.eye_skip_help))
            .setPositiveButton(R.string.open_settings, null)
            .setNegativeButton(R.string.skip) { _, _ -> begin(withEye = false) }
        if (restricted) builder.setNeutralButton(R.string.open_app_info, null)
        eyeHelp?.dismiss()
        eyeHelp = builder.show().apply {
            // Set here, not in the builder, because builder listeners close the dialog.
            getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { openSettings(ACTION_MANAGE_OVERLAY_PERMISSION) }
            getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener { openSettings(ACTION_APPLICATION_DETAILS_SETTINGS) }
        }
    }

    private fun openSettings(action: String) = startActivity(Intent(action, "package:$packageName".toUri()))

    /** Otherwise the battery saver of some phones ends the app while a game is running. */
    @SuppressLint("BatteryLife") // Google Play restricts this question, but the app is not in the Play Store.
    private fun askForBackground() {
        val allowed = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
        if (allowed || settings.askedAboutBattery) return askForScreen()
        settings.askedAboutBattery = true
        try {
            askBattery.launch(Intent(ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, "package:$packageName".toUri()))
        } catch (e: ActivityNotFoundException) {
            askForScreen()
        }
    }

    /** Android asks this every time. No app can skip it. */
    private fun askForScreen() {
        val manager = getSystemService(MediaProjectionManager::class.java)
        askScreen.launch(
            // Android 14+ can offer "one app only"; Claude needs to see whichever app the user is in.
            if (Build.VERSION.SDK_INT >= 34) {
                manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
            } else {
                manager.createScreenCaptureIntent()
            },
        )
    }

    private fun toast(text: Int) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    private fun <T : View> find(id: Int): T = findViewById(id)

    companion object {
        private const val START = "start"
        private const val CONNECTORS_PAGE = "https://claude.ai/customize/connectors"

        fun openIntent(context: Context): Intent =
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        /** Opens the app and starts at once. */
        fun startIntent(context: Context): Intent = openIntent(context).putExtra(START, true)
    }
}
