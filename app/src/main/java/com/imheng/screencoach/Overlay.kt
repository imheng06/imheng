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
import kotlin.math.abs

/** The green eye that floats over other apps, and its advice card. Main thread only. */
class Overlay(private val context: Context, private val actions: Actions) {
    interface Actions {
        fun onLook()
        fun onAsk(question: String)
        fun onPauseToggle()
        fun onStopClicked()
    }

    private val windows = context.getSystemService(WindowManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private val root: View =
        LayoutInflater.from(ContextThemeWrapper(context, R.style.Theme_ScreenCoach)).inflate(R.layout.overlay, null)
    private val card: View = root.findViewById(R.id.card)
    private val tip: TextView = root.findViewById(R.id.tip)
    private val askRow: View = root.findViewById(R.id.ask_row)
    private val question: EditText = root.findViewById(R.id.question)
    private val bubble: View = root.findViewById(R.id.bubble)
    private val pause: TextView = root.findViewById(R.id.pause)
    private val usage: TextView = root.findViewById(R.id.usage)
    private val autoHide = Runnable { hideCard() }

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
        root.findViewById<View>(R.id.look).setOnClickListener { actions.onLook() }
        root.findViewById<View>(R.id.ask).setOnClickListener { openQuestion() }
        root.findViewById<View>(R.id.send).setOnClickListener { sendQuestion() }
        root.findViewById<View>(R.id.hide).setOnClickListener { hideCard() }
        root.findViewById<View>(R.id.stop).setOnClickListener { actions.onStopClicked() }
        pause.setOnClickListener { actions.onPauseToggle() }
        question.setOnEditorActionListener { _, _, _ -> sendQuestion(); true }
        makeDraggable()
    }

    fun show() = windows.addView(root, params)

    fun remove() {
        handler.removeCallbacks(autoHide)
        if (root.isAttachedToWindow) windows.removeViewImmediate(root)
    }

    /** [hideAfterMs] 0 keeps the card open until the user hides it. */
    fun showText(text: String, hideAfterMs: Long = 0) {
        tip.text = text
        card.visibility = View.VISIBLE
        limitTipHeight()
        handler.removeCallbacks(autoHide)
        if (hideAfterMs > 0) handler.postDelayed(autoHide, hideAfterMs)
    }

    fun setPaused(paused: Boolean) {
        pause.setText(if (paused) R.string.resume else R.string.pause)
        bubble.alpha = if (paused) 0.4f else 1f
    }

    fun setUsage(text: String) {
        usage.text = text
    }

    /** True while the user is typing, so automatic advice must not interrupt. */
    val isAsking get() = askRow.visibility == View.VISIBLE

    val isCardOpen get() = card.visibility == View.VISIBLE

    fun setHidden(hidden: Boolean) {
        root.visibility = if (hidden) View.INVISIBLE else View.VISIBLE
    }

    private fun hideCard() {
        closeQuestion()
        card.visibility = View.GONE
        handler.removeCallbacks(autoHide)
    }

    private fun openQuestion() {
        handler.removeCallbacks(autoHide)
        askRow.visibility = View.VISIBLE
        // A window must be focusable for the keyboard to open.
        params.flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
        update()
        question.requestFocus()
        question.postDelayed({
            context.getSystemService(InputMethodManager::class.java).showSoftInput(question, 0)
        }, 200)
    }

    private fun closeQuestion() {
        if (!isAsking) return
        context.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(root.windowToken, 0)
        question.text.clear()
        askRow.visibility = View.GONE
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
        val width = ((300 - 24) * m.density).toInt()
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
        bubble.setOnClickListener {
            if (card.visibility == View.VISIBLE) hideCard() else showText(tip.text.toString())
        }
        bubble.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = params.x; startY = params.y; downX = e.rawX; downY = e.rawY; dragging = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (dragging || abs(dx) > slop || abs(dy) > slop) {
                        dragging = true
                        val m = context.resources.displayMetrics
                        params.x = (startX + dx.toInt()).coerceIn(0, maxOf(0, m.widthPixels - v.width))
                        params.y = (startY + dy.toInt()).coerceIn(0, maxOf(0, m.heightPixels - v.height))
                        update()
                    }
                }
                MotionEvent.ACTION_UP -> if (!dragging) v.performClick()
            }
            true
        }
    }

    /** After rotation, bring the bubble back if it would be off screen. */
    fun keepOnScreen() {
        val m = context.resources.displayMetrics
        params.x = params.x.coerceIn(0, maxOf(0, m.widthPixels - bubble.width))
        params.y = params.y.coerceIn(0, maxOf(0, m.heightPixels - bubble.height))
        update()
        limitTipHeight()
    }
}
