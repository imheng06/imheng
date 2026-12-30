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
import android.widget.TextView
import androidx.core.view.isVisible
import kotlin.math.abs

/** The green eye that floats over other apps, and the small card for messages below it. Main thread only. */
class Overlay(private val context: Context, private val actions: Actions) {
    interface Actions {
        fun onEyeTapped()
        fun onStopClicked()
    }

    private val windows = context.getSystemService(WindowManager::class.java)
    private val handler = Handler(Looper.getMainLooper())

    @SuppressLint("InflateParams") // A floating window has no parent.
    private val root: View =
        LayoutInflater.from(ContextThemeWrapper(context, R.style.Theme_ScreenCoach)).inflate(R.layout.overlay, null)
    private val eye: View = root.findViewById(R.id.eye)
    private val card: View = root.findViewById(R.id.card)
    private val message: TextView = root.findViewById(R.id.message)
    private val closeCard = Runnable { card.isVisible = false }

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
        root.findViewById<View>(R.id.close).setOnClickListener { closeCard.run() }
        root.findViewById<View>(R.id.stop).setOnClickListener { actions.onStopClicked() }
        eye.setOnClickListener { actions.onEyeTapped() }
        makeDraggable()
    }

    fun show() = windows.addView(root, params)

    fun remove() {
        handler.removeCallbacks(closeCard)
        if (root.isAttachedToWindow) windows.removeViewImmediate(root)
    }

    /** The card closes by itself when there was time to read it. */
    fun showText(text: String) {
        message.text = text
        card.isVisible = true
        handler.removeCallbacks(closeCard)
        handler.postDelayed(closeCard, 6_000 + text.length * 70L)
    }

    fun setHidden(hidden: Boolean) {
        root.visibility = if (hidden) View.INVISIBLE else View.VISIBLE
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
        if (root.isAttachedToWindow) windows.updateViewLayout(root, params)
    }

    /** After the phone is turned, bring the eye back if it would be off screen. */
    fun keepOnScreen() = moveTo(params.x, params.y)
}
