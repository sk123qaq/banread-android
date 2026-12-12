package app.banread.sync.internal

import app.banread.model.DeviceId
import app.banread.sync.CloudSyncBackend
import app.banread.sync.R2RelayConfig
import app.banread.sync.S3R2Config
import app.banread.sync.WebDavConfig
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write

@Serializable
internal data class PersistedSyncConfig(
    val deviceId: String = "",
    val deviceName: String? = null,
    val desktopBaseUrl: String? = null,
    val desktopPairedAtMs: Long? = null,
    val cloudBackend: CloudSyncBackend = CloudSyncBackend.NONE,
    val webDavConfig: WebDavConfig? = null,
    val s3R2Config: S3R2Config? = null,
    val r2RelayBaseUrl: String? = null,
    val lastSyncSummary: String? = null,
)

internal class SyncConfigStore(
    private val configFile: File,
    private val initialDeviceId: DeviceId? = null,
) {
    private val rwLock = ReentrantReadWriteLock()
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    @Volatile
    private var cached: PersistedSyncConfig? = null

    private fun ensureLoaded(initialDeviceId: DeviceId?): PersistedSyncConfig = synchronized(this) {
        cached ?: loadOrInit(initialDeviceId).also { cached = it }
    }

    private fun loadOrInit(initialDeviceId: DeviceId?): PersistedSyncConfig {
        val loaded = if (configFile.isFile) {
            runCatching {
                json.decodeFromString(PersistedSyncConfig.serializer(), configFile.readText(Charsets.UTF_8))
            }.getOrNull()
        } else {
            null
        }
        val effectiveDevId = initialDeviceId?.raw
            ?: loaded?.deviceId?.takeIf { it.isNotBlank() }
            ?: "android-${UUID.randomUUID().toString().replace("-", "").take(10)}"
        val config = (loaded ?: PersistedSyncConfig()).copy(deviceId = effectiveDevId)
        if (loaded == null || loaded.deviceId != effectiveDevId) {
            writeAtomic(config)
        }
        return config
    }

    fun read(): PersistedSyncConfig = rwLock.read { ensureLoaded(initialDeviceId) }

    fun update(transform: (PersistedSyncConfig) -> PersistedSyncConfig): PersistedSyncConfig =
        rwLock.write {
            val current = ensureLoaded(initialDeviceId)
            val next = transform(current)
            cached = next
            writeAtomic(next)
            next
        }

    fun currentDeviceId(): DeviceId = DeviceId(read().deviceId)

    fun r2RelayConfigOrNull(hasUploadToken: Boolean): R2RelayConfig? {
        val url = read().r2RelayBaseUrl?.takeIf { it.isNotBlank() } ?: return null
        return R2RelayConfig(relayBaseUrl = url, hasUploadToken = hasUploadToken)
    }

    private fun writeAtomic(cfg: PersistedSyncConfig) {
        configFile.parentFile?.mkdirs()
        val tmp = File(configFile.parentFile, "${configFile.name}.tmp.${UUID.randomUUID().toString().take(8)}")
        tmp.writeText(json.encodeToString(PersistedSyncConfig.serializer(), cfg), Charsets.UTF_8)
        runCatching {
            Files.move(
                tmp.toPath(),
                configFile.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        }.getOrElse {
            tmp.copyTo(configFile, overwrite = true)
            tmp.delete()
        }
    }

    companion object {
        const val ALIAS_DESKTOP_TOKEN = "sync:desktop:bearer_token"
        const val ALIAS_WEBDAV_SECRET = "sync:cloud:webdav_secret"
        const val ALIAS_S3R2_SECRET = "sync:cloud:s3r2_secret_key"
        const val ALIAS_R2_RELAY_TOKEN = "sync:share:r2_relay_token"

        private val instances = ConcurrentHashMap<String, SyncConfigStore>()

        fun shared(configFile: File, initialDeviceId: DeviceId? = null): SyncConfigStore {
            val key = runCatching { configFile.canonicalFile.path }.getOrElse { configFile.absolutePath }
            return instances.compute(key) { _, existing ->
                if (existing != null && (existing.cached == null || configFile.isFile)) {
                    existing
                } else {
                    SyncConfigStore(configFile, initialDeviceId)
                }
            }!!
        }
    }
}
