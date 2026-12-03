package app.banread.sync.internal

import app.banread.model.AppFailure
import app.banread.model.AppFailureException
import app.banread.model.EndpointUrlPolicy
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.ResponseBody
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.URI

/**
 * Hard Red Line Guard for WebDAV / S3-R2 light-state sync:
 * - Allows ONLY `progress/<uid>/<device_id>.json` and `notes/<uid>/<device_id>.jsonl`.
 * - Rejects `.bcbook`, EPUB, PDF, media, companion caches, path traversal, and payloads > 2 MiB.
 */
internal object ShardRedLineGuard {
    const val MAX_SHARD_BYTES: Int = 2 * 1024 * 1024

    fun readBoundedBytes(body: ResponseBody?, maxBytes: Int, label: String): ByteArray {
        if (body == null) return ByteArray(0)
        if (body.contentLength() > maxBytes.toLong()) {
            runCatching { body.close() }
            throw redLineError("$label exceeds $maxBytes bytes")
        }
        return body.byteStream().use { readBoundedBytes(it, maxBytes, label) }
    }

    fun readBoundedBytes(input: InputStream, maxBytes: Int, label: String): ByteArray {
        val out = ByteArrayOutputStream(minOf(maxBytes, 16 * 1024).coerceAtLeast(64))
        val buf = ByteArray(8 * 1024)
        var total = 0
        while (true) {
            val read = input.read(buf)
            if (read < 0) break
            if (read == 0) continue
            total += read
            if (total > maxBytes) {
                throw redLineError("$label exceeds $maxBytes bytes")
            }
            out.write(buf, 0, read)
        }
        return out.toByteArray()
    }

    fun copyStreamBounded(input: InputStream, output: OutputStream, maxBytes: Long, label: String): Long {
        val buf = ByteArray(16 * 1024)
        var total = 0L
        while (true) {
            val read = input.read(buf)
            if (read < 0) break
            if (read == 0) continue
            total += read
            if (total > maxBytes) {
                throw redLineError("$label exceeds $maxBytes bytes")
            }
            output.write(buf, 0, read)
        }
        return total
    }

    private val UID_REGEX = Regex("^[A-Za-z0-9_-]{1,128}$")
    private val DEVICE_ID_REGEX = Regex("^[A-Za-z0-9_.-]{1,128}$")
    private val FORBIDDEN_EXTENSIONS = setOf(
        ".bcbook", ".bcshare", ".bcnote", ".epub", ".pdf", ".mobi", ".azw3", ".kfx",
        ".zip", ".tar", ".gz", ".png", ".jpg", ".jpeg", ".webp", ".mp3", ".mp4",
    )

    fun normalizeAndValidateShardPath(rawPath: String): String {
        val normalized = normalizeBase(rawPath)
        val segments = normalized.split('/')
        if (segments.size != 3) {
            throw redLineError("Shard path must have exactly 3 segments (<progress|notes>/<uid>/<device_id>.<ext>): $rawPath")
        }
        val (root, uid, fileName) = segments
        if (root != "progress" && root != "notes") {
            throw redLineError("Shard path outside allowlisted prefixes (progress/, notes/): $rawPath")
        }
        if (!UID_REGEX.matches(uid)) {
            throw redLineError("Invalid uid segment in shard path: $uid")
        }
        val expectedExt = if (root == "progress") ".json" else ".jsonl"
        if (!fileName.endsWith(expectedExt)) {
            throw redLineError("Invalid shard file extension for $root/: $fileName (expected $expectedExt)")
        }
        val deviceId = fileName.removeSuffix(expectedExt)
        if (!DEVICE_ID_REGEX.matches(deviceId) || deviceId == "." || deviceId == "..") {
            throw redLineError("Invalid device_id in shard path: $deviceId")
        }
        return normalized
    }

    fun normalizeAndValidatePrefix(rawPrefix: String): String {
        val clean = normalizeBase(rawPrefix, allowTrailingSlash = true)
        val trimmed = clean.trimEnd('/')
        val segments = trimmed.split('/').filter { it.isNotEmpty() }
        if (segments.isEmpty()) {
            throw redLineError("Shard list prefix must start with progress/ or notes/")
        }
        val root = segments[0]
        if (root != "progress" && root != "notes") {
            throw redLineError("Shard list prefix outside allowlisted prefixes (progress/, notes/): $rawPrefix")
        }
        if (segments.size >= 2 && !UID_REGEX.matches(segments[1])) {
            throw redLineError("Invalid uid in shard list prefix: ${segments[1]}")
        }
        if (segments.size > 2) {
            throw redLineError("Shard list prefix too deep: $rawPrefix")
        }
        return if (clean.endsWith("/")) "$trimmed/" else trimmed
    }

    fun validatePayloadSize(relativePath: String, contentBytes: ByteArray) {
        if (contentBytes.size > MAX_SHARD_BYTES) {
            throw redLineError(
                "Shard payload exceeds 2 MiB hard limit (${contentBytes.size} bytes) for $relativePath",
            )
        }
    }

    private fun normalizeBase(raw: String, allowTrailingSlash: Boolean = false): String {
        if (raw.contains('\u0000') || raw.contains('\\')) {
            throw redLineError("Illegal characters in shard path: $raw")
        }
        val stripped = raw.trim().trimStart('/')
        val clean = if (allowTrailingSlash) stripped else stripped.trimEnd('/')
        if (clean.isEmpty()) {
            throw redLineError("Shard path must not be empty")
        }
        val lower = clean.lowercase()
        if (FORBIDDEN_EXTENSIONS.any { lower.endsWith(it) }) {
            throw redLineError("Forbidden binary/archive/media extension in light-state sync: $raw")
        }
        val parts = clean.trimEnd('/').split('/')
        if (parts.any { it.isEmpty() || it == "." || it == ".." }) {
            throw redLineError("Path traversal or empty segment rejected: $raw")
        }
        return clean
    }

    private fun redLineError(reason: String): AppFailureException =
        AppFailureException(AppFailure.NetworkOrSyncConflict("Red-line guard: $reason"))
}

internal object SyncEndpointUrlPolicy {
    fun normalizeHttpBaseUrl(rawUrl: String, requireHttpsForPublicHosts: Boolean = true): String {
        val clean = rawUrl.trim().trimEnd('/')
        clean.toHttpUrlOrNull()
            ?: throw AppFailureException(
                AppFailure.NetworkOrSyncConflict("URL must use http:// or https:// with host: $rawUrl"),
            )
        return EndpointUrlPolicy.normalizeHttpBaseUrl(rawUrl, requireHttpsForPublicHosts)
    }

    @Throws(IOException::class)
    fun checkTransportAllowed(httpUrl: HttpUrl) {
        EndpointUrlPolicy.checkTransportAllowed(httpUrl.scheme, httpUrl.host)
    }

    @Throws(IOException::class)
    fun checkTransportAllowed(uri: URI) {
        EndpointUrlPolicy.checkTransportAllowed(uri)
    }

    fun isTailscaleCgnatIpv4(host: String): Boolean = EndpointUrlPolicy.isTailscaleCgnatIpv4(host)

    fun isPrivateOrLoopbackHost(host: String): Boolean = EndpointUrlPolicy.isPrivateOrLoopbackHost(host)
}
