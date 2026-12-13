package app.banread.model

import java.util.Locale

/** Shared byte-size formatting helpers for storage, transfer, and sync UIs. */
object ByteSizeFormatter {

    fun formatCompact(bytes: Long): String = when {
        bytes <= 0L -> "0 B"
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024L -> "${maxOf(1L, bytes / 1024L)} KB"
        bytes < 1024L * 1024L * 1024L ->
            String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0))
        else -> String.format(Locale.ROOT, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
    }

    fun formatNullableOneDecimal(bytes: Long?): String? {
        if (bytes == null || bytes <= 0L) return null
        return when {
            bytes < 1024L -> "$bytes B"
            bytes < 1024L * 1024L -> "${oneDecimal(bytes / 1024.0)} KB"
            bytes < 1024L * 1024L * 1024L -> "${oneDecimal(bytes / (1024.0 * 1024.0))} MB"
            else -> "${oneDecimal(bytes / (1024.0 * 1024.0 * 1024.0))} GB"
        }
    }

    private fun oneDecimal(value: Double): String {
        val text = String.format(Locale.ROOT, "%.1f", value)
        return if (text.endsWith(".0")) text.dropLast(2) else text
    }
}
