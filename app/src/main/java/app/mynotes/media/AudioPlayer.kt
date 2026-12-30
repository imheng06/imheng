package app.mynotes.media

import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import app.mynotes.data.NoteRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Plays one recording at a time. A private recording is decrypted into memory, never onto the disk. */
class AudioPlayer(private val notes: NoteRepository, private val audio: AudioManager, private val scope: CoroutineScope) {
    data class State(val id: String? = null, val playing: Boolean = false, val position: Long = 0, val duration: Long = 0, val speed: Float = 1f, val failed: Boolean = false)

    private val flow = MutableStateFlow(State())
    val state: StateFlow<State> = flow.asStateFlow()
    private var player: MediaPlayer? = null
    private var ticker: Job? = null
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setOnAudioFocusChangeListener { if (it < 0) scope.launch(Dispatchers.Main) { pause() } }.build()

    fun toggle(id: String) { if (flow.value.id == id && flow.value.playing) pause() else play(id) }

    fun play(id: String, from: Long? = null) = scope.launch(Dispatchers.Main) {
        if (flow.value.id != id || player == null) {
            stop()
            flow.value = State(id, speed = flow.value.speed)
            val p = MediaPlayer()
            try {
                withContext(Dispatchers.IO) {
                    p.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                    notes.files.openSeekable(notes.attachmentEntity(id)!!).use { p.setDataSource(it.fileDescriptor) }
                    p.prepare()
                }
            } catch (e: Exception) { p.release(); flow.value = State(id, failed = true); return@launch }
            if (flow.value.id != id) { p.release(); return@launch }
            player = p
            p.setOnCompletionListener { ticker?.cancel(); audio.abandonAudioFocusRequest(focus); flow.value = flow.value.copy(playing = false, position = 0); runCatching { p.seekTo(0) } }
            flow.value = flow.value.copy(duration = p.duration.toLong())
        }
        val p = player ?: return@launch
        if (from != null) p.seekTo(from.coerceIn(0, p.duration.toLong()), MediaPlayer.SEEK_CLOSEST)
        audio.requestAudioFocus(focus)
        p.start(); p.playbackParams = p.playbackParams.setSpeed(flow.value.speed)
        flow.value = flow.value.copy(playing = true, position = p.currentPosition.toLong())
        ticker?.cancel()
        ticker = scope.launch(Dispatchers.Main) { while (isActive) { delay(80); val q = player ?: break; flow.value = flow.value.copy(position = q.currentPosition.toLong()) } }
    }

    fun pause() { player?.runCatching { if (isPlaying) pause() }; ticker?.cancel(); audio.abandonAudioFocusRequest(focus); flow.value = flow.value.copy(playing = false) }
    fun seek(id: String, to: Long) { if (flow.value.id == id && player != null) { player!!.seekTo(to, MediaPlayer.SEEK_CLOSEST); flow.value = flow.value.copy(position = to) } else play(id, to) }
    fun speed(v: Float) { flow.value = flow.value.copy(speed = v); if (flow.value.playing) player?.runCatching { playbackParams = playbackParams.setSpeed(v) } }
    fun stop() { ticker?.cancel(); player?.release(); player = null; audio.abandonAudioFocusRequest(focus); flow.value = State(speed = flow.value.speed) }
}
