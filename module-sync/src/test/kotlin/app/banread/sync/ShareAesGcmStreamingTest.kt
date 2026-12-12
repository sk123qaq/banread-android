package app.banread.sync.internal

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class ShareAesGcmStreamingTest {
    private val key = ShareAesGcmCrypto.generateKey()

    @Test
    fun `v2 round trips empty small and multichunk payloads`() {
        for ((size, chunkSize) in listOf(0 to 65_536, 100 to 4_096, 220_000 to 65_536)) {
            val plaintext = ByteArray(size) { (it * 31).toByte() }
            val ciphertext = encrypt(plaintext, chunkSize)
            assertEquals(20L + (size / chunkSize + if (size % chunkSize == 0) 0 else 1).coerceAtLeast(1) * 4 + size + 16 * (size / chunkSize + 1), ciphertext.size.toLong())
            assertArrayEquals(plaintext, decrypt(ciphertext, size.toLong()))
            if (size == 0) {
                assertEquals(40, ciphertext.size)
                assertEquals(16, ByteBuffer.wrap(ciphertext, 20, 4).int)
            }
        }
    }

    @Test
    fun `legacy v1 payload remains decryptable`() {
        val plaintext = "legacy-share".toByteArray()
        val iv = ByteArray(12) { it.toByte() }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        cipher.updateAAD("banread-share-v1:share:book".toByteArray())
        val payload = iv + cipher.doFinal(plaintext)
        assertArrayEquals(plaintext, decrypt(payload, plaintext.size.toLong()))
    }

    @Test
    fun `v2 rejects truncation reordering tampering AAD mismatch and trailing bytes`() {
        val ciphertext = encrypt(ByteArray(10_000) { it.toByte() }, 4_096)
        val chunks = records(ciphertext)
        assertRejected(ciphertext.copyOf(ciphertext.size - chunks.last().size), "truncated")
        assertRejected(byteArrayOf(*ciphertext.copyOfRange(0, 20), *chunks[1], *chunks[0], *chunks[2]), "reordered")
        val tampered = ciphertext.copyOf().also { it[24 + 4 + 5] = (it[29].toInt() xor 1).toByte() }
        assertRejected(tampered, "tampered")
        assertRejected(ciphertext + byteArrayOf(1, 2, 3), "trailing")
        assertTrue("share AAD mismatch should be rejected", runCatching { decryptWithContext(ciphertext, "other", "book") }.isFailure)
        assertTrue("part AAD mismatch should be rejected", runCatching { decryptWithContext(ciphertext, "share", "other") }.isFailure)
    }

    @Test
    fun `decryption enforces plaintext bound and chunk size header bounds`() {
        val ciphertext = encrypt(ByteArray(10_000), 4_096)
        assertRejected(ciphertext, label = "plaintext bound", max = 9_999)
        val invalidChunk = ciphertext.copyOf().also { ByteBuffer.wrap(it, 8, 4).putInt(1_048_577) }
        assertRejected(invalidChunk, label = "chunk size", max = 20_000)
    }

    private fun encrypt(plaintext: ByteArray, chunkSize: Int): ByteArray =
        ByteArrayOutputStream().also { output ->
            ShareAesGcmCrypto.encryptStream(ByteArrayInputStream(plaintext), output, key, "share", "book", chunkSize)
        }.toByteArray()

    private fun decrypt(ciphertext: ByteArray, max: Long): ByteArray =
        ByteArrayOutputStream().also { output ->
            val written = ShareAesGcmCrypto.decryptStream(ByteArrayInputStream(ciphertext), output, key, "share", "book", max)
            assertEquals(written, output.size().toLong())
        }.toByteArray()

    private fun decryptWithContext(ciphertext: ByteArray, shareId: String, partName: String): ByteArray =
        ByteArrayOutputStream().also {
            ShareAesGcmCrypto.decryptStream(ByteArrayInputStream(ciphertext), it, key, shareId, partName, 20_000)
        }.toByteArray()

    private fun records(ciphertext: ByteArray): List<ByteArray> {
        val result = mutableListOf<ByteArray>()
        var offset = 20
        while (offset < ciphertext.size) {
            val length = ByteBuffer.wrap(ciphertext, offset, 4).int
            result += ciphertext.copyOfRange(offset, offset + 4 + length)
            offset += 4 + length
        }
        return result
    }

    private fun assertRejected(ciphertext: ByteArray, label: String, max: Long = 20_000) {
        val result = runCatching { decrypt(ciphertext, max) }
        assertTrue("$label should be rejected: ${result.exceptionOrNull()}", result.isFailure)
    }
}
