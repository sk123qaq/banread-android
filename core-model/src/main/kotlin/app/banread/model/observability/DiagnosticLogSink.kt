package app.banread.model.observability

interface DiagnosticLogSink {
    fun write(
        level: LogLevel,
        tag: String,
        sanitizedMessage: String,
        sanitizedError: String? = null,
    )
}
