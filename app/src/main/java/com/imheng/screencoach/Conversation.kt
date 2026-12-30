package com.imheng.screencoach

import android.os.SystemClock
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Where the spoken call with Claude is at the moment. */
enum class Call { AWAY, READY, LISTENING, THINKING, SPEAKING }

/**
 * The spoken call between the user and Claude. Claude's side is the tool "talk", which says something and then waits for
 * the user. The user's side is a tap on the eye. Main thread only.
 */
class Conversation(private val scope: CoroutineScope, private val voice: Voice, private val host: Host) {
    interface Host {
        val paused: Boolean

        /** Claude also looks by itself now and then, and speaks up when it matters. */
        val liveTips: Boolean
        val language: Locale

        fun onCall(call: Call)

        /** What the user or Claude says, to read along. */
        fun showWords(text: String)

        fun showProblem(text: Int)

        /** The screen as Claude gets to see it. [live] means that nobody asked. */
        suspend fun glance(live: Boolean): Glance
    }

    /** [changed] is false when there is nothing new to see since the last time. */
    class Glance(val text: String, val pictures: List<String> = emptyList(), val changed: Boolean = false)

    /** What the user said and Claude has not got yet. */
    private val said = MutableStateFlow("")
    private var turn: Job? = null
    private var ears: Job? = null
    private var leaving: Job? = null

    var isHere = false
        private set
    private var listening = false
    private var speaking = false
    private var thinking = false

    /** In the middle of a conversation the user need not tap before the next sentence. */
    private var conversing = false
    private var lastNews = 0L

    private fun update() = host.onCall(
        when {
            listening -> Call.LISTENING
            speaking -> Call.SPEAKING
            !isHere -> Call.AWAY
            thinking -> Call.THINKING
            else -> Call.READY
        },
    )

    // Claude's side.

    suspend fun talk(say: String, hangUp: Boolean): Answer {
        // A newer call replaces one that nobody waits for any more.
        while (turn?.isActive == true) turn?.cancelAndJoin()
        turn = currentCoroutineContext().job
        leaving?.cancel()
        if (!isHere) {
            lastNews = now()
            conversing = true
        }
        isHere = true
        thinking = false
        update()
        try {
            val end = now() + waitMs
            if (say.isNotBlank() && !host.paused) {
                speak(say.take(LONGEST_SPEECH))
                if (conversing && !hangUp && said.value.isEmpty()) hear()
            }
            if (!hangUp) return waitForUser(end)
            leave()
            return Answer("The call has ended.")
        } finally {
            if (isHere) expectClaude()
        }
    }

    private suspend fun speak(text: String) {
        speaking = true
        update()
        host.showWords(text)
        try {
            voice.speak(text, host.language)
        } finally {
            speaking = false
            update()
        }
    }

    private suspend fun waitForUser(end: Long): Answer {
        var nextGlance = now() + glanceMs
        while (true) {
            val until = if (host.liveTips && !host.paused) minOf(end, nextGlance) else end
            withTimeoutOrNull(maxOf(1, until - now())) { said.first { it.isNotEmpty() } }
            val words = said.value
            if (words.isNotEmpty()) {
                said.value = ""
                return answerTo(words)
            }
            if (listening && now() < end + SENTENCE_MS) {
                delay(100)
                continue
            }
            conversing = false
            if (now() - lastNews > QUIET_MS) {
                leave()
                return Answer("Nothing has happened for a long time, so the call has ended. Do not call talk again. The user calls you when they need you.")
            }
            if (host.paused) return Answer("The user has paused Screen Coach: you see and hear nothing for now. Call talk again without say.")
            if (now() >= end) return Answer("The user said nothing. Call talk again without say.")
            nextGlance = now() + glanceMs
            val glance = host.glance(live = true)
            if (glance.changed) {
                lastNews = now()
                return Answer(
                    "The user said nothing. ${glance.text} Speak only if something important is happening right now. " +
                        "Otherwise call talk again without say.",
                    glance.pictures,
                )
            }
        }
    }

    private suspend fun answerTo(words: String): Answer {
        conversing = true
        thinking = true
        lastNews = now()
        update()
        val glance = host.glance(live = false)
        val language = if (host.language.language == "km") " Answer in Khmer." else ""
        return Answer("The user says: \"$words\"\n${glance.text}$language", glance.pictures)
    }

    /** Claude is doing something for the user, so it is still there. */
    fun claudeIsBusy() {
        if (isHere) expectClaude()
    }

    /** Claude can also leave without a word, when the plan's limit is reached or the internet fails. */
    private fun expectClaude() {
        leaving?.cancel()
        leaving = scope.launch {
            delay(comesBackMs)
            if (thinking) host.showProblem(R.string.claude_lost)
            leave()
        }
    }

    private fun leave() {
        isHere = false
        thinking = false
        conversing = false
        update()
    }

    // The user's side.

    /** Speak now, or finished speaking. While Claude speaks, it interrupts. */
    fun onTap() {
        if (listening) voice.finishListening() else hear()
    }

    private fun hear() {
        if (listening || host.paused) return
        voice.stopSpeaking()
        listening = true
        update()
        ears = scope.launch {
            try {
                val heard = voice.listen(host.language, host::showWords)
                heard.problem?.let(host::showProblem)
                if (heard.words.isNotEmpty()) {
                    thinking = true
                    said.value = "${said.value} ${heard.words}".trim()
                }
            } finally {
                listening = false
                update()
            }
        }
    }

    /** For a pause: nothing is heard or said any more. */
    fun hush() {
        ears?.cancel()
        voice.stopSpeaking()
        said.value = ""
        thinking = false
        conversing = false
        update()
    }

    private fun now() = SystemClock.elapsedRealtime()

    internal companion object {
        private const val SENTENCE_MS = 15_000L
        private const val QUIET_MS = 15 * 60_000L
        private const val LONGEST_SPEECH = 1_000

        // Shorter only in the on-device test.

        /** Claude's side takes a call of more than two minutes out of the conversation. */
        var waitMs = 95_000L

        /** How often Claude looks by itself. */
        var glanceMs = 45_000L
        var comesBackMs = 90_000L
    }
}
