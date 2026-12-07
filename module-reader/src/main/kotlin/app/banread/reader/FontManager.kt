package app.banread.reader

import android.content.Context
import android.net.Uri
import app.banread.model.AppFailure
import app.banread.model.AppFailureException
import app.banread.reader.internal.FontEntity
import app.banread.reader.internal.ReaderDatabase
import app.banread.reader.internal.SfntFontParser
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class FontImportOutcome(
    val font: RegisteredFont,
    val isDuplicate: Boolean,
    val duplicateReason: String? = null,
)

/**
 * Manages user-imported TTF/OTF/TTC fonts under `filesRoot/fonts/`.
 * Validates SFNT headers and exposes asset URLs served via `WebViewAssetLoader`.
 */
class FontManager internal constructor(
    private val context: Context,
    private val filesRoot: File,
    internal val db: ReaderDatabase,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val ownsDatabase: Boolean = false,
) : Closeable {
    private val dao = db.readerDao()
    private val shaCacheByFontId = ConcurrentHashMap<String, String>()

    suspend fun importFont(sourceUriOrFile: String): Result<RegisteredFont> =
        importFontDetailed(sourceUriOrFile).map { it.font }

    suspend fun importFontDetailed(sourceUriOrFile: String): Result<FontImportOutcome> = withContext(ioDispatcher) {
        val tempDir = File(filesRoot, "tmp/font_${UUID.randomUUID()}").apply { mkdirs() }
        val tempFile = File(tempDir, "candidate.font")
        try {
            val sourceName = copyFontToTemp(sourceUriOrFile, tempFile)
            val meta = SfntFontParser.parse(tempFile, fallbackName = sourceName)
            val candidateSha = sha256Hex(tempFile)
            val normalizedFamily = meta.familyName.trim()

            val existingFonts = dao.listFonts()
            for (existing in existingFonts) {
                val existingSha = resolveFontSha(existing)
                if (existingSha != null && existingSha.equals(candidateSha, ignoreCase = true)) {
                    return@withContext Result.success(
                        FontImportOutcome(
                            font = existing.toRegisteredFont(existingSha),
                            isDuplicate = true,
                            duplicateReason = "文件指纹相同",
                        ),
                    )
                }
                if (existing.displayName.trim().equals(normalizedFamily, ignoreCase = true)) {
                    return@withContext Result.success(
                        FontImportOutcome(
                            font = existing.toRegisteredFont(existingSha.orEmpty()),
                            isDuplicate = true,
                            duplicateReason = "字体族名相同",
                        ),
                    )
                }
            }

            val fontId = UUID.randomUUID().toString()
            val fontsDir = File(filesRoot, "fonts").apply { mkdirs() }
            val destFile = File(fontsDir, "$fontId.${meta.extension}")
            tempFile.copyTo(destFile, overwrite = true)

            val entity = FontEntity(
                fontId = fontId,
                displayName = normalizedFamily,
                filePath = destFile.absolutePath,
                addedAtMs = System.currentTimeMillis(),
            )
            dao.upsertFont(entity)
            shaCacheByFontId[fontId] = candidateSha
            Result.success(
                FontImportOutcome(
                    font = entity.toRegisteredFont(candidateSha),
                    isDuplicate = false,
                ),
            )
        } catch (ex: AppFailureException) {
            Result.failure(ex)
        } catch (ex: Exception) {
            Result.failure(
                AppFailureException(
                    AppFailure.UnsupportedDrmOrFormat("Failed to import font: ${ex.message ?: ex::class.simpleName}"),
                ),
            )
        } finally {
            tempDir.deleteRecursively()
        }
    }

    suspend fun listFonts(): List<RegisteredFont> = withContext(ioDispatcher) {
        dao.listFonts().map { entity ->
            entity.toRegisteredFont(resolveFontSha(entity).orEmpty())
        }
    }

    suspend fun deleteFont(fontId: String) = withContext(ioDispatcher) {
        val existing = dao.findFont(fontId)
        if (existing != null) {
            shaCacheByFontId.remove(fontId)
            runCatching { File(existing.filePath).delete() }
            dao.deleteFont(fontId)
        }
    }

    private fun resolveFontSha(entity: FontEntity): String? {
        shaCacheByFontId[entity.fontId]?.let { return it }
        val file = File(entity.filePath)
        if (!file.isFile) return null
        return runCatching { sha256Hex(file) }.getOrNull()?.also { sha ->
            shaCacheByFontId[entity.fontId] = sha
        }
    }

    private fun sha256Hex(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buf = ByteArray(16 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun copyFontToTemp(sourceUriOrFile: String, dest: File): String {
        dest.parentFile?.mkdirs()
        return if (sourceUriOrFile.startsWith("content://")) {
            val uri = Uri.parse(sourceUriOrFile)
            val stream = context.contentResolver.openInputStream(uri)
                ?: throw AppFailureException(AppFailure.UnsupportedDrmOrFormat("Cannot open font URI: $sourceUriOrFile"))
            stream.use { input -> dest.outputStream().buffered().use { output -> input.copyTo(output) } }
            uri.lastPathSegment ?: "custom.ttf"
        } else {
            val file = if (sourceUriOrFile.startsWith("file://")) {
                File(Uri.parse(sourceUriOrFile).path ?: "")
            } else {
                File(sourceUriOrFile)
            }
            if (!file.isFile) {
                throw AppFailureException(AppFailure.UnsupportedDrmOrFormat("Font file not found: $sourceUriOrFile"))
            }
            file.inputStream().buffered().use { input ->
                dest.outputStream().buffered().use { output -> input.copyTo(output) }
            }
            file.name
        }
    }

    private fun FontEntity.toRegisteredFont(sha256: String = ""): RegisteredFont {
        val file = File(filePath)
        val fileName = file.name
        return RegisteredFont(
            fontId = fontId,
            displayName = displayName,
            cssFontFamily = displayName,
            assetUrl = "https://appassets.androidplatform.net/user-fonts/$fileName",
            filePath = filePath,
            fileSizeBytes = if (file.isFile) file.length() else 0L,
            sha256 = sha256,
        )
    }

    override fun close() {
        if (ownsDatabase) {
            db.close()
        }
    }
}
