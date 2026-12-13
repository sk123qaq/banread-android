package app.banread.app.diagnostics

import android.util.Log
import app.banread.model.observability.DiagnosticLogSink
import app.banread.model.observability.LogLevel
import app.banread.model.observability.LogSanitizer
import java.io.File
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

class FileDiagnosticLogSink(
    private val diagnosticsRoot: File,
    private val isDebugBuild: Boolean,
    private val maxFileBytes: Long = DEFAULT_MAX_FILE_BYTES,
    private val maxExports: Int = DEFAULT_MAX_EXPORTS,
    private val clock: () -> Instant = { Instant.now() },
    private val platformLogger: (LogLevel, String, String, String?) -> Unit = ::defaultAndroidLog,
) : DiagnosticLogSink {

    private val lock = Any()
    private val activeFile = File(diagnosticsRoot, ACTIVE_FILE_NAME)
    private val backupFile = File(diagnosticsRoot, BACKUP_FILE_NAME)
    private val exportsDir = File(diagnosticsRoot, EXPORTS_DIR_NAME)

    override fun write(
        level: LogLevel,
        tag: String,
        sanitizedMessage: String,
        sanitizedError: String?,
    ) {
        val shouldEmitLogcat = isDebugBuild || level == LogLevel.WARN || level == LogLevel.ERROR
        if (shouldEmitLogcat) {
            runCatching { platformLogger(level, tag, sanitizedMessage, sanitizedError) }
        }
        if (level == LogLevel.DEBUG) return

        val line = buildString {
            append(clock().toString())
            append(" [").append(level.name).append("] ")
            append('[').append(tag).append("] ")
            append(sanitizedMessage)
            if (!sanitizedError.isNullOrBlank()) {
                append(" | ").append(sanitizedError)
            }
            append('\n')
        }
        val rawBytes = line.toByteArray(Charsets.UTF_8)
        val lineBytes = if (rawBytes.size > maxFileBytes) {
            val truncated = line.take((maxFileBytes / 2).toInt().coerceAtLeast(64)) + "\n"
            truncated.toByteArray(Charsets.UTF_8)
        } else {
            rawBytes
        }

        synchronized(lock) {
            try {
                diagnosticsRoot.mkdirs()
                if (activeFile.exists() && activeFile.length() + lineBytes.size > maxFileBytes) {
                    rotateLocked()
                }
                activeFile.appendBytes(lineBytes)
            } catch (_: Throwable) {
            }
        }
    }

    fun exportDiagnosticBundle(
        appVersion: String,
        buildType: String,
        apiLevel: Int,
        deviceModel: String,
    ): File {
        synchronized(lock) {
            val now = clock()
            val header = buildString {
                appendLine("BanRead Diagnostic Log Bundle")
                appendLine("AppVersion: $appVersion")
                appendLine("BuildType: $buildType")
                appendLine("AndroidApi: $apiLevel")
                appendLine("DeviceModel: $deviceModel")
                appendLine("ExportedAtUtc: $now")
                appendLine("---")
            }
            val bodyBuilder = StringBuilder(header)
            if (backupFile.isFile) {
                bodyBuilder.append(backupFile.readText(Charsets.UTF_8))
                if (!bodyBuilder.endsWith('\n')) bodyBuilder.append('\n')
            }
            if (activeFile.isFile) {
                bodyBuilder.append(activeFile.readText(Charsets.UTF_8))
            }
            if (!backupFile.isFile && !activeFile.isFile) {
                bodyBuilder.appendLine("(no diagnostic log entries recorded)")
            }

            val sanitizedBundle = LogSanitizer.sanitizeMultiline(bodyBuilder.toString())
            exportsDir.mkdirs()
            val timestamp = EXPORT_TIME_FORMATTER.format(now)
            var exportFile = File(exportsDir, "banread-diagnostics-$timestamp.txt")
            var suffix = 1
            while (exportFile.exists()) {
                exportFile = File(exportsDir, "banread-diagnostics-$timestamp-$suffix.txt")
                suffix++
            }
            exportFile.writeText(sanitizedBundle, Charsets.UTF_8)
            pruneOldExportsLocked(keep = maxExports)
            return exportFile
        }
    }

    fun clearLogs() {
        synchronized(lock) {
            try {
                activeFile.delete()
                backupFile.delete()
                exportsDir.listFiles()?.forEach { it.deleteRecursively() }
            } catch (_: Throwable) {
            }
        }
    }

    fun currentLogBytes(): Long = synchronized(lock) {
        var total = 0L
        if (activeFile.isFile) total += activeFile.length()
        if (backupFile.isFile) total += backupFile.length()
        exportsDir.listFiles()?.forEach { file ->
            if (file.isFile) total += file.length()
        }
        total
    }

    private fun rotateLocked() {
        if (!activeFile.exists()) return
        if (backupFile.exists()) {
            backupFile.delete()
        }
        if (!activeFile.renameTo(backupFile)) {
            activeFile.copyTo(backupFile, overwrite = true)
            activeFile.writeText("", Charsets.UTF_8)
        }
    }

    private fun pruneOldExportsLocked(keep: Int) {
        val files = exportsDir.listFiles { file -> file.isFile }?.sortedByDescending { it.name } ?: return
        if (files.size <= keep) return
        files.drop(keep).forEach { it.delete() }
    }

    companion object {
        const val ACTIVE_FILE_NAME = "banread-diagnostics.log"
        const val BACKUP_FILE_NAME = "banread-diagnostics.log.1"
        const val EXPORTS_DIR_NAME = "exports"
        const val DEFAULT_MAX_FILE_BYTES = 256L * 1024L
        const val DEFAULT_MAX_EXPORTS = 3

        private val EXPORT_TIME_FORMATTER = DateTimeFormatter
            .ofPattern("yyyyMMdd-HHmmss-SSS")
            .withZone(ZoneOffset.UTC)

        private fun defaultAndroidLog(
            level: LogLevel,
            tag: String,
            sanitizedMessage: String,
            sanitizedError: String?,
        ) {
            val full = if (sanitizedError.isNullOrBlank()) {
                sanitizedMessage
            } else {
                "$sanitizedMessage | $sanitizedError"
            }
            when (level) {
                LogLevel.DEBUG -> Log.d(tag, full)
                LogLevel.INFO -> Log.i(tag, full)
                LogLevel.WARN -> Log.w(tag, full)
                LogLevel.ERROR -> Log.e(tag, full)
            }
        }
    }
}
