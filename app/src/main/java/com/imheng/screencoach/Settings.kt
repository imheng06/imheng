package com.imheng.screencoach

import android.content.Context
import java.security.KeyStore
import java.security.SecureRandom

/** The user's choices. They stay on the phone. */
class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var goal: String
        get() = prefs.getString(GOAL, "").orEmpty()
        set(v) = prefs.edit().putString(GOAL, v).apply()

    var inKhmer: Boolean
        get() = prefs.getBoolean(KHMER, false)
        set(v) = prefs.edit().putBoolean(KHMER, v).apply()

    /** Android's battery question is asked only once. */
    var askedAboutBattery: Boolean
        get() = prefs.getBoolean(ASKED_BATTERY, false)
        set(v) = prefs.edit().putBoolean(ASKED_BATTERY, v).apply()

    var eyeSizeDp: Int
        get() = prefs.getInt(EYE_SIZE, EyePlace.NORMAL_DP)
        set(v) = prefs.edit().putInt(EYE_SIZE, v).apply()

    /** See [EyePlace]. */
    var eyePlace: Pair<Float, Float>
        get() = prefs.getFloat(EYE_X, 0.02f) to prefs.getFloat(EYE_Y, 0.2f)
        set(v) = prefs.edit().putFloat(EYE_X, v.first).putFloat(EYE_Y, v.second).apply()

    /** The user has started to connect Claude. From then on the phone keeps in touch with the relay while it is running. */
    var connected: Boolean
        get() = prefs.getBoolean(CONNECTED, false)
        set(v) = prefs.edit().putBoolean(CONNECTED, v).apply()

    /** Claude may open apps, tap and type. Off until the user switches it on. */
    var control: Boolean
        get() = prefs.getBoolean(CONTROL, false)
        set(v) = prefs.edit().putBoolean(CONTROL, v).apply()

    /** The secret that only this phone and the user's Claude know. */
    val key: String
        get() = prefs.getString(KEY, null) ?: ByteArray(32).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) }
            .also { prefs.edit().putString(KEY, it).apply() }

    /** Earlier versions could store a paid Claude key. This one never uses one, so it must not stay on the phone. */
    fun forgetPaidKey() {
        val old = prefs.all.keys - setOf(GOAL, KHMER, ASKED_BATTERY, EYE_SIZE, EYE_X, EYE_Y, CONNECTED, CONTROL, KEY)
        if (old.isEmpty()) return
        prefs.edit().apply { old.forEach(::remove) }.apply()
        runCatching { KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry("api_key") }
    }

    private companion object {
        const val GOAL = "goal"
        const val KHMER = "answer_in_khmer"
        const val ASKED_BATTERY = "asked_battery"
        const val EYE_SIZE = "eye_size"
        const val EYE_X = "eye_x"
        const val EYE_Y = "eye_y"
        const val CONNECTED = "connected"
        const val CONTROL = "control"
        const val KEY = "relay_key"
    }
}
