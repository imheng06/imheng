package app.mynotes.data.files

import android.content.Context
import android.os.ParcelFileDescriptor
import android.system.Os
import android.system.OsConstants
import app.mynotes.data.db.AttachmentEntity
import app.mynotes.security.Vault
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.UUID

class LowStorageException : IOException("Not enough free storage")

/** A file that was copied completely but does not belong to a note yet. */
class StagedFile(val file: File, val size: Long, val sha256: String)

/**
 * Files that belong to notes, in the app's private storage. New files are first written to a staging folder
 * and only renamed into place when complete, so an interrupted copy never looks like a finished one.
 */
class AttachmentStore(context: Context, private val vault: Vault) {
    val dir = File(context.filesDir, "attachments").apply { mkdirs() }
    /** Small pictures of ordinary files, which can be made again at any time. */
    val previews = File(context.cacheDir, "previews")
    private val staging = File(context.filesDir, "staging").apply { mkdirs() }

    fun ensureSpace(bytes: Long) {
        if (dir.usableSpace < bytes + RESERVE) throw LowStorageException()
    }

    fun stage(input: InputStream, encrypt: Boolean = false, onBytes: (Int) -> Unit = {}): StagedFile {
        ensureSpace(0)
        val f = File(staging, UUID.randomUUID().toString())
        val md = MessageDigest.getInstance("SHA-256")
        var total = 0L
        try {
            val raw = FileOutputStream(f)
            val out: OutputStream = if (encrypt) vault.encrypting(raw) else raw
            out.use {
                val buf = ByteArray(64 * 1024)
                var sinceCheck = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    it.write(buf, 0, n); md.update(buf, 0, n)
                    total += n; sinceCheck += n; onBytes(n)
                    if (sinceCheck > 8L shl 20) { ensureSpace(0); sinceCheck = 0 }
                }
                it.flush()
                if (!encrypt) raw.fd.sync()
            }
        } catch (e: Throwable) {
            f.delete()
            if (e is IOException && dir.usableSpace < RESERVE) throw LowStorageException()
            throw e
        }
        return StagedFile(f, total, md.digest().joinToString("") { "%02x".format(it) })
    }

    /** Moves a staged file into place and returns its permanent name. */
    fun commit(s: StagedFile): String {
        val name = UUID.randomUUID().toString()
        if (!s.file.renameTo(File(dir, name))) throw IOException("Could not store file")
        return name
    }

    fun file(name: String) = File(dir, name)
    /** Deletes files together with the small pictures that were made of them. */
    fun delete(names: Collection<String>) {
        if (names.isEmpty()) return
        names.forEach { file(it).delete() }
        val gone = names.toSet(); previews.listFiles()?.forEach { p -> if (p.name.take(36) in gone) p.delete() }
    }

    /** The readable content; private files are decrypted on the fly and need an unlocked vault. */
    fun open(a: AttachmentEntity): InputStream =
        file(a.fileName).inputStream().let { if (a.isPrivate) vault.decrypting(it) else it }.buffered(64 * 1024)

    /**
     * A seekable descriptor for the PDF renderer. A private file is decrypted into anonymous memory, never
     * onto the disk.
     */
    fun openSeekable(a: AttachmentEntity): ParcelFileDescriptor {
        if (!a.isPrivate) return ParcelFileDescriptor.open(file(a.fileName), ParcelFileDescriptor.MODE_READ_ONLY)
        val fd = Os.memfd_create("mynotes", 0)
        try {
            val out = FileOutputStream(fd)
            open(a).use { it.copyTo(out) }
            Os.lseek(fd, 0, OsConstants.SEEK_SET)
            return ParcelFileDescriptor.dup(fd)
        } finally { Os.close(fd) }
    }

    /** Removes leftovers of interrupted work. Recent files are kept because an import may be running. */
    fun sweep(known: Set<String>, olderThan: Long = System.currentTimeMillis() - 3_600_000) {
        staging.listFiles()?.filter { it.lastModified() < olderThan }?.forEach { it.delete() }
        dir.listFiles()?.filter { it.name !in known && it.lastModified() < olderThan }?.forEach { it.delete() }
    }

    fun usedBytes(): Long = dir.listFiles()?.sumOf { it.length() } ?: 0

    companion object { const val RESERVE = 50L shl 20 }
}
