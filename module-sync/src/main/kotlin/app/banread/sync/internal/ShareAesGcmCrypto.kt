package app.banread.sync.internal

import app.banread.model.AppFailure
import app.banread.model.AppFailureException
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.PushbackInputStream
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Client-side AES-256-GCM encryption for Channel 1 (R2 / Worker 24h E2EE Relay).
 * - 256-bit random key; key lives ONLY in URL `#k=<base64url>` fragment.
 * - Fresh 96-bit random IV per encrypted object prepended to ciphertext (`iv || ciphertext_with_128bit_tag`).
 * - AAD binds ciphertext to `(shareId, partName)` to prevent object substitution or tampering.
 */
internal object ShareAesGcmCrypto {
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val KEY_BYTES = 32
    private const val IV_BYTES = 12
    private const val TAG_BYTES = 16
    private const val TAG_BITS = TAG_BYTES * 8
    private const val HEADER_BYTES = 20
    private const val MIN_CHUNK_SIZE = 4_096
    private const val MAX_CHUNK_SIZE = 1_048_576
    private const val DEFAULT_CHUNK_SIZE = 65_536
    private val V2_MAGIC = "BRSHGCM2".toByteArray(Charsets.US_ASCII)
    private val secureRandom = SecureRandom()

    fun generateKey(): ByteArray = ByteArray(KEY_BYTES).also { secureRandom.nextBytes(it) }

    fun encodeKeyBase64Url(keyBytes: ByteArray): String {
        require(keyBytes.size == KEY_BYTES) { "Expected 256-bit AES key" }
        return Base64.getUrlEncoder().withoutPadding().encodeToString(keyBytes)
    }

    fun decodeKeyBase64Url(encoded: String): ByteArray {
        val raw = encoded.trim()
        val decoded = runCatching { Base64.getUrlDecoder().decode(raw) }.getOrNull()
            ?: throw AppFailureException(AppFailure.NetworkOrSyncConflict("无效的端到端解密密钥 (#k)"))
        if (decoded.size != KEY_BYTES) {
            throw AppFailureException(AppFailure.NetworkOrSyncConflict("端到端解密密钥长度异常"))
        }
        return decoded
    }

    fun encryptStream(
        input: InputStream,
        output: OutputStream,
        keyBytes: ByteArray,
        shareId: String,
        partName: String,
        chunkSize: Int = DEFAULT_CHUNK_SIZE,
    ): Long {
        require(chunkSize in MIN_CHUNK_SIZE..MAX_CHUNK_SIZE) { "chunkSize out of range" }
        val key = SecretKeySpec(keyBytes, "AES")
        val prefix = ByteArray(8).also { secureRandom.nextBytes(it) }
        val header = ByteArray(HEADER_BYTES)
        V2_MAGIC.copyInto(header)
        ByteBuffer.wrap(header, 8, 4).putInt(chunkSize)
        prefix.copyInto(header, 12)
        output.write(header)
        var written = HEADER_BYTES.toLong()
        var index = 0
        val buffer = ByteArray(chunkSize)
        while (true) {
            val count = input.readBounded(buffer).coerceAtLeast(0)
            val final = count < chunkSize
            val plaintext = if (final) buffer.copyOf(count) else buffer
            val cipher = Cipher.getInstance(TRANSFORMATION)
            val nonce = ByteArray(IV_BYTES)
            prefix.copyInto(nonce)
            ByteBuffer.wrap(nonce, 8, 4).putInt(index)
            cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, nonce))
            cipher.updateAAD(aad(shareId, partName, index, final))
            val encrypted = cipher.doFinal(plaintext)
            val length = ByteArray(4).also { ByteBuffer.wrap(it).putInt(encrypted.size) }
            output.write(length)
            output.write(encrypted)
            written += 4 + encrypted.size
            if (final) return written
            index++
        }
    }

    fun decryptStream(
        input: InputStream,
        output: OutputStream,
        keyBytes: ByteArray,
        shareId: String,
        partName: String,
        maxPlaintextBytes: Long,
    ): Long {
        require(maxPlaintextBytes >= 0)
        val key = SecretKeySpec(keyBytes, "AES")
        val buffered = PushbackInputStream(input, 9)
        val header = ByteArray(8)
        val headerCount = buffered.readAtMost(header, 0, 8)
        if (headerCount == 8 && header.contentEquals(V2_MAGIC)) {
            return decryptV2(buffered, output, key, shareId, partName, maxPlaintextBytes)
        }
        buffered.unread(header, 0, headerCount.coerceAtLeast(0))
        return decryptV1(buffered, output, key, shareId, partName, maxPlaintextBytes)
    }

    private fun decryptV1(
        input: InputStream,
        output: OutputStream,
        key: SecretKey,
        shareId: String,
        partName: String,
        maxPlaintextBytes: Long,
    ): Long {
        val iv = ByteArray(IV_BYTES)
        readStreamFully(input, iv, partName)
        val limit = maxPlaintextBytes + TAG_BYTES
        var cipherLength = 0
        val cipherBytes = ByteArrayOutputStream()
        val buffer = ByteArray(8_192)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            if (cipherLength.toLong() + count > limit) {
                throw AppFailureException(AppFailure.NetworkOrSyncConflict("密文超出大小上限 ($partName)"))
            }
            cipherBytes.write(buffer, 0, count)
            cipherLength += count
        }
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
            cipher.updateAAD("banread-share-v1:$shareId:$partName".toByteArray(Charsets.UTF_8))
            val plain = cipher.doFinal(cipherBytes.toByteArray())
            if (plain.size.toLong() > maxPlaintextBytes) {
                throw AppFailureException(AppFailure.NetworkOrSyncConflict("明文超出大小上限 ($partName)"))
            }
            output.write(plain)
            plain.size.toLong()
        } catch (ex: AppFailureException) {
            throw ex
        } catch (_: Exception) {
            throw AppFailureException(AppFailure.NetworkOrSyncConflict("AES-GCM 解密校验失败 ($partName)"))
        }
    }

    private fun decryptV2(
        input: PushbackInputStream,
        output: OutputStream,
        key: SecretKey,
        shareId: String,
        partName: String,
        maxPlaintextBytes: Long,
    ): Long {
        val rest = ByteArray(12)
        readStreamFully(input, rest, partName)
        val chunkSize = ByteBuffer.wrap(rest, 0, 4).int
        if (chunkSize !in MIN_CHUNK_SIZE..MAX_CHUNK_SIZE) {
            throw AppFailureException(AppFailure.NetworkOrSyncConflict("密文分块大小无效 ($partName)"))
        }
        val prefix = rest.copyOfRange(4, 12)
        var nextLength = input.peekNextChunkLength(partName)
            ?: throw AppFailureException(AppFailure.NetworkOrSyncConflict("流缺少最终块 ($partName)"))
        var index = 0
        var total = 0L
        while (true) {
            val length = ByteArray(4)
            readStreamFully(input, length, partName)
            if (ByteBuffer.wrap(length).int != nextLength) {
                throw AppFailureException(AppFailure.NetworkOrSyncConflict("密文分块长度不一致 ($partName)"))
            }
            if (nextLength !in TAG_BYTES..chunkSize + TAG_BYTES) {
                throw AppFailureException(AppFailure.NetworkOrSyncConflict("密文分块长度越界 ($partName)"))
            }
            val encrypted = ByteArray(nextLength)
            readStreamFully(input, encrypted, partName)
            val followingLength = input.peekNextChunkLength(partName)
            val final = followingLength == null
            val plaintext = try {
                val nonce = ByteArray(IV_BYTES)
                prefix.copyInto(nonce)
                ByteBuffer.wrap(nonce, 8, 4).putInt(index)
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, nonce))
                cipher.updateAAD(aad(shareId, partName, index, final))
                cipher.doFinal(encrypted)
            } catch (_: Exception) {
                throw AppFailureException(AppFailure.NetworkOrSyncConflict("AES-GCM 解密校验失败 ($partName)"))
            }
            total += plaintext.size
            if (total > maxPlaintextBytes || plaintext.size > chunkSize) {
                throw AppFailureException(AppFailure.NetworkOrSyncConflict("明文超出大小上限 ($partName)"))
            }
            output.write(plaintext)
            if (final) return total
            nextLength = followingLength!!
            index++
        }
    }

    private fun aad(shareId: String, partName: String, index: Int, final: Boolean): ByteArray =
        "banread-share-v2:$shareId:$partName:$index:${if (final) 1 else 0}".toByteArray(Charsets.UTF_8)

    private fun readStreamFully(input: InputStream, target: ByteArray, partName: String) {
        var offset = 0
        while (offset < target.size) {
            val count = input.readAtMost(target, offset, target.size - offset)
            if (count < 0) {
                throw AppFailureException(AppFailure.NetworkOrSyncConflict("密文数据损坏或被截断 ($partName)"))
            }
            offset += count
        }
    }

    private fun InputStream.readAtMost(target: ByteArray, offset: Int, length: Int): Int {
        var count = 0
        while (count < length) {
            val read = read(target, offset + count, length - count)
            if (read < 0) break
            count += read
        }
        return if (count == 0 && length > 0) -1 else count
    }

    private fun InputStream.readBounded(target: ByteArray): Int = readAtMost(target, 0, target.size)

    private fun PushbackInputStream.peekNextChunkLength(partName: String): Int? {
        val bytes = ByteArray(4)
        val count = readAtMost(bytes, 0, 4)
        if (count < 0) return null
        if (count < 4) {
            throw AppFailureException(AppFailure.NetworkOrSyncConflict("密文流尾部存在截断或多余字节 ($partName)"))
        }
        unread(bytes, 0, 4)
        return ByteBuffer.wrap(bytes).int
    }

    fun encrypt(plaintext: ByteArray, keyBytes: ByteArray, shareId: String, partName: String): ByteArray {
        val iv = ByteArray(IV_BYTES).also { secureRandom.nextBytes(it) }
        val key: SecretKey = SecretKeySpec(keyBytes, "AES")
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        cipher.updateAAD("banread-share-v1:$shareId:$partName".toByteArray(Charsets.UTF_8))
        val cipherBytes = cipher.doFinal(plaintext)
        return iv + cipherBytes
    }

    fun decrypt(blob: ByteArray, keyBytes: ByteArray, shareId: String, partName: String): ByteArray {
        if (blob.size <= IV_BYTES + 16) {
            throw AppFailureException(AppFailure.NetworkOrSyncConflict("密文数据损坏或被截断 ($partName)"))
        }
        val iv = blob.copyOfRange(0, IV_BYTES)
        val cipherBytes = blob.copyOfRange(IV_BYTES, blob.size)
        val key: SecretKey = SecretKeySpec(keyBytes, "AES")
        val cipher = Cipher.getInstance(TRANSFORMATION)
        return try {
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
            cipher.updateAAD("banread-share-v1:$shareId:$partName".toByteArray(Charsets.UTF_8))
            cipher.doFinal(cipherBytes)
        } catch (ex: Exception) {
            throw AppFailureException(
                AppFailure.NetworkOrSyncConflict("AES-GCM 解密校验失败：密钥不匹配或密文被篡改 ($partName)"),
            )
        }
    }

    data class ParsedR2ShareLink(
        val fetchBaseUrl: String,
        val shareId: String,
        val keyBytes: ByteArray,
    )

    fun parseShareLink(rawLink: String): ParsedR2ShareLink {
        val clean = rawLink.trim()
        val hashIdx = clean.indexOf('#')
        if (hashIdx <= 0) {
            throw AppFailureException(AppFailure.NetworkOrSyncConflict("分享链接缺少 #k= 端到端解密密钥片段"))
        }
        val urlWithoutFragment = clean.substring(0, hashIdx).trimEnd('/')
        val fragment = clean.substring(hashIdx + 1)
        val keyParam = fragment.split('&')
            .firstOrNull { it.startsWith("k=") }
            ?.removePrefix("k=")
            ?.trim()
            .orEmpty()
        if (keyParam.isEmpty()) {
            throw AppFailureException(AppFailure.NetworkOrSyncConflict("分享链接缺少 #k=<key> 参数"))
        }
        val keyBytes = decodeKeyBase64Url(keyParam)
        val normalizedBase = SyncEndpointUrlPolicy.normalizeHttpBaseUrl(urlWithoutFragment)
        val shareId = normalizedBase.substringAfterLast('/').trim()
        if (shareId.isEmpty() || !shareId.matches(Regex("^[A-Za-z0-9_-]{4,64}$"))) {
            throw AppFailureException(AppFailure.NetworkOrSyncConflict("分享链接中的 shareId 无效"))
        }
        return ParsedR2ShareLink(
            fetchBaseUrl = normalizedBase,
            shareId = shareId,
            keyBytes = keyBytes,
        )
    }
}
