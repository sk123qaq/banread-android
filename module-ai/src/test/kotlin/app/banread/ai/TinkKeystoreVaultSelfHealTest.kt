package app.banread.ai

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.banread.model.MaskedSecret
import app.banread.model.ProviderCapabilities
import app.banread.model.ProviderConfig
import app.banread.model.ProviderKind
import app.banread.model.observability.BanReadLog
import app.banread.model.observability.DiagnosticLogSink
import app.banread.model.observability.LogLevel
import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.RegistryConfiguration
import com.google.crypto.tink.aead.AeadConfig
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.security.GeneralSecurityException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TinkKeystoreVaultSelfHealTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Context

    @Before
    fun setUp() {
        AeadConfig.register()
        context = ApplicationProvider.getApplicationContext()
    }

    @org.junit.After
    fun tearDown() {
        BanReadLog.reset()
    }

    private fun newAead(): Aead =
        KeysetHandle.generateNew(KeyTemplates.get("AES256_GCM"))
            .getPrimitive(RegistryConfiguration.get(), Aead::class.java)

    @Test
    fun `corrupted keyset on backup restore self-heals without crashing listProviderProfiles`() = runTest {
        val vaultDir = tempFolder.newFolder("vault_restore")
        val aiMetaDir = tempFolder.newFolder("ai_meta")
        val prefFileName = "banread_byok_prefs_test_${System.nanoTime()}"
        val keysetName = "banread_tink_keyset"

        val originalAead = newAead()
        val initialVault = TinkKeystoreVaultAdapter.createWithAeadFactoryForTest(
            context = context,
            storageDir = vaultDir,
            keysetName = keysetName,
            prefFileName = prefFileName,
        ) { originalAead }
        val runtime1 = AiRuntimeTestFactory.createInMemory(configDir = aiMetaDir, secretVault = initialVault)
        runtime1.saveProviderConfig(
            ProviderConfig(
                id = "openai-main",
                displayName = "OpenAI",
                kind = ProviderKind.OPENAI_COMPAT,
                endpoint = "https://api.openai.com/v1",
                modelId = "gpt-4o",
                capabilities = ProviderCapabilities(
                    supportsJsonSchema = true,
                    supportsVision = true,
                    contextWindow = 128_000,
                ),
            ),
            rawApiKey = "sk-old-secret-1234",
        )
        assertTrue(vaultDir.listFiles()?.any { it.name.endsWith(".enc") } == true)

        val prefs = context.getSharedPreferences(prefFileName, Context.MODE_PRIVATE)
        prefs.edit().putString(keysetName, "corrupted-restored-keyset-blob").commit()

        val healedAead = newAead()
        val restoredVault = TinkKeystoreVaultAdapter.createWithAeadFactoryForTest(
            context = context,
            storageDir = vaultDir,
            keysetName = keysetName,
            prefFileName = prefFileName,
        ) {
            if (prefs.contains(keysetName)) {
                throw GeneralSecurityException("android-keystore master key missing after backup restore")
            }
            healedAead
        }
        val runtime2 = AiRuntimeTestFactory.createInMemory(configDir = aiMetaDir, secretVault = restoredVault)

        val profiles = runtime2.listProviderProfiles()
        assertEquals(1, profiles.size)
        assertFalse(profiles.single().hasApiKey)
        assertEquals(MaskedSecret.notConfigured(), profiles.single().maskedApiKey)
        assertFalse("Corrupt keyset pref must be cleared", prefs.contains(keysetName))
        assertTrue("Stale undecryptable .enc files must be cleared", vaultDir.listFiles()?.none { it.name.endsWith(".enc") } == true)

        runtime2.saveProviderConfig(
            ProviderConfig(
                id = "openai-main",
                displayName = "OpenAI",
                kind = ProviderKind.OPENAI_COMPAT,
                endpoint = "https://api.openai.com/v1",
                modelId = "gpt-4o",
                capabilities = ProviderCapabilities(
                    supportsJsonSchema = true,
                    supportsVision = true,
                    contextWindow = 128_000,
                ),
            ),
            rawApiKey = "sk-reentered-5678",
        )
        val updated = runtime2.getProviderSummary("openai-main")!!
        assertTrue(updated.hasApiKey)
    }

    @Test
    fun `mismatched key triggering AEADBadTagException drops unreadable secret and accepts new write`() = runTest {
        val vaultDir = tempFolder.newFolder("vault_bad_tag")
        val aead1 = newAead()
        val aead2 = newAead()
        val alias = "provider_api_key_test"

        val writerVault = TinkKeystoreVaultAdapter.createWithAeadFactoryForTest(
            context = context,
            storageDir = vaultDir,
            keysetName = "k1",
            prefFileName = "p1",
        ) { aead1 }
        writerVault.putSecret(alias, "sk-before-restore")

        val mismatchedVault = TinkKeystoreVaultAdapter.createWithAeadFactoryForTest(
            context = context,
            storageDir = vaultDir,
            keysetName = "k2",
            prefFileName = "p2",
        ) { aead2 }

        assertNull("AEADBadTagException should be caught cleanly and return null", mismatchedVault.getSecret(alias))
        assertEquals(0, vaultDir.listFiles()?.count { it.name.endsWith(".enc") } ?: 0)

        mismatchedVault.putSecret(alias, "sk-fresh-key")
        assertEquals("sk-fresh-key", mismatchedVault.getSecret(alias))
    }

    @Test
    fun `corrupt keyset and bad ciphertext log sanitized SecretVault warnings via BanReadLog`() = runTest {
        val events = mutableListOf<Triple<LogLevel, String, String?>>()
        BanReadLog.install(
            object : DiagnosticLogSink {
                override fun write(
                    level: LogLevel,
                    tag: String,
                    sanitizedMessage: String,
                    sanitizedError: String?,
                ) {
                    events += Triple(level, "$tag:$sanitizedMessage", sanitizedError)
                }
            },
        )
        val vaultDir = tempFolder.newFolder("vault_log_check")
        val aead1 = newAead()
        val aead2 = newAead()
        val alias = "provider_api_key_log"

        val writerVault = TinkKeystoreVaultAdapter.createWithAeadFactoryForTest(
            context = context,
            storageDir = vaultDir,
            keysetName = "k_log_1",
            prefFileName = "p_log_1",
        ) { aead1 }
        writerVault.putSecret(alias, "sk-vault-secret-should-never-log")

        val badVault = TinkKeystoreVaultAdapter.createWithAeadFactoryForTest(
            context = context,
            storageDir = vaultDir,
            keysetName = "k_log_2",
            prefFileName = "p_log_2",
        ) { aead2 }
        assertNull(badVault.getSecret(alias))

        assertTrue(events.any { it.first == LogLevel.WARN && it.second.contains("SecretVault:") })
        assertTrue(events.none { it.second.contains("sk-vault-secret-should-never-log") || (it.third?.contains("sk-vault-secret-should-never-log") == true) })
    }
}
