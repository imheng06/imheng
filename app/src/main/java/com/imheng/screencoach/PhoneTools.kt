package com.imheng.screencoach

import android.accessibilityservice.AccessibilityService
import android.app.SearchManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.SystemClock
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

/** Does what Claude asks for through [Link], within the limits of [Safety] and of what the user switched on. */
class PhoneTools(private val phone: Phone) {
    /** What the running service offers. */
    interface Phone {
        val context: Context
        val paused: Boolean
        val controlAllowed: Boolean
        val recent: Recent

        /** The spoken call with the user. */
        suspend fun talk(say: String, hangUp: Boolean): Answer

        /** A sharp picture, or the reason why there is none. */
        suspend fun look(hideEye: Boolean): Pair<Bitmap?, String>

        /** Shows the user that Claude is using the phone. */
        fun showControl()

        /** Asks the user on the screen. False if they say no or do not answer. */
        suspend fun ask(question: String): Boolean
    }

    private val packages get() = phone.context.packageManager

    suspend fun answer(tool: String, args: JSONObject): Answer = when {
        tool == "talk" -> phone.talk(args.optString("say"), args.optBoolean("hang_up"))
        phone.paused -> Answer(error = "The user has paused Screen Coach. Only they can resume it.")
        tool == "look_at_screen" -> look(args.optInt("seconds_back"))
        tool !in CONTROLS -> Answer(error = "This version of Screen Coach does not know $tool.")
        !phone.controlAllowed -> Answer(error = "Phone control is off. The user can switch it on in the Screen Coach app.")
        else -> control(tool, args)
    }

    // Eyes.

    private suspend fun look(secondsBack: Int): Answer {
        privateApp()?.let { return Answer(error = "$it is a private app. Screen Coach never shows it.") }
        if (secondsBack > 0) {
            val shots = phone.recent.since(secondsBack * 1000L, SystemClock.elapsedRealtime())
            if (shots.isNotEmpty()) {
                val times = shots.joinToString { seconds(it.first) }
                return Answer("Pictures from $times seconds ago, oldest first.${where()}", shots.map { Jpeg.toText(it.second) })
            }
        }
        val (picture, problem) = phone.look(hideEye = true)
        picture ?: return Answer(error = problem)
        val jpeg = withContext(Dispatchers.Default) { Jpeg.within(picture, FrameMath.LONG_EDGE, Recent.BYTES_IN_ALL) }
        picture.recycle()
        return Answer("The screen right now.${where()}", listOf(Jpeg.toText(jpeg)))
    }

    private var lastGlance = IntArray(0)

    /** What comes with the user's words: a moment ago and right now, small enough for a quick answer. */
    suspend fun glance(live: Boolean): Conversation.Glance {
        privateApp()?.let { return Conversation.Glance("No picture, because $it is a private app.") }
        val before = phone.recent.since(GLANCE_BACK_MS, SystemClock.elapsedRealtime()).firstOrNull()?.takeIf { it.first > 2_000 }
        val (picture, problem) = phone.look(hideEye = !live)
        picture ?: return Conversation.Glance("No picture: $problem")
        val (jpeg, tiny) = withContext(Dispatchers.Default) { Jpeg.within(picture, GLANCE_EDGE, GLANCE_BYTES) to tiny(picture) }
        picture.recycle()
        val changed = FrameMath.hasChanged(lastGlance, tiny)
        lastGlance = tiny
        val order = if (before == null) "The picture is the screen right now." else "Pictures: ${seconds(before.first)} seconds ago, then right now."
        return Conversation.Glance(order + where(), listOfNotNull(before?.second, jpeg).map(Jpeg::toText), changed)
    }

    /** The name of the app in front if Claude may not see it. Known only while the user lets Claude control the phone. */
    fun privateApp(): String? =
        Hands.current?.appInFront?.takeIf { Safety.isPrivate(it, label(it)) }?.let(::label)

    private fun where() = Hands.current?.appInFront?.let { " App in front: ${label(it)}." }.orEmpty()

    private fun seconds(ms: Long) = (ms / 1000).toString()

    // Hands.

    private suspend fun control(tool: String, args: JSONObject): Answer {
        phone.showControl()
        if (tool == "open_app") return openApp(args.getString("name"))
        if (tool == "search") return search(args.getString("where"), args.getString("query"))

        val hands = Hands.current ?: return Answer(
            error = "Android's accessibility switch for Screen Coach is off. The user can turn it on in the Screen Coach app.",
        )
        if (tool == "press") {
            val action = when (args.getString("button")) {
                "back" -> AccessibilityService.GLOBAL_ACTION_BACK
                "home" -> AccessibilityService.GLOBAL_ACTION_HOME
                "recent_apps" -> AccessibilityService.GLOBAL_ACTION_RECENTS
                else -> AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS
            }
            return done(hands.performGlobalAction(action))
        }

        val front = hands.appInFront ?: return Answer(error = "Nothing on this screen can be read.")
        Safety.whyNotTouch(front, label(front), isGame(front))?.let { return Answer(error = it) }
        return when (tool) {
            "read_screen" -> Answer(
                hands.read().withIndex().joinToString("\n", "App in front: ${label(front)}.\n") { (i, it) -> "${i + 1} [${it.kind}] ${it.label}" },
            )
            "scroll" -> done(hands.scroll(args.getString("direction")))
            "type_text" -> {
                val field = if (args.has("number")) hands.find(args.getInt("number"), null) else null
                done(hands.type(args.getString("text"), field), otherwise = "There is no input field to type into.")
            }
            else -> tap(hands, args)
        }
    }

    private suspend fun tap(hands: Hands, args: JSONObject): Answer {
        val number = if (args.has("number")) args.getInt("number") else null
        val item = hands.find(number, args.optString("text").ifBlank { null })
            ?: return Answer(error = "That is not on the screen. Call read_screen again.")
        if (Safety.needsPermission(item.label)) {
            val app = label(hands.appInFront.orEmpty())
            if (!phone.ask(phone.context.getString(R.string.allow_tap, item.label, app))) {
                return Answer(error = "The user did not allow the tap on \"${item.label}\". Do not try again unless they ask.")
            }
        }
        return done(hands.tap(item), otherwise = "The tap did not work. Call read_screen again.")
    }

    private suspend fun done(worked: Boolean, otherwise: String = "That did not work here."): Answer {
        if (!worked) return Answer(error = otherwise)
        // Time for the screen to change, so that Claude's next look shows the result.
        delay(700)
        phone.showControl()
        val front = Hands.current?.appInFront
        return Answer(if (front == null) "Done." else "Done. App in front now: ${label(front)}.")
    }

    private suspend fun openApp(name: String): Answer {
        val apps = packages.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { it.activityInfo.packageName to it.loadLabel(packages).toString() }
        val app = apps.firstOrNull { it.second.equals(name, true) }
            ?: apps.firstOrNull { it.second.contains(name, true) || name.contains(it.second, true) }
            ?: return Answer(error = "There is no app called $name. Installed: ${apps.joinToString { it.second }.take(1500)}")
        if (Safety.isPrivate(app.first, app.second)) return Answer(error = "${app.second} is a private app. Screen Coach never opens it.")
        return start(packages.getLaunchIntentForPackage(app.first))
    }

    private suspend fun search(where: String, query: String): Answer {
        val words = Uri.encode(query)
        return start(
            when (where) {
                "youtube" -> Intent(Intent.ACTION_VIEW, "https://www.youtube.com/results?search_query=$words".toUri())
                "maps" -> Intent(Intent.ACTION_VIEW, "geo:0,0?q=$words".toUri())
                "play_store" -> Intent(Intent.ACTION_VIEW, "market://search?q=$words".toUri())
                else -> Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, query)
            },
        )
    }

    private suspend fun start(intent: Intent?): Answer = try {
        val hands = Hands.current
        val before = hands?.appInFront
        // Phones that block other apps from opening something in the background let an accessibility service do it.
        (hands ?: phone.context).startActivity(requireNotNull(intent).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        // Big apps take a moment to open.
        withTimeoutOrNull(if (hands == null) 1_500 else 3_000) { while (hands?.appInFront == before) delay(200) }
        done(true)
    } catch (e: ActivityNotFoundException) {
        Answer(error = "No installed app can do this.")
    }

    private fun label(packageName: String) = try {
        packages.getApplicationLabel(packages.getApplicationInfo(packageName, 0)).toString()
    } catch (e: PackageManager.NameNotFoundException) {
        packageName
    }

    private fun isGame(packageName: String) = try {
        packages.getApplicationInfo(packageName, 0).category == ApplicationInfo.CATEGORY_GAME
    } catch (e: PackageManager.NameNotFoundException) {
        false
    }

    private companion object {
        const val GLANCE_BACK_MS = 6_000L
        const val GLANCE_EDGE = 1_100
        const val GLANCE_BYTES = 60_000
        val CONTROLS = setOf("read_screen", "open_app", "search", "tap", "type_text", "scroll", "press")
    }
}
