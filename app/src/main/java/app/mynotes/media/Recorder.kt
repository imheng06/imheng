package app.mynotes.media

import app.mynotes.domain.RichDoc
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaRecorder
import android.os.IBinder
import android.system.Os
import android.system.OsConstants
import app.mynotes.MainActivity
import app.mynotes.MyNotesApp
import app.mynotes.R
import app.mynotes.data.Inbox
import app.mynotes.data.NoteRepository
import app.mynotes.domain.Embed
import app.mynotes.domain.FileInfo
import app.mynotes.domain.Spoken
import app.mynotes.domain.clock
import app.mynotes.importer.ImportManager
import app.mynotes.security.Vault
import app.mynotes.security.VaultLockedException
import app.mynotes.security.VaultState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.FileDescriptor
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * Records sound for a note, also while another app is in front.
 *
 * The sound goes to the disk every moment as a plain AAC stream, which stays playable when the app or phone
 * stops suddenly; [recover] turns such a remainder into an attachment at the next start. A recording for a
 * private note is kept in memory instead, because it must never lie unprotected on the disk.
 */
class Recorder(private val app: Context, private val notes: NoteRepository, private val importer: ImportManager, private val vault: Vault, private val speech: Speech, private val scope: CoroutineScope, private val inbox: Inbox) {
    enum class Phase { IDLE, RECORDING, PAUSED, SAVING }
    class Failure(val message: Int)
    data class State(val phase: Phase = Phase.IDLE, val noteId: String? = null, val name: String = "", val millis: Long = 0, /** Newest loudness values, 0 to 100. */ val levels: List<Int> = emptyList(), val interrupted: Boolean = false, val private: Boolean = false, /** The private notes must be opened before it can be saved. */ val waiting: Boolean = false, /** What was understood so far, if writing along is on. */ val live: List<Spoken>? = null, /** Language, if the text goes into the note. */ val dictate: String? = null)

    private val flow = MutableStateFlow(State())
    val state: StateFlow<State> = flow.asStateFlow()
    private val failChannel = Channel<Failure>(Channel.UNLIMITED)
    val failures = failChannel.receiveAsFlow()
    private val dir get() = File(app.filesDir, "recording").apply { mkdirs() }
    private val saving = Mutex()

    @Volatile private var run: Run? = null

    /**
     * The microphone permission must have been given. Starts the service, which then calls [begin].
     * With [dictate], a language, the spoken text also goes into the note itself.
     */
    fun start(noteId: String, name: String, private: Boolean, transcribe: Boolean = false, dictate: String? = null) {
        if (flow.value.phase != Phase.IDLE) return
        if (notes.files.dir.usableSpace < 80L shl 20) { failChannel.trySend(Failure(R.string.err_storage)); return }
        flow.value = State(Phase.RECORDING, noteId, name, private = private, live = if (transcribe) emptyList() else null, dictate = dictate)
        try { app.startForegroundService(Intent(app, RecorderService::class.java)) } catch (e: IllegalStateException) { flow.value = State(); failChannel.trySend(Failure(R.string.record_failed)) }
    }

    fun pause() { run?.let { it.paused = true; flow.value = flow.value.copy(phase = Phase.PAUSED) } }
    fun resume() { run?.let { it.paused = false; flow.value = flow.value.copy(phase = Phase.RECORDING, interrupted = false) } }
    fun rename(name: String) { flow.value = flow.value.copy(name = name); run?.let { r -> r.file?.let { File(it.path + ".name").writeText("${r.noteId}\n$name") } } }
    fun stop() { val r = run; if (r == null) { if (flow.value.phase != Phase.SAVING) flow.value = State() } else { flow.value = flow.value.copy(phase = Phase.SAVING); r.stopped = true } }
    fun discard() { run?.let { it.thrown = true; it.stopped = true } ?: run { flow.value = State() } }

    /** Called by the service once Android allows the microphone. */
    internal fun begin() {
        val s = flow.value
        if (run != null || s.phase != Phase.RECORDING) return
        val r = Run(s.noteId!!, s.private, s.live != null, s.dictate); run = r
        Thread({ r.work() }, "recorder").start()
    }

    private inner class Run(val noteId: String, val private: Boolean, val transcribe: Boolean, val dictate: String?) {
        @Volatile var paused = false; @Volatile var stopped = false; @Volatile var thrown = false
        val file: File? = if (private) null else File(dir, "$noteId-${System.currentTimeMillis()}.aac")
        val memory: FileDescriptor? = if (private) Os.memfd_create("recording", 0) else null
        private val wave = ArrayList<Int>()
        private var samples = 0L
        /** Sound on its way to speech recognition, which may be slower than the microphone and must not hold it up. */
        private val heard = Channel<FloatArray>(BACKLOG)
        /** Recognition fell minutes behind. It is done from the finished file instead, before the waiting sound fills the memory. */
        private var behind = false
        private val writer = if (!transcribe) null else scope.async(Dispatchers.Default) {
            val l = speech.live() ?: return@async null
            try { val rs = Resampler(RATE, Pcm.RATE); for (x in heard) { l.accept(rs.add(x)); flow.value = flow.value.let { if (it.live == null) it else it.copy(live = l.spoken) } }; l.finish() } catch (e: Exception) { null } finally { l.close() }
        }

        @SuppressLint("MissingPermission")
        fun work() {
            var rec: AudioRecord? = null; var codec: MediaCodec? = null; var failed = 0
            val out = file?.let(::FileOutputStream) ?: FileOutputStream(memory!!)
            try {
                file?.let { File(it.path + ".name").writeText("$noteId\n${flow.value.name}") }
                val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                rec = AudioRecord(MediaRecorder.AudioSource.MIC, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, RATE))
                if (rec.state != AudioRecord.STATE_INITIALIZED) throw IOException("microphone")
                codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply {
                    configure(MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, RATE, 1).apply {
                        setInteger(MediaFormat.KEY_BIT_RATE, 96_000); setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC); setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, STEP * 2)
                    }, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE); start()
                }
                rec.startRecording()
                val pcm = ShortArray(STEP); val info = MediaCodec.BufferInfo(); val bytes = ByteBuffer.allocateDirect(STEP * 2).order(java.nio.ByteOrder.nativeOrder())
                var idle = false; var space = 0
                while (!stopped) {
                    if (paused) { if (!idle) { rec.stop(); idle = true }; Thread.sleep(40); continue }
                    if (idle) { rec.startRecording(); idle = false }
                    val n = rec.read(pcm, 0, STEP)
                    if (n < 0) throw IOException("read $n")
                    if (n == 0) continue
                    // Android hands out silence while a call or another app holds the microphone.
                    val muted = rec.activeRecordingConfiguration?.isClientSilenced == true
                    level(pcm, n, muted)
                    if (writer != null && !behind && !heard.trySend(FloatArray(n) { pcm[it] / 32768f }).isSuccess) { behind = true; writer.cancel(); flow.value = flow.value.copy(live = null) }
                    bytes.clear(); bytes.asShortBuffer().put(pcm, 0, n); bytes.limit(n * 2)
                    feed(codec, bytes, n, info, out)
                    samples += n
                    if (++space % 200 == 0 && notes.files.dir.usableSpace < 40L shl 20) { failed = R.string.record_full; break }
                }
                feed(codec, null, 0, info, out)
            } catch (e: Exception) { failed = R.string.record_failed
            } finally { runCatching { rec?.release() }; runCatching { codec?.release() }; runCatching { out.flush(); if (file != null) out.close() } }
            finish(failed)
        }

        private fun level(p: ShortArray, n: Int, muted: Boolean) {
            var sum = 0.0; for (i in 0 until n) sum += p[i].toDouble() * p[i]
            wave.add(loudness(sqrt(sum / n) / 32768))
            flow.value = flow.value.let { if (it.phase == Phase.SAVING) it else it.copy(millis = (samples + n) * 1000 / RATE, levels = wave.takeLast(160), interrupted = muted) }
        }

        /** Passes sound to the encoder and writes what comes out; null ends the stream. */
        private fun feed(c: MediaCodec, data: ByteBuffer?, n: Int, info: MediaCodec.BufferInfo, out: FileOutputStream) {
            var given = false; var tries = 0
            while (true) {
                if (!given) { val i = c.dequeueInputBuffer(10_000); if (i >= 0) {
                    val at = samples * 1_000_000 / RATE
                    if (data == null) c.queueInputBuffer(i, 0, 0, at, MediaCodec.BUFFER_FLAG_END_OF_STREAM) else { c.getInputBuffer(i)!!.run { clear(); put(data) }; c.queueInputBuffer(i, 0, n * 2, at, 0) }
                    given = true
                } }
                val o = c.dequeueOutputBuffer(info, if (data == null) 10_000 else 0)
                if (o >= 0) {
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && info.size > 0) { val b = ByteArray(info.size + 7); header(b, info.size + 7); c.getOutputBuffer(o)!!.run { position(info.offset); get(b, 7, info.size) }; out.write(b) }
                    c.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                } else if (given && data != null) return
                else if (++tries > 300) return
            }
        }

        private fun finish(failed: Int) {
            heard.close()
            val s = flow.value
            if (failed != 0) failChannel.trySend(Failure(failed))
            if (thrown || samples == 0L) { writer?.cancel(); file?.let(::drop); memory?.let(Os::close); end(); return }
            flow.value = s.copy(phase = Phase.SAVING)
            scope.launch(Dispatchers.IO) {
                try {
                    // The sound is saved at once. Text that is not ready within a moment is added to it later.
                    val spoken = if (writer == null || behind) null else withTimeoutOrNull(2_000) { writer.await().orEmpty() }
                    while (true) try {
                        val id = store(file, memory, noteId, flow.value.name, wave, spoken.orEmpty())
                        if (behind) speech.start(id, "en") { written(id, it) } else if (writer != null && spoken == null) speech.follow(id, writer) { written(id, null) }
                        else if (dictate == "km") speech.start(id, "km") { written(id, it) } else written(id, null)
                        break
                    } catch (e: VaultLockedException) {
                        // The private notes were locked meanwhile. The sound waits in memory until they are opened again.
                        flow.value = flow.value.copy(waiting = true); vault.state.first { it == VaultState.UNLOCKED }; flow.value = flow.value.copy(waiting = false)
                    }
                } catch (e: Exception) { failChannel.trySend(Failure(if (file != null) R.string.record_kept else R.string.record_failed))
                } finally { memory?.let(Os::close); end() }
            }
        }

        /** Dictation: puts the finished text into the note. */
        private fun written(id: String, problem: Int?) {
            if (dictate == null) return
            scope.launch(Dispatchers.IO) {
                val t = runCatching { notes.attachmentsNow(noteId).firstOrNull { it.id == id }?.text }.getOrNull().orEmpty()
                if (t.isBlank()) failChannel.trySend(Failure(problem ?: R.string.speech_nothing)) else inbox.put(noteId, Inbox.Item(doc = Inbox.lines(t)))
            }
        }

        private fun end() { run = null; flow.value = State(); app.stopService(Intent(app, RecorderService::class.java)) }
    }

    /** Puts the stream into an ordinary .m4a file, without encoding it again, and attaches it. */
    private suspend fun store(raw: File?, memory: FileDescriptor?, noteId: String, name: String, wave: List<Int>, spoken: List<Spoken> = emptyList()): String = saving.withLock {
        val note = notes.load(noteId) ?: throw IOException("note")
        val length: Long
        val f: NoteRepository.NewFile
        if (raw != null) {
            val m4a = File(dir, raw.name + ".m4a")
            length = raw.inputStream().use { i -> wrap(i.fd, { MediaMuxer(m4a.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4) }) }
            f = importer.stageFile(m4a, "$name.m4a", "audio/mp4", note.isPrivate, extra = info(length, wave, spoken)) ?: throw IOException("empty")
        } else {
            val fd = Os.memfd_create("m4a", 0)
            try {
                length = wrap(memory!!, { MediaMuxer(fd, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4) })
                Os.lseek(fd, 0, OsConstants.SEEK_SET)
                f = NoteRepository.NewFile(notes.files.stage(FileInputStream(fd), encrypt = note.isPrivate), "$name.m4a", "audio/mp4", 0, 0, info(length, wave, spoken))
            } finally { Os.close(fd) }
        }
        val a = notes.attach(noteId, f.staged, f.name, f.mime, text = Speech.text(spoken), extra = f.extra)
        raw?.let(::drop)
        inbox.put(noteId, Inbox.Item(listOf(Embed(file = a.ref, name = a.name))))
        a.id
    }

    private fun info(ms: Long, wave: List<Int>, spoken: List<Spoken>) = FileInfo(duration = ms, wave = squeeze(wave, 240), spoken = spoken, language = if (spoken.isEmpty()) "" else "en").toJson()

    private fun drop(f: File) { f.delete(); File(f.path + ".name").delete(); File(f.path + ".m4a").delete() }

    /** Attaches recordings that were cut off by a crash or an empty battery. */
    suspend fun recover() {
        if (flow.value.phase != Phase.IDLE) return
        dir.listFiles { f -> f.name.endsWith(".aac") }?.forEach { f ->
            val l = runCatching { File(f.path + ".name").readLines() }.getOrNull()
            if (f.length() < 1000) drop(f)
            else try { store(f, null, l?.getOrNull(0) ?: f.name.take(36), l?.getOrNull(1) ?: "", emptyList()) } catch (e: Exception) {
                // The note was deleted meanwhile: the sound still must not vanish.
                if (runCatching { notes.load(l?.getOrNull(0) ?: f.name.take(36)) }.getOrNull() == null) runCatching { val n = notes.create(l?.getOrNull(1).orEmpty(), RichDoc.EMPTY, null); store(f, null, n.id, l?.getOrNull(1).orEmpty(), emptyList()) }
            }
        }
    }

    companion object {
        const val RATE = 44_100
        private const val STEP = 2048
        /** About two minutes of sound. */
        private const val BACKLOG = 120 * RATE / STEP

        private fun header(b: ByteArray, len: Int) {
            b[0] = 0xFF.toByte(); b[1] = 0xF1.toByte(); b[2] = ((1 shl 6) or (4 shl 2)).toByte(); b[3] = ((1 shl 6) or (len shr 11)).toByte(); b[4] = (len shr 3).toByte(); b[5] = (((len and 7) shl 5) or 0x1F).toByte(); b[6] = 0xFC.toByte()
        }

        /** Copies the frames of an AAC stream. The time of each frame is counted, since a stream has none. */
        private fun wrap(from: FileDescriptor, muxer: () -> MediaMuxer): Long {
            Os.lseek(from, 0, OsConstants.SEEK_SET)
            val m = muxer(); var frames = 0L
            try {
                val input = java.io.DataInputStream(java.io.BufferedInputStream(FileInputStream(from), 1 shl 16))
                val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, RATE, 1).apply { setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC); setByteBuffer("csd-0", ByteBuffer.wrap(byteArrayOf(0x12, 0x08))) }
                val track = m.addTrack(format); m.start()
                val head = ByteArray(7); val info = MediaCodec.BufferInfo()
                while (true) {
                    try { input.readFully(head) } catch (e: java.io.EOFException) { break }
                    if (head[0] != 0xFF.toByte()) break
                    val len = ((head[3].toInt() and 3) shl 11) or ((head[4].toInt() and 0xFF) shl 3) or ((head[5].toInt() and 0xE0) shr 5)
                    val body = ByteArray((len - 7).coerceAtLeast(0))
                    // The last piece may be cut off in the middle.
                    try { input.readFully(body) } catch (e: java.io.EOFException) { break }
                    info.set(0, body.size, frames * 1024 * 1_000_000 / RATE, MediaCodec.BUFFER_FLAG_KEY_FRAME); m.writeSampleData(track, ByteBuffer.wrap(body), info); frames++
                }
                if (frames == 0L) throw IOException("empty")
                m.stop()
            } finally { m.release() }
            return frames * 1024 * 1000 / RATE
        }

        internal fun loudness(rms: Double) = ((20 * log10(rms + 1e-7) + 55) / 50 * 100).toInt().coerceIn(2, 100)
        internal fun squeeze(l: List<Int>, n: Int): List<Int> = if (l.size <= n) l.toList() else List(n) { i -> l.subList(i * l.size / n, maxOf((i + 1) * l.size / n, i * l.size / n + 1)).max() }
    }
}

/** Keeps the microphone available while the screen is off or another app is open, and shows that it is on. */
class RecorderService : Service() {
    private val scope = CoroutineScope(Dispatchers.Main + kotlinx.coroutines.SupervisorJob())
    private val recorder get() = (application as MyNotesApp).container.recorder

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            PAUSE -> { recorder.pause(); return START_NOT_STICKY }
            RESUME -> { recorder.resume(); return START_NOT_STICKY }
            STOP -> { recorder.stop(); return START_NOT_STICKY }
        }
        try { startForeground(2, notification(recorder.state.value), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) } catch (e: SecurityException) { recorder.discard(); stopSelf(); return START_NOT_STICKY }
        recorder.begin()
        scope.launch {
            var shown: Any? = null
            recorder.state.collect { s -> val now = s.phase to s.millis / 1000; if (s.phase != Recorder.Phase.IDLE && now != shown) { shown = now; getSystemService(NotificationManager::class.java).notify(2, notification(s)) } }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() { scope.coroutineContext[kotlinx.coroutines.Job]?.cancel(); super.onDestroy() }

    private fun notification(s: Recorder.State): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.record_audio), NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 2, Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_NOTE, s.noteId), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        fun action(icon: Int, label: Int, a: String) = Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(this, icon), getString(label), PendingIntent.getService(this, a.hashCode(), Intent(this, RecorderService::class.java).setAction(a), PendingIntent.FLAG_IMMUTABLE)).build()
        val paused = s.phase == Recorder.Phase.PAUSED
        return Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_mic).setOngoing(true).setContentIntent(open).setOnlyAlertOnce(true)
            .setContentTitle(getString(if (paused) R.string.record_paused else if (s.waiting) R.string.record_waiting else if (s.phase == Recorder.Phase.SAVING) R.string.saving else R.string.recording)).setContentText(clock(s.millis))
            .addAction(if (paused) action(R.drawable.ic_mic, R.string.resume, RESUME) else action(R.drawable.ic_pause, R.string.pause, PAUSE)).addAction(action(R.drawable.ic_stop, R.string.stop, STOP)).build()
    }

    companion object { private const val CHANNEL = "recording"; private const val PAUSE = "pause"; private const val RESUME = "resume"; private const val STOP = "stop" }
}
