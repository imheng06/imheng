package com.imheng.focuslens

import android.opengl.*
import android.view.Surface

/** One GLES 3 context. All calls must come from the thread that made it. */
class Egl : AutoCloseable {
    private val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
    private val config: EGLConfig
    private val context: EGLContext
    private val pbuffer: EGLSurface

    init {
        val v = IntArray(2)
        check(EGL14.eglInitialize(display, v, 0, v, 1)) { "EGL is not available" }
        val recordable = 0x3142
        val attribs = intArrayOf(EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT or EGL14.EGL_PBUFFER_BIT, recordable, 1, EGL14.EGL_NONE)
        val configs = arrayOfNulls<EGLConfig>(1); val n = IntArray(1)
        EGL14.eglChooseConfig(display, attribs, 0, configs, 0, 1, n, 0)
        config = checkNotNull(configs[0]) { "No suitable EGL config" }
        context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0)
        check(context != EGL14.EGL_NO_CONTEXT) { "OpenGL ES 3 is not available" }
        pbuffer = EGL14.eglCreatePbufferSurface(display, config, intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
        makeCurrent(null)
    }

    fun window(s: Surface): EGLSurface {
        val e = EGL14.eglCreateWindowSurface(display, config, s, intArrayOf(EGL14.EGL_NONE), 0)
        check(e != null && e != EGL14.EGL_NO_SURFACE) { "Cannot draw to this surface" }
        return e
    }
    fun makeCurrent(s: EGLSurface?) { val e = s ?: pbuffer; check(EGL14.eglMakeCurrent(display, e, e, context)) { "eglMakeCurrent failed" } }
    fun size(s: EGLSurface): Pair<Int, Int> {
        val a = IntArray(1); EGL14.eglQuerySurface(display, s, EGL14.EGL_WIDTH, a, 0); val w = a[0]
        EGL14.eglQuerySurface(display, s, EGL14.EGL_HEIGHT, a, 0); return w to a[0]
    }
    fun time(s: EGLSurface, ns: Long) { EGLExt.eglPresentationTimeANDROID(display, s, ns) }
    fun swap(s: EGLSurface) = EGL14.eglSwapBuffers(display, s)
    fun destroy(s: EGLSurface) { makeCurrent(null); EGL14.eglDestroySurface(display, s) }
    override fun close() {
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        EGL14.eglDestroySurface(display, pbuffer); EGL14.eglDestroyContext(display, context); EGL14.eglReleaseThread()
    }
}
