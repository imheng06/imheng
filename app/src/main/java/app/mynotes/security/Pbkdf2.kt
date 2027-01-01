package app.mynotes.security

/**
 * PBKDF2 with HMAC-SHA256 (RFC 8018) for one 32-byte key. Android's own version crosses into native code
 * several times per round, which makes a safe number of rounds needlessly slow. This one gives the same
 * result; Pbkdf2Test compares it with the Java standard library.
 */
internal object Pbkdf2 {
    private val K = longArrayOf(
        0x428a2f98, 0x71374491, 0xb5c0fbcf, 0xe9b5dba5, 0x3956c25b, 0x59f111f1, 0x923f82a4, 0xab1c5ed5, 0xd807aa98, 0x12835b01, 0x243185be, 0x550c7dc3, 0x72be5d74, 0x80deb1fe, 0x9bdc06a7, 0xc19bf174,
        0xe49b69c1, 0xefbe4786, 0x0fc19dc6, 0x240ca1cc, 0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da, 0x983e5152, 0xa831c66d, 0xb00327c8, 0xbf597fc7, 0xc6e00bf3, 0xd5a79147, 0x06ca6351, 0x14292967,
        0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13, 0x650a7354, 0x766a0abb, 0x81c2c92e, 0x92722c85, 0xa2bfe8a1, 0xa81a664b, 0xc24b8b70, 0xc76c51a3, 0xd192e819, 0xd6990624, 0xf40e3585, 0x106aa070,
        0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3, 0x748f82ee, 0x78a5636f, 0x84c87814, 0x8cc70208, 0x90befffa, 0xa4506ceb, 0xbef9a3f7, 0xc67178f2,
    ).let { l -> IntArray(64) { l[it].toInt() } }
    private val START = longArrayOf(0x6a09e667, 0xbb67ae85, 0x3c6ef372, 0xa54ff53a, 0x510e527f, 0x9b05688c, 0x1f83d9ab, 0x5be0cd19).let { l -> IntArray(8) { l[it].toInt() } }

    /** One SHA-256 step: from state [s] over the 16 words in [w] into [out]. */
    private fun compress(s: IntArray, w: IntArray, out: IntArray) {
        for (i in 16 until 64) {
            val x = w[i - 15]; val y = w[i - 2]
            w[i] = w[i - 16] + (x.rotateRight(7) xor x.rotateRight(18) xor (x ushr 3)) + w[i - 7] + (y.rotateRight(17) xor y.rotateRight(19) xor (y ushr 10))
        }
        var a = s[0]; var b = s[1]; var c = s[2]; var d = s[3]; var e = s[4]; var f = s[5]; var g = s[6]; var h = s[7]
        val k = K
        for (i in 0 until 64) {
            val t = h + (e.rotateRight(6) xor e.rotateRight(11) xor e.rotateRight(25)) + ((e and f) xor (e.inv() and g)) + k[i] + w[i]
            val u = (a.rotateRight(2) xor a.rotateRight(13) xor a.rotateRight(22)) + ((a and b) xor (a and c) xor (b and c))
            h = g; g = f; f = e; e = d + t; d = c; c = b; b = a; a = t + u
        }
        out[0] = s[0] + a; out[1] = s[1] + b; out[2] = s[2] + c; out[3] = s[3] + d; out[4] = s[4] + e; out[5] = s[5] + f; out[6] = s[6] + g; out[7] = s[7] + h
    }

    fun derive(password: ByteArray, salt: ByteArray, iterations: Int): ByteArray {
        require(iterations > 0)
        val key = if (password.size > 64) java.security.MessageDigest.getInstance("SHA-256").digest(password) else password
        val inner = IntArray(8); val outer = IntArray(8); val w = IntArray(64)
        fun pad(v: Int, out: IntArray) { for (i in 0 until 16) { var x = 0; for (j in 0..3) x = (x shl 8) or ((key.getOrElse(i * 4 + j) { 0 }.toInt() xor v) and 0xff); w[i] = x }; compress(START, w, out) }
        pad(0x36, inner); pad(0x5c, outer)
        // The first round covers the salt and the block number 1, padded to whole blocks.
        val u = inner.copyOf(); val total = salt.size + 4; val m = ByteArray((total + 9 + 63) / 64 * 64)
        salt.copyInto(m); m[total - 1] = 1; m[total] = 0x80.toByte(); val bits = (64L + total) * 8; for (i in 0 until 8) m[m.size - 1 - i] = (bits ushr (8 * i)).toByte()
        for (at in m.indices step 64) { for (i in 0 until 16) w[i] = (m[at + i * 4].toInt() and 0xff shl 24) or (m[at + i * 4 + 1].toInt() and 0xff shl 16) or (m[at + i * 4 + 2].toInt() and 0xff shl 8) or (m[at + i * 4 + 3].toInt() and 0xff); compress(u, w, u) }
        fun half(from: IntArray) { for (i in 0 until 8) w[i] = u[i]; w[8] = 0x80000000.toInt(); for (i in 9 until 15) w[i] = 0; w[15] = (64 + 32) * 8; compress(from, w, u) }
        half(outer)
        val out = u.copyOf()
        for (r in 1 until iterations) { half(inner); half(outer); for (i in 0 until 8) out[i] = out[i] xor u[i] }
        w.fill(0); inner.fill(0); outer.fill(0)
        return ByteArray(32) { (out[it / 4] ushr (24 - it % 4 * 8)).toByte() }
    }
}
