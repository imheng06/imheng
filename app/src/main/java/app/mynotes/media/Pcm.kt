package app.mynotes.media

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.FileDescriptor
import java.io.IOException
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/** Turns any recording into the 16 kHz mono sound that speech recognition needs. */
object Pcm {
    const val RATE = 16_000

    /** Calls [chunk] with pieces of sound; it returns false to stop. */
    fun decode(fd: FileDescriptor, chunk: (FloatArray, done: Float) -> Boolean) {
        val ex = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            ex.setDataSource(fd)
            val t = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true } ?: throw IOException("no sound")
            val f = ex.getTrackFormat(t); ex.selectTrack(t)
            val total = if (f.containsKey(MediaFormat.KEY_DURATION)) f.getLong(MediaFormat.KEY_DURATION).coerceAtLeast(1) else Long.MAX_VALUE
            val c = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME)!!).also { codec = it }
            c.configure(f, null, null, 0); c.start()
            val info = MediaCodec.BufferInfo(); var ended = false; var rs: Resampler? = null; var channels = 1; var float = false; var stuck = 0
            while (true) {
                if (!ended) { val i = c.dequeueInputBuffer(5_000); if (i >= 0) {
                    val n = ex.readSampleData(c.getInputBuffer(i)!!, 0)
                    if (n < 0) { c.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); ended = true } else { c.queueInputBuffer(i, 0, n, ex.sampleTime, 0); ex.advance() }
                } }
                val o = c.dequeueOutputBuffer(info, 5_000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED || o >= 0 && rs == null) {
                    val g = c.outputFormat; channels = g.getInteger(MediaFormat.KEY_CHANNEL_COUNT); rs = Resampler(g.getInteger(MediaFormat.KEY_SAMPLE_RATE), RATE)
                    float = g.containsKey(MediaFormat.KEY_PCM_ENCODING) && g.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                }
                if (o >= 0) {
                    stuck = 0
                    val b = c.getOutputBuffer(o)!!.order(ByteOrder.nativeOrder()); b.position(info.offset); b.limit(info.offset + info.size)
                    val n = info.size / (if (float) 4 else 2) / channels; val mono = FloatArray(n)
                    if (float) { val s = b.asFloatBuffer(); for (i in 0 until n) { var v = 0f; for (k in 0 until channels) v += s.get(); mono[i] = v / channels } }
                    else { val s = b.asShortBuffer(); for (i in 0 until n) { var v = 0f; for (k in 0 until channels) v += s.get(); mono[i] = v / channels / 32768f } }
                    c.releaseOutputBuffer(o, false)
                    val end = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    val out = rs!!.add(mono, end)
                    if (out.isNotEmpty() && !chunk(out, (info.presentationTimeUs.toDouble() / total).toFloat().coerceIn(0f, 1f)) || end) return
                } else if (++stuck > 2000) throw IOException("decoder")
            }
        } catch (e: IllegalStateException) { throw IOException(e) } catch (e: IllegalArgumentException) { throw IOException(e) } finally { runCatching { codec?.release() }; ex.release() }
    }
}

/** Changes the sample rate with a windowed sinc filter, so that high tones do not fold into the speech band. */
class Resampler(private val from: Int, private val to: Int) {
    private val step = from.toDouble() / to
    private val cut = minOf(1.0, to.toDouble() / from) * 0.94
    private val half = ceil(12 / cut).toInt()
    private var buf = FloatArray(half); private var at = half.toDouble()
    private val table = 512
    private val kernel = Array(if (from == to) 0 else table + 1) { f -> FloatArray(half * 2) { i ->
        val x = i - half + 1 - f.toDouble() / table; val w = 0.5 + 0.5 * cos(PI * (x / half).coerceIn(-1.0, 1.0)); val a = PI * x * cut
        (cut * w * if (abs(a) < 1e-9) 1.0 else sin(a) / a).toFloat()
    } }

    fun add(x: FloatArray, end: Boolean = false): FloatArray {
        if (from == to) return x
        buf += if (end) x + FloatArray(half) else x
        val n = ((buf.size - half - at) / step).let { if (it <= 0) 0 else ceil(it).toInt() }
        val out = FloatArray(n)
        for (k in 0 until n) {
            val p = at + k * step; val i0 = floor(p).toInt(); val h = kernel[((p - i0) * table + 0.5).toInt()]
            var s = 0f; for (i in 0 until half * 2) { val j = i0 - half + 1 + i; if (j in buf.indices) s += buf[j] * h[i] }
            out[k] = s
        }
        at += n * step
        val drop = (floor(at).toInt() - half).coerceIn(0, buf.size)
        buf = buf.copyOfRange(drop, buf.size); at -= drop
        return out
    }
}
