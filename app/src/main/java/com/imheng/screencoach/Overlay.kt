package com.imheng.screencoach

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.ContextThemeWrapper
import android.view.Display
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.ImageView
import android.widget.TextView
import androidx.core.view.isVisible
import kotlin.math.abs

/**
 * The green eye that floats over other apps, and the card with messages and controls next to it. Main thread only.
 *
 * A tap speaks with Claude, holding opens the controls, dragging moves the eye. Size and place are remembered.
 */
class Overlay(private val context: Context, private val actions: Actions) {
    interface Actions {
        fun onEyeTapped()
        fun onEyeHeld()
        fun onTalkClicked()
        fun onHideClicked()
        fun onPauseClicked()
        fun onStopClicked()
    }

    private val windows = context.getSystemService(WindowManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private val settings = Settings(context)
    private val density = context.resources.displayMetrics.density

    private val inflater = LayoutInflater.from(ContextThemeWrapper(context, R.style.Theme_ScreenCoach))

    // Floating windows have no parent.
    @SuppressLint("InflateParams") private val eye: ImageView = inflater.inflate(R.layout.eye, null) as ImageView
    @SuppressLint("InflateParams") private val card: View = inflater.inflate(R.layout.card, null)
    private val message: TextView = card.findViewById(R.id.message)
    private val controls: View = card.findViewById(R.id.controls)
    private val talk: TextView = card.findViewById(R.id.talk)
    private val pause: TextView = card.findViewById(R.id.pause)
    private val closeCard = Runnable {
        card.isVisible = false
        controls.isVisible = false
    }

    private var place = settings.eyePlace
    private val eyeParams = floating()
    private val cardParams = floating().apply { width = (CARD_DP * density).toInt() }

    init {
        closeCard.run()
        card.findViewById<View>(R.id.close).setOnClickListener { closeCard.run() }
        card.findViewById<View>(R.id.stop).setOnClickListener { actions.onStopClicked() }
        talk.setOnClickListener {
            closeCard.run()
            actions.onTalkClicked()
        }
        card.findViewById<View>(R.id.hide).setOnClickListener { actions.onHideClicked() }
        card.findViewById<View>(R.id.smaller).setOnClickListener { resize(-1) }
        card.findViewById<View>(R.id.bigger).setOnClickListener { resize(+1) }
        pause.setOnClickListener { actions.onPauseClicked() }
        eye.setOnClickListener { actions.onEyeTapped() }
        eye.setOnLongClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            actions.onEyeHeld()
            true
        }
        makeDraggable()
    }

    /**
     * Can go anywhere on the screen, also next to the camera hole. Android itself keeps these windows out of the status
     * and navigation bars while those are showing, so the eye can always be reached.
     */
    private fun floating() = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        if (Build.VERSION.SDK_INT >= 30) {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
    }

    val isShown get() = eye.isAttachedToWindow

    fun show() {
        if (isShown) return
        place()
        windows.addView(eye, eyeParams)
        windows.addView(card, cardParams)
    }

    fun remove() {
        handler.removeCallbacks(closeCard)
        closeCard.run()
        listOf(eye, card).filter { it.isAttachedToWindow }.forEach(windows::removeViewImmediate)
    }

    /** Closes by itself when there was time to read it, or to use the controls if they are open. */
    fun showText(text: String) {
        message.text = text
        card.isVisible = true
        place()
        handler.removeCallbacks(closeCard)
        handler.postDelayed(closeCard, if (controls.isVisible) CONTROLS_MS else 4_000 + text.length * 70L)
    }

    fun showControls(text: String) {
        controls.isVisible = true
        showText(text)
    }

    /** Grey: nothing is seen or heard. Red: the microphone is on. Otherwise green. */
    fun showState(state: EyeState) {
        val listening = state.call == Call.LISTENING
        eye.setBackgroundResource(
            when {
                state.paused -> R.drawable.bubble_paused
                listening -> R.drawable.bubble_listening
                else -> R.drawable.bubble_bg
            },
        )
        val (icon, words) = when (state.call.takeUnless { state.paused }) {
            Call.READY, Call.LISTENING -> R.drawable.ic_mic to R.string.speak
            Call.THINKING -> R.drawable.ic_dots to R.string.thinking
            Call.SPEAKING -> R.drawable.ic_sound to R.string.interrupt
            else -> R.drawable.ic_eye to R.string.eye
        }
        eye.setImageResource(icon)
        eye.contentDescription = context.getString(if (listening) R.string.listening else words)
        talk.setText(
            when {
                !settings.canCall -> R.string.set_up_talking
                state.call == Call.AWAY -> R.string.call_claude
                listening -> R.string.finished
                else -> R.string.speak
            },
        )
        pause.setText(if (state.paused) R.string.resume else R.string.pause)
    }

    /** For the moment of a picture, which must show only the user's app. */
    fun setInvisible(invisible: Boolean) {
        if (invisible) closeCard.run()
        eye.visibility = if (invisible) View.INVISIBLE else View.VISIBLE
    }

    private fun resize(steps: Int) {
        settings.eyeSizeDp = EyePlace.resize(settings.eyeSizeDp, steps)
        showText(message.text.toString())
    }

    @SuppressLint("ClickableViewAccessibility") // performClick and performLongClick are called below.
    private fun makeDraggable() {
        val slop = ViewConfiguration.get(context).scaledTouchSlop
        var startX = 0; var startY = 0; var downX = 0f; var downY = 0f; var done = false; var dragging = false
        val hold = Runnable {
            done = true
            eye.performLongClick()
        }
        eye.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = eyeParams.x; startY = eyeParams.y; downX = e.rawX; downY = e.rawY
                    done = false; dragging = false
                    handler.postDelayed(hold, ViewConfiguration.getLongPressTimeout().toLong())
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (dragging || abs(dx) > slop || abs(dy) > slop) {
                        dragging = true
                        handler.removeCallbacks(hold)
                        moveTo(startX + dx.toInt(), startY + dy.toInt())
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    handler.removeCallbacks(hold)
                    if (dragging) settings.eyePlace = place
                    if (e.actionMasked == MotionEvent.ACTION_UP && !dragging && !done) v.performClick()
                }
            }
            true
        }
    }

    private fun moveTo(x: Int, y: Int) {
        val (screen, size) = screen() to eyeParams.width
        place = EyePlace.toShare(x, screen.x, size) to EyePlace.toShare(y, screen.y, size)
        place()
    }

    /** Puts the eye at its remembered place, also after the phone was turned, and the card where there is room next to it. */
    fun place() {
        val screen = screen()
        val size = (settings.eyeSizeDp * density).toInt()
        val (x, y) = place
        eyeParams.width = size
        eyeParams.height = size
        eyeParams.x = EyePlace.toPixels(x, screen.x, size)
        eyeParams.y = EyePlace.toPixels(y, screen.y, size)
        val padding = size / 4
        eye.setPadding(padding, padding, padding, padding)
        if (eye.isAttachedToWindow) windows.updateViewLayout(eye, eyeParams)

        card.measure(
            View.MeasureSpec.makeMeasureSpec(cardParams.width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(screen.y, View.MeasureSpec.AT_MOST),
        )
        val room = withoutBars(screen)
        fun next(eyeWanted: Int, room: Int, cardSize: Int): Int {
            val gap = (6 * density).toInt()
            // Android keeps the eye out of the bars, so it can be less far than wanted.
            val eyeAt = minOf(eyeWanted, room - size)
            return if (eyeAt + size + gap + cardSize <= room) eyeAt + size + gap else maxOf(0, eyeAt - gap - cardSize)
        }
        // Beside the eye when the phone is turned, otherwise below or above it.
        if (screen.x > screen.y) {
            cardParams.x = next(eyeParams.x, room.x, cardParams.width)
            cardParams.y = eyeParams.y
        } else {
            cardParams.x = eyeParams.x
            cardParams.y = next(eyeParams.y, room.y, card.measuredHeight)
        }
        if (card.isAttachedToWindow) windows.updateViewLayout(card, cardParams)
    }

    private fun screen() = screenSize(context)

    /** Width and height that these windows can use while the status and navigation bars are showing. */
    private fun withoutBars(screen: Point): Point {
        if (Build.VERSION.SDK_INT < 30) return screen
        val bars = windows.maximumWindowMetrics.windowInsets.getInsets(WindowInsets.Type.systemBars())
        return Point(screen.x - bars.left - bars.right, screen.y - bars.top - bars.bottom)
    }

    companion object {
        private const val CONTROLS_MS = 20_000L
        private const val CARD_DP = 288
    }
}

/** Size of the whole screen as it is held now. */
fun screenSize(context: Context) = Point().also {
    // The replacement needs an Activity; this works from a service on every version.
    @Suppress("DEPRECATION")
    context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).getRealSize(it)
}
