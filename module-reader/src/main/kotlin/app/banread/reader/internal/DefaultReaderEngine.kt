package app.banread.reader.internal

import androidx.room.withTransaction
import app.banread.model.AnnotationTokens
import app.banread.model.AppFailure
import app.banread.model.AppFailureException
import app.banread.model.BlockId
import app.banread.model.BookRendererPort
import app.banread.model.BookSearchHit
import app.banread.model.ChapterOrdinal
import app.banread.model.DeviceId
import app.banread.model.DeviceProgressShard
import app.banread.model.LibraryVault
import app.banread.model.NoteLogEntry
import app.banread.model.ReaderEngine
import app.banread.model.ReaderSessionHandle
import app.banread.model.ReaderSessionState
import app.banread.model.ReaderTheme
import app.banread.model.ReadingAnchor
import app.banread.model.ReadingSurfaceMode
import app.banread.model.TextQuote
import app.banread.model.TypographyProfile
import app.banread.model.WorkId
import app.banread.model.observability.BanReadLog
import app.banread.model.observability.logFailure
import app.banread.model.observability.runCatchingCancellable
import app.banread.reader.FoliateWebAdapter
import app.banread.reader.PaginationMode
import app.banread.reader.RegisteredFont
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.Closeable
import java.io.File
import java.util.UUID

internal class DefaultReaderEngine(
    private val filesRoot: File,
    private val libraryVault: LibraryVault,
    private val reflowRendererPort: BookRendererPort,
    private val pdfRendererPort: BookRendererPort,
    private val db: ReaderDatabase,
    private val deviceId: DeviceId,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    collectorDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
    private val ownsDatabase: Boolean = false,
    private val progressDebounceMs: Long = DEFAULT_PROGRESS_DEBOUNCE_MS,
    private val onLocalWorkStatePersisted: (WorkId) -> Unit = {},
) : ReaderEngine, Closeable {

    constructor(
        filesRoot: File,
        libraryVault: LibraryVault,
        rendererPort: BookRendererPort,
        db: ReaderDatabase,
        deviceId: DeviceId,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
        collectorDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
        ownsDatabase: Boolean = false,
        progressDebounceMs: Long = DEFAULT_PROGRESS_DEBOUNCE_MS,
        onLocalWorkStatePersisted: (WorkId) -> Unit = {},
    ) : this(
        filesRoot = filesRoot,
        libraryVault = libraryVault,
        reflowRendererPort = rendererPort,
        pdfRendererPort = rendererPort,
        db = db,
        deviceId = deviceId,
        ioDispatcher = ioDispatcher,
        collectorDispatcher = collectorDispatcher,
        ownsDatabase = ownsDatabase,
        progressDebounceMs = progressDebounceMs,
        onLocalWorkStatePersisted = onLocalWorkStatePersisted,
    )

    private val dao = db.readerDao()
    private val mutex = Mutex()
    private val ioWriteMutex = Mutex()
    private val engineScope = CoroutineScope(SupervisorJob() + collectorDispatcher)
    private var locationCollectorJob: Job? = null

    private val pendingProgressLock = Any()
    private val pendingProgressByWork = linkedMapOf<String, PendingProgressWrite>()
    private val pendingDebounceJobs = linkedMapOf<String, Job>()
    private var nextProgressSeq: Long = 0L

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val _activeState = MutableStateFlow(ReaderSessionState())
    override val activeState: StateFlow<ReaderSessionState> = _activeState.asStateFlow()

    private var currentTypography = TypographyProfile(
        fontFamily = "Noto Serif CJK SC",
        fontSizeSp = 18f,
        lineHeightMultiplier = 1.6f,
        paragraphSpacingDp = 12f,
        horizontalMarginDp = 20f,
        squeezeChinesePunctuation = true,
    )
    private var currentTheme = ReaderTheme.PAPER_LIGHT
    private var currentPaginationMode: PaginationMode? = null
    private var currentSystemFontScale: Float = 1f
    private var hasPushedInitialStyles = false
    private var cachedFonts: List<RegisteredFont>? = null

    override suspend fun open(
        workId: WorkId,
        modePreference: ReadingSurfaceMode,
    ): ReaderSessionHandle {
        val outline = libraryVault.getWorkOutline(workId)
        val availability = probeSurfaceAvailability(workId)

        val effectiveMode = when {
            modePreference == ReadingSurfaceMode.REFLOWABLE && availability.hasReflowable ->
                ReadingSurfaceMode.REFLOWABLE
            modePreference == ReadingSurfaceMode.PDF_FIXED && availability.hasPdfFixed ->
                ReadingSurfaceMode.PDF_FIXED
            availability.hasReflowable -> ReadingSurfaceMode.REFLOWABLE
            availability.hasPdfFixed -> ReadingSurfaceMode.PDF_FIXED
            else -> throw AppFailureException(
                AppFailure.UnsupportedDrmOrFormat("No compiled XHTML or PDF asset found for ${workId.raw}"),
            )
        }

        var flushedWorks: List<WorkId> = emptyList()
        return try {
            mutex.withLock {
                flushedWorks = flushPendingProgressInternal()
                cachedFonts = null
                val saved = withContext(ioDispatcher) { dao.findProgress(workId.raw) }
                val resolvedInitial: ReadingAnchor

                if (saved != null) {
                    val savedCursor = decodeAnchor(saved.cursorJson)
                    val savedMode = runCatching { ReadingSurfaceMode.valueOf(saved.surfaceMode) }
                        .logFailure("DefaultReaderEngine", "parse saved surfaceMode=${saved.surfaceMode}")
                        .getOrDefault(effectiveMode)
                    val allOrdinals = (outline.bodyChapters + outline.notesChapters + outline.frontBackChapters)
                        .map { it.ordinal }
                        .toSet()
                    val firstChapterOrd = outline.bodyChapters.firstOrNull()?.ordinal
                        ?: (outline.frontBackChapters + outline.notesChapters)
                            .minByOrNull { it.ordinal }?.ordinal
                        ?: ChapterOrdinal(1)
                    val cursorOrdValid = allOrdinals.isEmpty() || savedCursor.ordinal in allOrdinals
                    resolvedInitial = if (savedMode == effectiveMode && cursorOrdValid) {
                        savedCursor
                    } else {
                        val targetOrd = if (cursorOrdValid) savedCursor.ordinal else firstChapterOrd
                        adaptAnchorForMode(workId, targetOrd, effectiveMode)
                    }
                } else {
                    val firstChapterOrd = outline.bodyChapters.firstOrNull()?.ordinal
                        ?: (outline.frontBackChapters + outline.notesChapters)
                            .minByOrNull { it.ordinal }?.ordinal
                        ?: ChapterOrdinal(1)
                    resolvedInitial = adaptAnchorForMode(workId, firstChapterOrd, effectiveMode)
                }

                val existingNotes = withContext(ioDispatcher) {
                    dao.getActiveAnnotations(workId.raw).map { it.toDomain() }
                }
                val assetRoot = assetRootForMode(workId, effectiveMode, availability)
                val targetRenderer = rendererFor(effectiveMode)

                // Load before mutating _activeState or replacing locationCollectorJob so cancellation/failure leaves no torn state.
                targetRenderer.load(assetRoot, resolvedInitial)
                if (saved == null) {
                    withContext(ioDispatcher) {
                        dao.upsertProgress(
                            ReadingProgressEntity(
                                workId = workId.raw,
                                surfaceMode = effectiveMode.name,
                                cursorJson = encodeAnchor(resolvedInitial),
                                updatedAtMs = System.currentTimeMillis(),
                            ),
                        )
                    }
                }
                _activeState.value = ReaderSessionState(
                    workId = workId,
                    mode = effectiveMode,
                    currentCursor = resolvedInitial,
                )
                startCollectingLocationEvents(workId, effectiveMode, targetRenderer)
                pushStylesToRendererLocked(effectiveMode)
                if (existingNotes.isNotEmpty()) {
                    targetRenderer.renderDecorations(existingNotes.filterNotBookmarks())
                }

                ReaderSessionHandle(
                    workId = workId,
                    mode = effectiveMode,
                    initialAnchor = resolvedInitial,
                )
            }
        } finally {
            flushedWorks.forEach(::notifyLocalWorkStatePersisted)
        }
    }

    override suspend fun switchPdfSurface(
        workId: WorkId,
        targetMode: ReadingSurfaceMode,
    ): Result<Unit> {
        val availability = probeSurfaceAvailability(workId)
        val targetSupported = when (targetMode) {
            ReadingSurfaceMode.REFLOWABLE -> availability.hasReflowable
            ReadingSurfaceMode.PDF_FIXED -> availability.hasPdfFixed
        }
        if (!targetSupported) {
            return Result.failure(
                AppFailureException(
                    AppFailure.UnsupportedDrmOrFormat(
                        "Surface mode $targetMode is not available for ${workId.raw}",
                    ),
                ),
            )
        }

        mutex.withLock {
            flushPendingProgressInternal()
            val saved = withContext(ioDispatcher) { dao.findProgress(workId.raw) }
            val isActive = _activeState.value.workId == workId
            val currentOrd = if (isActive) {
                _activeState.value.currentCursor?.ordinal
            } else {
                saved?.let { decodeAnchor(it.cursorJson).ordinal }
            } ?: ChapterOrdinal(1)

            val newAnchor = adaptAnchorForMode(workId, currentOrd, targetMode)
            if (isActive) {
                val assetRoot = assetRootForMode(workId, targetMode, availability)
                val targetRenderer = rendererFor(targetMode)
                val activeNotes = withContext(ioDispatcher) {
                    dao.getActiveAnnotations(workId.raw).map { it.toDomain() }
                }
                targetRenderer.load(assetRoot, newAnchor)
                _activeState.value = _activeState.value.copy(
                    mode = targetMode,
                    currentCursor = newAnchor,
                )
                startCollectingLocationEvents(workId, targetMode, targetRenderer)
                withContext(ioDispatcher) {
                    dao.upsertProgress(
                        ReadingProgressEntity(
                            workId = workId.raw,
                            surfaceMode = targetMode.name,
                            cursorJson = encodeAnchor(newAnchor),
                            updatedAtMs = System.currentTimeMillis(),
                        ),
                    )
                }
                pushStylesToRendererLocked(targetMode)
                if (activeNotes.isNotEmpty()) {
                    targetRenderer.renderDecorations(activeNotes.filterNotBookmarks())
                }
            } else {
                withContext(ioDispatcher) {
                    dao.upsertProgress(
                        ReadingProgressEntity(
                            workId = workId.raw,
                            surfaceMode = targetMode.name,
                            cursorJson = encodeAnchor(newAnchor),
                            updatedAtMs = System.currentTimeMillis(),
                        ),
                    )
                }
            }
        }
        return Result.success(Unit)
    }

    override suspend fun goTo(anchor: ReadingAnchor, highlightPulseMs: Long) {
        mutex.withLock {
            val current = _activeState.value
            val activeWorkId = current.workId ?: return@withLock
            val targetRenderer = rendererFor(current.mode)
            if (highlightPulseMs > 0L && targetRenderer is FoliateWebAdapter) {
                targetRenderer.navigateWithPulse(anchor, highlightPulseMs)
            } else {
                targetRenderer.navigate(anchor)
            }
            applyCursorObservationLocked(activeWorkId, current.mode, anchor)
        }
    }

    override suspend fun applyTypography(profile: TypographyProfile) {
        mutex.withLock {
            if (hasPushedInitialStyles && currentTypography == profile) return@withLock
            currentTypography = profile
            pushStylesToRendererLocked(_activeState.value.mode)
        }
    }

    override suspend fun applyTheme(theme: ReaderTheme) {
        mutex.withLock {
            if (hasPushedInitialStyles && currentTheme == theme) return@withLock
            currentTheme = theme
            pushStylesToRendererLocked(_activeState.value.mode)
        }
    }

    override suspend fun applyAppearance(
        theme: ReaderTheme,
        profile: TypographyProfile,
        paginationMode: PaginationMode?,
    ) {
        mutex.withLock {
            val effectiveMode = paginationMode ?: currentPaginationMode
            val unchanged = hasPushedInitialStyles &&
                currentTheme == theme &&
                currentTypography == profile &&
                currentPaginationMode == effectiveMode
            if (unchanged) return@withLock
            currentTheme = theme
            currentTypography = profile
            currentPaginationMode = effectiveMode
            pushStylesToRendererLocked(_activeState.value.mode)
        }
    }

    override suspend fun applySystemFontScale(fontScale: Float) {
        mutex.withLock {
            val normalized = if (fontScale.isFinite()) fontScale.coerceIn(0.8f, 2.0f) else 1f
            if (kotlin.math.abs(normalized - currentSystemFontScale) <= 0.005f) return@withLock
            currentSystemFontScale = normalized
            if (hasPushedInitialStyles && _activeState.value.mode == ReadingSurfaceMode.REFLOWABLE) {
                pushStylesToRendererLocked(ReadingSurfaceMode.REFLOWABLE)
            }
        }
    }

    override suspend fun flushPendingProgress() {
        val flushed = flushPendingProgressInternal()
        flushed.forEach(::notifyLocalWorkStatePersisted)
    }

    override suspend fun invalidateFontCache() {
        mutex.withLock {
            cachedFonts = null
        }
    }

    override suspend fun saveAnnotation(
        workId: WorkId,
        anchor: ReadingAnchor,
        colorToken: String,
        comment: String,
    ) {
        val now = System.currentTimeMillis()
        val entity = AnnotationEntity(
            noteId = UUID.randomUUID().toString(),
            workId = workId.raw,
            deviceId = deviceId.raw,
            anchorJson = encodeAnchor(anchor),
            colorToken = colorToken,
            comment = comment,
            updatedAtMs = now,
            deletedAtMs = null,
        )
        mutex.withLock {
            val loaded = withContext(ioDispatcher) {
                dao.upsertAnnotation(entity)
                dao.getActiveAnnotations(workId.raw).map { it.toDomain() }
            }
            val current = _activeState.value
            if (current.workId == workId) {
                rendererFor(current.mode).renderDecorations(loaded.filterNotBookmarks())
            }
        }
        notifyLocalWorkStatePersisted(workId)
    }

    override suspend fun snapshotProgress(workId: WorkId): DeviceProgressShard? = mutex.withLock {
        val pending = synchronized(pendingProgressLock) { pendingProgressByWork[workId.raw] }
        val current = _activeState.value
        if (current.workId == workId && current.currentCursor != null) {
            val ts = pending?.updatedAtMs
                ?: withContext(ioDispatcher) { dao.findProgress(workId.raw) }?.updatedAtMs
                ?: System.currentTimeMillis()
            return@withLock DeviceProgressShard(
                workId = workId,
                deviceId = deviceId,
                cursor = current.currentCursor!!,
                updatedAtEpochMs = ts,
            )
        }
        if (pending != null) {
            return@withLock DeviceProgressShard(
                workId = workId,
                deviceId = deviceId,
                cursor = pending.anchor,
                updatedAtEpochMs = pending.updatedAtMs,
            )
        }
        val saved = withContext(ioDispatcher) { dao.findProgress(workId.raw) } ?: return@withLock null
        return@withLock DeviceProgressShard(
            workId = workId,
            deviceId = deviceId,
            cursor = decodeAnchor(saved.cursorJson),
            updatedAtEpochMs = saved.updatedAtMs,
        )
    }

    override suspend fun mergeRemoteProgress(
        workId: WorkId,
        remoteProgress: DeviceProgressShard,
        force: Boolean,
    ): Boolean = mutex.withLock {
        val saved = withContext(ioDispatcher) { dao.findProgress(workId.raw) }
        if (!force && saved != null && remoteProgress.updatedAtEpochMs <= saved.updatedAtMs) {
            return@withLock false
        }
        val mode = when (remoteProgress.cursor) {
            is ReadingAnchor.PdfPage -> ReadingSurfaceMode.PDF_FIXED
            else -> ReadingSurfaceMode.REFLOWABLE
        }
        val effectiveTs = if (force) maxOf(remoteProgress.updatedAtEpochMs, System.currentTimeMillis()) else remoteProgress.updatedAtEpochMs
        val pendingJob = synchronized(pendingProgressLock) {
            pendingProgressByWork.remove(workId.raw)
            pendingDebounceJobs.remove(workId.raw)
        }
        pendingJob?.cancel()
        withContext(ioDispatcher) {
            dao.upsertProgress(
                ReadingProgressEntity(
                    workId = workId.raw,
                    surfaceMode = mode.name,
                    cursorJson = encodeAnchor(remoteProgress.cursor),
                    updatedAtMs = effectiveTs,
                ),
            )
        }
        val current = _activeState.value
        if (current.workId == workId) {
            _activeState.value = current.copy(currentCursor = remoteProgress.cursor)
            rendererFor(current.mode).navigate(remoteProgress.cursor)
        }
        true
    }

    override fun observeAllProgress(): Flow<List<DeviceProgressShard>> =
        dao.observeAllProgress()
            .map { rows -> mergeProgressRows(rows) }
            .flowOn(ioDispatcher)

    override suspend fun listAllProgress(): List<DeviceProgressShard> = withContext(ioDispatcher) {
        mergeProgressRows(dao.listAllProgress())
    }

    private fun mergeProgressRows(rows: List<ReadingProgressEntity>): List<DeviceProgressShard> {
        val merged = LinkedHashMap<String, DeviceProgressShard>()
        for (row in rows) {
            val shard = runCatching {
                DeviceProgressShard(
                    workId = WorkId(row.workId),
                    deviceId = deviceId,
                    cursor = decodeAnchor(row.cursorJson),
                    updatedAtEpochMs = row.updatedAtMs,
                )
            }.logFailure("DefaultReaderEngine", "decode progress anchor workId=${row.workId}")
                .getOrNull() ?: continue
            merged[row.workId] = shard
        }
        val pending = synchronized(pendingProgressLock) { pendingProgressByWork.values.toList() }
        for (write in pending) {
            val existing = merged[write.workId.raw]
            if (existing == null || write.updatedAtMs >= existing.updatedAtEpochMs) {
                merged[write.workId.raw] = DeviceProgressShard(
                    workId = write.workId,
                    deviceId = deviceId,
                    cursor = write.anchor,
                    updatedAtEpochMs = write.updatedAtMs,
                )
            }
        }
        return merged.values.sortedByDescending { it.updatedAtEpochMs }
    }

    override suspend fun listNoteLogEntries(workId: WorkId, includeDeleted: Boolean): List<NoteLogEntry> =
        withContext(ioDispatcher) {
            val rows = if (includeDeleted) {
                dao.getAllAnnotations(workId.raw)
            } else {
                dao.getActiveAnnotations(workId.raw)
            }
            rows.map { it.toDomain() }
        }

    override suspend fun mergeRemoteAnnotations(workId: WorkId, entries: List<NoteLogEntry>): Int {
        if (entries.isEmpty()) {
            return withContext(ioDispatcher) { dao.getActiveAnnotations(workId.raw).size }
        }
        return mutex.withLock {
            val activeNotes = withContext(ioDispatcher) {
                for (remote in entries) {
                    val existing = dao.findAnnotation(workId.raw, remote.noteId)
                    val shouldApply = when {
                        existing == null -> true
                        remote.updatedAtEpochMs > existing.updatedAtMs -> true
                        remote.updatedAtEpochMs < existing.updatedAtMs -> false
                        remote.deletedAtEpochMs != null && existing.deletedAtMs == null -> true
                        remote.deletedAtEpochMs == null && existing.deletedAtMs != null -> false
                        else -> remote.deviceId.raw > existing.deviceId
                    }
                    if (shouldApply) {
                        dao.upsertAnnotation(
                            AnnotationEntity(
                                noteId = remote.noteId,
                                workId = workId.raw,
                                deviceId = remote.deviceId.raw,
                                anchorJson = encodeAnchor(remote.anchor),
                                colorToken = remote.colorToken,
                                comment = remote.comment,
                                updatedAtMs = remote.updatedAtEpochMs,
                                deletedAtMs = remote.deletedAtEpochMs,
                            ),
                        )
                    }
                }
                dao.getActiveAnnotations(workId.raw).map { it.toDomain() }
            }
            val current = _activeState.value
            if (current.workId == workId) {
                rendererFor(current.mode).renderDecorations(activeNotes.filterNotBookmarks())
            }
            activeNotes.size
        }
    }

    override suspend fun deleteAnnotation(workId: WorkId, noteId: String) {
        var deleted = false
        mutex.withLock {
            val now = System.currentTimeMillis()
            val activeNotes = withContext(ioDispatcher) {
                val existing = dao.findAnnotation(workId.raw, noteId)
                if (existing != null && existing.deletedAtMs == null) {
                    dao.upsertAnnotation(
                        existing.copy(
                            deviceId = deviceId.raw,
                            updatedAtMs = maxOf(now, existing.updatedAtMs + 1L),
                            deletedAtMs = now,
                        ),
                    )
                    deleted = true
                }
                dao.getActiveAnnotations(workId.raw).map { it.toDomain() }
            }
            val current = _activeState.value
            if (current.workId == workId) {
                rendererFor(current.mode).renderDecorations(activeNotes.filterNotBookmarks())
            }
        }
        if (deleted) {
            notifyLocalWorkStatePersisted(workId)
        }
    }

    override suspend fun updateAnnotation(
        workId: WorkId,
        noteId: String,
        colorToken: String,
        comment: String,
    ): Boolean {
        val updated = mutex.withLock {
            val now = System.currentTimeMillis()
            val activeNotes = withContext(ioDispatcher) {
                val existing = dao.findAnnotation(workId.raw, noteId)
                if (existing == null || existing.deletedAtMs != null) {
                    null
                } else {
                    dao.upsertAnnotation(
                        existing.copy(
                            deviceId = deviceId.raw,
                            colorToken = colorToken,
                            comment = comment,
                            updatedAtMs = maxOf(now, existing.updatedAtMs + 1L),
                        ),
                    )
                    dao.getActiveAnnotations(workId.raw).map { it.toDomain() }
                }
            } ?: return@withLock false
            val current = _activeState.value
            if (current.workId == workId) {
                rendererFor(current.mode).renderDecorations(activeNotes.filterNotBookmarks())
            }
            true
        }
        if (updated) {
            notifyLocalWorkStatePersisted(workId)
        }
        return updated
    }

    override suspend fun searchInBook(workId: WorkId, query: String, limit: Int): List<BookSearchHit> {
        val needle = query.trim()
        if (needle.isEmpty() || limit <= 0) return emptyList()
        val active = _activeState.value
        val renderer = rendererFor(active.mode)
        if (renderer is FoliateWebAdapter && active.workId == workId) {
            val foliateHits = renderer.searchInBook(needle, limit)
            if (!foliateHits.isNullOrEmpty()) {
                val titles = runCatching { libraryVault.getWorkOutline(workId) }.getOrNull()
                    ?.let { outline ->
                        (outline.bodyChapters + outline.notesChapters + outline.frontBackChapters)
                            .associate { it.ordinal to it.title }
                    }
                    .orEmpty()
                return foliateHits.map { hit ->
                    if (hit.chapterTitle.isBlank()) {
                        hit.copy(chapterTitle = titles[hit.ordinal].orEmpty())
                    } else {
                        hit
                    }
                }
            }
        }
        return libraryVault.searchBlocks(workId, needle, limit)
    }

    private fun List<NoteLogEntry>.filterNotBookmarks(): List<NoteLogEntry> =
        filterNot { AnnotationTokens.isBookmark(it.colorToken) }

    override suspend fun migrateWorkState(fromWorkId: WorkId, toWorkId: WorkId) {
        if (fromWorkId == toWorkId) return
        mutex.withLock {
            flushPendingProgressInternal()
            withContext(ioDispatcher) {
                db.withTransaction {
                    val oldProgress = dao.findProgress(fromWorkId.raw)
                    val targetProgress = dao.findProgress(toWorkId.raw)
                    if (oldProgress != null) {
                        val mergedProgress = if (targetProgress == null || oldProgress.updatedAtMs >= targetProgress.updatedAtMs) {
                            oldProgress.copy(workId = toWorkId.raw)
                        } else {
                            targetProgress
                        }
                        dao.upsertProgress(mergedProgress)
                        dao.deleteProgress(fromWorkId.raw)
                    }
                    val oldNotes = dao.getAllAnnotations(fromWorkId.raw)
                    for (note in oldNotes) {
                        val existingTarget = dao.findAnnotation(toWorkId.raw, note.noteId)
                        val shouldApply = when {
                            existingTarget == null -> true
                            note.updatedAtMs > existingTarget.updatedAtMs -> true
                            note.updatedAtMs < existingTarget.updatedAtMs -> false
                            note.deletedAtMs != null && existingTarget.deletedAtMs == null -> true
                            note.deletedAtMs == null && existingTarget.deletedAtMs != null -> false
                            else -> note.deviceId > existingTarget.deviceId
                        }
                        if (shouldApply) {
                            dao.upsertAnnotation(note.copy(workId = toWorkId.raw))
                        }
                    }
                    dao.deleteAnnotationsForWork(fromWorkId.raw)
                }
            }
            val current = _activeState.value
            if (current.workId == fromWorkId) {
                _activeState.value = current.copy(workId = toWorkId)
            }
        }
    }

    override suspend fun deleteWorkState(workId: WorkId) {
        mutex.withLock {
            val workIdRaw = workId.raw
            val jobToCancel = synchronized(pendingProgressLock) {
                pendingProgressByWork.remove(workIdRaw)
                pendingDebounceJobs.remove(workIdRaw)
            }
            jobToCancel?.cancel()
            ioWriteMutex.withLock {
                withContext(ioDispatcher) {
                    dao.deleteProgress(workIdRaw)
                    dao.deleteAnnotationsForWork(workIdRaw)
                }
            }
            if (_activeState.value.workId == workId) {
                locationCollectorJob?.cancel()
                locationCollectorJob = null
                _activeState.value = ReaderSessionState()
            }
        }
    }

    private fun rendererFor(mode: ReadingSurfaceMode): BookRendererPort = when (mode) {
        ReadingSurfaceMode.PDF_FIXED -> pdfRendererPort
        ReadingSurfaceMode.REFLOWABLE -> reflowRendererPort
    }

    private fun startCollectingLocationEvents(
        workId: WorkId,
        mode: ReadingSurfaceMode,
        renderer: BookRendererPort,
    ) {
        locationCollectorJob?.cancel()
        locationCollectorJob = engineScope.launch(start = CoroutineStart.UNDISPATCHED) {
            renderer.locationEvents.collect { observedAnchor ->
                applyCursorObservation(workId, mode, observedAnchor)
            }
        }
    }

    private suspend fun applyCursorObservation(
        workId: WorkId,
        mode: ReadingSurfaceMode,
        anchor: ReadingAnchor,
    ) {
        mutex.withLock {
            applyCursorObservationLocked(workId, mode, anchor)
        }
    }

    private fun applyCursorObservationLocked(
        workId: WorkId,
        mode: ReadingSurfaceMode,
        anchor: ReadingAnchor,
    ) {
        val current = _activeState.value
        if (current.workId != workId || current.mode != mode) return

        _activeState.value = current.copy(
            currentCursor = anchor,
        )
        scheduleDebouncedProgressPersist(workId, mode, anchor)
    }

    private fun scheduleDebouncedProgressPersist(
        workId: WorkId,
        mode: ReadingSurfaceMode,
        anchor: ReadingAnchor,
    ) {
        val workIdRaw = workId.raw
        val now = System.currentTimeMillis()
        val prevJob: Job?
        synchronized(pendingProgressLock) {
            val seq = ++nextProgressSeq
            pendingProgressByWork[workIdRaw] = PendingProgressWrite(
                workId = workId,
                mode = mode,
                anchor = anchor,
                updatedAtMs = now,
                seq = seq,
            )
            prevJob = pendingDebounceJobs.remove(workIdRaw)
            pendingDebounceJobs[workIdRaw] = engineScope.launch {
                if (progressDebounceMs > 0L) {
                    delay(progressDebounceMs)
                }
                val flushedWork = flushWorkProgress(workIdRaw)
                if (flushedWork != null) {
                    notifyLocalWorkStatePersisted(flushedWork)
                }
            }
        }
        prevJob?.cancel()
    }

    private suspend fun flushPendingProgressInternal(): List<WorkId> {
        val workIdsToFlush: List<String>
        val jobsToCancel: List<Job>
        synchronized(pendingProgressLock) {
            workIdsToFlush = pendingProgressByWork.keys.toList()
            jobsToCancel = pendingDebounceJobs.values.toList()
            pendingDebounceJobs.clear()
        }
        jobsToCancel.forEach { it.cancel() }
        val flushed = mutableListOf<WorkId>()
        for (workIdRaw in workIdsToFlush) {
            flushWorkProgress(workIdRaw)?.let { flushed += it }
        }
        return flushed
    }

    private suspend fun flushWorkProgress(workIdRaw: String): WorkId? =
        ioWriteMutex.withLock {
            val snapshot = synchronized(pendingProgressLock) {
                pendingProgressByWork[workIdRaw]
            } ?: return@withLock null

            val cursorJson = encodeAnchor(snapshot.anchor)
            withContext(ioDispatcher) {
                dao.upsertProgress(
                    ReadingProgressEntity(
                        workId = snapshot.workId.raw,
                        surfaceMode = snapshot.mode.name,
                        cursorJson = cursorJson,
                        updatedAtMs = snapshot.updatedAtMs,
                    ),
                )
            }

            synchronized(pendingProgressLock) {
                val latest = pendingProgressByWork[workIdRaw]
                if (latest != null && latest.seq == snapshot.seq) {
                    pendingProgressByWork.remove(workIdRaw)
                }
            }
            snapshot.workId
        }

    private fun notifyLocalWorkStatePersisted(workId: WorkId) {
        try {
            onLocalWorkStatePersisted(workId)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            BanReadLog.w("DefaultReaderEngine", "onLocalWorkStatePersisted callback failed workId=${workId.raw}", t)
        }
    }

    private suspend fun loadRegisteredFontsCached(): List<RegisteredFont> {
        val cached = cachedFonts
        if (cached != null) {
            val family = currentTypography.fontFamily
            if (family in BUILTIN_FONT_FAMILIES || cached.any { it.cssFontFamily == family }) {
                return cached
            }
        }
        val loaded = withContext(ioDispatcher) {
            dao.listFonts().map { entity ->
                val fileName = File(entity.filePath).name
                RegisteredFont(
                    fontId = entity.fontId,
                    displayName = entity.displayName,
                    cssFontFamily = entity.displayName,
                    assetUrl = "https://appassets.androidplatform.net/user-fonts/$fileName",
                )
            }
        }
        cachedFonts = loaded
        return loaded
    }

    private suspend fun pushStylesToRendererLocked(mode: ReadingSurfaceMode) {
        val registeredFonts = loadRegisteredFontsCached()
        val css = ReaderCssGenerator.generate(
            typography = currentTypography,
            theme = currentTheme,
            alignment = currentTypography.textAlignment,
            registeredFonts = registeredFonts,
            systemFontScale = currentSystemFontScale,
        )
        val targetRenderer = rendererFor(mode)
        if (targetRenderer is FoliateWebAdapter) {
            targetRenderer.setThemeContext(currentTheme)
            targetRenderer.setHorizontalMarginDp(currentTypography.horizontalMarginDp)
            currentPaginationMode?.let { targetRenderer.setPaginationModeContext(it) }
        }
        hasPushedInitialStyles = true
        targetRenderer.updateStyles(css)
    }

    override fun close() {
        locationCollectorJob?.cancel()
        locationCollectorJob = null
        val remaining = synchronized(pendingProgressLock) {
            pendingDebounceJobs.values.forEach { it.cancel() }
            pendingDebounceJobs.clear()
            pendingProgressByWork.values.toList().also { pendingProgressByWork.clear() }
        }
        val persistedWorks: List<WorkId> = if (remaining.isNotEmpty()) {
            runCatching {
                runBlocking {
                    withContext(ioDispatcher) {
                        ioWriteMutex.withLock {
                            val written = LinkedHashSet<WorkId>()
                            for (item in remaining) {
                                dao.upsertProgress(
                                    ReadingProgressEntity(
                                        workId = item.workId.raw,
                                        surfaceMode = item.mode.name,
                                        cursorJson = encodeAnchor(item.anchor),
                                        updatedAtMs = item.updatedAtMs,
                                    ),
                                )
                                written += item.workId
                            }
                            written.toList()
                        }
                    }
                }
            }.logFailure("DefaultReaderEngine", "flush pending progress during close")
                .getOrDefault(emptyList())
        } else {
            emptyList()
        }
        _activeState.value = ReaderSessionState()
        engineScope.cancel()
        if (ownsDatabase) {
            db.close()
        }
        persistedWorks.forEach(::notifyLocalWorkStatePersisted)
    }

    private suspend fun adaptAnchorForMode(
        workId: WorkId,
        ordinal: ChapterOrdinal,
        mode: ReadingSurfaceMode,
    ): ReadingAnchor = when (mode) {
        ReadingSurfaceMode.REFLOWABLE -> {
            runCatchingCancellable {
                libraryVault.resolveAnchor(workId, ordinal, BlockId("B01"))
            }.logFailure("DefaultReaderEngine", "resolveAnchor fallback workId=${workId.raw} ordinal=${ordinal.value}")
                .getOrElse {
                ReadingAnchor.ReflowCfi(
                    ordinal = ordinal,
                    href = "OEBPS/ch_${ordinal.twoDigit()}.xhtml",
                    progression = 0f,
                    totalProgression = 0f,
                    cfi = "",
                    textQuote = TextQuote("", "", ""),
                    blockId = null,
                )
            }
        }
        ReadingSurfaceMode.PDF_FIXED -> {
            ReadingAnchor.PdfPage(
                ordinal = ordinal,
                pageIndex = (ordinal.value - 1).coerceAtLeast(0),
                normalizedBoxes = emptyList(),
            )
        }
    }

    private fun probeSurfaceAvailability(workId: WorkId): SurfaceAvailability {
        val compiledDir = File(filesRoot, "compiled/${workId.raw}")
        val hasReflowable = File(compiledDir, "OEBPS/content.opf").isFile ||
            File(compiledDir, "META-INF/container.xml").isFile
        val pdfFile = File(filesRoot, "books/${workId.raw}.pdf")
        val hasPdfFixed = pdfFile.isFile
        return SurfaceAvailability(
            hasReflowable = hasReflowable,
            hasPdfFixed = hasPdfFixed,
            pdfFile = pdfFile,
        )
    }

    private fun assetRootForMode(
        workId: WorkId,
        mode: ReadingSurfaceMode,
        availability: SurfaceAvailability,
    ): String = when (mode) {
        ReadingSurfaceMode.REFLOWABLE -> "https://appassets.androidplatform.net/books/${workId.raw}/"
        ReadingSurfaceMode.PDF_FIXED -> availability.pdfFile.absolutePath
    }

    private fun encodeAnchor(anchor: ReadingAnchor): String =
        json.encodeToString(ReadingAnchor.serializer(), anchor)

    private fun decodeAnchor(raw: String): ReadingAnchor =
        json.decodeFromString(ReadingAnchor.serializer(), raw)

    private fun AnnotationEntity.toDomain(): NoteLogEntry = NoteLogEntry(
        noteId = noteId,
        workId = WorkId(workId),
        deviceId = DeviceId(deviceId),
        anchor = decodeAnchor(anchorJson),
        colorToken = colorToken,
        comment = comment,
        updatedAtEpochMs = updatedAtMs,
        deletedAtEpochMs = deletedAtMs,
    )

    private data class SurfaceAvailability(
        val hasReflowable: Boolean,
        val hasPdfFixed: Boolean,
        val pdfFile: File,
    )

    private data class PendingProgressWrite(
        val workId: WorkId,
        val mode: ReadingSurfaceMode,
        val anchor: ReadingAnchor,
        val updatedAtMs: Long,
        val seq: Long,
    )

    private companion object {
        const val DEFAULT_PROGRESS_DEBOUNCE_MS = 350L
        val BUILTIN_FONT_FAMILIES = setOf(
            "",
            "system-ui",
            "Noto Serif CJK SC",
            "Noto Sans CJK SC",
        )
    }
}
