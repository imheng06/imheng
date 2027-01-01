package com.imheng.focuslens

import android.content.Context
import android.graphics.Bitmap
import android.opengl.GLES11Ext
import android.opengl.GLES30.*
import android.opengl.GLUtils
import android.opengl.Matrix
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * The whole effect for one picture source. Lives on one GL thread.
 *
 *   frame -> quarter size -> 448x208 -> network -> steady mask -> mask snapped to picture edges
 *         -> blur of the background only -> sharp foreground laid over it
 */
class FocusPipeline(context: Context, private val settings: Settings, threads: Int = 4) : AutoCloseable {
    private val seg = Segmenter(context, threads)
    private val hud = TemporalMask.standardHud(Segmenter.OW, Segmenter.OH)
    private val temporal = TemporalMask(Segmenter.OW, Segmenter.OH, hud)
    val classes get() = seg.classes
    val mask get() = temporal.mask

    private class Target(val tex: Int, val fbo: Int, val w: Int, val h: Int)
    private class Program(vs: String, fs: String) {
        val id = glCreateProgram()
        private val loc = HashMap<String, Int>()
        init {
            for ((type, src) in listOf(GL_VERTEX_SHADER to vs, GL_FRAGMENT_SHADER to fs)) {
                val s = glCreateShader(type); glShaderSource(s, src); glCompileShader(s)
                val ok = IntArray(1); glGetShaderiv(s, GL_COMPILE_STATUS, ok, 0); check(ok[0] == 1) { "Shader: " + glGetShaderInfoLog(s) }
                glAttachShader(id, s)
            }
            glLinkProgram(id); val ok = IntArray(1); glGetProgramiv(id, GL_LINK_STATUS, ok, 0); check(ok[0] == 1) { "Link: " + glGetProgramInfoLog(id) }
        }
        fun u(n: String) = loc.getOrPut(n) { glGetUniformLocation(id, n) }
    }

    private val shrinkOes = Program(VS, OES_HEAD + SHRINK)
    private val shrink2d = Program(VS, TEX_HEAD + SHRINK)
    private val copy = Program(VS, TEX_HEAD + "void main(){ o = texture(src, uv); }")
    private val pack = Program(VS, PACK)
    private val refine = Program(VS, REFINE)
    private val premul = Program(VS, PREMUL)
    private val gauss = Program(VS, GAUSS)
    private val flatten = Program(VS, FLATTEN)
    private val compOes = Program(VS, OES_HEAD + COMPOSITE)
    private val comp2d = Program(VS, TEX_HEAD + COMPOSITE)

    private val floatTargets: Boolean
    private val net = target(Segmenter.W, Segmenter.H, GL_RGBA8)
    private val packed = target(Segmenter.OW, Segmenter.OH, GL_RGBA8)
    private val maskTex = texture()
    private val maskBytes = ByteBuffer.allocateDirect(Segmenter.OW * Segmenter.OH)
    private val pixels = ByteBuffer.allocateDirect(Segmenter.W * Segmenter.H * 4).order(ByteOrder.nativeOrder())
    private var small: Target? = null; private var fine: Target? = null
    private var ba: Target? = null; private var bb: Target? = null
    private var fa: Target? = null; private var fb: Target? = null
    // Part of the network input that holds the picture. Pictures of another shape get black bars, never stretched heroes.
    private var padX = 0; private var padY = 0
    private var srcW = 0; private var srcH = 0
    private val identity = FloatArray(16).also { Matrix.setIdentityM(it, 0) }

    /** Milliseconds spent in the last frame. With [measure] on, every stage waits for the GPU so the numbers are real. */
    class Timing { var read = 0f; var network = 0f; var steady = 0f; var draw = 0f; val total get() = read + network + steady + draw }
    val timing = Timing()
    var measure = false

    init {
        floatTargets = (glGetString(GL_EXTENSIONS) ?: "").let { it.contains("EXT_color_buffer_float") || it.contains("EXT_color_buffer_half_float") }
        glBindTexture(GL_TEXTURE_2D, maskTex)
        glTexStorage2D(GL_TEXTURE_2D, 1, GL_R8, Segmenter.OW, Segmenter.OH)
        glDisable(GL_BLEND); glDisable(GL_DEPTH_TEST)
        glPixelStorei(GL_PACK_ALIGNMENT, 4); glPixelStorei(GL_UNPACK_ALIGNMENT, 1)
    }

    fun reset() = temporal.reset()

    /** Uploads a still picture and returns its texture. Draw it with [flipY]. */
    fun upload(b: Bitmap): Int { val t = texture(); glBindTexture(GL_TEXTURE_2D, t); GLUtils.texImage2D(GL_TEXTURE_2D, 0, b, 0); return t }
    val flipY = floatArrayOf(1f, 0f, 0f, 0f, 0f, -1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 1f, 0f, 1f)
    fun delete(tex: Int) = glDeleteTextures(1, intArrayOf(tex), 0)

    /** Works out the mask and the blurred background of one frame. With [think] off the old mask is carried along instead. */
    fun process(tex: Int, oes: Boolean, m: FloatArray, w: Int, h: Int, think: Boolean = true) {
        resize(w, h)
        val t0 = System.nanoTime()
        val sm = small!!
        val p = if (oes) shrinkOes else shrink2d
        pass(sm, p) { source(p, tex, oes, m); glUniform2f(p.u("px"), 1f / w, 1f / h) }
        pass(net, copy) { glClearColor(0f, 0f, 0f, 1f); glClear(GL_COLOR_BUFFER_BIT); glViewport(padX, padY, net.w - 2 * padX, net.h - 2 * padY); source(copy, sm.tex, false, flipY) }
        pixels.rewind(); glReadPixels(0, 0, Segmenter.W, Segmenter.H, GL_RGBA, GL_UNSIGNED_BYTE, pixels)
        val t1 = System.nanoTime()
        if (think) seg.run(pixels)
        val t2 = System.nanoTime()
        temporal.update(pixels, if (think) seg.foreground else null, settings.hudZones && w > h * 1.6f)
        maskBytes.rewind(); for (v in temporal.mask) maskBytes.put((v * 255f).roundToInt().coerceIn(0, 255).toByte()); maskBytes.rewind()
        glActiveTexture(GL_TEXTURE0); glBindTexture(GL_TEXTURE_2D, maskTex)
        glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, Segmenter.OW, Segmenter.OH, GL_RED, GL_UNSIGNED_BYTE, maskBytes)
        val t3 = System.nanoTime()

        pass(packed, pack) { bind(pack, "colour", 0, net.tex); bind(pack, "mask", 1, maskTex); glUniform2f(pack.u("px"), 1f / Segmenter.W, 1f / Segmenter.H) }
        pass(fine!!, refine) { bind(refine, "guide", 0, packed.tex); bind(refine, "colour", 1, sm.tex); glUniform2f(refine.u("size"), packed.w - padX.toFloat(), packed.h - padY.toFloat()); glUniform2f(refine.u("pad"), padX / 2f, padY / 2f) }
        pass(ba!!, premul) { bind(premul, "colour", 0, sm.tex); bind(premul, "mask", 1, fine!!.tex) }
        val sigma = max(.3f, settings.blur * minOf(w, h) / 1080f * sm.h / h)
        var from = ba!!.tex
        if (settings.flat) {
            pass(fa!!, flatten) { bind(flatten, "src", 0, ba!!.tex); bind(flatten, "plain", 1, sm.tex); glUniform2f(flatten.u("px"), 1f / fa!!.w, 1f / fa!!.h) }
            repeat(2) { pass(fb!!, flatten) { bind(flatten, "src", 0, fa!!.tex); bind(flatten, "plain", 1, sm.tex); glUniform2f(flatten.u("px"), 1f / fa!!.w, 1f / fa!!.h) }
                val t = fa; fa = fb; fb = t }
            from = fa!!.tex
        }
        glUseProgram(gauss.id); kernel(if (settings.flat) 1f else sigma)
        pass(bb!!, gauss) { bind(gauss, "src", 0, from); glUniform2f(gauss.u("dir"), 1f / ba!!.w, 0f) }
        pass(ba!!, gauss) { bind(gauss, "src", 0, bb!!.tex); glUniform2f(gauss.u("dir"), 0f, 1f / ba!!.h) }
        if (measure) glFinish()
        val t4 = System.nanoTime()
        timing.read = (t1 - t0) / 1e6f; timing.network = (t2 - t1) / 1e6f; timing.steady = (t3 - t2) / 1e6f; timing.draw = (t4 - t3) / 1e6f
    }

    /** Draws the finished picture, letterboxed, into the surface or framebuffer that is current. */
    fun draw(tex: Int, oes: Boolean, m: FloatArray, outW: Int, outH: Int) {
        val t = System.nanoTime()
        glViewport(0, 0, outW, outH); glClearColor(0f, 0f, 0f, 1f); glClear(GL_COLOR_BUFFER_BIT)
        val s = minOf(outW / srcW.toFloat(), outH / srcH.toFloat()); val vw = (srcW * s).roundToInt(); val vh = (srcH * s).roundToInt()
        glViewport((outW - vw) / 2, (outH - vh) / 2, vw, vh)
        val p = if (oes) compOes else comp2d
        glUseProgram(p.id); source(p, tex, oes, m)
        bind(p, "blurred", 1, ba!!.tex); bind(p, "mask", 2, fine!!.tex); bind(p, "small", 3, small!!.tex)
        glUniform1f(p.u("split"), settings.split); glUniform1f(p.u("line"), 1.5f / vw); glUniform1f(p.u("tint"), if (settings.showMask) .6f else 0f)
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4)
        if (measure) glFinish()
        timing.draw += (System.nanoTime() - t) / 1e6f
    }

    /** Draws into an off-screen picture, for tests and for saving a screenshot. */
    fun toBitmap(tex: Int, oes: Boolean, m: FloatArray): Bitmap {
        val t = target(srcW, srcH, GL_RGBA8)
        glBindFramebuffer(GL_FRAMEBUFFER, t.fbo); draw(tex, oes, m, srcW, srcH)
        val b = ByteBuffer.allocateDirect(srcW * srcH * 4); glReadPixels(0, 0, srcW, srcH, GL_RGBA, GL_UNSIGNED_BYTE, b)
        glBindFramebuffer(GL_FRAMEBUFFER, 0); free(t)
        val bmp = Bitmap.createBitmap(srcW, srcH, Bitmap.Config.ARGB_8888); b.rewind(); bmp.copyPixelsFromBuffer(b)
        return Bitmap.createBitmap(bmp, 0, 0, srcW, srcH, android.graphics.Matrix().apply { setScale(1f, -1f) }, false)
    }

    private fun kernel(sigma: Float) {
        // Pairs of texels are read with one linear sample each.
        val r = ceil(sigma * 2.6f).toInt().coerceIn(1, 2 * TAPS); val g = FloatArray(r + 2) { if (it > r) 0f else exp(-.5f * it * it / (sigma * sigma)) }
        val off = FloatArray(TAPS + 1); val wt = FloatArray(TAPS + 1); wt[0] = g[0]; var sum = g[0]; var n = 1; var i = 1
        while (i <= r && n <= TAPS) { val a = g[i] + g[i + 1]; off[n] = (i * g[i] + (i + 1) * g[i + 1]) / a; wt[n] = a; sum += 2 * a; n++; i += 2 }
        for (k in wt.indices) wt[k] /= sum
        glUniform1fv(gauss.u("off"), TAPS + 1, off, 0); glUniform1fv(gauss.u("wt"), TAPS + 1, wt, 0); glUniform1i(gauss.u("n"), n)
    }

    private fun resize(w: Int, h: Int) {
        if (w == srcW && h == srcH) return
        listOf(small, fine, ba, bb, fa, fb).forEach { it?.let(::free) }
        srcW = w; srcH = h; temporal.reset()
        val fit = minOf(Segmenter.W / w.toFloat(), Segmenter.H / h.toFloat())
        padX = ((Segmenter.W - w * fit) / 4).toInt() * 2; padY = ((Segmenter.H - h * fit) / 4).toInt() * 2
        if (padX <= 16) padX = 0; if (padY <= 16) padY = 0
        val sw = max(Segmenter.W / 2, w / 4); val sh = max(Segmenter.H / 2, h / 4); val fmt = if (floatTargets) GL_RGBA16F else GL_RGBA8
        small = target(sw, sh, GL_RGBA8); fine = target(max(1, w / 2), max(1, h / 2), GL_RGBA8); ba = target(sw, sh, fmt); bb = target(sw, sh, fmt); fa = target(sw / 2, sh / 2, fmt); fb = target(sw / 2, sh / 2, fmt)
    }

    private inline fun pass(t: Target, p: Program, setup: () -> Unit) {
        glBindFramebuffer(GL_FRAMEBUFFER, t.fbo); glViewport(0, 0, t.w, t.h); glUseProgram(p.id)
        glUniformMatrix4fv(p.u("st"), 1, false, identity, 0); setup()
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4); glBindFramebuffer(GL_FRAMEBUFFER, 0)
    }
    private fun source(p: Program, tex: Int, oes: Boolean, m: FloatArray) {
        glActiveTexture(GL_TEXTURE0); glBindTexture(if (oes) GLES11Ext.GL_TEXTURE_EXTERNAL_OES else GL_TEXTURE_2D, tex)
        glUniform1i(p.u("src"), 0); glUniformMatrix4fv(p.u("st"), 1, false, m, 0)
    }
    private fun bind(p: Program, name: String, unit: Int, tex: Int) { glActiveTexture(GL_TEXTURE0 + unit); glBindTexture(GL_TEXTURE_2D, tex); glUniform1i(p.u(name), unit) }
    private fun texture(): Int {
        val a = IntArray(1); glGenTextures(1, a, 0); glBindTexture(GL_TEXTURE_2D, a[0])
        for ((k, v) in listOf(GL_TEXTURE_MIN_FILTER to GL_LINEAR, GL_TEXTURE_MAG_FILTER to GL_LINEAR, GL_TEXTURE_WRAP_S to GL_CLAMP_TO_EDGE, GL_TEXTURE_WRAP_T to GL_CLAMP_TO_EDGE)) glTexParameteri(GL_TEXTURE_2D, k, v)
        return a[0]
    }
    private fun target(w: Int, h: Int, format: Int): Target {
        val t = texture(); glTexStorage2D(GL_TEXTURE_2D, 1, format, w, h)
        val f = IntArray(1); glGenFramebuffers(1, f, 0); glBindFramebuffer(GL_FRAMEBUFFER, f[0])
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, t, 0)
        check(glCheckFramebufferStatus(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE) { "Framebuffer ${w}x$h is not supported" }
        glBindFramebuffer(GL_FRAMEBUFFER, 0); return Target(t, f[0], w, h)
    }
    private fun free(t: Target) { glDeleteTextures(1, intArrayOf(t.tex), 0); glDeleteFramebuffers(1, intArrayOf(t.fbo), 0) }
    override fun close() = seg.close()

    private companion object {
        const val TAPS = 11
        const val VS = """#version 300 es
            uniform mat4 st; out vec2 uv; out vec2 pos;
            void main(){ vec2 p = vec2(float(gl_VertexID & 1), float(gl_VertexID >> 1)); pos = p; uv = (st * vec4(p, 0., 1.)).xy; gl_Position = vec4(p * 2. - 1., 0., 1.); }"""
        const val COMMON = "precision highp float; in vec2 uv; in vec2 pos; out vec4 o;\n"
        const val TEX_HEAD = "#version 300 es\n$COMMON uniform sampler2D src;\n"
        const val OES_HEAD = "#version 300 es\n#extension GL_OES_EGL_image_external_essl3 : require\n$COMMON uniform samplerExternalOES src;\n"
        const val SHRINK = """uniform vec2 px;
            void main(){ o = .25 * (texture(src, uv + px) + texture(src, uv - px) + texture(src, uv + vec2(px.x, -px.y)) + texture(src, uv + vec2(-px.x, px.y))); }"""
        // Colour and mask side by side, upright again (the network works top row first).
        const val PACK = "#version 300 es\n$COMMON" + """uniform sampler2D colour; uniform sampler2D mask;
            uniform vec2 px; void main(){ vec2 p = vec2(pos.x, 1. - pos.y); o = vec4(texture(colour, p).rgb, texture(mask, p).r); }"""
        // Every pixel takes the mask of the neighbouring cells that look like it, so the edge follows the character.
        const val REFINE = "#version 300 es\n$COMMON" + """uniform sampler2D guide; uniform sampler2D colour; uniform vec2 size; uniform vec2 pad;
            void main(){
              vec3 c = texture(colour, pos).rgb; vec2 g = pad + pos * size - .5; ivec2 b = ivec2(floor(g + .5)); ivec2 low = ivec2(pad); ivec2 top = low + ivec2(size) - 1; float s = 0., w = 0.;
              for (int y = -1; y <= 1; y++) for (int x = -1; x <= 1; x++) {
                ivec2 q = b + ivec2(x, y); vec4 t = texelFetch(guide, clamp(q, low, top), 0); vec2 d = g - vec2(q); vec3 e = c - t.rgb;
                float k = exp(-dot(d, d) * .9 - dot(e, e) * 38.) + 1e-5; s += k * t.a; w += k; }
              o = vec4(smoothstep(.22, .62, s / w)); }"""
        // Foreground is left out of the blur, otherwise its colours would bleed out as a glow.
        const val PREMUL = "#version 300 es\n$COMMON" + """uniform sampler2D colour; uniform sampler2D mask;
            void main(){ vec2 d = vec2(1.) / vec2(textureSize(mask, 0)) * 2.;
              float m = max(texture(mask, pos).r, max(max(texture(mask, pos + d).r, texture(mask, pos - d).r), max(texture(mask, pos + vec2(d.x, -d.y)).r, texture(mask, pos + vec2(-d.x, d.y)).r)));
              float k = max(1. - m, .004); o = vec4(texture(colour, pos).rgb * k, k); }"""
        const val GAUSS = "#version 300 es\n$COMMON" + """uniform sampler2D src; uniform vec2 dir; uniform float off[12]; uniform float wt[12]; uniform int n;
            void main(){ vec4 s = texture(src, pos) * wt[0]; for (int i = 1; i < n; i++) s += wt[i] * (texture(src, pos + dir * off[i]) + texture(src, pos - dir * off[i])); o = s; }"""
        // Kuwahara filter: each point takes the calmest of its four neighbouring squares. Texture vanishes, large shapes stay.
        const val FLATTEN = "#version 300 es\n$COMMON" + """uniform sampler2D src; uniform sampler2D plain; uniform vec2 px;
            void main(){ vec3 best = texture(plain, pos).rgb; float low = 1e9;
              for (int q = 0; q < 4; q++) { vec2 s = vec2(float(q & 1) * 2. - 1., float(q >> 1) * 2. - 1.); vec3 m = vec3(0.); float w = 0., v = 0.;
                for (int y = 0; y <= 4; y++) for (int x = 0; x <= 4; x++) { vec4 t = texture(src, pos + vec2(float(x), float(y)) * s * px); vec3 c = t.rgb / max(t.a, 1e-4);
                  m += c * t.a; v += dot(c, c) * t.a; w += t.a; }
                if (w > .6) { m /= w; float d = v / w - dot(m, m) + .02 / w; if (d < low) { low = d; best = m; } } }
              o = vec4(best, 1.); }"""
        const val COMPOSITE = """uniform sampler2D blurred; uniform sampler2D mask; uniform sampler2D small; uniform float split; uniform float line; uniform float tint;
            void main(){ vec3 c = texture(src, uv).rgb; vec4 b = texture(blurred, pos); float m = texture(mask, pos).r;
              vec3 soft = b.rgb / max(b.a, 1e-4); vec3 r = mix(soft, c, m); r = mix(r, vec3(.1, 1., .5), tint * m);
              if (pos.x < split) r = c; if (split > 0. && abs(pos.x - split) < line) r = vec3(1.); o = vec4(r, 1.); }"""
    }
}
