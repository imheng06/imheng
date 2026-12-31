package app.mynotes.media

import android.content.Context
import app.mynotes.R
import app.mynotes.data.NoteRepository
import app.mynotes.data.files.LowStorageException
import app.mynotes.domain.FileInfo
import app.mynotes.domain.Spoken
import app.mynotes.security.VaultLockedException
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineMoonshineModelConfig
import com.k2fsa.sherpa.onnx.OfflineOmnilingualAsrCtcModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.sqrt
import okhttp3.OkHttpClient
import okhttp3.Request
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/**
 * Turns recordings into text on the phone itself. Nothing is sent anywhere.
 * English is built in. Khmer needs a larger model that the user can download once.
 */
class Speech(private val app: Context, private val notes: NoteRepository, private val scope: CoroutineScope) {
    data class Work(val id: String, val progress: Float)
    sealed interface Model { data object None : Model; data class Loading(val part: Float) : Model; data object Ready : Model; data class Failed(val message: Int) : Model }

    private val workFlow = MutableStateFlow<Work?>(null)
    val work: StateFlow<Work?> = workFlow.asStateFlow()
    private val modelFlow = MutableStateFlow<Model>(if (File(app.filesDir, "speech/km/$MODEL").exists()) Model.Ready else Model.None)
    val khmer: StateFlow<Model> = modelFlow.asStateFlow()
    private var job: Job? = null; private var loading: Job? = null
    private val dir = File(app.filesDir, "speech/km")
    val khmerSize get() = dir.listFiles()?.sumOf { it.length() } ?: 0

    fun ready(language: String) = language != "km" || modelFlow.value == Model.Ready

    /** Writes the transcript of a recording next to it. [done] gets a message only if something went wrong. */
    fun start(id: String, language: String, done: (Int?) -> Unit) {
        if (job?.isActive == true) return
        val before = job
        workFlow.value = Work(id, 0f)
        job = scope.launch(Dispatchers.Default) {
            // A cancelled one still finishes its sentence. Two at once would need too much memory.
            before?.join()
            val problem = try {
                val a = notes.attachmentEntity(id) ?: throw IOException("gone")
                val loud = ArrayList<Int>()
                val spoken = withContext(Dispatchers.IO) { notes.files.openSeekable(a) }.use { fd ->
                    val f: (Float) -> Boolean = { p -> coroutineContext.isActive.also { if (it) workFlow.value = Work(id, p) } }
                    recognise(fd.fileDescriptor, language, loud, f)
                }
                ensureActive()
                val item = notes.attachmentsNow(a.noteId).first { it.id == id }
                val old = FileInfo.of(item.extra)
                notes.describe(id, text = text(spoken), extra = old.copy(spoken = spoken, language = language, wave = old.wave.ifEmpty { Recorder.squeeze(loud, 240) }).toJson())
                if (spoken.isEmpty()) R.string.speech_nothing else null
            } catch (e: CancellationException) { null } catch (e: VaultLockedException) { R.string.private_locked } catch (e: Exception) { R.string.speech_failed } catch (e: LinkageError) { R.string.speech_failed } catch (e: OutOfMemoryError) { R.string.speech_failed }
            ensureActive()
            workFlow.value = null
            withContext(Dispatchers.Main) { done(problem) }
        }
    }

    fun cancel() { job?.cancel(); workFlow.value = null }

    /** Adds the text of a recording that was already saved, as soon as [text] is ready. */
    fun follow(id: String, text: Deferred<List<Spoken>?>, then: () -> Unit = {}) {
        val show = job?.isActive != true
        if (show) workFlow.value = Work(id, 0f)
        val j = scope.launch(Dispatchers.Default) {
            try {
                val spoken = text.await().orEmpty()
                val a = notes.attachmentEntity(id) ?: return@launch
                val item = notes.attachmentsNow(a.noteId).first { it.id == id }
                if (spoken.isNotEmpty()) notes.describe(id, text = text(spoken), extra = FileInfo.of(item.extra).copy(spoken = spoken, language = "en").toJson())
                then()
            } catch (e: CancellationException) { text.cancel() } catch (e: Exception) { /* The recording stays, and its text can be asked for again. */
            } finally { if (show) workFlow.value = null }
        }
        if (show) job = j
    }

    /** [loud] gets the loudness, 0 to 100, to draw the curve of a recording that came from another app. */
    private fun recognise(fd: java.io.FileDescriptor, language: String, loud: MutableList<Int>, progress: (Float) -> Boolean): List<Spoken> {
        val l = Listener(app, if (language == "km") dir else null)
        try { Pcm.decode(fd) { x, p -> loud.add(Recorder.loudness(sqrt(x.sumOf { (it * it).toDouble() } / x.size))); l.accept(x); progress(p) }; return l.finish() } finally { l.close() }
    }

    /** Writes along while someone speaks English. Null if this phone cannot run it. */
    fun live(): Listener? = try { Listener(app, null) } catch (e: Exception) { null } catch (e: LinkageError) { null }

    /** Downloads the Khmer model. Only the user can start this; it needs about 280 MB of data and 650 MB of space while unpacking. */
    fun download(onProblem: (Int) -> Unit) {
        if (loading?.isActive == true) return
        modelFlow.value = Model.Loading(0f)
        loading = scope.launch(Dispatchers.IO) {
            val tmp = File(dir, "download"); val m = File(dir, "$MODEL.part"); val t = File(dir, "$TOKENS.part")
            try {
                dir.mkdirs(); notes.files.ensureSpace(SPACE)
                OkHttpClient.Builder().readTimeout(60, java.util.concurrent.TimeUnit.SECONDS).build().run {
                    var tries = 0
                    while (true) try {
                        val have = tmp.length()
                        val q = Request.Builder().url(URL).apply { if (have > 0) header("Range", "bytes=$have-") }.build()
                        newCall(q).execute().use { a ->
                            if (!a.isSuccessful) throw IOException("http ${a.code}")
                            val append = a.code == 206
                            java.io.FileOutputStream(tmp, append).use { o -> a.body.byteStream().use { i -> val b = ByteArray(1 shl 16); var n = if (append) have else 0; while (true) { ensureActive(); val k = i.read(b); if (k < 0) break; o.write(b, 0, k); n += k; modelFlow.value = Model.Loading(0.7f * n / BYTES) } } }
                        }
                        if (tmp.length() >= BYTES) break else throw IOException("short")
                    } catch (e: IOException) { if (++tries > 4) throw e; kotlinx.coroutines.delay(1500L * tries) }
                }
                val sum = MessageDigest.getInstance("SHA-256")
                tmp.inputStream().use { i -> val b = ByteArray(1 shl 16); while (true) { val k = i.read(b); if (k < 0) break; sum.update(b, 0, k) } }
                if (sum.digest().joinToString("") { "%02x".format(it) } != SHA) { tmp.delete(); throw IOException("checksum") }
                untar(BZip2CompressorInputStream(tmp.inputStream().buffered(1 shl 16))) { name, size, copy ->
                    val to = when (name.substringAfterLast('/')) { MODEL -> m; TOKENS -> t; else -> null }
                    if (to != null) { var n = 0L; to.outputStream().use { o -> copy { b, k -> ensureActive(); o.write(b, 0, k); n += k; if (to === m) modelFlow.value = Model.Loading(0.7f + 0.3f * n / size) } } }
                }
                if (m.length() == 0L || t.length() == 0L) throw IOException("incomplete")
                t.renameTo(File(dir, TOKENS)); if (!m.renameTo(File(dir, MODEL))) throw IOException("rename")
                tmp.delete(); modelFlow.value = Model.Ready
            } catch (e: CancellationException) { m.delete(); t.delete(); modelFlow.value = Model.None; throw e
            } catch (e: Exception) { m.delete(); t.delete(); val p = if (e is LowStorageException) R.string.err_storage else R.string.speech_download_failed; modelFlow.value = Model.Failed(p); withContext(Dispatchers.Main) { onProblem(p) } }
        }
    }

    /** Space taken by the downloaded model. */
    fun modelBytes() = dir.listFiles()?.sumOf { it.length() } ?: 0L
    fun stopDownload() { loading?.cancel(); File(dir, "download").delete() }
    fun deleteModel() { if (workFlow.value == null) { dir.deleteRecursively(); modelFlow.value = Model.None } }

    companion object {
        internal const val MODEL = "model.int8.onnx"; internal const val TOKENS = "tokens.txt"
        private const val URL = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-omnilingual-asr-1600-languages-300M-ctc-int8-2025-11-12.tar.bz2"
        const val BYTES = 292_571_207L
        private const val SPACE = 700L shl 20
        private const val SHA = "cdcd0559c7c73efed54209a926e321afc914d046c5fdbf3665f00dc78180e5ed"

        internal fun threads() = Runtime.getRuntime().availableProcessors().let { if (it >= 6) 3 else 2 }

        fun text(s: List<Spoken>) = buildString { s.forEachIndexed { i, x -> if (i > 0) append(if (x.from - s[i - 1].to > 1800) '\n' else ' '); append(x.text) } }

        /** Reads the plain files of a tar archive. */
        internal fun untar(i: java.io.InputStream, file: (String, Long, ((ByteArray, Int) -> Unit) -> Unit) -> Unit) = i.use {
            val h = ByteArray(512); val b = ByteArray(1 shl 16)
            fun full(n: Int): Boolean { var p = 0; while (p < n) { val k = i.read(h, p, n - p); if (k < 0) return false; p += k }; return true }
            while (full(512) && h[0] != 0.toByte()) {
                val name = String(h, 0, 100).trimEnd('\u0000').substringBefore('\u0000'); val size = String(h, 124, 12).trim('\u0000', ' ').ifEmpty { "0" }.toLong(8)
                var left = size
                fun drain(f: (ByteArray, Int) -> Unit) { while (left > 0) { val k = i.read(b, 0, minOf(left, b.size.toLong()).toInt()); if (k < 0) throw IOException("cut off"); left -= k; f(b, k) } }
                if (h[156] == '0'.code.toByte() || h[156] == 0.toByte()) file(name, size, ::drain)
                drain { _, _ -> }
                if (size % 512 != 0L) full((512 - size % 512).toInt())
            }
        }
    }
}

/**
 * Listens to 16 kHz sound and writes down every piece between two pauses. The pieces are short because the
 * models read each one as a whole. [khmer] is the folder of the downloaded model, or null for English.
 */
class Listener(app: Context, khmer: File?) {
    private val r = if (khmer != null) OfflineRecognizer(null, OfflineRecognizerConfig(modelConfig = OfflineModelConfig(omnilingual = OfflineOmnilingualAsrCtcModelConfig(File(khmer, Speech.MODEL).path), tokens = File(khmer, Speech.TOKENS).path, numThreads = Speech.threads())))
        else OfflineRecognizer(app.assets, OfflineRecognizerConfig(modelConfig = OfflineModelConfig(moonshine = OfflineMoonshineModelConfig(preprocessor = "$EN/preprocess.onnx", encoder = "$EN/encode.int8.onnx", uncachedDecoder = "$EN/uncached_decode.int8.onnx", cachedDecoder = "$EN/cached_decode.int8.onnx"), tokens = "$EN/tokens.txt", numThreads = 2)))
    private val vad = Vad(app.assets, VadModelConfig(SileroVadModelConfig("speech/silero_vad.onnx", threshold = 0.4f, minSilenceDuration = 0.35f, minSpeechDuration = 0.25f, windowSize = WINDOW, maxSpeechDuration = 14f), sampleRate = Pcm.RATE, numThreads = 1))
    private val done = ArrayList<Spoken>()
    private var rest = FloatArray(0)
    val spoken: List<Spoken> get() = synchronized(done) { done.toList() }

    fun accept(x: FloatArray) {
        rest += x; var i = 0
        while (rest.size - i >= WINDOW) { vad.acceptWaveform(rest.copyOfRange(i, i + WINDOW)); i += WINDOW }
        rest = rest.copyOfRange(i, rest.size); take()
    }

    private fun take() {
        while (!vad.empty()) {
            val s = vad.front(); vad.pop(); val st = r.createStream()
            try {
                st.acceptWaveform(s.samples, Pcm.RATE); r.decode(st)
                val t = r.getResult(st).text.trim()
                if (t.any { it.isLetterOrDigit() }) synchronized(done) { done.add(Spoken(s.start * 1000L / Pcm.RATE, (s.start + s.samples.size) * 1000L / Pcm.RATE, t)) }
            } finally { st.release() }
        }
    }

    fun finish(): List<Spoken> { if (rest.isNotEmpty()) vad.acceptWaveform(rest.copyOf(WINDOW)); vad.flush(); take(); return spoken }
    fun close() { vad.release(); r.release() }

    private companion object { const val WINDOW = 512; const val EN = "speech/en" }
}
