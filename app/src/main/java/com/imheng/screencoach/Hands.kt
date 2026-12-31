package com.imheng.screencoach

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * Claude's hands: an accessibility service that only the user can switch on, in the phone's settings. It never acts by
 * itself. [PhoneTools] calls it after [Safety] and the user's switches have agreed. Main thread only.
 */
@SuppressLint("AccessibilityPolicy") // For the user's own phone, not for the Play Store.
class Hands : AccessibilityService() {
    /** Something on the screen, as Claude gets to know it. */
    class Item(val node: AccessibilityNodeInfo, val kind: String, val full: String, val inList: Boolean) {
        /** Short enough for a list of everything on the screen. */
        val label = full.replace('\n', ' ').take(LONGEST_LABEL)

        val hint: String get() = (node.hintText ?: node.contentDescription ?: node.text)?.toString().orEmpty()

        /** One whole entry of a list, not a part of one. */
        val isRow: Boolean get() = inList && node.parent?.let(::isList) == true
    }

    private var items = emptyList<Item>()

    private var quiet: QuietLink? = null

    override fun onServiceConnected() {
        current = this
        quiet?.stop()
        quiet = QuietLink(this).apply { start() }
    }

    /** After the user changed something in the app. */
    fun settingsChanged() {
        quiet?.update()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        current = null
        quiet?.stop()
        quiet = null
        return super.onUnbind(intent)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    val appInFront: String? get() = rootInActiveWindow?.packageName?.toString()

    /** Numbers everything that can be read or used on the screen. */
    fun read(): List<Item> {
        val found = mutableListOf<Item>()
        rootInActiveWindow?.let { collect(it, found, insideButton = false, inList = false) }
        items = found
        return found
    }

    private fun collect(node: AccessibilityNodeInfo, found: MutableList<Item>, insideButton: Boolean, inList: Boolean, most: Int = MOST_ITEMS) {
        if (found.size >= most || !node.isVisibleToUser) return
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
            found += Item(node, kind, label, inList)
        }
        for (i in 0 until node.childCount) node.getChild(i)?.let { collect(it, found, insideButton || isButton, inList || isList(node), most) }
    }

    private fun label(node: AccessibilityNodeInfo): String = when {
        node.isPassword -> ""
        !node.text.isNullOrBlank() -> node.text.toString()
        else -> (node.contentDescription ?: node.hintText)?.toString().orEmpty()
    }

    private fun textInside(node: AccessibilityNodeInfo): String =
        (0 until node.childCount).mapNotNull(node::getChild).joinToString(" ") { label(it).ifBlank { textInside(it) } }.trim()

    /** Everything that can be read, without numbering it anew for Claude. */
    fun labels(): List<String> = everything().map(Item::full)

    private fun everything(): List<Item> = mutableListOf<Item>().also { all ->
        rootInActiveWindow?.let { collect(it, all, insideButton = false, inList = false, EVERYTHING) }
    }

    fun find(number: Int?, text: String?): Item? = when {
        number != null -> items.getOrNull(number - 1)
        text != null -> read().let { all ->
            all.firstOrNull { it.label.equals(text, ignoreCase = true) } ?: all.firstOrNull { it.label.contains(text, ignoreCase = true) }
        }
        else -> null
    }

    // Telegram's screens. See Telegram.kt.

    /** The name above the open chat. Null if no chat is open. */
    fun header(): Telegram.Header? {
        val root = rootInActiveWindow ?: return null
        val top = Rect().also(root::getBoundsInScreen).run { top + height() / 5 }
        return header(root, top)
    }

    private fun header(node: AccessibilityNodeInfo, top: Int): Telegram.Header? {
        if (!node.isVisibleToUser || isList(node)) return null
        val area = Rect().also(node::getBoundsInScreen)
        // Only the bar itself: everything below it is written by other people.
        if (area.bottom <= top && !node.isEditable) node.contentDescription?.toString()?.let(Telegram::header)?.let { return it }
        return (0 until node.childCount).firstNotNullOfOrNull { i -> node.getChild(i)?.let { header(it, top) } }
    }

    /** The texts of the messages on the screen, from top to bottom, however long they are. */
    fun messages(): List<String> {
        // Android's own copy of the screen can lag behind while it scrolls.
        if (Build.VERSION.SDK_INT >= 33) clearCache()
        val list = messageList() ?: return emptyList()
        return (0 until list.childCount).mapNotNull(list::getChild).filter { it.isVisibleToUser }
            .map { Rect().also(it::getBoundsInScreen).top to label(it).ifBlank { textInside(it) } }
            .filter { it.second.isNotBlank() }.sortedBy { it.first }.map { it.second }
    }

    private fun messageList(): AccessibilityNodeInfo? {
        val lists = mutableListOf<AccessibilityNodeInfo>()
        fun find(node: AccessibilityNodeInfo) {
            if (!node.isVisibleToUser) return
            if (isList(node)) lists += node else for (i in 0 until node.childCount) node.getChild(i)?.let(::find)
        }
        rootInActiveWindow?.let(::find)
        return lists.maxByOrNull { Rect().also(it::getBoundsInScreen).run { width() * height() } }
    }

    /**
     * Scrolls the open chat a bit more than half a screen up, so that some messages stay in sight. The finger rests at
     * the end, otherwise the list would go on by itself.
     */
    suspend fun showOlder(): Boolean {
        val area = Rect().also { (messageList() ?: return false).getBoundsInScreen(it) }
        val (x, from) = area.exactCenterX() to area.top + area.height() * 0.25f
        val to = from + area.height() * 0.55f
        val move = GestureDescription.StrokeDescription(Path().apply { moveTo(x, from); lineTo(x, to) }, 0, 350, true)
        val rest = move.continueStroke(Path().apply { moveTo(x, to); lineTo(x, to + 1) }, 0, 150, false)
        return finished(move) && finished(rest)
    }

    private suspend fun finished(stroke: GestureDescription.StrokeDescription) = suspendCancellableCoroutine { done ->
        val callback = object : GestureResultCallback() {
            override fun onCompleted(gesture: GestureDescription?) = done.resume(true)
            override fun onCancelled(gesture: GestureDescription?) = done.resume(false)
        }
        if (!dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), callback, null)) done.resume(false)
    }

    /** What the item says now. Lists use the same place for something else after scrolling. */
    fun stillSays(item: Item) = item.node.refresh() && label(item.node).ifBlank { textInside(item.node) } == item.full

    /** What is written in the message field, but not sent yet. */
    fun draft(): String? = everything().lastOrNull { it.kind == "field" }?.full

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
        private const val EVERYTHING = 1_000
        private const val LONGEST_LABEL = 100

        private fun isList(node: AccessibilityNodeInfo) =
            node.collectionInfo != null || node.className?.contains("RecyclerView") == true || node.className == "android.widget.ListView"

        /** Null while the user has not switched it on. Main thread only. */
        @SuppressLint("StaticFieldLeak")
        var current: Hands? = null
            private set
    }
}
