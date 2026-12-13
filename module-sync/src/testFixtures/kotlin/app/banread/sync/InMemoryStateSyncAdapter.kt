package app.banread.sync

import app.banread.model.AppFailure
import app.banread.model.AppFailureException
import app.banread.model.StateSyncPort
import java.util.concurrent.ConcurrentHashMap

class InMemoryStateSyncAdapter : StateSyncPort {

    private val objects = ConcurrentHashMap<String, ByteArray>()

    override suspend fun putShard(relativePath: String, contentBytes: ByteArray) {
        val cleanPath = normalizeAndValidateShardPath(relativePath)
        if (contentBytes.size > MAX_SHARD_BYTES) {
            throw redLineError(
                "Shard payload exceeds 2 MiB hard limit (${contentBytes.size} bytes) for $cleanPath",
            )
        }
        objects[cleanPath] = contentBytes.copyOf()
    }

    override suspend fun listShards(prefix: String): List<String> {
        val cleanPrefix = normalizeAndValidatePrefix(prefix)
        val matchPrefix = cleanPrefix.trimEnd('/') + "/"
        return objects.keys.filter { it.startsWith(matchPrefix) }.sorted()
    }

    override suspend fun getShard(relativePath: String): ByteArray? {
        val cleanPath = normalizeAndValidateShardPath(relativePath)
        return objects[cleanPath]?.copyOf()
    }

    fun snapshotKeys(): Set<String> = objects.keys.toSet()

    private fun normalizeAndValidateShardPath(rawPath: String): String {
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

    private fun normalizeAndValidatePrefix(rawPrefix: String): String {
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

    private companion object {
        const val MAX_SHARD_BYTES: Int = 2 * 1024 * 1024
        val UID_REGEX = Regex("^[A-Za-z0-9_-]{1,128}$")
        val DEVICE_ID_REGEX = Regex("^[A-Za-z0-9_.-]{1,128}$")
        val FORBIDDEN_EXTENSIONS = setOf(
            ".bcbook", ".bcshare", ".bcnote", ".epub", ".pdf", ".mobi", ".azw3", ".kfx",
            ".zip", ".tar", ".gz", ".png", ".jpg", ".jpeg", ".webp", ".mp3", ".mp4",
        )
    }
}
