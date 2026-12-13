package app.banread.model.observability

object LogSanitizer {
    private const val REDACTED = "[REDACTED]"
    private const val MAX_LOG_LENGTH = 1024
    private const val MAX_CAUSE_DEPTH = 4
    private const val MIN_EXTRA_SECRET_LEN = 4

    private val aws4HeaderPattern = Regex(
        """(?i)(Authorization\s*:\s*AWS4-HMAC-SHA256\s+)[^;\r\n]+""",
    )
    private val authSchemeHeaderPattern = Regex(
        """(?i)(Authorization\s*:\s*(?:Bearer|Basic|Token)\s+)[^\s,;"]+""",
    )
    private val apiKeyHeaderPattern = Regex(
        """(?i)((?:x-api-key|x-goog-api-key|api-key|x-auth-token)\s*[:=]\s*)[^\s,;"]+""",
    )
    private val bareBearerPattern = Regex(
        """(?i)(Bearer\s+)[A-Za-z0-9._\-+=/]{6,}""",
    )
    private val skPattern = Regex("""\bsk-[A-Za-z0-9_-]{8,}""")
    private val aizaPattern = Regex("""\bAIza[A-Za-z0-9_-]{10,}""")
    private val urlAuthorityPattern = Regex(
        """([a-zA-Z][a-zA-Z0-9+.-]*://)([^\s/@:?#]+:[^\s/@?#]+)@""",
    )
    private val encodedUrlAuthorityPattern = Regex(
        """([a-zA-Z][a-zA-Z0-9+.-]*%3A%2F%2F)([^\s%&]+%3A[^\s%&]+)%40""",
        RegexOption.IGNORE_CASE,
    )
    private val sensitiveQueryParamPattern = Regex(
        """([?&])(token|key|api_key|apikey|code|secret|pin|sig|password|pass|auth|access_token|refresh_token|X-Amz-Credential|X-Amz-Signature|X-Amz-Security-Token)=([^&#\s]*)""",
        RegexOption.IGNORE_CASE,
    )
    private val encodedSensitiveQueryParamPattern = Regex(
        """(%3F|%26)(token|key|api_key|apikey|code|secret|pin|sig|password|pass|auth|access_token|refresh_token|X-Amz-Credential|X-Amz-Signature|X-Amz-Security-Token)%3D((?:(?!%26|%23)[^\s&])*)""",
        RegexOption.IGNORE_CASE,
    )
    private val fragmentKeyPattern = Regex(
        """(#)(k|key)=([^&\s]*)""",
        RegexOption.IGNORE_CASE,
    )
    private val contextualPinPattern = Regex(
        """(?i)\b(pin|passcode)(\s*[:=]\s*)([^\s,;'"&]+)""",
    )
    private val contextualNumericCodePattern = Regex(
        """(?i)\b(code)(\s*[:=]\s*)(\d{3,12})\b""",
    )

    fun sanitizeText(raw: String, extraSecrets: Collection<String> = emptyList()): String {
        val redacted = redactAll(raw, extraSecrets)
        val normalized = redacted
            .replace('\r', ' ')
            .replace('\n', ' ')
            .trim()
        return if (normalized.length > MAX_LOG_LENGTH) {
            normalized.take(MAX_LOG_LENGTH - 3) + "..."
        } else {
            normalized
        }
    }

    fun sanitizeMultiline(raw: String, extraSecrets: Collection<String> = emptyList()): String {
        if (raw.isEmpty()) return ""
        return raw.lineSequence()
            .joinToString("\n") { line -> redactAll(line, extraSecrets) }
    }

    fun sanitizeUrl(rawUrl: String): String = sanitizeText(rawUrl)

    fun sanitizeThrowable(throwable: Throwable, extraSecrets: Collection<String> = emptyList()): String {
        val parts = mutableListOf<String>()
        var current: Throwable? = throwable
        var depth = 0
        while (current != null && depth < MAX_CAUSE_DEPTH) {
            val name = current::class.simpleName ?: "Throwable"
            val msg = current.message?.takeIf { it.isNotBlank() }?.let {
                ": ${sanitizeText(it, extraSecrets)}"
            }.orEmpty()
            parts += "$name$msg"
            current = current.cause?.takeIf { it !== current }
            depth++
        }
        return sanitizeText(parts.joinToString(" <- "), extraSecrets)
    }

    private fun redactAll(input: String, extraSecrets: Collection<String>): String {
        if (input.isEmpty()) return ""
        var out = input
        val secrets = extraSecrets
            .asSequence()
            .map { it.trim() }
            .filter { it.length >= MIN_EXTRA_SECRET_LEN }
            .distinct()
            .sortedByDescending { it.length }
            .toList()
        for (secret in secrets) {
            out = out.replace(secret, REDACTED)
        }
        out = aws4HeaderPattern.replace(out) { "${it.groupValues[1]}$REDACTED" }
        out = authSchemeHeaderPattern.replace(out) { "${it.groupValues[1]}$REDACTED" }
        out = apiKeyHeaderPattern.replace(out) { "${it.groupValues[1]}$REDACTED" }
        out = bareBearerPattern.replace(out) { "${it.groupValues[1]}$REDACTED" }
        out = skPattern.replace(out, REDACTED)
        out = aizaPattern.replace(out, REDACTED)
        out = urlAuthorityPattern.replace(out) { "${it.groupValues[1]}$REDACTED@" }
        out = encodedUrlAuthorityPattern.replace(out) { "${it.groupValues[1]}$REDACTED%40" }
        out = sensitiveQueryParamPattern.replace(out) { "${it.groupValues[1]}${it.groupValues[2]}=$REDACTED" }
        out = encodedSensitiveQueryParamPattern.replace(out) { "${it.groupValues[1]}${it.groupValues[2]}%3D$REDACTED" }
        out = fragmentKeyPattern.replace(out) { "${it.groupValues[1]}${it.groupValues[2]}=$REDACTED" }
        out = contextualPinPattern.replace(out) { "${it.groupValues[1]}${it.groupValues[2]}$REDACTED" }
        out = contextualNumericCodePattern.replace(out) { "${it.groupValues[1]}${it.groupValues[2]}$REDACTED" }
        return out
    }
}
