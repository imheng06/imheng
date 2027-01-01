package app.mynotes.backup

import app.mynotes.data.db.MoneyRepeat
import app.mynotes.data.db.MoneyName
import app.mynotes.security.SealedKey
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** The backup file, version 1. Documented for humans in docs/BACKUP-FORMAT.md; keep both in step. */
object BackupFormat {
    const val NAME = "mynotes-backup"
    const val VERSION = 1
    const val MANIFEST = "manifest.json"
    const val FOLDERS = "folders.json"
    const val FILES = "files/"
    const val NOTES = "notes.jsonl"
    /** First line: categories, accounts and repetitions. Then one entry per line. */
    const val MONEY = "money.jsonl"
    const val CHECKSUMS = "checksums.json"
    /** First bytes of a password-protected backup. An unprotected one is an ordinary ZIP file. */
    val MAGIC = "MYNOTES-ENC1".toByteArray(Charsets.US_ASCII)
    val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
}

@Serializable
data class Manifest(
    val format: String, val version: Int, val createdAt: Long, val appVersion: String,
    val notes: Int, val folders: Int, val files: Int, val fileBytes: Long,
    val privateNotes: Int = 0,
    /** Only some folders were chosen for this backup. */
    val partial: Boolean = false,
    /** Present when there are private notes. Opened with the vault password, not the backup password. */
    val vault: SealedKey? = null,
    /** Entries of the money book. */
    val money: Int = 0,
)

@Serializable
class BackupMoney(val names: List<MoneyName>, val repeats: List<MoneyRepeat>)

@Serializable
data class BackupFolder(val id: String, val parentId: String? = null, val name: String, val color: Int = 0, val pinned: Boolean = false, val aiHidden: Boolean = false, val rule: String? = null, val position: Double = 0.0, val createdAt: Long, val updatedAt: Long, val icon: String = "")

@Serializable
data class BackupNote(
    val id: String, val folderId: String? = null, val title: String = "", val doc: String = "", val pinned: Boolean = false,
    val private: Boolean = false, val head: String? = null, val cipher: String? = null,
    val createdAt: Long, val updatedAt: Long, val deletedAt: Long? = null, val files: List<BackupFile> = emptyList(),
    val archived: Boolean = false, val position: Double = 0.0, val paper: Int = 0, val icon: String = "",
)

@Serializable
data class BackupFile(
    val id: String, val name: String = "", val mime: String, val size: Long, val sha256: String = "",
    val width: Int = 0, val height: Int = 0, val private: Boolean = false, val meta: String? = null, val createdAt: Long,
    val ref: String? = null, val parentId: String? = null, val text: String = "", val extra: String = "",
)

enum class BackupProblem { NOT_A_BACKUP, NEWER_VERSION, NEEDS_PASSWORD, WRONG_PASSWORD, DAMAGED }

class BackupException(val problem: BackupProblem, cause: Throwable? = null) : Exception(problem.name, cause)
