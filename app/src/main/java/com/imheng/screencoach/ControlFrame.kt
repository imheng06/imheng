package com.imheng.screencoach

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.text.method.ScrollingMovementMethod
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.view.WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
import android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
import android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
import android.view.WindowManager.LayoutParams.MATCH_PARENT
import android.view.WindowManager.LayoutParams.WRAP_CONTENT
import android.widget.TextView
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Shows when Claude is using the phone: an orange frame, and a Stop button that is there even while the eye is hidden.
 * Also asks before serious taps. Main thread only.
 */
@SuppressLint("InflateParams") // Floating windows have no parent.
class ControlFrame(context: Context, private val onStop: () -> Unit) {
    private val windows = context.getSystemService(WindowManager::class.java)
    private val inflater = LayoutInflater.from(ContextThemeWrapper(context, R.style.Theme_ScreenCoach))
    private val handler = Handler(Looper.getMainLooper())
    private val frame: View = inflater.inflate(R.layout.control_frame, null)
    private val stop: View = inflater.inflate(R.layout.control_stop, null)
    private val question: View = inflater.inflate(R.layout.control_question, null)
    private val hide = Runnable { listOf(frame, stop).forEach(::remove) }

    init {
        stop.setOnClickListener { onStop() }
        // A long message can be read to its end before the user allows it.
        question.findViewById<TextView>(R.id.question).movementMethod = ScrollingMovementMethod()
    }

    fun show() {
        // Android lets touches through a window like this only if it is a little transparent.
        add(frame, window(MATCH_PARENT, MATCH_PARENT, FLAG_NOT_TOUCHABLE or FLAG_LAYOUT_NO_LIMITS).apply { alpha = 0.75f })
        add(stop, window(WRAP_CONTENT, WRAP_CONTENT, 0).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL })
        handler.removeCallbacks(hide)
        handler.postDelayed(hide, SHOWN_MS)
    }

    /** False if the user says no, or says nothing for a while. */
    suspend fun ask(text: String): Boolean = try {
        question.findViewById<TextView>(R.id.question).run { setText(text); scrollTo(0, 0) }
        add(question, window(MATCH_PARENT, WRAP_CONTENT, 0).apply { gravity = Gravity.CENTER })
        withTimeoutOrNull(PATIENCE_MS) {
            suspendCancellableCoroutine { answer ->
                fun on(id: Int, allowed: Boolean) =
                    question.findViewById<View>(id).setOnClickListener { if (answer.isActive) answer.resume(allowed) }
                on(R.id.allow, true)
                on(R.id.refuse, false)
            }
        } ?: false
    } finally {
        remove(question)
    }

    fun remove() {
        handler.removeCallbacks(hide)
        listOf(frame, stop, question).forEach(::remove)
    }

    private fun window(width: Int, height: Int, flags: Int) = WindowManager.LayoutParams(
        width, height, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, FLAG_NOT_FOCUSABLE or flags, PixelFormat.TRANSLUCENT,
    )

    // A window has its parent at once, but is "attached" only after it was drawn: too late for two calls in a row.
    private fun add(view: View, params: WindowManager.LayoutParams) {
        if (view.parent == null) windows.addView(view, params)
    }

    private fun remove(view: View) {
        if (view.parent != null) windows.removeViewImmediate(view)
    }

    private companion object {
        const val SHOWN_MS = 6_000L

        /** Claude's voice mode gives up after about half a minute. */
        const val PATIENCE_MS = 20_000L
    }
}
