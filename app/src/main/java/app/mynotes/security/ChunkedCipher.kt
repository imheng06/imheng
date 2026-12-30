package app.mynotes.security

import java.io.EOFException
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Encrypts files of any size with AES-256-GCM in 64 KB pieces, so that a large PDF never has to fit in
 * memory and no unverified byte is ever returned.
 *
 * Layout: 16-byte salt, then pieces of (ciphertext + 16-byte tag). Each file has its own key, derived from
 * the salt. The nonce holds the piece number and a "last piece" flag, so reordering, removing or cutting
 * off pieces is detected.
 */
object ChunkedCipher {
    const val CHUNK = 64 * 1024
    private const val TAG = 16
    private const val SALT = 16

    private fun fileKey(master: ByteArray, salt: ByteArray): SecretKeySpec {
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(master, "HmacSHA256")) }
        mac.update("mynotes-stream-v1".toByteArray()); mac.update(salt)
        return SecretKeySpec(mac.doFinal(), "AES")
    }

    private fun nonce(index: Long, last: Boolean) =
        GCMParameterSpec(TAG * 8, ByteBuffer.allocate(12).putLong(3, index).put(11, if (last) 1 else 0).array())

    /** The returned stream must be closed; without the final piece the file is rejected when read. */
    fun encrypting(master: ByteArray, out: OutputStream): OutputStream {
        val salt = ByteArray(SALT).also { SecureRandom().nextBytes(it) }
        val key = fileKey(master, salt)
        out.write(salt)
        return object : FilterOutputStream(out) {
            private val buf = ByteArray(CHUNK)
            private var n = 0
            private var index = 0L
            private var closed = false
            private fun emit(last: Boolean) {
                val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key, nonce(index++, last)) }
                this.out.write(c.doFinal(buf, 0, n)); n = 0
            }
            override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
            override fun write(b: ByteArray, off: Int, len: Int) {
                var o = off; var l = len
                while (l > 0) {
                    if (n == CHUNK) emit(false)
                    val t = minOf(l, CHUNK - n)
                    System.arraycopy(b, o, buf, n, t); n += t; o += t; l -= t
                }
            }
            override fun flush() {}
            override fun close() {
                if (closed) return
                closed = true
                try { emit(true); this.out.flush() } finally { buf.fill(0); this.out.close() }
            }
        }
    }

    fun decrypting(master: ByteArray, input: InputStream): InputStream {
        val salt = ByteArray(SALT)
        if (input.readNBytes(salt, 0, SALT) != SALT) throw EOFException("Encrypted file is too short")
        val key = fileKey(master, salt)
        return object : InputStream() {
            private var cur = input.readNBytes(CHUNK + TAG)
            private var plain = ByteArray(0)
            private var pos = 0
            private var index = 0L
            private var done = false

            private fun fill(): Boolean {
                while (pos == plain.size) {
                    if (done) return false
                    val next = if (cur.size == CHUNK + TAG) input.readNBytes(CHUNK + TAG) else ByteArray(0)
                    val last = next.isEmpty()
                    val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key, nonce(index++, last)) }
                    plain = try { c.doFinal(cur) } catch (e: GeneralSecurityException) { throw DamagedDataException(e) }
                    pos = 0; cur = next; done = last
                }
                return true
            }
            override fun read(): Int = if (fill()) plain[pos++].toInt() and 0xff else -1
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (len == 0) return 0
                if (!fill()) return -1
                val t = minOf(len, plain.size - pos)
                System.arraycopy(plain, pos, b, off, t); pos += t
                return t
            }
            override fun close() = input.close()
        }
    }
}

/** Wrong key, or the data was changed or cut off. */
class DamagedDataException(cause: Throwable? = null) : IOException("Wrong password or damaged data", cause)
