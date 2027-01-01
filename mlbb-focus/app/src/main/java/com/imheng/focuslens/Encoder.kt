package com.imheng.focuslens

import android.media.*
import android.view.Surface
import java.io.FileDescriptor
import java.nio.ByteBuffer

/** H.264 into an MP4, with an optional sound track copied from elsewhere. */
class Encoder(fd: FileDescriptor, val w: Int, val h: Int, fps: Int, private val audio: MediaFormat? = null) {
    private val codec: MediaCodec = MediaCodec.createEncoderByType("video/avc")
    private val muxer = MediaMuxer(fd, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    val surface: Surface
    private val info = MediaCodec.BufferInfo()
    private var track = -1; var audioTrack = -1; private set
    var written = 0; private set

    init {
        val f = MediaFormat.createVideoFormat("video/avc", w, h).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, (w.toLong() * h * fps * .14).toLong().coerceIn(2_000_000, 24_000_000).toInt())
            setInteger(MediaFormat.KEY_FRAME_RATE, fps); setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
        }
        codec.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE); surface = codec.createInputSurface(); codec.start()
    }

    /** Writes everything that is ready. With [end] it waits until the last frame is written. */
    fun drain(end: Boolean, waitUs: Long = 0) {
        if (end) codec.signalEndOfInputStream()
        val giveUp = System.nanoTime() + 20_000_000_000L
        while (true) {
            val i = codec.dequeueOutputBuffer(info, if (end) 10_000 else waitUs)
            when {
                i == MediaCodec.INFO_TRY_AGAIN_LATER -> { if (!end) return; check(System.nanoTime() < giveUp) { "The video encoder did not finish" } }
                i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> { track = muxer.addTrack(codec.outputFormat); if (audio != null) audioTrack = muxer.addTrack(audio); muxer.start() }
                i >= 0 -> {
                    val b = codec.getOutputBuffer(i)!!
                    if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) { muxer.writeSampleData(track, b, info); written++ }
                    codec.releaseOutputBuffer(i, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
            }
        }
    }
    fun writeAudio(b: ByteBuffer, i: MediaCodec.BufferInfo) = muxer.writeSampleData(audioTrack, b, i)

    /** True when a playable file was made. */
    fun close(): Boolean {
        runCatching { codec.stop() }; codec.release(); surface.release()
        val ok = written > 0 && runCatching { muxer.stop() }.isSuccess; runCatching { muxer.release() }; return ok
    }
}
