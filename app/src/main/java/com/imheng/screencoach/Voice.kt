package com.imheng.screencoach

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale
import kotlin.coroutines.resume
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The phone's own speech services: one writes down what the user says, the other speaks Claude's words. They only turn
 * voice into text and back; the thinking is Claude's. Main thread only.
 */
class Voice(private val context: Context) {
    /**
     * [words] is empty when nothing was said. [problem] is a text for the user if the phone cannot listen. [silent] means
     * that there was not even a noise.
     */
    class Heard(val words: String, val problem: Int? = null, val silent: Boolean = false)

    private val audio = context.getSystemService(AudioManager::class.java)
    private val sound = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()

    /** Makes the game quieter while Claude speaks. */
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(sound).build()

    private var speaker: TextToSpeech? = null
    private var recognizer: SpeechRecognizer? = null

    /** The speech service that worked last. Null is the one that the user chose in the phone's settings. */
    private var service: ComponentName? = ears

    // Speaking.

    /** Returns when it is said, or when the user interrupts it. False if the phone has no voice for this language. */
    suspend fun speak(text: String, language: Locale): Boolean {
        val tts = speaker ?: newSpeaker() ?: return false
        if (tts.setLanguage(language) < TextToSpeech.LANG_AVAILABLE) return false
        audio.requestAudioFocus(focus)
        val worked = try {
            // A speech service that dies in the middle does not say so, and must not hold up the call.
            withTimeoutOrNull(5_000 + text.length * 200L) { say(tts, text) } ?: false
        } finally {
            audio.abandonAudioFocusRequest(focus)
        }
        // The next sentence starts the service again.
        if (!worked) close()
        return worked
    }

    private suspend fun say(tts: TextToSpeech, text: String): Boolean = suspendCancellableCoroutine { ended ->
        fun end(worked: Boolean) {
            if (ended.isActive) ended.resume(worked)
        }
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) = Unit
            override fun onDone(id: String?) = end(true)
            override fun onStop(id: String?, interrupted: Boolean) = end(true)

            @Deprecated("Android still requires it") override fun onError(id: String?) = end(false)
        })
        ended.invokeOnCancellation { tts.stop() }
        if (tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "claude") != TextToSpeech.SUCCESS) end(false)
    }

    private suspend fun newSpeaker(): TextToSpeech? {
        var made: TextToSpeech? = null
        val ready = withTimeoutOrNull(10_000) {
            suspendCancellableCoroutine { done ->
                made = TextToSpeech(context, { status -> if (done.isActive) done.resume(status == TextToSpeech.SUCCESS) }, mouth)
            }
        }
        if (ready != true) made?.shutdown().also { return null }
        return made?.apply { setAudioAttributes(sound) }.also { speaker = it }
    }

    fun stopSpeaking() {
        speaker?.stop()
    }

    // Listening.

    /** Listens until the user stops speaking. [onWords] gets the words so far. */
    suspend fun listen(language: Locale, onWords: (String) -> Unit): Heard {
        if (!EyeService.canHear(context)) return Heard("", R.string.mic_needed)
        var retried = false
        var problem = R.string.speech_missing
        val left = ArrayDeque(otherServices())
        while (true) {
            val levels = mutableListOf<Float>()
            val (words, error) = listenOnce(language, onWords, levels::add)
            when (error) {
                null, SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
                    // A microphone always hears a little. While another app uses it, Android gives this one only silence.
                    return Heard(words, silent = levels.size > 10 && levels.distinct().size == 1)
                // This app may use the microphone, but the speech service has a permission of its own.
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> problem = R.string.speech_no_mic
                SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER ->
                    return Heard(words, R.string.speech_offline.takeIf { words.isEmpty() })
            }
            if (words.isNotEmpty()) return Heard(words)
            if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY && !retried) {
                retried = true
                delay(400)
            } else {
                // This service does not work here, for example not in this language. Phones often have a second one.
                val next = left.removeFirstOrNull()
                service = next ?: ears
                next ?: return Heard("", problem)
            }
        }
    }

    private fun otherServices(): List<ComponentName> = if (ears != null) emptyList() else
        context.packageManager.queryIntentServices(Intent(RecognitionService.SERVICE_INTERFACE), 0)
            .map { ComponentName(it.serviceInfo.packageName, it.serviceInfo.name) }
            // Google's services know the most languages.
            .sortedByDescending { it.packageName.startsWith("com.google.") }
            .filter { it != service }

    private suspend fun listenOnce(language: Locale, onWords: (String) -> Unit, onLevel: (Float) -> Unit): Pair<String, Int?> {
        var words = ""
        val ears = if (service == null) SpeechRecognizer.createSpeechRecognizer(context) else SpeechRecognizer.createSpeechRecognizer(context, service)
        recognizer = ears
        try {
            val error = withTimeoutOrNull(LONGEST_MS) {
                suspendCancellableCoroutine { done ->
                    ears.setRecognitionListener(object : RecognitionListener {
                        fun take(results: Bundle?) {
                            val best = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim()
                            if (!best.isNullOrEmpty()) words = best.also(onWords)
                        }

                        override fun onPartialResults(results: Bundle?) = take(results)
                        override fun onResults(results: Bundle?) {
                            take(results)
                            if (done.isActive) done.resume(null)
                        }

                        override fun onError(error: Int) {
                            if (done.isActive) done.resume(error)
                        }

                        override fun onReadyForSpeech(params: Bundle?) = Unit
                        override fun onBeginningOfSpeech() = Unit
                        override fun onRmsChanged(rmsdB: Float) = onLevel(rmsdB)
                        override fun onBufferReceived(buffer: ByteArray?) = Unit
                        override fun onEndOfSpeech() = Unit
                        override fun onEvent(eventType: Int, params: Bundle?) = Unit
                    })
                    ears.startListening(
                        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, language.toLanguageTag())
                            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true),
                    )
                }
            }
            return words to error
        } finally {
            recognizer = null
            ears.destroy()
        }
    }

    /** The user has finished, although the noise of the game goes on. */
    fun finishListening() {
        recognizer?.stopListening()
    }

    fun close() {
        speaker?.shutdown()
        speaker = null
    }

    companion object {
        private const val LONGEST_MS = 30_000L

        // Changed only by the on-device test, which has speech services of its own.
        internal var ears: ComponentName? = null
        internal var mouth: String? = null
    }
}
