package app.banread.ai

import app.banread.model.AiRuntime
import app.banread.model.LlmProviderPort
import app.banread.model.ProviderKind
import app.banread.model.SecretVaultPort
import java.io.File
import okhttp3.OkHttpClient

object AiRuntimeTestFactory {

    fun createInMemory(
        secretVault: SecretVaultPort = InMemorySecretVaultAdapter(),
        configDir: File? = null,
        providerAdapters: Map<ProviderKind, LlmProviderPort> = emptyMap(),
        customProviderAdapters: Map<String, LlmProviderPort> = emptyMap(),
        baseHttpClient: OkHttpClient? = null,
    ): AiRuntime = AiRuntimeFactory.create(
        secretVault = secretVault,
        configDir = configDir,
        providerAdapters = providerAdapters,
        customProviderAdapters = customProviderAdapters,
        baseHttpClient = baseHttpClient,
    )
}
