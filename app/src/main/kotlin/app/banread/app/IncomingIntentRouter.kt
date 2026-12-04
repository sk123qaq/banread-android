package app.banread.app

/**
 * Pure classifier for intents that arrive from outside the app (system VIEW / SEND / SEND_MULTIPLE).
 *
 * The router never touches Android framework types so it can be unit-tested on the JVM; the activity
 * builds an [IncomingIntentSnapshot] and forwards the result to the Compose navigation tree.
 */
sealed interface IncomingAppIntent {
    data class PairDesktop(val payload: String) : IncomingAppIntent

    data class ReceiveShare(val payload: String) : IncomingAppIntent

    /** Each item is `uri to displayName`; the display name is null when the provider hides it. */
    data class ImportBooks(val items: List<Pair<String, String?>>) : IncomingAppIntent
}

data class IncomingIntentSnapshot(
    val action: String? = null,
    val dataUri: String? = null,
    val mimeType: String? = null,
    val displayName: String? = null,
    val extraText: String? = null,
    val streamItems: List<Pair<String, String?>> = emptyList(),
) {
    fun singlePayload(): String? = listOfNotNull(dataUri, extraText)
        .map { it.trim() }
        .firstOrNull { it.isNotEmpty() }
}

object IncomingIntentRouter {
    const val ACTION_VIEW = "android.intent.action.VIEW"
    const val ACTION_SEND = "android.intent.action.SEND"
    const val ACTION_SEND_MULTIPLE = "android.intent.action.SEND_MULTIPLE"

    private val BOOK_EXTENSIONS = setOf(
        "epub", "pdf", "mobi", "azw3", "bcbook", "txt", "md", "markdown",
    )
    private val SHARE_EXTENSIONS = setOf("bcnote", "bcshare")
    private val BOOK_MIME_TYPES = setOf(
        "application/epub+zip",
        "application/pdf",
        "application/x-mobipocket-ebook",
        "application/vnd.amazon.ebook",
        "text/plain",
        "text/markdown",
        "text/x-markdown",
    )
    private val NON_BOOK_EXTENSIONS = setOf(
        "png", "jpg", "jpeg", "gif", "webp", "bmp", "svg", "json", "xml", "html", "htm", "csv", "apk",
    )
    private val SHARE_TEXT_SCHEMES = listOf("banread://", "bc-share://", "http://", "https://")

    fun route(snapshot: IncomingIntentSnapshot): IncomingAppIntent? {
        val payload = snapshot.singlePayload()
        val text = snapshot.extraText?.trim().orEmpty()
        val dataUri = snapshot.dataUri?.trim().orEmpty()

        if (payload != null && payload.startsWith("bc-pair://", ignoreCase = true)) {
            return IncomingAppIntent.PairDesktop(payload)
        }
        if (dataUri.startsWith("bc-share://", ignoreCase = true) ||
            dataUri.startsWith("banread://", ignoreCase = true)
        ) {
            return IncomingAppIntent.ReceiveShare(dataUri)
        }

        val files = LinkedHashMap<String, String?>()
        for ((uri, name) in snapshot.streamItems) {
            if (uri.isNotBlank()) files[uri.trim()] = name
        }
        if (files.isEmpty() && snapshot.action == ACTION_VIEW && dataUri.isNotBlank()) {
            files[dataUri] = snapshot.displayName
        }

        val shareFile = files.entries.firstOrNull { (uri, name) ->
            extensionOf(uri) in SHARE_EXTENSIONS || extensionOf(name) in SHARE_EXTENSIONS
        }
        if (shareFile != null) {
            return IncomingAppIntent.ReceiveShare(shareFile.key)
        }
        if (files.isEmpty() && text.isNotEmpty() && isShareText(text)) {
            return IncomingAppIntent.ReceiveShare(text)
        }

        val mimeType = snapshot.mimeType?.substringBefore(';')?.trim()?.lowercase()
        if (files.isNotEmpty()) {
            val bookItems = files.filter { (uri, name) ->
                val extension = extensionOf(name) ?: extensionOf(uri)
                extension in BOOK_EXTENSIONS ||
                    (extension == null && isBookMime(mimeType) && !isNonBookExtension(extensionOf(name) ?: extensionOf(uri)))
            }
            if (bookItems.isNotEmpty()) {
                return IncomingAppIntent.ImportBooks(bookItems.map { it.key to it.value })
            }
            val fileBackedFallback = snapshot.action == ACTION_SEND || snapshot.action == ACTION_SEND_MULTIPLE
            if (fileBackedFallback && isGenericFileMime(mimeType)) {
                val importable = files.filter { (uri, name) ->
                    val extension = extensionOf(name) ?: extensionOf(uri)
                    extension == null || (extension != null && extension !in NON_BOOK_EXTENSIONS)
                }
                if (importable.isNotEmpty()) {
                    return IncomingAppIntent.ImportBooks(importable.map { it.key to it.value })
                }
            }
            return null
        }

        if (snapshot.action == ACTION_VIEW && dataUri.isNotBlank() && isBookMime(mimeType)) {
            return IncomingAppIntent.ImportBooks(listOf(dataUri to snapshot.displayName))
        }
        if (text.isNotEmpty() && isShareText(text)) {
            return IncomingAppIntent.ReceiveShare(text)
        }
        return null
    }

    private fun isGenericFileMime(mimeType: String?): Boolean {
        val normalized = mimeType?.trim()?.lowercase() ?: return false
        return normalized == "application/zip" ||
            normalized == "application/octet-stream" ||
            normalized.startsWith("application/")
    }

    private fun isNonBookExtension(extension: String?): Boolean =
        extension != null && extension in NON_BOOK_EXTENSIONS

    fun extensionOf(uriOrName: String?): String? {
        val raw = uriOrName?.trim().orEmpty()
        if (raw.isEmpty()) return null
        val withoutQuery = raw.substringBefore('?').substringBefore('#')
        val lastSegment = withoutQuery.substringAfterLast('/')
        val dot = lastSegment.lastIndexOf('.')
        if (dot < 0 || dot == lastSegment.lastIndex) return null
        val extension = lastSegment.substring(dot + 1).lowercase()
        return extension.takeIf { it.length <= 12 && it.all { ch -> ch.isLetterOrDigit() } }
    }

    fun isBookMime(mimeType: String?): Boolean {
        val normalized = mimeType?.substringBefore(';')?.trim()?.lowercase() ?: return false
        return normalized in BOOK_MIME_TYPES
    }

    fun isShareText(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return false
        return SHARE_TEXT_SCHEMES.any { trimmed.startsWith(it, ignoreCase = true) }
    }
}
