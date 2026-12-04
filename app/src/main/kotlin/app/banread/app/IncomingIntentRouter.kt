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
    private val SHARE_TEXT_SCHEMES = listOf("banread://", "bc-share://", "http://", "https://")

    fun route(snapshot: IncomingIntentSnapshot): IncomingAppIntent? {
        val payload = snapshot.singlePayload()
        if (payload != null && payload.startsWith("bc-pair://", ignoreCase = true)) {
            return IncomingAppIntent.PairDesktop(payload)
        }

        val text = snapshot.extraText?.trim().orEmpty()
        val dataExtension = extensionOf(snapshot.dataUri)
        if (dataExtension in SHARE_EXTENSIONS || isShareText(text)) {
            return IncomingAppIntent.ReceiveShare(payload ?: text)
        }

        val files = LinkedHashMap<String, String?>()
        if (snapshot.streamItems.isNotEmpty()) {
            for ((uri, name) in snapshot.streamItems) {
                if (uri.isBlank()) continue
                files[uri] = name
            }
        } else if (snapshot.action == ACTION_VIEW && !snapshot.dataUri.isNullOrBlank()) {
            files[snapshot.dataUri] = snapshot.displayName
        }

        if (files.isNotEmpty()) {
            val shareFile = files.keys.firstOrNull { extensionOf(it) in SHARE_EXTENSIONS }
            if (shareFile != null && files.size == 1) {
                return IncomingAppIntent.ReceiveShare(shareFile)
            }
            val bookUris = files.keys.filter { uri ->
                val extension = extensionOf(uri) ?: extensionOf(files[uri])
                extension in BOOK_EXTENSIONS || (extension == null && isBookMime(snapshot.mimeType))
            }
            val importable = if (bookUris.isEmpty() && files.size == 1 && isBookMime(snapshot.mimeType)) {
                files.keys.toList()
            } else {
                bookUris
            }
            if (importable.isNotEmpty()) {
                return IncomingAppIntent.ImportBooks(importable.map { it to files[it] })
            }
        }

        if (snapshot.action == ACTION_VIEW && payload != null && isBookMime(snapshot.mimeType)) {
            return IncomingAppIntent.ImportBooks(listOf(payload to snapshot.displayName))
        }

        if (text.isNotEmpty() && isShareText(text)) {
            return IncomingAppIntent.ReceiveShare(text)
        }
        return null
    }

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
        val normalized = mimeType?.trim()?.lowercase() ?: return false
        return normalized in BOOK_MIME_TYPES
    }

    fun isShareText(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return false
        return SHARE_TEXT_SCHEMES.any { trimmed.startsWith(it, ignoreCase = true) }
    }
}
