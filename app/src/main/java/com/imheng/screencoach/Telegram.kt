package com.imheng.screencoach

/**
 * What Screen Coach knows about the official Telegram app: how its screens read, and what Claude may do there without
 * asking. It never signs in to Telegram and never sees the user's Telegram key. Free of Android classes so that it can be
 * unit tested.
 */
object Telegram {
    /** From Google Play, and from telegram.org. The on-device test replaces them by its stand-in. */
    var packages = setOf("org.telegram.messenger", "org.telegram.messenger.web")
        internal set

    fun isIt(packageName: String?) = packageName in packages

    /** The bar above an open chat reads "name, line break, status". The list of chats has no second line. */
    class Header(val name: String) {
        /** Telegram's own chat, to which it sends the codes for signing in. */
        val isService = SERVICE.matches(name)
    }

    fun header(label: String): Header? = label.indexOf('\n').takeIf { it > 0 }?.let { Header(label.take(it).trim()) }

    private val SERVICE = Regex("Telegram( ?[,⋅·].*)?")
    private val SEARCH = Regex("^(search( .*)?|ស្វែងរក.*)$", RegexOption.IGNORE_CASE)
    private val MOVING_AROUND = Regex(
        "^(search( chats)?|go back|back|close|cancel|more options|go to bottom|ស្វែងរក|ថយក្រោយ|ត្រឡប់ក្រោយ|បិទ|បោះបង់)$",
        RegexOption.IGNORE_CASE,
    )
    private val CHAT_ROW = Regex("(^|\\. )(sent|received) .*\\d", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val SEND = Regex("^(send|ផ្ញើ)$", RegexOption.IGNORE_CASE)

    fun isSearch(label: String) = SEARCH.matches(label.trim())

    fun isSend(label: String) = SEND.matches(label.trim())

    /**
     * True for taps that only move around. Everything else needs the user, also what this app has never heard of: joining,
     * leaving, blocking, forwarding, voting, buttons of bots, reactions, links and all settings.
     */
    fun isHarmless(label: String, inList: Boolean, isRow: Boolean, chatIsOpen: Boolean) =
        // Inside a list, other people decide what a button is called. Only a whole row of the list of chats is safe.
        if (inList) isRow && !chatIsOpen && CHAT_ROW.containsMatchIn(label) else MOVING_AROUND.matches(label.trim())

    /** Puts [older], read after scrolling up, before [newer]. Both begin with their oldest message. */
    fun join(older: List<String>, newer: List<String>): List<String> {
        if (older.isEmpty() || newer.isEmpty()) return older + newer
        val shared = (minOf(older.size, newer.size) downTo 1).firstOrNull { older.takeLast(it) == newer.take(it) }
        return if (shared == null) older + GAP + newer else older + newer.drop(shared)
    }

    /** The newest messages that fit, and whether older ones had to be left out. */
    fun newest(messages: List<String>, characters: Int): Pair<List<String>, Boolean> {
        var room = characters
        val fitting = messages.takeLastWhile { room -= it.length + 1; room >= 0 }
        return fitting to (fitting.size < messages.size)
    }

    const val GAP = "[Perhaps some messages are missing or repeated here.]"
}
