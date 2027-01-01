package com.imheng.focuslens

import android.content.Context
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

/** Runs the trained network. Input: WxH RGBA rows, top first. Output: how likely each cell is foreground, 0..1. */
class Segmenter(context: Context, threads: Int = 4) : AutoCloseable {
    companion object {
        const val W = 448; const val H = 208
        const val OW = W / 2; const val OH = H / 2
        val CLASSES = arrayOf("background", "hero", "minion", "monster", "turret", "game UI", "effect")
    }

    private val net: Interpreter
    private val input = ByteBuffer.allocateDirect(W * H * 3).order(ByteOrder.nativeOrder())
    private val row = ByteArray(W * H * 3)
    private val rgba = ByteArray(W * H * 4)
    private val n = CLASSES.size
    private val out = ByteBuffer.allocateDirect(OW * OH * n).order(ByteOrder.nativeOrder())
    private val scores = ByteArray(OW * OH * n)
    /** exp(scale * difference) for every possible difference of two 8-bit scores. */
    private val expOf: FloatArray
    val foreground = FloatArray(OW * OH)
    /** Most likely class of each cell, see [CLASSES]. */
    val classes = ByteArray(OW * OH)

    init {
        val model = context.assets.openFd("seg.tflite").use { fd ->
            FileInputStream(fd.fileDescriptor).channel.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength)
        }
        net = Interpreter(model, Interpreter.Options().setNumThreads(threads).setUseXNNPACK(true))
        val o = net.getOutputTensor(0)
        require(o.numBytes() == scores.size && net.getInputTensor(0).numBytes() == row.size) { "Unexpected model" }
        val scale = o.quantizationParams().scale
        expOf = FloatArray(511) { kotlin.math.exp(scale * (it - 255)) }
    }

    fun run(pixels: ByteBuffer) {
        pixels.rewind(); pixels.get(rgba)
        var i = 0; var o = 0
        while (i < rgba.size) { row[o] = rgba[i]; row[o + 1] = rgba[i + 1]; row[o + 2] = rgba[i + 2]; i += 4; o += 3 }
        input.rewind(); input.put(row); input.rewind()
        out.rewind(); net.run(input, out); out.rewind(); out.get(scores)
        var p = 0
        for (k in foreground.indices) {
            val background = scores[p].toInt(); var sum = 1f; var best = background; var cls = 0
            for (c in 1 until n) { val v = scores[p + c].toInt(); sum += expOf[v - background + 255]; if (v > best) { best = v; cls = c } }
            foreground[k] = 1f - 1f / sum; classes[k] = cls.toByte(); p += n
        }
    }

    override fun close() = net.close()
}
