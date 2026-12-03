package app.banread.ai

import android.content.Context
import android.util.Base64
import app.banread.model.SecretVaultPort
import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.RegistryConfiguration
import com.google.crypto.tink.aead.AeadConfig
import com.google.crypto.tink.integration.android.AndroidKeysetManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

class InMemorySecretVaultAdapter : SecretVaultPort {
    private val secrets = ConcurrentHashMap<String, String>()

    override suspend fun putSecret(alias: String, plaintext: String) {
        secrets[alias] = plaintext
    }

    override suspend fun getSecret(alias: String): String? = secrets[alias]

    override suspend fun deleteSecret(alias: String) {
        secrets.remove(alias)
    }
}

/**
 * Google Tink (`AndroidKeysetManager`, AES-256-GCM) secret vault backed by
 * `android-keystore://banread_byok_master_key` and a private encrypted file store.
 */
class TinkKeystoreVaultAdapter(
    context: Context,
    private val storageDir: File = File((context.applicationContext ?: context).filesDir, "banread_byok_vault"),
    private val keysetName: String = "banread_tink_keyset",
    private val prefFileName: String = "banread_byok_prefs",
    private val masterKeyUri: String = DEFAULT_MASTER_KEY_URI,
) : SecretVaultPort {

    private val appContext: Context = context.applicationContext ?: context
    private val mutex = Mutex()
    private var customAeadFactory: (() -> Aead)? = null

    @Volatile
    private var cachedAead: Aead? = null

    private fun getOrCreateAead(): Aead {
        cachedAead?.let { return it }
        val custom = customAeadFactory
        val aead = if (custom != null) {
            custom()
        } else {
            AeadConfig.register()
            val keysetHandle = AndroidKeysetManager.Builder()
                .withSharedPref(appContext, keysetName, prefFileName)
                .withKeyTemplate(KeyTemplates.get("AES256_GCM"))
                .withMasterKeyUri(masterKeyUri)
                .build()
                .keysetHandle
            keysetHandle.getPrimitive(RegistryConfiguration.get(), Aead::class.java)
        }
        cachedAead = aead
        return aead
    }

    private fun resetCorruptedKeysetLocked() {
        cachedAead = null
        appContext.getSharedPreferences(prefFileName, Context.MODE_PRIVATE)
            .edit()
            .remove(keysetName)
            .commit()
        if (storageDir.isDirectory) {
            storageDir.listFiles()?.forEach { file ->
                if (file.isFile && (file.name.endsWith(".enc") || file.name.endsWith(".tmp"))) {
                    file.delete()
                }
            }
        }
    }

    override suspend fun putSecret(alias: String, plaintext: String) = withContext(Dispatchers.IO) {
        mutex.withLock {
            storageDir.mkdirs()
            val aead = try {
                getOrCreateAead()
            } catch (ex: Exception) {
                if (ex !is GeneralSecurityException && ex !is IOException) throw ex
                resetCorruptedKeysetLocked()
                storageDir.mkdirs()
                getOrCreateAead()
            }
            val ciphertext = aead.encrypt(
                plaintext.toByteArray(Charsets.UTF_8),
                alias.toByteArray(Charsets.UTF_8),
            )
            val encoded = Base64.encodeToString(ciphertext, Base64.NO_WRAP)
            val target = secretFile(alias)
            val tmp = File(storageDir, "${target.name}.tmp")
            tmp.writeText(encoded, Charsets.UTF_8)
            if (!tmp.renameTo(target)) {
                target.writeText(encoded, Charsets.UTF_8)
                tmp.delete()
            }
        }
        Unit
    }

    override suspend fun getSecret(alias: String): String? = withContext(Dispatchers.IO) {
        mutex.withLock {
            val target = secretFile(alias)
            if (!target.isFile) return@withLock null
            val encoded = target.readText(Charsets.UTF_8).trim()
            if (encoded.isEmpty()) return@withLock null
            val ciphertext = try {
                Base64.decode(encoded, Base64.NO_WRAP)
            } catch (_: IllegalArgumentException) {
                target.delete()
                return@withLock null
            }
            val aead = try {
                getOrCreateAead()
            } catch (ex: Exception) {
                if (ex !is GeneralSecurityException && ex !is IOException) throw ex
                resetCorruptedKeysetLocked()
                return@withLock null
            }
            try {
                val plaintext = aead.decrypt(ciphertext, alias.toByteArray(Charsets.UTF_8))
                String(plaintext, Charsets.UTF_8)
            } catch (_: GeneralSecurityException) {
                target.delete()
                null
            }
        }
    }

    override suspend fun deleteSecret(alias: String) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val target = secretFile(alias)
            if (target.exists()) {
                target.delete()
            }
        }
        Unit
    }

    private fun secretFile(alias: String): File {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(alias.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return File(storageDir, "$digest.enc")
    }

    companion object {
        const val DEFAULT_MASTER_KEY_URI = "android-keystore://banread_byok_master_key"

        internal fun createWithAeadFactoryForTest(
            context: Context,
            storageDir: File,
            keysetName: String = "banread_tink_keyset",
            prefFileName: String = "banread_byok_prefs",
            aeadFactory: () -> Aead,
        ): TinkKeystoreVaultAdapter = TinkKeystoreVaultAdapter(
            context = context,
            storageDir = storageDir,
            keysetName = keysetName,
            prefFileName = prefFileName,
        ).apply {
            customAeadFactory = aeadFactory
        }
    }
}
