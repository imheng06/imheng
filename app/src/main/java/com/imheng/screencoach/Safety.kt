package com.imheng.screencoach

/**
 * What Claude may do on this phone. These rules are enforced here, on the phone, because a text on the screen could try to
 * trick Claude. Free of Android classes so that they can be unit tested.
 */
object Safety {
    private val PRIVATE = Regex(
        "bank|wallet|\\bpay\\b|payment|paypal|\\baba\\b|acleda|\\bwing\\b|true ?money|pi ?pay|binance|coinbase|metamask|" +
            "crypto|authenticator|password|bitwarden|keepass|lastpass|1password",
        RegexOption.IGNORE_CASE,
    )
    private val SYSTEM = setOf(
        "com.android.settings", "com.android.permissioncontroller", "com.google.android.permissioncontroller",
        "com.android.packageinstaller", "com.google.android.packageinstaller",
    )

    /** Words on buttons that send, pay, delete or agree to something. The user must allow each such tap. */
    private val SERIOUS = Regex(
        "\\b(send|post|publish|share|reply|call|buy|pay|purchase|order|checkout|subscribe|donate|transfer|withdraw|" +
            "confirm|delete|remove|uninstall|erase|reset|sign out|log ?out|accept|agree|install|submit|book|apply)\\b|" +
            "ផ្ញើ|ទិញ|បង់|លុប|យល់ព្រម|បញ្ជាក់|ដំឡើង|ហៅ",
        RegexOption.IGNORE_CASE,
    )

    /** Banks, payment and password apps: Claude may neither see nor touch them. */
    fun isPrivate(packageName: String, label: String) = PRIVATE.containsMatchIn(label) || PRIVATE.containsMatchIn(packageName)

    /** Null when Claude may tap and type in this app, otherwise the reason why not. */
    fun whyNotTouch(packageName: String, label: String, isGame: Boolean): String? = when {
        // Otherwise Claude could give itself more rights with the switches in the app.
        packageName == BuildConfig.APPLICATION_ID -> "Only the user may change Screen Coach itself. Open another app first."
        isPrivate(packageName, label) -> "$label is a private app. Screen Coach never touches it."
        packageName in SYSTEM -> "Screen Coach never changes the phone's settings or permissions."
        // Mobile Legends and other online games suspend accounts for automated play.
        isGame -> "Screen Coach does not play games for the user, because online games can ban the account for it. Give advice instead."
        else -> null
    }

    fun needsPermission(button: String) = SERIOUS.containsMatchIn(button)
}
