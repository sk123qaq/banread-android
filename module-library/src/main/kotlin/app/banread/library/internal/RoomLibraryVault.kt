package app.banread.library.internal

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import app.banread.model.AppFailure
import app.banread.model.AppFailureException
import app.banread.model.BcBookManifest
import app.banread.model.BlockId
import app.banread.model.BookBlock
import app.banread.model.BookSearchHit
import app.banread.model.BookSlice
import app.banread.model.BookSourceHash
import app.banread.model.ChapterContentHash
import app.banread.model.ChapterOrdinal
import app.banread.model.ChapterOutlineItem
import app.banread.model.ChapterRole
import app.banread.model.ChapterSlice
import app.banread.model.FootnoteDetail
import app.banread.model.FootnoteLink
import app.banread.model.ImportedWork
import app.banread.model.LibraryVault
import app.banread.model.ReadProfileId
import app.banread.model.ReadingAnchor
import app.banread.model.ReadingSurfaceMode
import app.banread.model.ReflowPrepProgress
import app.banread.model.TextQuote
import app.banread.model.WorkId
import app.banread.model.WorkOutline
import app.banread.model.WorkSummary
import app.banread.model.classifyCoverDisplayMode
import app.banread.model.observability.BanReadLog
import app.banread.model.observability.logFailure
import app.banread.model.observability.runCatchingCancellable
import app.banread.model.registry.ProfileRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.Closeable
import java.io.File
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.ceil

internal class RoomLibraryVault private constructor(
    private val context: Context,
    private val filesRoot: File,
    private val profileRegistry: ProfileRegistry,
    private val db: LibraryDatabase,
    private val pdfCoverRenderer: PdfCoverRenderer = AndroidPdfCoverRenderer(),
) : LibraryVault, Closeable {

    private val dao = db.libraryDao()
    private val recompileLocks = ConcurrentHashMap<String, Mutex>()
    private val filesRootCanonicalPath: Path? by lazy {
        runCatching { filesRoot.canonicalFile.toPath() }.getOrNull()
    }
    private val sandboxCanonicalPaths = ConcurrentHashMap<String, Path>()
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    override fun close() = db.close()

    override suspend fun ingestStudyPack(zipUriOrFile: String): Result<ImportedWork> = withContext(Dispatchers.IO) {
        val tempDir = File(filesRoot, "tmp/ingest_${UUID.randomUUID()}").apply { mkdirs() }
        val tempZip = File(tempDir, "pack.bcbook")
        var rollbackWorkId: String? = null
        var rollbackPackFile: File? = null
        var persisted = false
        try {
            copySourceToFile(zipUriOrFile, tempZip)
            val unpackDir = File(tempDir, "unpacked")
            LocalBookInspector.safeUnpackZip(tempZip, unpackDir)

            val manifestFile = File(unpackDir, "manifest.json")
            if (!manifestFile.isFile) {
                return@withContext Result.failure(
                    AppFailureException(AppFailure.UnsupportedDrmOrFormat("Missing manifest.json in .bcbook study pack")),
                )
            }
            val manifest = json.decodeFromString(BcBookManifest.serializer(), manifestFile.readText(Charsets.UTF_8))
            if (manifest.schemaVersion != 1) {
                return@withContext Result.failure(
                    AppFailureException(AppFailure.UnsupportedDrmOrFormat("Unsupported .bcbook schema_version=${manifest.schemaVersion}")),
                )
            }

            val existing = dao.findWorkById(manifest.uid.raw)
                ?: dao.findWorkBySourceHash(manifest.bookSourceSha256.sha256Hex)
                ?: findMatchingLocalWorkByMetadata(manifest.title, manifest.author)

            val booksDir = File(filesRoot, "books").apply { mkdirs() }
            val storedPackFile = File(booksDir, "${manifest.uid.raw}.bcbook")
            val hadExistingSameId = existing?.workId == manifest.uid.raw || dao.findWorkById(manifest.uid.raw) != null
            if (!hadExistingSameId && !storedPackFile.exists()) {
                rollbackWorkId = manifest.uid.raw
                rollbackPackFile = storedPackFile
            }
            tempZip.copyTo(storedPackFile, overwrite = true)

            val duplicatedPack = existing != null &&
                existing.workId == manifest.uid.raw &&
                existing.bookSourceSha256 == manifest.bookSourceSha256.sha256Hex &&
                !existing.workId.startsWith("local_")
            val (workEntity, supersededWorkId) = compileAndPersistBcBook(
                unpackDir = unpackDir,
                manifest = manifest,
                storedPackFile = storedPackFile,
                existingWork = existing,
                isRecompile = false,
            )
            persisted = true

            Result.success(
                workEntity.toImportedWork(supersededWorkId = supersededWorkId?.let(::WorkId))
                    .copy(alreadyExisted = duplicatedPack),
            )
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: AppFailureException) {
            Result.failure(ex)
        } catch (ex: Exception) {
            Result.failure(
                AppFailureException(
                    AppFailure.UnsupportedDrmOrFormat("Failed to ingest .bcbook: ${ex.message ?: ex::class.simpleName}"),
                ),
            )
        } finally {
            if (!persisted && rollbackWorkId != null) {
                deleteWorkFilesOnDisk(rollbackWorkId, rollbackPackFile?.absolutePath)
            }
            tempDir.deleteRecursively()
        }
    }

    override suspend fun importLocalBook(sourceUri: String): Result<ImportedWork> =
        importLocalBook(sourceUri, null)

    override suspend fun importLocalBook(
        sourceUri: String,
        displayName: String?,
    ): Result<ImportedWork> = withContext(Dispatchers.IO) {
        val tempDir = File(filesRoot, "tmp/import_${UUID.randomUUID()}").apply { mkdirs() }
        val tempFile = File(tempDir, "book.bin")
        var rollbackWorkId: String? = null
        var rollbackBookFile: File? = null
        var persisted = false
        try {
            copySourceToFile(sourceUri, tempFile)
            val sourceHash = BookSourceHash(TextSanitizer.sha256Hex(tempFile))
            val effectiveDisplayName = displayName
                ?: if (sourceUri.startsWith("content://")) queryContentResolverDisplayName(sourceUri) else null

            dao.findWorkBySourceHash(sourceHash.sha256Hex)?.let { existing ->
                val upgraded = ensureWorkCompiledUpToDate(existing, fallbackSourceFile = tempFile)
                persisted = true
                return@withContext Result.success(upgraded.toImportedWork().copy(alreadyExisted = true))
            }

            val format = LocalBookInspector.sniffFormat(tempFile, effectiveDisplayName, sourceUri)
            if (format == DetectedFormat.KFX_DRM) {
                return@withContext Result.failure(
                    AppFailureException(AppFailure.UnsupportedDrmOrFormat("Kindle KFX format/DRM is not supported")),
                )
            }
            if (format == DetectedFormat.UNKNOWN) {
                return@withContext Result.failure(
                    AppFailureException(AppFailure.UnsupportedDrmOrFormat("Unsupported or unrecognized ebook file format")),
                )
            }

            val workId = WorkId("local_${sourceHash.sha256Hex.take(16)}")
            val booksDir = File(filesRoot, "books").apply { mkdirs() }

            when (format) {
                DetectedFormat.EPUB -> {
                    val destFile = File(booksDir, "${workId.raw}.epub")
                    val hadExisting = dao.findWorkById(workId.raw) != null || destFile.exists()
                    if (!hadExisting) {
                        rollbackWorkId = workId.raw
                        rollbackBookFile = destFile
                    }
                    tempFile.copyTo(destFile, overwrite = true)
                    val workEntity = compileAndPersistEpub(
                        workIdRaw = workId.raw,
                        sourceSha256Hex = sourceHash.sha256Hex,
                        epubFile = destFile,
                        existingWork = null,
                    )
                    persisted = true
                    Result.success(workEntity.toImportedWork())
                }

                DetectedFormat.MOBI, DetectedFormat.AZW3 -> {
                    val parsed = LocalBookInspector.inspectAndParseMobi(tempFile)
                    val ext = if (parsed.formatName == "AZW3") "azw3" else "mobi"
                    val destFile = File(booksDir, "${workId.raw}.$ext")
                    val hadExisting = dao.findWorkById(workId.raw) != null || destFile.exists()
                    if (!hadExisting) {
                        rollbackWorkId = workId.raw
                        rollbackBookFile = destFile
                    }
                    tempFile.copyTo(destFile, overwrite = true)
                    val workEntity = persistParsedMobiWork(
                        workIdRaw = workId.raw,
                        sourceSha256Hex = sourceHash.sha256Hex,
                        destFile = destFile,
                        parsed = parsed,
                        existingWork = null,
                    )
                    persisted = true
                    Result.success(workEntity.toImportedWork())
                }

                DetectedFormat.TXT, DetectedFormat.MD -> {
                    val textFormat = if (format == DetectedFormat.MD) WorkFormat.MD else WorkFormat.TXT
                    val ext = if (textFormat == WorkFormat.MD) "md" else "txt"
                    val destFile = File(booksDir, "${workId.raw}.$ext")
                    val hadExisting = dao.findWorkById(workId.raw) != null || destFile.exists()
                    if (!hadExisting) {
                        rollbackWorkId = workId.raw
                        rollbackBookFile = destFile
                    }
                    tempFile.copyTo(destFile, overwrite = true)
                    val parsed = LocalBookInspector.inspectAndParseTextOrMarkdown(
                        file = destFile,
                        format = format,
                        displayName = effectiveDisplayName ?: sourceUri,
                    )
                    val workEntity = persistParsedTextWork(
                        workIdRaw = workId.raw,
                        sourceSha256Hex = sourceHash.sha256Hex,
                        destFile = destFile,
                        parsed = parsed,
                        textFormat = textFormat,
                        existingWork = null,
                    )
                    persisted = true
                    Result.success(workEntity.toImportedWork())
                }

                DetectedFormat.PDF -> {
                    val destFile = File(booksDir, "${workId.raw}.pdf")
                    val hadExisting = dao.findWorkById(workId.raw) != null || destFile.exists()
                    if (!hadExisting) {
                        rollbackWorkId = workId.raw
                        rollbackBookFile = destFile
                    }
                    tempFile.copyTo(destFile, overwrite = true)
                    val isScanned = LocalBookInspector.probeIsScannedPdf(destFile)
                    val title = resolveImportedPdfTitle(
                        sourceUri = sourceUri,
                        displayName = displayName,
                        contentResolverName = queryContentResolverDisplayName(sourceUri),
                        pdfInfoTitle = LocalBookInspector.extractPdfInfoTitle(destFile),
                        fallbackWorkId = workId.raw,
                    )
                    val resolvedProfile = profileRegistry.resolveProfile(null, null)
                    val clothColor = profileRegistry.clothColor(workId.raw)
                    val modes = setOf(ReadingSurfaceMode.PDF_FIXED)

                    val pdfCover = extractAndPersistPdfCover(workIdRaw = workId.raw, pdfFile = destFile)

                    val workEntity = WorkEntity(
                        workId = workId.raw,
                        bookSourceSha256 = sourceHash.sha256Hex,
                        title = title,
                        author = "",
                        subjectsJson = "[]",
                        readProfileId = resolvedProfile.profile.readType.raw,
                        literatureSubKind = resolvedProfile.subKind.ifBlank { null },
                        profileSource = WorkProfileSource.AUTO,
                        clothColor = clothColor,
                        coverRel = pdfCover?.first,
                        coverWidth = pdfCover?.second,
                        coverHeight = pdfCover?.third,
                        originalFilePath = destFile.absolutePath,
                        compiledRootPath = "",
                        format = WorkFormat.PDF,
                        supportedModesJson = json.encodeToString(ListSerializer(ReadingSurfaceMode.serializer()), modes.toList()),
                        isScannedPdf = isScanned,
                        blockVersion = 2,
                        canonicalVersion = 1,
                        addedAtMs = System.currentTimeMillis(),
                        parserVersion = CURRENT_REFLOW_PARSER_VERSION,
                    )
                    val pdfStubChapter = ChapterEntity(
                        workId = workId.raw,
                        ordinal = 1,
                        n = "01",
                        title = title,
                        chapterRole = ChapterRole.BODY,
                        merged = false,
                        sourceFilesJson = json.encodeToString(ListSerializer(String.serializer()), listOf(destFile.name)),
                        chapterContentSha256 = sourceHash.sha256Hex,
                        chars = 0,
                        blockCount = 0,
                        compiledHref = "",
                        virtualSplitParentOrdinal = null,
                    )
                    dao.replaceWorkTree(workEntity, listOf(pdfStubChapter), emptyList(), emptyList())
                    persisted = true
                    Result.success(workEntity.toImportedWork())
                }

                else -> Result.failure(
                    AppFailureException(AppFailure.UnsupportedDrmOrFormat("Unsupported format: $format")),
                )
            }
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: AppFailureException) {
            Result.failure(ex)
        } catch (ex: Exception) {
            Result.failure(
                AppFailureException(
                    AppFailure.UnsupportedDrmOrFormat("Failed to import book: ${ex.message ?: ex::class.simpleName}"),
                ),
            )
        } finally {
            if (!persisted && rollbackWorkId != null) {
                deleteWorkFilesOnDisk(rollbackWorkId, rollbackBookFile?.absolutePath)
            }
            tempDir.deleteRecursively()
        }
    }

    override suspend fun prepareTextPdfReflow(workId: WorkId): Flow<ReflowPrepProgress> = flow {
        val work = dao.findWorkById(workId.raw)
            ?: throw NoSuchElementException("Work not found: ${workId.raw}")
        if (work.isScannedPdf) {
            throw AppFailureException(AppFailure.ScannedPdfNeedsOcr(workId))
        }
        emit(
            ReflowPrepProgress(
                workId = workId,
                processedPages = 0,
                totalPages = 0,
                completed = true,
            ),
        )
    }

    override suspend fun getWorkOutline(workId: WorkId): WorkOutline = withContext(Dispatchers.IO) {
        val rawWork = dao.findWorkById(workId.raw)
            ?: throw NoSuchElementException("Work not found: ${workId.raw}")
        val work = ensureWorkCompiledUpToDate(rawWork)
        val chapters = dao.getChapters(workId.raw)

        val body = mutableListOf<ChapterOutlineItem>()
        val notes = mutableListOf<ChapterOutlineItem>()
        val frontBack = mutableListOf<ChapterOutlineItem>()

        for (ch in chapters) {
            val role = ch.chapterRole
            val estMinutes = if (ch.chars <= 0) 0 else maxOf(1, ceil(ch.chars / 480.0).toInt())
            val item = ChapterOutlineItem(
                ordinal = ChapterOrdinal(ch.ordinal),
                title = ch.title,
                role = role,
                estimatedMinutes = estMinutes,
                merged = ch.merged,
            )
            when (role) {
                ChapterRole.BODY -> body += item
                ChapterRole.NOTES -> notes += item
                ChapterRole.FRONT_BACK -> frontBack += item
            }
        }

        WorkOutline(
            workId = workId,
            title = work.title,
            bodyChapters = body,
            notesChapters = notes,
            frontBackChapters = frontBack,
            readProfileId = ReadProfileId(work.readProfileId),
            literatureSubKind = work.literatureSubKind,
        )
    }

    override suspend fun resolveAnchor(
        workId: WorkId,
        ordinal: ChapterOrdinal,
        blockId: BlockId,
    ): ReadingAnchor = withContext(Dispatchers.IO) {
        val rawWork = dao.findWorkById(workId.raw)
            ?: throw NoSuchElementException("Work not found: ${workId.raw}")
        val work = ensureWorkCompiledUpToDate(rawWork)
        val chapter = dao.getChapter(workId.raw, ordinal.value)
            ?: throw NoSuchElementException("Chapter ${ordinal.value} not found for ${workId.raw}")
        val block = dao.getBlock(workId.raw, ordinal.value, blockId.value)
            ?: throw NoSuchElementException("Block ${blockId.value} not found in chapter ${ordinal.value}")

        val modes = json.decodeFromString(ListSerializer(ReadingSurfaceMode.serializer()), work.supportedModesJson)
        if (ReadingSurfaceMode.REFLOWABLE !in modes) {
            return@withContext ReadingAnchor.BlockOffset(
                ordinal = ordinal,
                blockId = blockId,
                charStart = block.charStart,
                charEnd = block.charEnd,
                snippet = block.cleanText.take(160),
            )
        }

        val chBlocks = dao.getBlocksForChapter(workId.raw, ordinal.value)
        val prevText = chBlocks.getOrNull(block.blockIndex - 1)?.cleanText.orEmpty().takeLast(32)
        val nextText = chBlocks.getOrNull(block.blockIndex + 1)?.cleanText.orEmpty().take(32)
        val allChapters = dao.getChapters(workId.raw)
        val chCount = maxOf(1, allChapters.size)
        val chIdx = allChapters.indexOfFirst { it.ordinal == ordinal.value }.coerceAtLeast(0)
        val progression = if (chapter.blockCount > 0) {
            block.blockIndex.toFloat() / chapter.blockCount.toFloat()
        } else {
            0f
        }
        val totalProgression = ((chIdx.toFloat() + progression) / chCount.toFloat()).coerceIn(0f, 1f)

        ReadingAnchor.ReflowCfi(
            ordinal = ordinal,
            href = chapter.compiledHref,
            progression = progression,
            totalProgression = totalProgression,
            cfi = "epubcfi(/6/${ordinal.value * 2}!/4/${(block.blockIndex + 1) * 2})",
            textQuote = TextQuote(
                prefix = prevText,
                exact = block.cleanText.take(160),
                suffix = nextText,
            ),
            blockId = blockId,
        )
    }

    override suspend fun resolveFootnote(
        workId: WorkId,
        currentOrdinal: ChapterOrdinal,
        markerOrHref: String,
    ): FootnoteDetail? = withContext(Dispatchers.IO) {
        dao.findWorkById(workId.raw)?.let { ensureWorkCompiledUpToDate(it) }
        val allFootnotes = dao.getFootnotesForWork(workId.raw)
        if (allFootnotes.isEmpty()) return@withContext null

        val raw = markerOrHref.trim()
        val hasPathOrHash = '#' in raw || ".xhtml" in raw.lowercase()
        val filePart = raw.substringBefore('#', "").substringAfterLast('/').trim()
        val fragmentPart = raw.substringAfter('#', "").trim()

        val targetChapterFromHref = Regex("""ch_(\d+)\.xhtml""", RegexOption.IGNORE_CASE)
            .find(filePart)?.groupValues?.get(1)?.toIntOrNull()

        val cleanedMarkerInput = if (fragmentPart.isNotEmpty() && !fragmentPart.matches(Regex("""^B\d+$"""))) {
            fragmentPart.removePrefix("fn-").removePrefix("noteref-").removePrefix("note-")
        } else if (!hasPathOrHash) {
            raw
        } else {
            ""
        }
        val (_, normalizedKey) = MarkdownBlockParser.normalizeMarker(cleanedMarkerInput)

        val matched: FootnoteEntity = when {
            fragmentPart.matches(Regex("""^B\d+$""")) -> {
                val targetOrd = targetChapterFromHref ?: currentOrdinal.value
                allFootnotes.firstOrNull {
                    it.sourceChapterOrdinal == currentOrdinal.value &&
                        it.targetChapterOrdinal == targetOrd &&
                        it.targetBlockId == fragmentPart
                } ?: allFootnotes.firstOrNull {
                    it.targetChapterOrdinal == targetOrd && it.targetBlockId == fragmentPart
                }
            }
            fragmentPart.isNotEmpty() -> {
                findByOriginalHtmlFragment(
                    workId = workId.raw,
                    currentOrdinal = currentOrdinal.value,
                    filePart = filePart,
                    targetChapterFromHref = targetChapterFromHref,
                    fragment = fragmentPart,
                    allFootnotes = allFootnotes,
                ) ?: findByNormalizedMarker(workId.raw, currentOrdinal.value, normalizedKey, allFootnotes)
            }
            normalizedKey.isNotEmpty() -> {
                findByNormalizedMarker(workId.raw, currentOrdinal.value, normalizedKey, allFootnotes)
            }
            else -> null
        } ?: return@withContext null

        val targetChapter = dao.getChapter(workId.raw, matched.targetChapterOrdinal)
        val link = FootnoteLink(
            id = matched.footnoteId,
            workId = workId,
            sourceChapterOrdinal = ChapterOrdinal(matched.sourceChapterOrdinal),
            sourceBlockId = BlockId(matched.sourceBlockId),
            marker = matched.marker,
            targetChapterOrdinal = ChapterOrdinal(matched.targetChapterOrdinal),
            targetBlockId = BlockId(matched.targetBlockId),
            previewText = matched.noteText.take(120),
        )
        FootnoteDetail(
            link = link,
            targetChapterTitle = targetChapter?.title.orEmpty(),
            fullNoteText = matched.noteText,
        )
    }

    override suspend fun overrideProfile(
        workId: WorkId,
        profile: ReadProfileId,
        literatureSubKind: String?,
    ) = withContext(Dispatchers.IO) {
        val existing = dao.findWorkById(workId.raw)
            ?: throw NoSuchElementException("Work not found: ${workId.raw}")
        dao.updateProfileOverride(
            workId = existing.workId,
            readProfileId = profile.raw,
            literatureSubKind = literatureSubKind?.takeIf { it.isNotBlank() },
            profileSource = WorkProfileSource.USER_OVERRIDE,
        )
    }

    override suspend fun loadChapterInputs(workId: WorkId, ordinal: ChapterOrdinal): BookSlice? =
        withContext(Dispatchers.IO) {
            val rawWork = dao.findWorkById(workId.raw) ?: return@withContext null
            ensureWorkCompiledUpToDate(rawWork)
            val chapter = dao.getChapter(workId.raw, ordinal.value) ?: return@withContext null
            loadChapterSlice(workId, chapter, dao.getBlocksForChapter(workId.raw, ordinal.value), ordinal)
        }

    override suspend fun loadChapterInputsForBlock(workId: WorkId, blockId: BlockId): BookSlice? =
        withContext(Dispatchers.IO) {
            val rawWork = dao.findWorkById(workId.raw) ?: return@withContext null
            ensureWorkCompiledUpToDate(rawWork)
            val block = dao.findBlock(workId.raw, blockId.value) ?: return@withContext null
            val ordinal = ChapterOrdinal(block.ordinal)
            val chapter = dao.getChapter(workId.raw, ordinal.value) ?: return@withContext null
            loadChapterSlice(workId, chapter, dao.getBlocksForChapter(workId.raw, ordinal.value), ordinal)
        }

    private suspend fun loadChapterSlice(
        workId: WorkId,
        chapter: ChapterEntity,
        blocks: List<ChapterBlockEntity>,
        ordinal: ChapterOrdinal,
    ): BookSlice = BookSlice(
        workId = workId,
        chapters = listOf(
            ChapterSlice(
                ordinal = ordinal,
                title = chapter.title,
                role = chapter.chapterRole,
                contentHash = ChapterContentHash(chapter.chapterContentSha256),
                blocks = blocks.map { BookBlock(BlockId(it.blockId), it.cleanText) },
            ),
        ),
        footnotes = dao.getFootnotesForChapter(workId.raw, ordinal.value).map { fn ->
            FootnoteLink(
                id = fn.footnoteId,
                workId = workId,
                sourceChapterOrdinal = ChapterOrdinal(fn.sourceChapterOrdinal),
                sourceBlockId = BlockId(fn.sourceBlockId),
                marker = fn.marker,
                targetChapterOrdinal = ChapterOrdinal(fn.targetChapterOrdinal),
                targetBlockId = BlockId(fn.targetBlockId),
                previewText = fn.noteText.take(120),
            )
        },
    )

    override suspend fun loadBookInputs(
        workId: WorkId,
    ): BookSlice = withContext(Dispatchers.IO) {
        val rawWork = dao.findWorkById(workId.raw)
            ?: throw NoSuchElementException("Work not found: ${workId.raw}")
        ensureWorkCompiledUpToDate(rawWork)

        val chapters = dao.getChapters(workId.raw)
        val bodyChapters = chapters.filter { it.chapterRole == ChapterRole.BODY }
        val blocksByOrdinal = dao.getAllBlocksForWork(workId.raw).groupBy { it.ordinal }

        val chapterSlices = bodyChapters.map { ch ->
            val blocks = blocksByOrdinal[ch.ordinal].orEmpty().map { blk ->
                BookBlock(
                    blockId = BlockId(blk.blockId),
                    text = blk.cleanText,
                )
            }
            ChapterSlice(
                ordinal = ChapterOrdinal(ch.ordinal),
                title = ch.title,
                role = ch.chapterRole,
                contentHash = ChapterContentHash(ch.chapterContentSha256),
                blocks = blocks,
            )
        }

        val footnoteEntities = dao.getFootnotesNonBoilerplate(workId.raw)
        val footnoteLinks = footnoteEntities.map { fn ->
            FootnoteLink(
                id = fn.footnoteId,
                workId = workId,
                sourceChapterOrdinal = ChapterOrdinal(fn.sourceChapterOrdinal),
                sourceBlockId = BlockId(fn.sourceBlockId),
                marker = fn.marker,
                targetChapterOrdinal = ChapterOrdinal(fn.targetChapterOrdinal),
                targetBlockId = BlockId(fn.targetBlockId),
                previewText = fn.noteText.take(120),
            )
        }

        BookSlice(
            workId = workId,
            chapters = chapterSlices,
            footnotes = footnoteLinks,
        )
    }

    override suspend fun listWorks(): List<WorkSummary> = withContext(Dispatchers.IO) {
        dao.listAllWorks().map { ensureWorkCompiledUpToDate(it, requireCompiledOnDisk = false).toWorkSummary() }
    }

    override fun observeWorks(): Flow<List<WorkSummary>> =
        dao.observeAllWorks()
            .map { list -> list.map { it.toWorkSummary() } }
            .flowOn(Dispatchers.IO)

    override suspend fun getWorkSummary(workId: WorkId): WorkSummary? = withContext(Dispatchers.IO) {
        dao.findWorkById(workId.raw)?.let { ensureWorkCompiledUpToDate(it, requireCompiledOnDisk = false) }?.toWorkSummary()
    }

    override suspend fun resolveCoverFile(workId: WorkId): File? = withContext(Dispatchers.IO) {
        val work = dao.findWorkById(workId.raw) ?: return@withContext null
        resolveVerifiedCoverFile(work.workId, work.coverRel)
    }

    override suspend fun resolveOriginalBookFile(workId: WorkId): File? = withContext(Dispatchers.IO) {
        val work = dao.findWorkById(workId.raw) ?: return@withContext null
        val path = work.originalFilePath.takeIf { it.isNotBlank() } ?: return@withContext null
        val file = File(path)
        val rootCanonical = filesRootCanonicalPath ?: return@withContext null
        val fileCanonical = runCatching { file.canonicalFile.toPath() }.getOrNull() ?: return@withContext null
        if (!fileCanonical.startsWith(rootCanonical) || !file.isFile) null else file
    }

    override suspend fun updateWorkMetadata(
        workId: WorkId,
        title: String,
        author: String,
        clothColor: String?,
        coverSourceUri: String?,
        clearCover: Boolean,
    ): Result<WorkSummary> = withContext(Dispatchers.IO) {
        try {
            val trimmedTitle = title.trim()
            if (trimmedTitle.isBlank()) {
                return@withContext Result.failure(
                    AppFailureException(AppFailure.UnsupportedDrmOrFormat("书名不能为空"), "书名不能为空"),
                )
            }
            val work = dao.findWorkById(workId.raw)
                ?: return@withContext Result.failure(
                    AppFailureException(AppFailure.UnsupportedDrmOrFormat("图书不存在：${workId.raw}"), "图书不存在"),
                )
            val requestedColor = clothColor?.trim()?.takeIf { it.isNotEmpty() }
            if (requestedColor != null && !CLOTH_COLOR_RE.matches(requestedColor)) {
                return@withContext Result.failure(
                    AppFailureException(
                        AppFailure.UnsupportedDrmOrFormat("布面颜色格式不正确：$requestedColor"),
                        "布面颜色格式不正确",
                    ),
                )
            }
            var coverRel = work.coverRel
            var coverWidth = work.coverWidth
            var coverHeight = work.coverHeight
            val oldCoverRel = work.coverRel
            var newCoverRel: String? = null
            if (clearCover) {
                coverRel = null
                coverWidth = null
                coverHeight = null
            }
            if (!clearCover && coverSourceUri != null) {
                // Stream with a hard cap so an oversized pick cannot fill the sandbox before failing.
                val bytes = readSourceBytesCapped(coverSourceUri, MAX_CUSTOM_COVER_BYTES)
                val inspected = ImageHeaderInspector.inspect(bytes)
                    ?: return@withContext Result.failure(
                        AppFailureException(
                            AppFailure.UnsupportedDrmOrFormat("无法识别的封面图片"),
                            "无法识别的封面图片",
                        ),
                    )
                val fileName = "cover_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(8)}." +
                    inspected.format.extension
                val persistedCover = persistCoverBytes(work.workId, fileName, bytes)
                    ?: return@withContext Result.failure(
                        AppFailureException(
                            AppFailure.UnsupportedDrmOrFormat("封面写入失败"),
                            "封面写入失败",
                        ),
                    )
                newCoverRel = persistedCover.first
                coverRel = persistedCover.first
                coverWidth = inspected.width
                coverHeight = inspected.height
            }
            val effectiveColor = requestedColor ?: work.clothColor
            val updatedRows = try {
                dao.updateWorkMetadata(
                    workId = work.workId,
                    title = trimmedTitle,
                    author = author.trim(),
                    clothColor = effectiveColor,
                    coverRel = coverRel,
                    coverWidth = coverWidth,
                    coverHeight = coverHeight,
                )
            } catch (ex: Exception) {
                if (ex !is CancellationException) {
                    BanReadLog.w("RoomLibraryVault", "updateWorkMetadata failed workId=${work.workId}", ex)
                }
                newCoverRel?.let { deleteWorkCoverFile(work.workId, it, keepFileName = null) }
                throw ex
            }
            if (updatedRows == 0) {
                newCoverRel?.let {
                    deleteWorkCoverFile(work.workId, it, keepFileName = null)
                    workSandboxDir(work.workId).takeIf { d -> d.isDirectory && d.list()?.isEmpty() == true }?.delete()
                }
                return@withContext Result.failure(
                    AppFailureException(AppFailure.UnsupportedDrmOrFormat("图书不存在：${workId.raw}"), "图书不存在"),
                )
            }
            if (clearCover || newCoverRel != null) {
                deleteWorkCoverFile(work.workId, oldCoverRel, keepFileName = newCoverRel)
            }
            val updated = work.copy(
                title = trimmedTitle,
                author = author.trim(),
                clothColor = effectiveColor,
                coverRel = coverRel,
                coverWidth = coverWidth,
                coverHeight = coverHeight,
            )
            Result.success(updated.toWorkSummary())
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: AppFailureException) {
            Result.failure(ex)
        } catch (ex: Exception) {
            Result.failure(
                AppFailureException(
                    AppFailure.UnsupportedDrmOrFormat("更新书籍信息失败：${ex.message ?: ex::class.simpleName}"),
                    "更新书籍信息失败",
                ),
            )
        }
    }

    private fun deleteWorkCoverFile(workIdRaw: String, coverRel: String?, keepFileName: String?) {
        if (coverRel.isNullOrBlank()) return
        if (keepFileName != null && coverRel == keepFileName) return
        val sandbox = workSandboxDir(workIdRaw)
        val safeRel = LocalBookInspector.resolveSafeCoverZipPath("", coverRel) ?: return
        val target = File(sandbox, safeRel)
        val sandboxCanonical = sandboxCanonicalPaths[workIdRaw]
            ?: runCatching { sandbox.canonicalFile.toPath() }.getOrNull()?.also {
                sandboxCanonicalPaths[workIdRaw] = it
            }
            ?: return
        val targetCanonical = runCatching { target.canonicalFile.toPath() }.getOrNull() ?: return
        if (targetCanonical.startsWith(sandboxCanonical) && target.isFile) {
            target.delete()
        }
    }

    override suspend fun deleteWork(workId: WorkId): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val existing = dao.findWorkById(workId.raw)
            dao.deleteWorkTree(workId.raw)
            deleteWorkFilesOnDisk(workId.raw, existing?.originalFilePath)
            Result.success(Unit)
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: Exception) {
            Result.failure(ex)
        }
    }

    override suspend fun searchBlocks(workId: WorkId, query: String, limit: Int): List<BookSearchHit> =
        withContext(Dispatchers.IO) {
            val needle = query.trim()
            if (needle.isEmpty() || limit <= 0) return@withContext emptyList()
            val pattern = "%" + escapeSqlLike(needle) + "%"
            val rows = dao.searchBlocks(workId.raw, pattern, limit)
            if (rows.isEmpty()) return@withContext emptyList()
            val titles = dao.getChapters(workId.raw).associate { it.ordinal to it.title }
            rows.mapNotNull { row -> row.toSearchHit(needle, titles[row.ordinal]) }
        }

    private fun escapeSqlLike(raw: String): String = buildString(raw.length) {
        for (ch in raw) {
            when (ch) {
                '\\', '%', '_' -> append('\\').append(ch)
                else -> append(ch)
            }
        }
    }

    private fun ChapterBlockEntity.toSearchHit(needle: String, chapterTitle: String?): BookSearchHit? {
        val matchIndex = cleanText.indexOf(needle, ignoreCase = true)
        if (matchIndex < 0) return null
        val contextRadius = 36
        val snippetStart = maxOf(0, matchIndex - contextRadius)
        val snippetEnd = minOf(cleanText.length, matchIndex + needle.length + contextRadius)
        val leadingEllipsis = if (snippetStart > 0) "…" else ""
        val trailingEllipsis = if (snippetEnd < cleanText.length) "…" else ""
        val snippet = leadingEllipsis +
            cleanText.substring(snippetStart, snippetEnd) +
            trailingEllipsis
        val matchStart = leadingEllipsis.length + (matchIndex - snippetStart)
        return BookSearchHit(
            ordinal = ChapterOrdinal(maxOf(1, ordinal)),
            chapterTitle = chapterTitle.orEmpty(),
            blockId = BlockId(blockId),
            snippet = snippet,
            matchStart = matchStart,
            matchEnd = matchStart + needle.length,
        )
    }

    private fun workSandboxDir(workIdRaw: String): File = File(filesRoot, "works/$workIdRaw")

    private fun persistCoverBytes(workIdRaw: String, relPath: String, bytes: ByteArray): Pair<String, File>? {
        val safeRel = LocalBookInspector.resolveSafeCoverZipPath("", relPath) ?: return null
        val sandbox = workSandboxDir(workIdRaw).apply { mkdirs() }
        val target = File(sandbox, safeRel)
        val sandboxCanonical = sandbox.canonicalFile.toPath()
        val targetCanonical = target.canonicalFile.toPath()
        if (!targetCanonical.startsWith(sandboxCanonical) || targetCanonical == sandboxCanonical) {
            return null
        }
        target.parentFile?.mkdirs()
        target.writeBytes(bytes)
        return safeRel to target
    }

    private fun extractAndPersistBcBookCover(
        workIdRaw: String,
        unpackDir: File,
        manifestCoverRel: String?,
    ): Triple<String?, Int?, Int?> {
        if (manifestCoverRel.isNullOrBlank()) return Triple(null, null, null)
        val safeRel = LocalBookInspector.resolveSafeCoverZipPath("", manifestCoverRel)
            ?: return Triple(null, null, null)
        val srcFile = File(unpackDir, safeRel)
        val unpackCanonical = unpackDir.canonicalFile.toPath()
        val srcCanonical = runCatching { srcFile.canonicalFile.toPath() }.getOrNull()
            ?: return Triple(null, null, null)
        if (!srcCanonical.startsWith(unpackCanonical) || !srcFile.isFile) {
            return Triple(null, null, null)
        }
        if (srcFile.length() <= 0L || srcFile.length() > ImageHeaderInspector.MAX_COVER_BYTES) {
            return Triple(null, null, null)
        }
        val bytes = runCatching { srcFile.readBytes() }.getOrNull() ?: return Triple(null, null, null)
        val inspected = ImageHeaderInspector.inspect(bytes) ?: return Triple(null, null, null)
        val persisted = persistCoverBytes(workIdRaw, safeRel, bytes) ?: return Triple(null, null, null)
        return Triple(persisted.first, inspected.width, inspected.height)
    }

    private suspend fun extractAndPersistPdfCover(
        workIdRaw: String,
        pdfFile: File,
    ): Triple<String, Int, Int>? {
        val pngBytes = runCatching {
            pdfCoverRenderer.renderPageZeroPng(pdfFile, MAX_PDF_COVER_WIDTH_PX)
        }.getOrNull() ?: return null
        if (pngBytes.isEmpty() || pngBytes.size.toLong() > ImageHeaderInspector.MAX_COVER_BYTES) return null
        val inspected = ImageHeaderInspector.inspect(pngBytes) ?: return null
        val persisted = persistCoverBytes(workIdRaw, "cover.${inspected.format.extension}", pngBytes) ?: return null
        return Triple(persisted.first, inspected.width, inspected.height)
    }

    private fun resolveVerifiedCoverFile(workIdRaw: String, coverRel: String?): File? {
        if (coverRel.isNullOrBlank()) return null
        val safeRel = LocalBookInspector.resolveSafeCoverZipPath("", coverRel) ?: return null
        val sandbox = workSandboxDir(workIdRaw)
        if (!sandbox.isDirectory) return null
        val candidate = File(sandbox, safeRel)
        val sandboxCanonical = sandboxCanonicalPaths[workIdRaw]
            ?: runCatching { sandbox.canonicalFile.toPath() }.getOrNull()?.also {
                sandboxCanonicalPaths[workIdRaw] = it
            }
            ?: return null
        val candCanonical = runCatching { candidate.canonicalFile.toPath() }.getOrNull() ?: return null
        if (!candCanonical.startsWith(sandboxCanonical) || !candidate.isFile) return null
        return candidate
    }

    private fun deleteWorkFilesOnDisk(workIdRaw: String, originalFilePath: String?) {
        sandboxCanonicalPaths.remove(workIdRaw)
        workSandboxDir(workIdRaw).deleteRecursively()
        File(filesRoot, "compiled/$workIdRaw").deleteRecursively()
        File(filesRoot, "study_packs/$workIdRaw").deleteRecursively()
        val orig = originalFilePath?.takeIf { it.isNotBlank() }?.let(::File)
        if (orig != null && orig.exists()) {
            val rootCanonical = filesRootCanonicalPath
            val origCanonical = runCatching { orig.canonicalFile.toPath() }.getOrNull()
            if (rootCanonical != null && origCanonical != null && origCanonical.startsWith(rootCanonical)) {
                orig.delete()
            }
        }
    }

    private fun readSourceBytesCapped(uriOrPath: String, maxBytes: Long): ByteArray {
        val input = if (uriOrPath.startsWith("content://")) {
            val uri = Uri.parse(uriOrPath)
            context.contentResolver.openInputStream(uri)
                ?: throw AppFailureException(AppFailure.UnsupportedDrmOrFormat("Unable to open content URI: $uriOrPath"))
        } else {
            val localFile = if (uriOrPath.startsWith("file:")) {
                File(Uri.parse(uriOrPath).path ?: "")
            } else {
                File(uriOrPath)
            }
            if (!localFile.isFile) {
                throw AppFailureException(AppFailure.UnsupportedDrmOrFormat("Source file not found: $uriOrPath"))
            }
            localFile.inputStream()
        }
        input.use { source ->
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(64 * 1024)
            var total = 0L
            while (true) {
                val read = source.read(buffer)
                if (read < 0) break
                total += read.toLong()
                if (total > maxBytes) {
                    throw AppFailureException(
                        AppFailure.UnsupportedDrmOrFormat("封面图片超过 10 MiB"),
                        "封面图片超过 10 MiB",
                    )
                }
                out.write(buffer, 0, read)
            }
            if (out.size() == 0) {
                throw AppFailureException(AppFailure.UnsupportedDrmOrFormat("无法识别的封面图片"), "无法识别的封面图片")
            }
            return out.toByteArray()
        }
    }

    private fun copySourceToFile(uriOrPath: String, dest: File) {
        dest.parentFile?.mkdirs()
        if (uriOrPath.startsWith("content://")) {
            val uri = Uri.parse(uriOrPath)
            val stream = context.contentResolver.openInputStream(uri)
                ?: throw AppFailureException(AppFailure.UnsupportedDrmOrFormat("Unable to open content URI: $uriOrPath"))
            stream.use { input ->
                dest.outputStream().buffered().use { output -> input.copyTo(output) }
            }
        } else {
            val localFile = if (uriOrPath.startsWith("file:")) {
                File(Uri.parse(uriOrPath).path ?: "")
            } else {
                File(uriOrPath)
            }
            if (!localFile.isFile) {
                throw AppFailureException(AppFailure.UnsupportedDrmOrFormat("Source file not found: $uriOrPath"))
            }
            localFile.inputStream().buffered().use { input ->
                dest.outputStream().buffered().use { output -> input.copyTo(output) }
            }
        }
    }

    private fun collectImages(primaryDir: File, secondaryDir: File): Map<String, ByteArray> {
        val result = linkedMapOf<String, ByteArray>()
        for (dir in listOf(secondaryDir, primaryDir)) {
            if (!dir.isDirectory) continue
            dir.walkTopDown()
                .filter { it.isFile }
                .sortedBy { it.relativeTo(dir).invariantSeparatorsPath }
                .forEach { file ->
                    val rel = "images/${file.relativeTo(dir).invariantSeparatorsPath}"
                    result.putIfAbsent(rel, file.readBytes())
                }
        }
        return result
    }

    private fun ChapterEntity.toLinkMeta(): ChapterLinkMeta {
        val sources = runCatching {
            json.decodeFromString(ListSerializer(String.serializer()), sourceFilesJson)
        }.getOrDefault(emptyList())
        return ChapterLinkMeta(
            ordinal = ordinal,
            title = title,
            role = chapterRole,
            sourceFiles = sources,
            virtualSplitParentOrdinal = virtualSplitParentOrdinal,
        )
    }

    private suspend fun findByNormalizedMarker(
        workId: String,
        currentOrdinal: Int,
        normalizedKey: String,
        allFootnotes: List<FootnoteEntity>,
    ): FootnoteEntity? {
        if (normalizedKey.isEmpty()) return null
        val lookupAlts = MarkdownBlockParser.markerAltKeys(normalizedKey).toSet()
        val matches = allFootnotes.filter { fn ->
            val (_, fnKey) = MarkdownBlockParser.normalizeMarker(fn.marker)
            MarkdownBlockParser.markerAltKeys(fnKey).any { it in lookupAlts }
        }
        if (matches.isEmpty()) return null
        if (matches.size == 1) return matches.first()

        val priority = FootnoteResolver.buildPriorityContext(dao.getChapters(workId).map { it.toLinkMeta() })
        return matches.minWith(
            compareBy<FootnoteEntity> { fn ->
                if (fn.sourceChapterOrdinal == currentOrdinal) 0 else 1
            }.thenBy { fn ->
                priority.rankForTarget(currentOrdinal, fn.targetChapterOrdinal)
            }.thenBy { it.sourceChapterOrdinal }.thenBy { it.footnoteId },
        )
    }

    private suspend fun findByOriginalHtmlFragment(
        workId: String,
        currentOrdinal: Int,
        filePart: String,
        targetChapterFromHref: Int?,
        fragment: String,
        allFootnotes: List<FootnoteEntity>,
    ): FootnoteEntity? {
        val chapters = dao.getChapters(workId)
        val priority = FootnoteResolver.buildPriorityContext(chapters.map { it.toLinkMeta() })
        val candidateOrdinals = if (filePart.isNotEmpty()) {
            chapters.filter { ch ->
                targetChapterFromHref == ch.ordinal ||
                    File(ch.compiledHref).name.equals(filePart, ignoreCase = true) ||
                    runCatching {
                        json.decodeFromString(ListSerializer(String.serializer()), ch.sourceFilesJson)
                    }.getOrDefault(emptyList()).any { sf ->
                        File(sf).name.equals(filePart, ignoreCase = true)
                    }
            }.map { it.ordinal }.toSet()
        } else {
            chapters.map { it.ordinal }.toSet()
        }
        if (candidateOrdinals.isEmpty()) return null

        val matchingBlocks = dao.getAllBlocksForWork(workId)
            .filter { blk ->
                if (blk.ordinal !in candidateOrdinals) return@filter false
                val htmlIds = runCatching {
                    json.parseToJsonElement(blk.locatorJson).jsonObject["htmlIds"]
                        ?.jsonArray
                        ?.map { it.jsonPrimitive.content }
                        .orEmpty()
                }.getOrDefault(emptyList())
                fragment in htmlIds
            }
            .sortedWith(
                compareBy<ChapterBlockEntity> { blk ->
                    priority.rankForTarget(currentOrdinal, blk.ordinal, blk.headingPath)
                }.thenBy { it.ordinal }.thenBy { it.blockIndex },
            )
        for (blk in matchingBlocks) {
            val exactSource = allFootnotes.firstOrNull {
                it.sourceChapterOrdinal == currentOrdinal &&
                    it.targetChapterOrdinal == blk.ordinal &&
                    it.targetBlockId == blk.blockId
            }
            if (exactSource != null) return exactSource
        }
        for (blk in matchingBlocks) {
            val anySource = allFootnotes.firstOrNull {
                it.targetChapterOrdinal == blk.ordinal && it.targetBlockId == blk.blockId
            }
            if (anySource != null) return anySource
        }
        return null
    }

    private fun toRoomEntities(
        workId: String,
        chapters: List<RoleAndSplit.FinalizedChapter>,
        htmlIdsByChapter: Map<Int, Map<String, Set<String>>> = emptyMap(),
    ): Pair<List<ChapterEntity>, List<ChapterBlockEntity>> {
        val chapterEntities = mutableListOf<ChapterEntity>()
        val blockEntities = mutableListOf<ChapterBlockEntity>()
        for (ch in chapters) {
            val chOrd = ChapterOrdinal(ch.ordinal)
            val href = "OEBPS/ch_${chOrd.twoDigit()}.xhtml"
            chapterEntities += ChapterEntity(
                workId = workId,
                ordinal = ch.ordinal,
                n = ch.n,
                title = ch.title,
                chapterRole = ch.role,
                merged = ch.merged,
                sourceFilesJson = json.encodeToString(ListSerializer(String.serializer()), ch.sourceFiles),
                chapterContentSha256 = ch.contentSha256,
                chars = ch.chars,
                blockCount = ch.blocks.size,
                compiledHref = href,
                virtualSplitParentOrdinal = ch.virtualSplitParentOrdinal,
            )
            for (blk in ch.blocks) {
                val htmlIds = htmlIdsByChapter[ch.ordinal]?.get(blk.id).orEmpty()
                val locator = if (htmlIds.isEmpty()) {
                    """{"href":"$href","blockId":"${blk.id}"}"""
                } else {
                    val idsJson = json.encodeToString(ListSerializer(String.serializer()), htmlIds.toList())
                    """{"href":"$href","blockId":"${blk.id}","htmlIds":$idsJson}"""
                }
                blockEntities += ChapterBlockEntity(
                    workId = workId,
                    ordinal = ch.ordinal,
                    blockId = blk.id,
                    blockIndex = blk.blockIndex,
                    kind = blk.kind.persistedValue,
                    headingPath = blk.headingPath,
                    cleanText = blk.cleanText,
                    charStart = blk.charStart,
                    charEnd = blk.charEnd,
                    locatorJson = locator,
                )
            }
        }
        return chapterEntities to blockEntities
    }

    private suspend fun findMatchingLocalWorkByMetadata(title: String, author: String): WorkEntity? {
        val normTitle = normalizeMatchKey(title)
        val normAuthor = normalizeMatchKey(author)
        if (normTitle.isEmpty() || normAuthor.isEmpty()) return null
        return dao.listAllWorks().firstOrNull { w ->
            w.workId.startsWith("local_") &&
                w.format in setOf(WorkFormat.EPUB, WorkFormat.MOBI, WorkFormat.AZW3) &&
                normalizeMatchKey(w.title) == normTitle &&
                normalizeMatchKey(w.author) == normAuthor
        }
    }

    private fun normalizeMatchKey(raw: String): String =
        raw.lowercase().replace(Regex("[\\s\\p{P}·•《》]+"), "")

    private fun WorkEntity.toImportedWork(supersededWorkId: WorkId? = null): ImportedWork {
        val modes = json.decodeFromString(ListSerializer(ReadingSurfaceMode.serializer()), supportedModesJson).toSet()
        return ImportedWork(
            workId = WorkId(workId),
            title = title,
            author = author,
            readProfileId = ReadProfileId(readProfileId),
            literatureSubKind = literatureSubKind,
            clothColor = clothColor,
            supportedModes = modes,
            isScannedPdf = isScannedPdf,
            coverRel = coverRel,
            coverWidth = coverWidth,
            coverHeight = coverHeight,
            coverDisplayMode = classifyCoverDisplayMode(coverRel, coverWidth, coverHeight),
            bookSourceSha256 = bookSourceSha256,
            supersededWorkId = supersededWorkId,
        )
    }

    private fun WorkEntity.toWorkSummary(): WorkSummary {
        val modes = json.decodeFromString(ListSerializer(ReadingSurfaceMode.serializer()), supportedModesJson).toSet()
        val verifiedFile = resolveVerifiedCoverFile(workId, coverRel)
        val effectiveRel = if (verifiedFile != null) coverRel else null
        val effectiveWidth = if (verifiedFile != null) coverWidth else null
        val effectiveHeight = if (verifiedFile != null) coverHeight else null
        return WorkSummary(
            workId = WorkId(workId),
            title = title,
            author = author,
            readProfileId = ReadProfileId(readProfileId),
            literatureSubKind = literatureSubKind,
            clothColor = clothColor,
            format = format.storedValue,
            supportedModes = modes,
            isScannedPdf = isScannedPdf,
            coverRel = effectiveRel,
            coverWidth = effectiveWidth,
            coverHeight = effectiveHeight,
            coverDisplayMode = classifyCoverDisplayMode(effectiveRel, effectiveWidth, effectiveHeight),
            coverFilePath = verifiedFile?.absolutePath,
            addedAtMs = addedAtMs,
            bookSourceSha256 = bookSourceSha256,
        )
    }

    private fun resolveProfileSmart(subjects: List<String>): app.banread.model.registry.ResolvedProfile {
        val cleaned = subjects.map { it.trim() }.filter { it.isNotEmpty() }
        val s1 = cleaned.getOrNull(0)
        val s2 = cleaned.getOrNull(1)
        if (s1 != null && s2 == null && s1 !in profileRegistry.taxonomy) {
            val parent = profileRegistry.taxonomy.entries.firstOrNull { s1 in it.value }?.key
            if (parent != null) {
                return profileRegistry.resolveProfile(parent, s1)
            }
        }
        return profileRegistry.resolveProfile(s1, s2)
    }

    private suspend fun ensureWorkCompiledUpToDate(
        work: WorkEntity,
        fallbackSourceFile: File? = null,
        requireCompiledOnDisk: Boolean = true,
    ): WorkEntity {
        if (!isRecompilableFormat(work.format) || !needsRecompile(work, requireCompiledOnDisk)) {
            return work
        }
        val mutex = recompileLocks.computeIfAbsent(work.workId) { Mutex() }
        return mutex.withLock {
            val latest = dao.findWorkById(work.workId) ?: return@withLock work
            if (!isRecompilableFormat(latest.format) || !needsRecompile(latest, requireCompiledOnDisk)) {
                return@withLock latest
            }
            when (latest.format) {
                WorkFormat.EPUB -> {
                    val origFile = resolveSafeExistingFile(latest.originalFilePath)
                        ?: resolveSafeExistingFile(File(filesRoot, "books/${latest.workId}.epub").absolutePath)
                        ?: fallbackSourceFile?.takeIf { it.isFile && it.canRead() }
                        ?: return@withLock latest
                    val storedDest = File(filesRoot, "books/${latest.workId}.epub").apply {
                        parentFile?.mkdirs()
                        if (!isFile) {
                            origFile.copyTo(this, overwrite = true)
                        }
                    }
                    val sourceForCompile = if (storedDest.isFile && storedDest.canRead()) storedDest else origFile
                    try {
                        compileAndPersistEpub(
                            workIdRaw = latest.workId,
                            sourceSha256Hex = latest.bookSourceSha256,
                            epubFile = sourceForCompile,
                            existingWork = latest,
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        BanReadLog.w("RoomLibraryVault", "Recompile EPUB failed workId=${latest.workId}", e)
                        latest
                    }
                }
                WorkFormat.MOBI, WorkFormat.AZW3 -> {
                    val stored = File(filesRoot, "books/${latest.workId}.mobi")
                    val storedAlt = File(filesRoot, "books/${latest.workId}.azw3")
                    val origFile = resolveSafeExistingFile(latest.originalFilePath)
                        ?: resolveSafeExistingFile(stored.absolutePath)
                        ?: resolveSafeExistingFile(storedAlt.absolutePath)
                        ?: fallbackSourceFile?.takeIf { it.isFile && it.canRead() }
                        ?: return@withLock latest
                    val ext = if (latest.format == WorkFormat.AZW3) "azw3" else "mobi"
                    val destFile = File(filesRoot, "books/${latest.workId}.$ext").apply { parentFile?.mkdirs() }
                    try {
                        if (!destFile.isFile) {
                            origFile.copyTo(destFile, overwrite = true)
                        }
                        val parsed = LocalBookInspector.inspectAndParseMobi(destFile)
                        persistParsedMobiWork(
                            workIdRaw = latest.workId,
                            sourceSha256Hex = latest.bookSourceSha256,
                            destFile = destFile,
                            parsed = parsed,
                            existingWork = latest,
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        BanReadLog.w("RoomLibraryVault", "Recompile MOBI/AZW3 failed workId=${latest.workId}", e)
                        latest
                    }
                }
                WorkFormat.BCBOOK -> {
                    val origFile = resolveSafeExistingFile(latest.originalFilePath)
                        ?: resolveSafeExistingFile(File(filesRoot, "books/${latest.workId}.bcbook").absolutePath)
                        ?: fallbackSourceFile?.takeIf { it.isFile && it.canRead() }
                        ?: return@withLock latest
                    val storedDest = File(filesRoot, "books/${latest.workId}.bcbook").apply {
                        parentFile?.mkdirs()
                        if (!isFile) {
                            origFile.copyTo(this, overwrite = true)
                        }
                    }
                    val sourceForCompile = if (storedDest.isFile && storedDest.canRead()) storedDest else origFile
                    val tempDir = File(filesRoot, "tmp/recompile_${UUID.randomUUID()}").apply { mkdirs() }
                    try {
                        val unpackDir = File(tempDir, "unpacked")
                        LocalBookInspector.safeUnpackZip(sourceForCompile, unpackDir)
                        val manifestFile = File(unpackDir, "manifest.json")
                        if (!manifestFile.isFile) return@withLock latest
                        val manifest = json.decodeFromString(BcBookManifest.serializer(), manifestFile.readText(Charsets.UTF_8))
                        if (manifest.schemaVersion != 1) return@withLock latest
                        compileAndPersistBcBook(
                            unpackDir = unpackDir,
                            manifest = manifest,
                            storedPackFile = sourceForCompile,
                            existingWork = latest,
                            isRecompile = true,
                        ).first
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        BanReadLog.w("RoomLibraryVault", "Recompile BCBOOK failed workId=${latest.workId}", e)
                        latest
                    } finally {
                        tempDir.deleteRecursively()
                    }
                }
                WorkFormat.TXT, WorkFormat.MD -> {
                    val ext = if (latest.format == WorkFormat.MD) "md" else "txt"
                    val detected = if (latest.format == WorkFormat.MD) DetectedFormat.MD else DetectedFormat.TXT
                    val origFile = resolveSafeExistingFile(latest.originalFilePath)
                        ?: resolveSafeExistingFile(File(filesRoot, "books/${latest.workId}.$ext").absolutePath)
                        ?: fallbackSourceFile?.takeIf { it.isFile && it.canRead() }
                        ?: return@withLock latest
                    val destFile = File(filesRoot, "books/${latest.workId}.$ext").apply { parentFile?.mkdirs() }
                    try {
                        if (!destFile.isFile) {
                            origFile.copyTo(destFile, overwrite = true)
                        }
                        val parsed = LocalBookInspector.inspectAndParseTextOrMarkdown(
                            file = destFile,
                            format = detected,
                            displayName = latest.title.ifBlank { destFile.name },
                        )
                        persistParsedTextWork(
                            workIdRaw = latest.workId,
                            sourceSha256Hex = latest.bookSourceSha256,
                            destFile = destFile,
                            parsed = parsed,
                            textFormat = latest.format,
                            existingWork = latest,
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        BanReadLog.w("RoomLibraryVault", "Recompile text/markdown failed workId=${latest.workId}", e)
                        latest
                    }
                }
                else -> latest
            }
        }
    }

    private fun needsRecompile(work: WorkEntity, requireCompiledOnDisk: Boolean): Boolean {
        if (work.parserVersion < CURRENT_REFLOW_PARSER_VERSION) return true
        if (!requireCompiledOnDisk) return false
        val opf = File(filesRoot, "compiled/${work.workId}/OEBPS/content.opf")
        return !opf.isFile
    }

    private fun isRecompilableFormat(format: WorkFormat): Boolean = format == WorkFormat.EPUB ||
        format == WorkFormat.BCBOOK ||
        format == WorkFormat.MOBI ||
        format == WorkFormat.AZW3 ||
        format == WorkFormat.TXT ||
        format == WorkFormat.MD

    private suspend fun persistParsedMobiWork(
        workIdRaw: String,
        sourceSha256Hex: String,
        destFile: File,
        parsed: LocalBookInspector.ParsedMobiResult,
        existingWork: WorkEntity?,
    ): WorkEntity {
        val resolvedProfile = resolveProfileSmart(parsed.subjects)
        val readProfileIdRaw = existingWork?.readProfileId ?: resolvedProfile.profile.readType.raw
        val literatureSubKindRaw = if (existingWork != null) {
            existingWork.literatureSubKind
        } else {
            resolvedProfile.subKind.ifBlank { null }
        }
        val clothColor = existingWork?.clothColor ?: profileRegistry.clothColor(workIdRaw)
        val effectiveTitle = existingWork?.title ?: parsed.title
        val effectiveAuthor = existingWork?.author ?: parsed.author
        val existingCoverValid = existingWork?.coverRel != null &&
            resolveVerifiedCoverFile(workIdRaw, existingWork.coverRel) != null
        val cover: Triple<String?, Int?, Int?>? = if (existingCoverValid) {
            Triple(existingWork!!.coverRel, existingWork.coverWidth, existingWork.coverHeight)
        } else {
            parsed.cover?.let { extracted ->
                val ext = extracted.formatExt.lowercase().ifBlank { "img" }
                persistCoverBytes(workIdRaw, "cover.$ext", extracted.bytes)?.let { (rel, _) ->
                    Triple(rel, extracted.width, extracted.height)
                }
            }
        }

        val logicalInputs = parsed.chapters.mapIndexed { idx, ch ->
            RoleAndSplit.LogicalChapterInput(
                originalOrdinal = idx + 1,
                n = ch.n,
                title = ch.title,
                role = ch.role,
                merged = false,
                sourceFiles = listOf(ch.fileName),
                contentSha256 = TextSanitizer.sha256Hex(ch.rawContentBytes),
                chars = ch.chars,
                blocks = ch.blocks,
            )
        }
        val finalized = RoleAndSplit.applyVirtualSplits(logicalInputs)
        val chaptersForResolution = finalized.map { ch ->
            val chOrd = ChapterOrdinal(ch.ordinal)
            ChapterForResolution(
                ordinal = ch.ordinal,
                title = ch.title,
                role = ch.role,
                sourceFiles = ch.sourceFiles,
                compiledHref = "OEBPS/ch_${chOrd.twoDigit()}.xhtml",
                blocks = ch.blocks,
                virtualSplitParentOrdinal = ch.virtualSplitParentOrdinal,
            )
        }
        val fnResolution = FootnoteResolver.resolveAll(workIdRaw, chaptersForResolution)
        val compiledRoot = File(filesRoot, "compiled/$workIdRaw")
        XhtmlBookCompiler.compile(
            compiledRoot = compiledRoot,
            input = XhtmlBookCompiler.CompileInput(
                workId = workIdRaw,
                title = effectiveTitle,
                author = effectiveAuthor,
                chapters = finalized,
                inlineTargets = fnResolution.inlineTargetByRefKey,
                images = parsed.images,
            ),
        )

        val modes = setOf(ReadingSurfaceMode.REFLOWABLE)
        val workEntity = WorkEntity(
            workId = workIdRaw,
            bookSourceSha256 = sourceSha256Hex,
            title = effectiveTitle,
            author = effectiveAuthor,
            subjectsJson = json.encodeToString(ListSerializer(String.serializer()), parsed.subjects),
            readProfileId = readProfileIdRaw,
            literatureSubKind = literatureSubKindRaw,
            profileSource = existingWork?.profileSource ?: WorkProfileSource.AUTO,
            clothColor = clothColor,
            coverRel = cover?.first,
            coverWidth = cover?.second,
            coverHeight = cover?.third,
            originalFilePath = destFile.absolutePath,
            compiledRootPath = compiledRoot.absolutePath,
            format = WorkFormat.fromStored(parsed.formatName),
            supportedModesJson = json.encodeToString(ListSerializer(ReadingSurfaceMode.serializer()), modes.toList()),
            isScannedPdf = false,
            blockVersion = 2,
            canonicalVersion = 1,
            addedAtMs = existingWork?.addedAtMs ?: System.currentTimeMillis(),
            parserVersion = CURRENT_REFLOW_PARSER_VERSION,
        )
        val rawHtmlIds = parsed.chapters.mapIndexed { idx, ch -> idx + 1 to ch.blockIdToHtmlIds }.toMap()
        val htmlIdsByChapter = finalized.associate { ch ->
            val origMap = rawHtmlIds[ch.originalOrdinal].orEmpty()
            val mappedHtmlIds = linkedMapOf<String, Set<String>>()
            for ((oldId, newPair) in ch.oldToNewBlockMap) {
                if (newPair.first == ch.ordinal) {
                    origMap[oldId]?.let { mappedHtmlIds[newPair.second] = it }
                }
            }
            ch.ordinal to mappedHtmlIds
        }
        val (chapterEntities, blockEntities) = toRoomEntities(workIdRaw, finalized, htmlIdsByChapter)
        dao.replaceWorkTree(workEntity, chapterEntities, blockEntities, fnResolution.entities)
        return workEntity
    }

    private suspend fun persistParsedTextWork(
        workIdRaw: String,
        sourceSha256Hex: String,
        destFile: File,
        parsed: TextBookParser.ParsedTextBook,
        textFormat: WorkFormat,
        existingWork: WorkEntity?,
    ): WorkEntity {
        val resolvedProfile = resolveProfileSmart(parsed.subjects)
        val readProfileIdRaw = existingWork?.readProfileId ?: resolvedProfile.profile.readType.raw
        val literatureSubKindRaw = if (existingWork != null) {
            existingWork.literatureSubKind
        } else {
            resolvedProfile.subKind.ifBlank { null }
        }
        val clothColor = existingWork?.clothColor ?: profileRegistry.clothColor(workIdRaw)
        val effectiveTitle = existingWork?.title ?: parsed.title
        val effectiveAuthor = existingWork?.author ?: parsed.author
        val logicalInputs = parsed.chapters.mapIndexed { idx, ch ->
            RoleAndSplit.LogicalChapterInput(
                originalOrdinal = idx + 1,
                n = ch.n,
                title = ch.title,
                role = ch.role,
                merged = false,
                sourceFiles = listOf(ch.fileName),
                contentSha256 = TextSanitizer.sha256Hex(ch.rawContentBytes),
                chars = ch.chars,
                blocks = ch.blocks,
            )
        }
        val finalized = RoleAndSplit.applyVirtualSplits(logicalInputs)
        val chaptersForResolution = finalized.map { ch ->
            val chOrd = ChapterOrdinal(ch.ordinal)
            ChapterForResolution(
                ordinal = ch.ordinal,
                title = ch.title,
                role = ch.role,
                sourceFiles = ch.sourceFiles,
                compiledHref = "OEBPS/ch_${chOrd.twoDigit()}.xhtml",
                blocks = ch.blocks,
                virtualSplitParentOrdinal = ch.virtualSplitParentOrdinal,
            )
        }
        val fnResolution = FootnoteResolver.resolveAll(workIdRaw, chaptersForResolution)
        val compiledRoot = File(filesRoot, "compiled/$workIdRaw")
        XhtmlBookCompiler.compile(
            compiledRoot = compiledRoot,
            input = XhtmlBookCompiler.CompileInput(
                workId = workIdRaw,
                title = effectiveTitle,
                author = effectiveAuthor,
                chapters = finalized,
                inlineTargets = fnResolution.inlineTargetByRefKey,
                images = emptyMap(),
            ),
        )
        val modes = setOf(ReadingSurfaceMode.REFLOWABLE)
        val workEntity = WorkEntity(
            workId = workIdRaw,
            bookSourceSha256 = sourceSha256Hex,
            title = effectiveTitle,
            author = effectiveAuthor,
            subjectsJson = json.encodeToString(ListSerializer(String.serializer()), parsed.subjects),
            readProfileId = readProfileIdRaw,
            literatureSubKind = literatureSubKindRaw,
            profileSource = existingWork?.profileSource ?: WorkProfileSource.AUTO,
            clothColor = clothColor,
            coverRel = existingWork?.coverRel,
            coverWidth = existingWork?.coverWidth,
            coverHeight = existingWork?.coverHeight,
            originalFilePath = destFile.absolutePath,
            compiledRootPath = compiledRoot.absolutePath,
            format = textFormat,
            supportedModesJson = json.encodeToString(ListSerializer(ReadingSurfaceMode.serializer()), modes.toList()),
            isScannedPdf = false,
            blockVersion = 2,
            canonicalVersion = 1,
            addedAtMs = existingWork?.addedAtMs ?: System.currentTimeMillis(),
            parserVersion = CURRENT_REFLOW_PARSER_VERSION,
        )
        val (chapterEntities, blockEntities) = toRoomEntities(workIdRaw, finalized)
        dao.replaceWorkTree(workEntity, chapterEntities, blockEntities, fnResolution.entities)
        return workEntity
    }

    private fun resolveSafeExistingFile(path: String): File? {
        if (path.isBlank()) return null
        val file = File(path)
        val rootCanonical = filesRootCanonicalPath ?: return null
        val fileCanonical = runCatching { file.canonicalFile.toPath() }.getOrNull() ?: return null
        return if (fileCanonical.startsWith(rootCanonical) && file.isFile && file.canRead()) file else null
    }

    private suspend fun compileAndPersistBcBook(
        unpackDir: File,
        manifest: BcBookManifest,
        storedPackFile: File,
        existingWork: WorkEntity?,
        isRecompile: Boolean,
    ): Pair<WorkEntity, String?> {
        val workIdRaw = if (isRecompile && existingWork != null) existingWork.workId else manifest.uid.raw
        val mdDir = File(unpackDir, "md")
        val sortedEntries = manifest.logicalChapters.sortedBy { it.ordinal.value }
        val hasNoteChapters = sortedEntries.any { it.chapterRole == ChapterRole.NOTES }
        val logicalInputs = sortedEntries.map { entry ->
            val parsedParts = entry.sourceFiles.map { rel ->
                val candidate = File(mdDir, rel)
                val mdCanonical = mdDir.canonicalFile.toPath()
                val candCanonical = candidate.canonicalFile.toPath()
                if (!candCanonical.startsWith(mdCanonical) || !candidate.isFile) {
                    throw AppFailureException(AppFailure.UnsupportedDrmOrFormat("Missing or unsafe chapter file: $rel"))
                }
                val rawText = candidate.readText(Charsets.UTF_8)
                MarkdownBlockParser.parse(
                    rawMarkdown = rawText,
                    fallbackTitle = entry.title,
                    chapterRoleHint = entry.chapterRole,
                    hasNoteChapters = hasNoteChapters,
                )
            }
            val combinedBlocks = RoleAndSplit.renumberBlocks(parsedParts.flatMap { it.blocks })
            val parsedChars = parsedParts.sumOf { it.nonSpaceChars }
            val firstTitle = parsedParts.firstOrNull { it.title.isNotBlank() }?.title.orEmpty()
            RoleAndSplit.LogicalChapterInput(
                originalOrdinal = entry.ordinal.value,
                n = entry.n,
                title = entry.title.ifBlank { firstTitle },
                role = entry.chapterRole,
                merged = entry.merged,
                sourceFiles = entry.sourceFiles,
                contentSha256 = entry.chapterContentSha256.sha256Hex,
                chars = maxOf(entry.chars, parsedChars),
                blocks = combinedBlocks,
            )
        }

        val finalizedChapters = RoleAndSplit.applyVirtualSplits(logicalInputs)
        val images = collectImages(File(unpackDir, "images"), File(mdDir, "images"))

        val chaptersForResolution = finalizedChapters.map { ch ->
            val chOrd = ChapterOrdinal(ch.ordinal)
            ChapterForResolution(
                ordinal = ch.ordinal,
                title = ch.title,
                role = ch.role,
                sourceFiles = ch.sourceFiles,
                compiledHref = "OEBPS/ch_${chOrd.twoDigit()}.xhtml",
                blocks = ch.blocks,
                virtualSplitParentOrdinal = ch.virtualSplitParentOrdinal,
            )
        }

        val fnResolution = FootnoteResolver.resolveAll(workIdRaw, chaptersForResolution)

        val effectiveTitle = existingWork?.title ?: manifest.title
        val effectiveAuthor = existingWork?.author ?: manifest.author
        val compiledRoot = File(filesRoot, "compiled/$workIdRaw")
        XhtmlBookCompiler.compile(
            compiledRoot = compiledRoot,
            input = XhtmlBookCompiler.CompileInput(
                workId = workIdRaw,
                title = effectiveTitle,
                author = effectiveAuthor,
                chapters = finalizedChapters,
                inlineTargets = fnResolution.inlineTargetByRefKey,
                images = images,
            ),
        )

        val unpackedCacheDir = File(unpackDir, "companion_cache")
        if (unpackedCacheDir.isDirectory) {
            val destCacheDir = File(filesRoot, "study_packs/$workIdRaw/companion_cache")
            if (!isRecompile || !destCacheDir.exists()) {
                if (destCacheDir.exists()) destCacheDir.deleteRecursively()
                destCacheDir.parentFile?.mkdirs()
                unpackedCacheDir.copyRecursively(destCacheDir, overwrite = true)
            }
        }

        val preserveOverride = existingWork?.profileSource == WorkProfileSource.USER_OVERRIDE
        val effectiveProfileId = if (preserveOverride) existingWork!!.readProfileId else manifest.readType.raw
        val effectiveSubKind = if (preserveOverride) existingWork!!.literatureSubKind else manifest.subKind.ifBlank { null }
        val effectiveProfileSource = if (preserveOverride) WorkProfileSource.USER_OVERRIDE else WorkProfileSource.DESKTOP

        val existingCoverFile = existingWork?.coverRel?.let { rel ->
            resolveVerifiedCoverFile(existingWork.workId, rel)
        }
        val (validatedCoverRel, coverWidth, coverHeight) = if (existingCoverFile != null) {
            if (existingWork!!.workId == workIdRaw) {
                Triple(existingWork.coverRel, existingWork.coverWidth, existingWork.coverHeight)
            } else {
                val migrated = runCatchingCancellable {
                    persistCoverBytes(workIdRaw, existingWork.coverRel!!, existingCoverFile.readBytes())
                }.logFailure("RoomLibraryVault", "migrateCoverBytes workId=$workIdRaw").getOrNull()
                if (migrated != null) {
                    Triple(migrated.first, existingWork.coverWidth, existingWork.coverHeight)
                } else {
                    extractAndPersistBcBookCover(
                        workIdRaw = workIdRaw,
                        unpackDir = unpackDir,
                        manifestCoverRel = manifest.coverRel,
                    )
                }
            }
        } else {
            extractAndPersistBcBookCover(
                workIdRaw = workIdRaw,
                unpackDir = unpackDir,
                manifestCoverRel = manifest.coverRel,
            )
        }

        val modes = setOf(ReadingSurfaceMode.REFLOWABLE)
        val effectiveOriginalPath = if (isRecompile && existingWork != null &&
            resolveSafeExistingFile(existingWork.originalFilePath) != null
        ) {
            existingWork.originalFilePath
        } else {
            storedPackFile.absolutePath
        }
        val workEntity = WorkEntity(
            workId = workIdRaw,
            bookSourceSha256 = manifest.bookSourceSha256.sha256Hex,
            title = effectiveTitle,
            author = effectiveAuthor,
            subjectsJson = json.encodeToString(ListSerializer(String.serializer()), manifest.subjects),
            readProfileId = effectiveProfileId,
            literatureSubKind = effectiveSubKind,
            profileSource = effectiveProfileSource,
            clothColor = existingWork?.clothColor ?: manifest.clothColor,
            coverRel = validatedCoverRel,
            coverWidth = coverWidth,
            coverHeight = coverHeight,
            originalFilePath = effectiveOriginalPath,
            compiledRootPath = compiledRoot.absolutePath,
            format = WorkFormat.BCBOOK,
            supportedModesJson = json.encodeToString(ListSerializer(ReadingSurfaceMode.serializer()), modes.toList()),
            isScannedPdf = false,
            blockVersion = manifest.blockVersion,
            canonicalVersion = manifest.canonicalVersion,
            addedAtMs = existingWork?.addedAtMs ?: System.currentTimeMillis(),
            parserVersion = CURRENT_REFLOW_PARSER_VERSION,
        )

        val supersededWorkId = if (isRecompile) null else existingWork?.workId?.takeIf { it != workIdRaw }
        val htmlIdsByChapter = chaptersForResolution.associate { it.ordinal to it.blockIdToHtmlIds }
        val (chapterEntities, blockEntities) = toRoomEntities(workIdRaw, finalizedChapters, htmlIdsByChapter)
        dao.replaceWorkTree(
            work = workEntity,
            chapters = chapterEntities,
            blocks = blockEntities,
            footnotes = fnResolution.entities,
            supersededWorkId = supersededWorkId,
        )

        if (supersededWorkId != null) {
            deleteWorkFilesOnDisk(
                workIdRaw = supersededWorkId,
                originalFilePath = existingWork?.originalFilePath?.takeIf {
                    runCatching { File(it).canonicalPath != storedPackFile.canonicalPath }.getOrDefault(false)
                },
            )
        }

        return workEntity to supersededWorkId
    }

    private suspend fun compileAndPersistEpub(
        workIdRaw: String,
        sourceSha256Hex: String,
        epubFile: File,
        existingWork: WorkEntity?,
    ): WorkEntity {
        val parsed = LocalBookInspector.parseEpub(epubFile)
        val resolvedProfile = resolveProfileSmart(parsed.subjects)
        val clothColor = existingWork?.clothColor ?: profileRegistry.clothColor(workIdRaw)

        val merged = RoleAndSplit.mergeTitlePages(parsed.chapters)
        val logicalInputs = merged.mapIndexed { idx, ch ->
            RoleAndSplit.LogicalChapterInput(
                originalOrdinal = idx + 1,
                n = ch.n,
                title = ch.title,
                role = ch.role,
                merged = ch.merged,
                sourceFiles = ch.sourceFiles,
                contentSha256 = ch.contentSha256,
                chars = ch.chars,
                blocks = ch.blocks,
            )
        }
        val finalized = RoleAndSplit.applyVirtualSplits(logicalInputs)

        val preSplitHtmlIds = linkedMapOf<Int, Map<String, Set<String>>>()
        merged.forEachIndexed { idx, ch ->
            if (ch.blockIdToHtmlIds.isNotEmpty()) {
                preSplitHtmlIds[idx + 1] = ch.blockIdToHtmlIds
            }
        }

        val chaptersForResolution = finalized.map { ch ->
            val chOrd = ChapterOrdinal(ch.ordinal)
            val origMap = preSplitHtmlIds[ch.originalOrdinal].orEmpty()
            val mappedHtmlIds = linkedMapOf<String, Set<String>>()
            for ((oldId, newPair) in ch.oldToNewBlockMap) {
                if (newPair.first == ch.ordinal) {
                    origMap[oldId]?.let { mappedHtmlIds[newPair.second] = it }
                }
            }
            ChapterForResolution(
                ordinal = ch.ordinal,
                title = ch.title,
                role = ch.role,
                sourceFiles = ch.sourceFiles,
                compiledHref = "OEBPS/ch_${chOrd.twoDigit()}.xhtml",
                blocks = ch.blocks,
                blockIdToHtmlIds = mappedHtmlIds,
                virtualSplitParentOrdinal = ch.virtualSplitParentOrdinal,
            )
        }

        val effectiveTitle = existingWork?.title ?: parsed.title
        val effectiveAuthor = existingWork?.author ?: parsed.author
        val fnResolution = FootnoteResolver.resolveAll(workIdRaw, chaptersForResolution)
        val compiledRoot = File(filesRoot, "compiled/$workIdRaw")
        XhtmlBookCompiler.compile(
            compiledRoot = compiledRoot,
            input = XhtmlBookCompiler.CompileInput(
                workId = workIdRaw,
                title = effectiveTitle,
                author = effectiveAuthor,
                chapters = finalized,
                inlineTargets = fnResolution.inlineTargetByRefKey,
                images = parsed.images,
            ),
        )

        val existingCoverValid = existingWork?.coverRel != null &&
            resolveVerifiedCoverFile(existingWork.workId, existingWork.coverRel) != null
        val (coverRel, coverWidth, coverHeight) = if (existingCoverValid) {
            Triple(existingWork!!.coverRel, existingWork.coverWidth, existingWork.coverHeight)
        } else {
            val extracted = parsed.cover?.let { cover ->
                persistCoverBytes(
                    workIdRaw = workIdRaw,
                    relPath = "cover.${cover.formatExt}",
                    bytes = cover.bytes,
                )?.let { (rel, _) -> Triple(rel, cover.width, cover.height) }
            }
            Triple(extracted?.first, extracted?.second, extracted?.third)
        }

        val modes = setOf(ReadingSurfaceMode.REFLOWABLE)
        val workEntity = WorkEntity(
            workId = workIdRaw,
            bookSourceSha256 = sourceSha256Hex,
            title = effectiveTitle,
            author = effectiveAuthor,
            subjectsJson = json.encodeToString(ListSerializer(String.serializer()), parsed.subjects),
            readProfileId = existingWork?.readProfileId ?: resolvedProfile.profile.readType.raw,
            literatureSubKind = if (existingWork != null) existingWork.literatureSubKind else resolvedProfile.subKind.ifBlank { null },
            profileSource = existingWork?.profileSource ?: WorkProfileSource.AUTO,
            clothColor = clothColor,
            coverRel = coverRel,
            coverWidth = coverWidth,
            coverHeight = coverHeight,
            originalFilePath = epubFile.absolutePath,
            compiledRootPath = compiledRoot.absolutePath,
            format = WorkFormat.EPUB,
            supportedModesJson = json.encodeToString(ListSerializer(ReadingSurfaceMode.serializer()), modes.toList()),
            isScannedPdf = false,
            blockVersion = 2,
            canonicalVersion = 1,
            addedAtMs = existingWork?.addedAtMs ?: System.currentTimeMillis(),
            parserVersion = CURRENT_REFLOW_PARSER_VERSION,
        )
        val htmlIdsByChapter = chaptersForResolution.associate { it.ordinal to it.blockIdToHtmlIds }
        val (chapterEntities, blockEntities) = toRoomEntities(workIdRaw, finalized, htmlIdsByChapter)
        dao.replaceWorkTree(workEntity, chapterEntities, blockEntities, fnResolution.entities)
        return workEntity
    }

    private fun queryContentResolverDisplayName(sourceUri: String): String? {
        if (!sourceUri.startsWith("content://")) return null
        return runCatching {
            context.contentResolver.query(
                Uri.parse(sourceUri),
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index < 0 || cursor.isNull(index)) null else cursor.getString(index)
            }
        }.getOrNull()
    }

    companion object {
        internal const val CURRENT_REFLOW_PARSER_VERSION = 5
        private const val MAX_CUSTOM_COVER_BYTES = ImageHeaderInspector.MAX_COVER_BYTES
        private val CLOTH_COLOR_RE = Regex("^#[0-9A-Fa-f]{6}$")
        private const val MAX_PDF_COVER_WIDTH_PX = 480

        fun create(
            context: Context,
            filesRoot: File,
            profileRegistry: ProfileRegistry,
            allowInMemory: Boolean,
            pdfCoverRenderer: PdfCoverRenderer = AndroidPdfCoverRenderer(),
        ): RoomLibraryVault {
            filesRoot.mkdirs()
            val db = LibraryDatabase.build(context, allowInMemory = allowInMemory)
            return RoomLibraryVault(
                context = context,
                filesRoot = filesRoot,
                profileRegistry = profileRegistry,
                db = db,
                pdfCoverRenderer = pdfCoverRenderer,
            )
        }
    }
}

private val OPAQUE_SAF_DOCUMENT_ID =
    Regex("^(?:msf|raw|document|primary|home):.*$", RegexOption.IGNORE_CASE)

internal fun decodePercentOnly(raw: String): String {
    if (!raw.contains('%')) return raw
    val out = StringBuilder(raw.length)
    val bytes = java.io.ByteArrayOutputStream()
    fun flushBytes() {
        if (bytes.size() > 0) {
            out.append(String(bytes.toByteArray(), Charsets.UTF_8))
            bytes.reset()
        }
    }
    var index = 0
    while (index < raw.length) {
        val ch = raw[index]
        if (ch == '%' && index + 2 < raw.length) {
            val hi = Character.digit(raw[index + 1], 16)
            val lo = Character.digit(raw[index + 2], 16)
            if (hi >= 0 && lo >= 0) {
                bytes.write((hi shl 4) or lo)
                index += 3
                continue
            }
        }
        flushBytes()
        out.append(ch)
        index++
    }
    flushBytes()
    return out.toString()
}

private fun lastPathSegment(value: String): String =
    value.substringAfterLast('/').substringAfterLast('\\')

private fun stripPdfExtension(value: String): String {
    val trimmed = value.trim()
    return if (trimmed.endsWith(".pdf", ignoreCase = true)) {
        trimmed.dropLast(4).trim()
    } else {
        trimmed
    }
}

internal fun cleanImportedPdfTitle(raw: String?): String? {
    if (raw == null) return null
    val decoded = decodePercentOnly(raw).trim()
    if (decoded.isEmpty()) return null
    val segment = stripPdfExtension(lastPathSegment(decoded))
    if (segment.isEmpty()) return null
    if (OPAQUE_SAF_DOCUMENT_ID.matches(segment)) return null
    return segment
}

internal fun resolveImportedPdfTitle(
    sourceUri: String,
    displayName: String?,
    contentResolverName: String?,
    pdfInfoTitle: String?,
    fallbackWorkId: String,
): String {
    cleanImportedPdfTitle(displayName)?.let { return it }
    cleanImportedPdfTitle(contentResolverName)?.let { return it }
    val decodedSegment = stripPdfExtension(lastPathSegment(decodePercentOnly(sourceUri.substringAfterLast('/'))))
    val segmentIsOpaque = decodedSegment.isNotEmpty() &&
        (OPAQUE_SAF_DOCUMENT_ID.matches(decodedSegment) || decodedSegment.all { it.isDigit() })
    if (decodedSegment.isNotEmpty() && !segmentIsOpaque) return decodedSegment
    cleanImportedPdfTitle(pdfInfoTitle)?.let { return it }
    return fallbackWorkId
}
