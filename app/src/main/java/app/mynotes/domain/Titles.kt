package app.mynotes.domain

import java.text.Collator
import java.util.Locale

/** Order and icons of the list that shows nothing but titles. */
object Titles {
    /** Numbers in front count as numbers, so "2. Plan" stands before "10. End", also in Khmer digits. Collator knows the Khmer alphabet. */
    fun order(locale: Locale = Locale.getDefault()): Comparator<String> {
        val words = Collator.getInstance(locale)
        return Comparator { a, b ->
            val x = number(a); val y = number(b)
            when {
                a.isBlank() != b.isBlank() -> if (a.isBlank()) 1 else -1
                x != null && y != null && x != y -> x.compareTo(y)
                (x == null) != (y == null) -> if (x != null) -1 else 1
                else -> words.compare(a, b)
            }
        }
    }

    private fun number(s: String) = s.trimStart().takeWhile { it.isDigit() }.take(18).toLongOrNull()

    /** An icon for a note that has none of its own, from the words of its title. */
    fun icon(title: String) = icons.firstOrNull { it.second.containsMatchIn(title) }?.first ?: "📄"

    private fun words(vararg w: String) = Regex(w.joinToString("|") { if (it[0] in 'a'..'z') "(?<!\\p{L})$it" else it }, RegexOption.IGNORE_CASE)
    private val icons = listOf(
        "📜" to words("rules?(?!\\p{L})", "polic(y|ies)", "terms(?!\\p{L})", "វិធាន", "គោលការណ៍"),
        "📖" to words("guide", "manual", "instruction", "how to(?!\\p{L})", "ការណែនាំ", "របៀប"),
        "📚" to words("knowledge", "lessons?(?!\\p{L})", "course", "library", "ចំណេះដឹង", "មេរៀន"),
        "✅" to words("to-?do(?!\\p{L})", "tasks?(?!\\p{L})", "checklist", "កិច្ចការ"),
        "🎯" to words("goals?(?!\\p{L})", "plans?(?!\\p{L})", "strateg", "ផែនការ", "គោលដៅ"),
        "💡" to words("ideas?(?!\\p{L})", "គំនិត"),
        "📅" to words("meeting", "calendar", "schedule", "ប្រជុំ", "កាលវិភាគ"),
        "📁" to words("workspace", "folder", "documents?(?!\\p{L})"),
    )
}
