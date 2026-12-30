package com.imheng.screencoach

import android.content.Context
import java.security.KeyStore

/** The user's choices. They stay on the phone. */
class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var goal: String
        get() = prefs.getString(GOAL, "").orEmpty()
        set(v) = prefs.edit().putString(GOAL, v).apply()

    var inKhmer: Boolean
        get() = prefs.getBoolean(KHMER, true)
        set(v) = prefs.edit().putBoolean(KHMER, v).apply()

    /** Android's battery question is asked only once. */
    var askedAboutBattery: Boolean
        get() = prefs.getBoolean(ASKED_BATTERY, false)
        set(v) = prefs.edit().putBoolean(ASKED_BATTERY, v).apply()

    /** Earlier versions could store a paid Claude key. This one never uses one, so it must not stay on the phone. */
    fun forgetPaidKey() {
        val old = prefs.all.keys - setOf(GOAL, KHMER, ASKED_BATTERY)
        if (old.isEmpty()) return
        prefs.edit().apply { old.forEach(::remove) }.apply()
        runCatching { KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry("api_key") }
    }

    private companion object {
        const val GOAL = "goal"
        const val KHMER = "khmer"
        const val ASKED_BATTERY = "asked_battery"
    }
}
