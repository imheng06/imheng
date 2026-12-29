package com.imheng.screencoach

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.TextView
import androidx.core.view.isVisible
import kotlin.math.abs

/** The green eye that floats over other apps, and its advice card. Main thread only. */
class Overlay(private val context: Context, private val actions: Actions) {
    interface Actions {
        fun onEyeTapped()
        fun onAsk(question: String)
        fun onPauseToggle()
        fun onStopClicked()
    }

    private val windows = context.getSystemService(WindowManager::class.java)
    private val keyboard = context.getSystemService(InputMethodManager::class.java)
    private val handler = Handler(Looper.getMainLooper())

    @SuppressLint("InflateParams") // A floating window has no parent.
    private val root: View =
        LayoutInflater.from(ContextThemeWrapper(context, R.style.Theme_ScreenCoach)).inflate(R.layout.overlay, null)
    private val eye: View = root.findViewById(R.id.eye)
    private val card: View = root.findViewById(R.id.card)
    private val tip: TextView = root.findViewById(R.id.tip)
    private val askRow: View = root.findViewById(R.id.ask_row)
    private val question: EditText = root.findViewById(R.id.question)
    private val pause: TextView = root.findViewById(R.id.pause)
    private val usage: TextView = root.findViewById(R.id.usage)
    private val autoClose = Runnable { closeCard() }

    private val params = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        val d = context.resources.displayMetrics.density
        x = (8 * d).toInt()
        y = (80 * d).toInt()
    }

    init {
        root.findViewById<View>(R.id.close).setOnClickListener { closeCard() }
        root.findViewById<View>(R.id.ask).setOnClickListener { openQuestion() }
        root.findViewById<View>(R.id.send).setOnClickListener { sendQuestion() }
        root.findViewById<View>(R.id.stop).setOnClickListener { actions.onStopClicked() }
        pause.setOnClickListener { actions.onPauseToggle() }
        question.setOnEditorActionListener { _, _, _ -> sendQuestion(); true }
        eye.setOnClickListener { actions.onEyeTapped() }
        makeDraggable()
    }

    fun show() = windows.addView(root, params)

    fun remove() {
        handler.removeCallbacks(autoClose)
        if (root.isAttachedToWindow) windows.removeViewImmediate(root)
    }

    /** The card closes by itself when there was time to read it, unless it should [stay]. */
    fun showText(text: String, stay: Boolean = false) {
        tip.text = text
        card.isVisible = true
        limitTipHeight()
        handler.removeCallbacks(autoClose)
        if (!stay) handler.postDelayed(autoClose, 6_000 + text.length * 70L)
    }

    fun setPaused(paused: Boolean) {
        pause.setText(if (paused) R.string.resume else R.string.pause)
        eye.alpha = if (paused) 0.4f else 1f
    }

    fun setUsage(text: String) {
        usage.text = text
        usage.isVisible = true
    }

    val isCardOpen get() = card.isVisible

    /** True while the user is typing, so automatic advice must not interrupt. */
    val isAsking get() = askRow.isVisible

    fun setHidden(hidden: Boolean) {
        root.visibility = if (hidden) View.INVISIBLE else View.VISIBLE
    }

    private fun closeCard() {
        closeQuestion()
        card.isVisible = false
        handler.removeCallbacks(autoClose)
    }

    private fun openQuestion() {
        handler.removeCallbacks(autoClose)
        askRow.isVisible = true
        // A window must be focusable for the keyboard to open.
        params.flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
        update()
        question.requestFocus()
        question.postDelayed({ keyboard.showSoftInput(question, 0) }, 200)
    }

    private fun closeQuestion() {
        if (!isAsking) return
        keyboard.hideSoftInputFromWindow(root.windowToken, 0)
        question.text.clear()
        askRow.isVisible = false
        params.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        update()
    }

    private fun sendQuestion() {
        val text = question.text.toString().trim()
        if (text.isEmpty()) return
        closeQuestion()
        actions.onAsk(text)
    }

    private fun update() {
        if (root.isAttachedToWindow) windows.updateViewLayout(root, params)
    }

    /** Long answers scroll instead of covering the whole screen. */
    private fun limitTipHeight() {
        val scroll = root.findViewById<View>(R.id.tip_scroll)
        val m = context.resources.displayMetrics
        val width = ((CARD_DP - 2 * PADDING_DP - CLOSE_DP) * m.density).toInt()
        tip.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        scroll.layoutParams = scroll.layoutParams.apply { height = minOf(tip.measuredHeight, m.heightPixels / 3) }
        scroll.scrollTo(0, 0)
    }

    @SuppressLint("ClickableViewAccessibility") // performClick is called for taps below.
    private fun makeDraggable() {
        val slop = ViewConfiguration.get(context).scaledTouchSlop
        var startX = 0; var startY = 0; var downX = 0f; var downY = 0f; var dragging = false
        eye.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = params.x; startY = params.y; downX = e.rawX; downY = e.rawY; dragging = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (dragging || abs(dx) > slop || abs(dy) > slop) {
                        dragging = true
                        moveTo(startX + dx.toInt(), startY + dy.toInt())
                    }
                }
                MotionEvent.ACTION_UP -> if (!dragging) v.performClick()
            }
            true
        }
    }

    private fun moveTo(x: Int, y: Int) {
        val m = context.resources.displayMetrics
        params.x = x.coerceIn(0, maxOf(0, m.widthPixels - eye.width))
        params.y = y.coerceIn(0, maxOf(0, m.heightPixels - eye.height))
        update()
    }

    /** After the phone is turned, bring the eye back if it would be off screen. */
    fun keepOnScreen() {
        moveTo(params.x, params.y)
        limitTipHeight()
    }

    private companion object {
        // Must match overlay.xml.
        const val CARD_DP = 280
        const val PADDING_DP = 12
        const val CLOSE_DP = 40
    }
}
