package com.imheng.screencoach

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction

/**
 * Claude's hands: an accessibility service that only the user can switch on, in the phone's settings. It never acts by
 * itself. [PhoneTools] calls it after [Safety] and the user's switches have agreed. Main thread only.
 */
@SuppressLint("AccessibilityPolicy") // For the user's own phone, not for the Play Store.
class Hands : AccessibilityService() {
    /** Something on the screen, as Claude gets to know it. */
    class Item(val node: AccessibilityNodeInfo, val kind: String, val label: String)

    private var items = emptyList<Item>()

    override fun onServiceConnected() {
        current = this
    }

    override fun onUnbind(intent: Intent?): Boolean {
        current = null
        return super.onUnbind(intent)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    val appInFront: String? get() = rootInActiveWindow?.packageName?.toString()

    /** Numbers everything that can be read or used on the screen. */
    fun read(): List<Item> {
        val found = mutableListOf<Item>()
        rootInActiveWindow?.let { collect(it, found, insideButton = false) }
        items = found
        return found
    }

    private fun collect(node: AccessibilityNodeInfo, found: MutableList<Item>, insideButton: Boolean) {
        if (found.size >= MOST_ITEMS || !node.isVisibleToUser) return
        val kind = when {
            node.isPassword -> "password field"
            node.isEditable -> "field"
            node.isCheckable -> if (node.isChecked) "switch, on" else "switch, off"
            node.isClickable -> "button"
            else -> "text"
        }
        val isButton = node.isClickable || node.isCheckable
        val label = label(node).ifBlank { if (isButton) textInside(node) else "" }
        if (node.isEditable || label.isNotBlank() && !(kind == "text" && insideButton)) {
            found += Item(node, kind, label.replace('\n', ' ').take(LONGEST_LABEL))
        }
        for (i in 0 until node.childCount) node.getChild(i)?.let { collect(it, found, insideButton || isButton) }
    }

    private fun label(node: AccessibilityNodeInfo): String = when {
        node.isPassword -> ""
        !node.text.isNullOrBlank() -> node.text.toString()
        else -> (node.contentDescription ?: node.hintText)?.toString().orEmpty()
    }

    private fun textInside(node: AccessibilityNodeInfo): String =
        (0 until node.childCount).mapNotNull(node::getChild).joinToString(" ") { label(it).ifBlank { textInside(it) } }.trim()

    fun find(number: Int?, text: String?): Item? = when {
        number != null -> items.getOrNull(number - 1)
        text != null -> read().let { all ->
            all.firstOrNull { it.label.equals(text, ignoreCase = true) } ?: all.firstOrNull { it.label.contains(text, ignoreCase = true) }
        }
        else -> null
    }

    fun tap(item: Item): Boolean {
        if (!item.node.refresh()) return false
        val button = generateSequence(item.node) { it.parent }.firstOrNull { it.isClickable }
        if (button?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) return true
        val area = Rect().also(item.node::getBoundsInScreen)
        val at = Path().apply { moveTo(area.exactCenterX(), area.exactCenterY()) }
        return gesture(at, durationMs = 60)
    }

    /** Replaces what is in the field. Password fields are never touched. */
    fun type(text: String, item: Item?): Boolean {
        val field = item?.node ?: rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            ?: read().firstOrNull { it.kind == "field" }?.node ?: return false
        if (!field.refresh() || !field.isEditable || field.isPassword) return false
        field.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        return field.performAction(
            AccessibilityNodeInfo.ACTION_SET_TEXT,
            Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) },
        )
    }

    fun scroll(direction: String): Boolean {
        val exact = when (direction) {
            "down" -> AccessibilityAction.ACTION_SCROLL_DOWN
            "up" -> AccessibilityAction.ACTION_SCROLL_UP
            "left" -> AccessibilityAction.ACTION_SCROLL_LEFT
            else -> AccessibilityAction.ACTION_SCROLL_RIGHT
        }
        val able = mutableListOf<AccessibilityNodeInfo>().also { all -> rootInActiveWindow?.let { scrollable(it, all) } }
        able.firstOrNull { exact in it.actionList }?.let { if (it.performAction(exact.id)) return true }

        // Not every app tells what can be scrolled; then swipe like a finger.
        val screen = screenSize(this)
        val (x, y) = screen.x / 2f to screen.y / 2f
        val (dx, dy) = screen.x / 4f to screen.y / 4f
        val swipe = Path().apply {
            when (direction) {
                "down" -> { moveTo(x, y + dy); lineTo(x, y - dy) }
                "up" -> { moveTo(x, y - dy); lineTo(x, y + dy) }
                "left" -> { moveTo(x - dx, y); lineTo(x + dx, y) }
                else -> { moveTo(x + dx, y); lineTo(x - dx, y) }
            }
        }
        return gesture(swipe, durationMs = 300)
    }

    private fun scrollable(node: AccessibilityNodeInfo, found: MutableList<AccessibilityNodeInfo>) {
        if (node.isScrollable && node.isVisibleToUser) found += node
        for (i in 0 until node.childCount) node.getChild(i)?.let { scrollable(it, found) }
    }

    private fun gesture(path: Path, durationMs: Long) = dispatchGesture(
        GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, durationMs)).build(), null, null,
    )

    companion object {
        private const val MOST_ITEMS = 80
        private const val LONGEST_LABEL = 100

        /** Null while the user has not switched it on. Main thread only. */
        @SuppressLint("StaticFieldLeak")
        var current: Hands? = null
            private set
    }
}
