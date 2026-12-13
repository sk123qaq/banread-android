package app.banread.ai

import app.banread.model.SecretVaultPort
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
