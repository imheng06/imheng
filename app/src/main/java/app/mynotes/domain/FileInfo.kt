package app.mynotes.domain

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A piece of a transcript with its place in the recording, in milliseconds. */
@Serializable data class Spoken(@SerialName("a") val from: Long, @SerialName("b") val to: Long, @SerialName("t") val text: String)

/** What is known about a file besides its content. Stored as JSON next to the file. */
@Serializable
data class FileInfo(
    /** Length of a recording or video in milliseconds. */
    @SerialName("d") val duration: Long = 0,
    /** Loudness from 0 to 100 at even steps through a recording. */
    @SerialName("w") val wave: List<Int> = emptyList(),
    @SerialName("p") val pages: Int = 0,
    @SerialName("s") val spoken: List<Spoken> = emptyList(),
    /** Language the text was recognised in, such as "en" or "km". */
    @SerialName("l") val language: String = "",
    /** The words in it were looked for by the app itself, so an empty text means that there are none. */
    @SerialName("r") val read: Boolean = false,
    /** The assistant made a summary of this recording. */
    @SerialName("m") val summed: Boolean = false,
) {
    fun toJson() = json.encodeToString(serializer(), this)

    companion object {
        private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true; encodeDefaults = false }
        fun of(s: String): FileInfo = if (s.isEmpty()) FileInfo() else try { json.decodeFromString(serializer(), s) } catch (e: IllegalArgumentException) { FileInfo() }
    }
}

/** 1:05 or 1:02:03 */
fun clock(ms: Long): String { val s = ms / 1000; return if (s >= 3600) "%d:%02d:%02d".format(java.util.Locale.ROOT, s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(java.util.Locale.ROOT, s / 60, s % 60) }
