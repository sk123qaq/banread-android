package app.banread.ai

import android.content.Context
import app.banread.ai.internal.DefaultAiRuntime
import app.banread.ai.internal.HttpStreamingSupport
import app.banread.model.AiRuntime
import app.banread.model.LlmProviderPort
import app.banread.model.ProviderKind
import app.banread.model.SecretVaultPort
import java.io.File
import okhttp3.OkHttpClient

object AiRuntimeFactory {

    fun defaultAdapters(baseHttpClient: OkHttpClient? = null): Map<ProviderKind, LlmProviderPort> {
        val client = HttpStreamingSupport.defaultClient(baseHttpClient)
        return mapOf(
            ProviderKind.OPENAI_COMPAT to OpenAiCompatAdapter(client = client),
            ProviderKind.GEMINI to GeminiAdapter(client = client),
            ProviderKind.ANTHROPIC to AnthropicAdapter(client = client),
            ProviderKind.OLLAMA to OllamaAdapter(client = client),
        )
    }

    fun create(
        context: Context,
        secretVault: SecretVaultPort = TinkKeystoreVaultAdapter(context),
        providerAdapters: Map<ProviderKind, LlmProviderPort> = emptyMap(),
        customProviderAdapters: Map<String, LlmProviderPort> = emptyMap(),
        baseHttpClient: OkHttpClient? = null,
    ): AiRuntime {
        val appContext = context.applicationContext ?: context
        return DefaultAiRuntime(
            secretVault = secretVault,
            configDir = File(appContext.filesDir, "banread_ai_runtime"),
            providerAdapters = providerAdapters.ifEmpty { defaultAdapters(baseHttpClient) },
            customProviderAdapters = customProviderAdapters,
        )
    }

    fun createInMemory(
        secretVault: SecretVaultPort = InMemorySecretVaultAdapter(),
        configDir: File? = null,
        providerAdapters: Map<ProviderKind, LlmProviderPort> = emptyMap(),
        customProviderAdapters: Map<String, LlmProviderPort> = emptyMap(),
        baseHttpClient: OkHttpClient? = null,
    ): AiRuntime = DefaultAiRuntime(
        secretVault = secretVault,
        configDir = configDir,
        providerAdapters = providerAdapters.ifEmpty { defaultAdapters(baseHttpClient) },
        customProviderAdapters = customProviderAdapters,
    )
}
