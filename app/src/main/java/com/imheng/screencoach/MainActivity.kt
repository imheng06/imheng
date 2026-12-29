package com.imheng.screencoach

import android.Manifest
import android.content.Intent
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION
import android.provider.Settings.canDrawOverlays
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.RadioGroup
import android.widget.Spinner
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.textfield.TextInputLayout
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {
    private lateinit var settings: Settings

    private val askNotifications = registerForActivityResult(RequestPermission()) {
        // The app works without it; Android then only hides the notification.
        askForScreen()
    }

    private val askScreen = registerForActivityResult(StartActivityForResult()) { result ->
        val data = result.data
        if (result.resultCode == RESULT_OK && data != null) {
            WatchService.start(this, data)
            toast(R.string.started)
        } else {
            toast(R.string.consent_denied)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        settings = Settings(this)

        showKeyState()
        findViewById<MaterialButton>(R.id.save_key).setOnClickListener { saveKey() }

        findViewById<RadioGroup>(R.id.mode).check(
            if (settings.mode == CoachMode.GAME) R.id.mode_game else R.id.mode_task,
        )
        findViewById<EditText>(R.id.goal).setText(settings.goal)
        fill(R.id.language, AnswerLanguage.entries.map { it.label }, settings.language.ordinal)
        fill(
            R.id.interval,
            INTERVALS.map { if (it == 0) getString(R.string.interval_manual) else getString(R.string.interval_seconds, it) },
            INTERVALS.indexOf(settings.intervalSeconds).coerceAtLeast(0),
        )
        fill(
            R.id.model,
            listOf(R.string.model_gemini_smart, R.string.model_gemini_fast, R.string.model_opus, R.string.model_sonnet, R.string.model_haiku).map(::getString),
            settings.model.ordinal,
        )
        findViewById<MaterialSwitch>(R.id.speak).isChecked = settings.speak

        val start = findViewById<MaterialButton>(R.id.start)
        start.setOnClickListener { if (WatchService.running.value) WatchService.stop(this) else begin() }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                WatchService.running.collect { start.setText(if (it) R.string.stop else R.string.start) }
            }
        }
    }

    override fun onPause() {
        super.onPause()
        saveChoices()
    }

    private fun saveKey(): Boolean {
        val field = findViewById<EditText>(R.id.key)
        val key = field.text.toString().trim()
        val provider = Settings.providerOf(key)
        if (provider == null) {
            toast(R.string.key_bad)
            return false
        }
        settings.saveApiKey(provider, key)
        field.text.clear()
        showKeyState()
        return true
    }

    private fun showKeyState() {
        val saved = Provider.entries.filter { settings.apiKey(it) != null }.joinToString { it.label }
        findViewById<TextInputLayout>(R.id.key_layout).hint =
            if (saved.isEmpty()) getString(R.string.key_hint) else getString(R.string.key_saved, saved)
    }

    private fun saveChoices() {
        settings.mode = if (findViewById<RadioGroup>(R.id.mode).checkedRadioButtonId == R.id.mode_task) CoachMode.TASK else CoachMode.GAME
        settings.goal = findViewById<EditText>(R.id.goal).text.toString()
        settings.language = AnswerLanguage.entries[selected(R.id.language)]
        settings.intervalSeconds = INTERVALS[selected(R.id.interval)]
        settings.model = CoachModel.entries[selected(R.id.model)]
        settings.speak = findViewById<MaterialSwitch>(R.id.speak).isChecked
    }

    private fun begin() {
        saveChoices()
        // A key that was pasted but not saved is saved now.
        if (findViewById<EditText>(R.id.key).text.isNotBlank() && !saveKey()) return
        val provider = settings.model.provider
        if (settings.apiKey(provider) == null) {
            Toast.makeText(this, getString(R.string.need_key, provider.label), Toast.LENGTH_LONG).show()
            return
        }
        if (!canDrawOverlays(this)) {
            MaterialAlertDialogBuilder(this)
                .setMessage(R.string.need_overlay)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.open_settings) { _, _ ->
                    startActivity(Intent(ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                }
                .show()
            return
        }
        if (Build.VERSION.SDK_INT >= 33) askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS) else askForScreen()
    }

    private fun askForScreen() {
        val manager = getSystemService(MediaProjectionManager::class.java)
        askScreen.launch(
            // Android 14+ can offer "one app only"; the coach needs the whole screen.
            if (Build.VERSION.SDK_INT >= 34) {
                manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
            } else {
                manager.createScreenCaptureIntent()
            },
        )
    }

    private fun fill(id: Int, items: List<String>, selected: Int) = findViewById<Spinner>(id).run {
        adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, items)
        setSelection(selected)
    }

    private fun selected(id: Int) = findViewById<Spinner>(id).selectedItemPosition.coerceAtLeast(0)

    private fun toast(text: Int) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    private companion object {
        val INTERVALS = listOf(0, 10, 20, 30, 60)
    }
}
