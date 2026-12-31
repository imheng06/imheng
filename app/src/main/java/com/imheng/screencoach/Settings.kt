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

    /** Null until the user has tapped "Connect this phone" on the relay's page, if the app was built without an address. */
    var relay: Relay?
        get() = prefs.getString(RELAY, BuildConfig.RELAY)?.ifEmpty { null }?.let(::Relay)
        set(v) = prefs.edit().putString(RELAY, v?.address.orEmpty()).apply()

    /** The user has copied the link for Claude, so a tap on the eye now means a call and not a picture. */
    var linkCopied: Boolean
        get() = prefs.getBoolean(LINK_COPIED, false)
        set(v) = prefs.edit().putBoolean(LINK_COPIED, v).apply()

    val canCall get() = relay != null && linkCopied

    /** Claude has used this phone at least once, so the user has finished the setup. */
    var claudeWasHere: Boolean
        get() = prefs.getBoolean(CLAUDE_WAS_HERE, false)
        set(v) = prefs.edit().putBoolean(CLAUDE_WAS_HERE, v).apply()

    /** During a call, Claude also looks by itself now and then. */
    var liveTips: Boolean
        get() = prefs.getBoolean(LIVE_TIPS, true)
        set(v) = prefs.edit().putBoolean(LIVE_TIPS, v).apply()

    /** Claude may open apps, tap and type. Off until the user switches it on. */
    var control: Boolean
        get() = prefs.getBoolean(CONTROL, false)
        set(v) = prefs.edit().putBoolean(CONTROL, v).apply()

    /** Claude may find and read chats in Telegram, and stays connected for that without a call. Off at first. */
    var telegram: Boolean
        get() = prefs.getBoolean(TELEGRAM, false)
        set(v) = prefs.edit().putBoolean(TELEGRAM, v).apply()

    /** The secret that only this phone and the user's Claude know. */
    val key: String
        get() = prefs.getString(KEY, null) ?: ByteArray(32).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) }
            .also { prefs.edit().putString(KEY, it).apply() }

    /** Earlier versions could store a paid Claude key. This one never uses one, so it must not stay on the phone. */
    fun forgetPaidKey() {
        val old = prefs.all.keys - setOf(GOAL, KHMER, ASKED_BATTERY, EYE_SIZE, EYE_X, EYE_Y, RELAY, LINK_COPIED, CLAUDE_WAS_HERE, LIVE_TIPS, CONTROL, TELEGRAM, KEY)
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
        const val RELAY = "relay"
        const val LINK_COPIED = "link_copied"
        const val CLAUDE_WAS_HERE = "claude_was_here"
        const val LIVE_TIPS = "live_tips"
        const val CONTROL = "control"
        const val TELEGRAM = "telegram"
        const val KEY = "relay_key"
    }
}
