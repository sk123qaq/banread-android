package app.banread.model.observability

import java.util.concurrent.atomic.AtomicReference

object BanReadLog {
    private object NoOpSink : DiagnosticLogSink {
        override fun write(
            level: LogLevel,
            tag: String,
            sanitizedMessage: String,
            sanitizedError: String?,
        ) = Unit
    }

    private val sinkRef = AtomicReference<DiagnosticLogSink>(NoOpSink)

    fun install(sink: DiagnosticLogSink) {
        sinkRef.set(sink)
    }

    fun reset() {
        sinkRef.set(NoOpSink)
    }

    fun d(
        tag: String,
        message: String,
        throwable: Throwable? = null,
        extraSecrets: Collection<String> = emptyList(),
    ) = emit(LogLevel.DEBUG, tag, message, throwable, extraSecrets)

    fun i(
        tag: String,
        message: String,
        throwable: Throwable? = null,
        extraSecrets: Collection<String> = emptyList(),
    ) = emit(LogLevel.INFO, tag, message, throwable, extraSecrets)

    fun w(
        tag: String,
        message: String,
        throwable: Throwable? = null,
        extraSecrets: Collection<String> = emptyList(),
    ) = emit(LogLevel.WARN, tag, message, throwable, extraSecrets)

    fun e(
        tag: String,
        message: String,
        throwable: Throwable? = null,
        extraSecrets: Collection<String> = emptyList(),
    ) = emit(LogLevel.ERROR, tag, message, throwable, extraSecrets)

    private fun emit(
        level: LogLevel,
        tag: String,
        message: String,
        throwable: Throwable?,
        extraSecrets: Collection<String>,
    ) {
        val cleanTag = LogSanitizer.sanitizeText(tag)
        val cleanMessage = LogSanitizer.sanitizeText(message, extraSecrets)
        val cleanError = throwable?.let { LogSanitizer.sanitizeThrowable(it, extraSecrets) }
        sinkRef.get().write(level, cleanTag, cleanMessage, cleanError)
    }
}
