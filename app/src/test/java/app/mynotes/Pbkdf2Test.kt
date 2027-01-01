package app.mynotes

import app.mynotes.security.Pbkdf2
import org.junit.Assert.assertArrayEquals
import org.junit.Test
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import kotlin.random.Random

class Pbkdf2Test {
    private fun java(p: String, s: ByteArray, n: Int) = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(p.toCharArray(), s, n, 256)).encoded

    @Test fun givesTheStandardResult() {
        val r = Random(3); val letters = "abcXYZ019 !ខ្មែរអក្សរ中é😀"
        // Every length around the 64-byte borders of password and salt.
        repeat(400) { i ->
            val p = (0..r.nextInt(1, 90)).map { letters[r.nextInt(letters.length - 2)] }.joinToString("") + if (i % 7 == 0) "😀" else ""; val s = r.nextBytes(1 + i % 140); val n = r.nextInt(1, 60)
            assertArrayEquals("$i", java(p, s, n), Pbkdf2.derive(p.toByteArray(), s, n))
        }
        val s = ByteArray(16) { it.toByte() }; Pbkdf2.derive("x".toByteArray(), s, 100_000)
        val t = System.nanoTime(); val a = Pbkdf2.derive("correct horse".toByteArray(), s, 600_000); println("PERF key from password: ${(System.nanoTime() - t) / 1_000_000} ms")
        assertArrayEquals(java("correct horse", s, 600_000), a)
    }
}
