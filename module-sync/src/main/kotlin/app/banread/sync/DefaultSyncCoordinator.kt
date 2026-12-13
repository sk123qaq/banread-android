package app.banread.sync

import app.banread.model.AppFailure
import app.banread.model.AppFailureException
import app.banread.model.BlockId
import app.banread.model.BundleTransferState
import app.banread.model.ChapterOrdinal
import app.banread.model.CompanionEngine
import app.banread.model.CrossBookHit
import app.banread.model.DesktopBookSummary
import app.banread.model.DesktopBridgePort
import app.banread.model.DesktopEndpointInfo
import app.banread.model.DeviceId
import app.banread.model.DeviceProgressShard
import app.banread.model.LibraryVault
import app.banread.model.NoteLogEntry
import app.banread.model.OutboxTicket
import app.banread.model.ReaderEngine
import app.banread.model.ReadingAnchor
import app.banread.model.RemoteCursorBanner
import app.banread.model.SecretVaultPort
import app.banread.model.StateSyncPort
import app.banread.model.SyncCoordinator
import app.banread.model.SyncMergeOutcome
import app.banread.model.WorkId
import app.banread.model.observability.BanReadLog
import app.banread.model.observability.logFailure
import app.banread.model.observability.runCatchingCancellable
import app.banread.sync.internal.NoOpSyncWorkScheduler
import app.banread.sync.internal.PendingSyncErrorKind
import app.banread.sync.internal.PendingSyncOp
import app.banread.sync.internal.PendingSyncQueue
import app.banread.sync.internal.SyncConfigStore
import app.banread.sync.internal.SyncEndpointUrlPolicy
import app.banread.sync.internal.SyncWorkScheduler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

class DefaultSyncCoordinator internal constructor(
    private val filesRoot: File,
    private val libraryVault: LibraryVault,
    private val readerEngine: ReaderEngine,
    private val companionEngineProvider: () -> CompanionEngine?,
    private val secretVault: SecretVaultPort,
    private val desktopBridge: DesktopBridgePort,
    private val configStore: SyncConfigStore,
    private val pendingQueue: PendingSyncQueue,
    private val workScheduler: SyncWorkScheduler = NoOpSyncWorkScheduler,
    private val customStateSyncPort: StateSyncPort? = null,
    private val httpClient: OkHttpClient = HttpDesktopGatewayAdapter.defaultHttpClient(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : SyncCoordinator {

    private val reconcileMutex = Mutex()
    private val workSyncSeq = ConcurrentHashMap<String, AtomicLong>()
    @Volatile
    private var cachedHasDesktopToken: Boolean? = null
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
    }

    internal val sharedConfigStore: SyncConfigStore
        get() = configStore

    fun currentDeviceId(): DeviceId = configStore.currentDeviceId()

    fun updateDeviceName(name: String) {
        val clean = name.trim().ifBlank { null }
        configStore.update { it.copy(deviceName = clean) }
    }

    suspend fun getSyncStatus(): SyncStatusSnapshot {
        val cfg = configStore.read()
        val hasDesktopToken = !secretVault.getSecret(SyncConfigStore.ALIAS_DESKTOP_TOKEN).isNullOrBlank()
        cachedHasDesktopToken = hasDesktopToken
        val hasCloudSecret = when (cfg.cloudBackend) {
            CloudSyncBackend.NONE -> false
            CloudSyncBackend.WEBDAV -> !secretVault.getSecret(SyncConfigStore.ALIAS_WEBDAV_SECRET).isNullOrBlank()
            CloudSyncBackend.S3_R2 -> !secretVault.getSecret(SyncConfigStore.ALIAS_S3R2_SECRET).isNullOrBlank()
        }
        val hasR2RelayToken = !secretVault.getSecret(SyncConfigStore.ALIAS_R2_RELAY_TOKEN).isNullOrBlank()
        return SyncStatusSnapshot(
            deviceId = DeviceId(cfg.deviceId),
            deviceName = cfg.deviceName,
            desktop = DesktopPairState(
                isPaired = !cfg.desktopBaseUrl.isNullOrBlank() && hasDesktopToken,
                baseUrl = cfg.desktopBaseUrl,
                pairedDeviceId = DeviceId(cfg.deviceId),
                isReachable = null,
            ),
            cloudBackend = cfg.cloudBackend,
            webDavConfig = cfg.webDavConfig,
            s3R2Config = cfg.s3R2Config,
            hasCloudSecret = hasCloudSecret || customStateSyncPort != null,
            r2RelayConfig = configStore.r2RelayConfigOrNull(hasR2RelayToken),
            pendingOpCount = pendingQueue.count(),
            lastSyncSummary = cfg.lastSyncSummary,
        )
    }

    override suspend fun pairDesktopViaQr(qrPayload: String): Result<DesktopEndpointInfo> = runCatchingCancellable {
        val parsed = PairingUriParser.parse(qrPayload)
        secretVault.putSecret(SyncConfigStore.ALIAS_DESKTOP_TOKEN, parsed.token)
        cachedHasDesktopToken = true
        val devId = configStore.currentDeviceId()
        configStore.update { cfg ->
            cfg.copy(
                desktopBaseUrl = parsed.baseUrl,
                desktopPairedAtMs = System.currentTimeMillis(),
                lastSyncSummary = "已配对桌面网关：${parsed.baseUrl}",
            )
        }
        if (pendingQueue.clearAuthErrors() > 0) {
            workScheduler.schedulePendingFlush()
        }
        DesktopEndpointInfo(
            baseUrl = parsed.baseUrl,
            pairedDeviceId = devId,
        )
    }.logFailure("DefaultSyncCoordinator", "pairDesktopViaQr", extraSecrets = listOf(qrPayload))

    suspend fun unpairDesktop() {
        secretVault.deleteSecret(SyncConfigStore.ALIAS_DESKTOP_TOKEN)
        cachedHasDesktopToken = false
        configStore.update { cfg ->
            cfg.copy(
                desktopBaseUrl = null,
                desktopPairedAtMs = null,
                lastSyncSummary = "已解除桌面网关配对",
            )
        }
    }

    suspend fun checkDesktopHealth(): Result<Boolean> = runCatchingCancellable {
        val (baseUrl, token) = requirePairedDesktop("desktop_health")
        desktopBridge.checkHealth(token, baseUrl)
    }.logFailure("DefaultSyncCoordinator", "checkDesktopHealth")

    override suspend fun fetchDesktopCatalog(
        query: String?,
        onlyWithCache: Boolean,
    ): Result<List<DesktopBookSummary>> = runCatchingCancellable {
        val (baseUrl, token) = requirePairedDesktop("desktop_catalog")
        desktopBridge.fetchCatalog(token, baseUrl, query, onlyWithCache)
    }.logFailure("DefaultSyncCoordinator", "fetchDesktopCatalog")

    override suspend fun fetchDesktopOutbox(): Result<List<OutboxTicket>> = runCatchingCancellable {
        val (baseUrl, token) = requirePairedDesktop("desktop_outbox")
        desktopBridge.fetchOutbox(token, baseUrl)
    }.logFailure("DefaultSyncCoordinator", "fetchDesktopOutbox")

    override fun pullStudyPacks(workIds: List<WorkId>): Flow<BundleTransferState> =
        pullStudyPacksInternal(workIds, enqueueOnFailure = true)

    private fun pullStudyPacksInternal(
        workIds: List<WorkId>,
        enqueueOnFailure: Boolean,
    ): Flow<BundleTransferState> = flow {
        if (workIds.isEmpty()) return@flow
        val pair = runCatchingCancellable { requirePairedDesktop("pull_study_packs") }
            .logFailure("DefaultSyncCoordinator", "requirePairedDesktop for pull_study_packs")
        if (pair.isFailure) {
            val failure = (pair.exceptionOrNull() as? AppFailureException)?.failure
                ?: AppFailure.DesktopConnectionRequired("pull_study_packs")
            workIds.forEach { emit(BundleTransferState.Failed(it, failure)) }
            return@flow
        }
        val (baseUrl, token) = pair.getOrThrow()

        val outboxTickets = runCatchingCancellable { desktopBridge.fetchOutbox(token, baseUrl) }
            .logFailure("DefaultSyncCoordinator", "fetchOutbox during pullStudyPacks")
            .getOrDefault(emptyList())
        val downloadsDir = File(filesRoot, "sync/downloads").apply { mkdirs() }

        for (workId in workIds) {
            val matchingTickets = outboxTickets.filter { it.uid == workId }
            val includeCache = matchingTickets.firstOrNull()?.includeCache ?: true
            val partFile = File(downloadsDir, "${workId.raw}.bcbook.part")
            val etagFile = File(downloadsDir, "${partFile.name}.etag")
            val finalFile = File(downloadsDir, "${workId.raw}.bcbook")
            val resumeOffset = if (partFile.isFile) partFile.length() else 0L

            try {
                emit(BundleTransferState.Downloading(workId, resumeOffset, null))
                val stream = if (desktopBridge is HttpDesktopGatewayAdapter) {
                    desktopBridge.downloadBundleStreamWithCacheFlag(
                        token = token,
                        baseUrl = baseUrl,
                        workId = workId,
                        destFile = partFile.absolutePath,
                        resumeOffset = resumeOffset,
                        includeCache = includeCache,
                    )
                } else {
                    desktopBridge.downloadBundleStream(
                        token = token,
                        baseUrl = baseUrl,
                        workId = workId,
                        destFile = partFile.absolutePath,
                        resumeOffset = resumeOffset,
                    )
                }
                stream.collect { received ->
                    emit(BundleTransferState.Downloading(workId, received, null))
                }

                moveFileAtomically(partFile, finalFile)
                etagFile.delete()

                val imported = try {
                    libraryVault.ingestStudyPack(finalFile.absolutePath).getOrThrow()
                } finally {
                    finalFile.delete()
                }

                val cacheDir = File(filesRoot, "study_packs/${imported.workId.raw}/companion_cache")
                val comp = companionEngineProvider()
                if (cacheDir.isDirectory && comp != null) {
                    comp.importDesktopPrecomputedCache(imported.workId, cacheDir.absolutePath)
                }

                imported.supersededWorkId?.let { oldWorkId ->
                    readerEngine.migrateWorkState(oldWorkId, imported.workId)
                }

                if (matchingTickets.isNotEmpty()) {
                    desktopBridge.ackOutbox(token, baseUrl, matchingTickets.map { it.ticketId })
                }

                configStore.update { it.copy(lastSyncSummary = "已拉取并入库《${imported.title}》") }
                emit(BundleTransferState.Ingested(workId))
            } catch (ce: CancellationException) {
                throw ce
            } catch (ex: Throwable) {
                BanReadLog.w("DefaultSyncCoordinator", "pullStudyPacks failed workId=${workId.raw}", ex)
                val failure = (ex as? AppFailureException)?.failure
                    ?: AppFailure.NetworkOrSyncConflict(ex.message ?: "拉取失败")
                if (enqueueOnFailure &&
                    (failure is AppFailure.NetworkOrSyncConflict || failure is AppFailure.DesktopConnectionRequired)
                ) {
                    val (errKind, errMsg) = classifyPendingError(ex)
                    pendingQueue.enqueuePullStudyPack(workId, includeCache = includeCache)
                    pendingQueue.recordPullFailure(workId, errKind, errMsg)
                    if (errKind != PendingSyncErrorKind.AUTH_ERROR) {
                        workScheduler.schedulePendingFlush()
                    }
                }
                emit(BundleTransferState.Failed(workId, failure))
            }
        }
    }.flowOn(ioDispatcher)

    override suspend fun reconcileWork(workId: WorkId): Result<SyncMergeOutcome> =
        reconcileWorkInternal(workId, enqueueOnFailure = true)

    private suspend fun reconcileWorkInternal(
        workId: WorkId,
        enqueueOnFailure: Boolean,
    ): Result<SyncMergeOutcome> = reconcileMutex.withLock {
        runCatchingCancellable {
            val cfg = configStore.read()
            val localDevice = DeviceId(cfg.deviceId)
            val cloudPort = resolveStateSyncPort()
            val pairedDesktop = getPairedDesktopOrNull()

            val rawLocalProgress = readerEngine.snapshotProgress(workId)
            val localProgress = rawLocalProgress?.let { shard ->
                val friendlyName = cfg.deviceName?.takeIf { it.isNotBlank() }
                if (friendlyName != null) shard.copy(deviceName = friendlyName) else shard
            }
            val localNotes = readerEngine.listNoteLogEntries(workId, includeDeleted = true)

            if (cloudPort == null && pairedDesktop == null) {
                return@runCatchingCancellable SyncMergeOutcome(
                    workId = workId,
                    mergedNoteCount = localNotes.count { it.deletedAtEpochMs == null },
                    remoteCursorBanner = null,
                )
            }

            if (cloudPort != null) {
                if (localProgress != null) {
                    val shardPath = "progress/${workId.raw}/${localDevice.raw}.json"
                    val shardJson = json.encodeToString(DeviceProgressShard.serializer(), localProgress)
                    cloudPort.putShard(shardPath, shardJson.toByteArray(Charsets.UTF_8))
                }
                val ownNotes = localNotes.filter { it.deviceId == localDevice }
                if (ownNotes.isNotEmpty()) {
                    val notesPath = "notes/${workId.raw}/${localDevice.raw}.jsonl"
                    val jsonl = ownNotes.joinToString("\n") {
                        json.encodeToString(NoteLogEntry.serializer(), it)
                    } + "\n"
                    cloudPort.putShard(notesPath, jsonl.toByteArray(Charsets.UTF_8))
                }
            }

            var desktopPushFailure: Throwable? = null
            if (pairedDesktop != null && localProgress != null) {
                runCatchingCancellable {
                    desktopBridge.pushProgressShard(pairedDesktop.second, pairedDesktop.first, localProgress)
                }.onFailure { err ->
                    BanReadLog.w("DefaultSyncCoordinator", "pushProgressShard to desktop failed workId=${workId.raw}", err)
                    if (cloudPort == null) throw err
                    desktopPushFailure = err
                }
            }

            val allRemoteProgress = mutableListOf<DeviceProgressShard>()
            if (cloudPort != null) {
                val keys = cloudPort.listShards("progress/${workId.raw}/")
                for (key in keys) {
                    val bytes = cloudPort.getShard(key) ?: continue
                    runCatchingCancellable {
                        json.decodeFromString(DeviceProgressShard.serializer(), bytes.toString(Charsets.UTF_8))
                    }.logFailure("DefaultSyncCoordinator", "decode remote progress shard key=$key").getOrNull()?.let { shard ->
                        allRemoteProgress += shard
                    }
                }
            }
            if (pairedDesktop != null) {
                runCatchingCancellable {
                    desktopBridge.fetchProgressShards(pairedDesktop.second, pairedDesktop.first, workId)
                }.logFailure("DefaultSyncCoordinator", "fetchProgressShards from desktop workId=${workId.raw}").getOrNull()?.let { desktopShards ->
                    allRemoteProgress += desktopShards
                }
            }

            val pulledNotes = mutableListOf<NoteLogEntry>()
            if (cloudPort != null) {
                val noteKeys = cloudPort.listShards("notes/${workId.raw}/")
                for (key in noteKeys) {
                    val bytes = cloudPort.getShard(key) ?: continue
                    val lines = bytes.toString(Charsets.UTF_8).lineSequence()
                    for (line in lines) {
                        val trimmed = line.trim()
                        if (trimmed.isEmpty()) continue
                        runCatchingCancellable {
                            json.decodeFromString(NoteLogEntry.serializer(), trimmed)
                        }.logFailure("DefaultSyncCoordinator", "decode remote note shard key=$key").getOrNull()?.let { pulledNotes += it }
                    }
                }
            }
            val mergedNoteCount = readerEngine.mergeRemoteAnnotations(workId, pulledNotes)

            val newestOther = allRemoteProgress
                .filter { it.deviceId != localDevice }
                .maxByOrNull { it.updatedAtEpochMs }
            val localTs = localProgress?.updatedAtEpochMs ?: 0L
            val banner = if (newestOther != null &&
                newestOther.updatedAtEpochMs > localTs &&
                !isSameLocation(localProgress?.cursor, newestOther.cursor)
            ) {
                val detailSuffix = when (val c = newestOther.cursor) {
                    is ReadingAnchor.BlockOffset -> " ${c.blockId.value}"
                    is ReadingAnchor.ReflowCfi -> c.blockId?.let { " ${it.value}" }.orEmpty()
                    is ReadingAnchor.PdfPage -> " 第 ${c.pageIndex + 1} 页"
                }
                val senderLabel = newestOther.deviceName?.takeIf { it.isNotBlank() } ?: newestOther.deviceId.raw
                RemoteCursorBanner(
                    sourceDeviceId = newestOther.deviceId,
                    remoteCursor = newestOther.cursor,
                    message = "$senderLabel 刚读至第 ${newestOther.cursor.ordinal.value} 章$detailSuffix",
                )
            } else {
                null
            }

            configStore.update {
                it.copy(lastSyncSummary = "已同步 ${workId.raw} · $mergedNoteCount 条批注")
            }

            desktopPushFailure?.let { err ->
                if (!enqueueOnFailure) {
                    throw err
                }
                val (errKind, errMsg) = classifyPendingError(err)
                pendingQueue.enqueueReconcile(workId)
                pendingQueue.recordReconcileFailure(workId, errKind, errMsg)
                if (errKind != PendingSyncErrorKind.AUTH_ERROR) {
                    workScheduler.schedulePendingFlush()
                }
            }

            SyncMergeOutcome(
                workId = workId,
                mergedNoteCount = mergedNoteCount,
                remoteCursorBanner = banner,
            )
        }.onFailure { err ->
            val failure = (err as? AppFailureException)?.failure
            if (enqueueOnFailure &&
                (failure is AppFailure.NetworkOrSyncConflict || failure is AppFailure.DesktopConnectionRequired)
            ) {
                val (errKind, errMsg) = classifyPendingError(err)
                pendingQueue.enqueueReconcile(workId)
                pendingQueue.recordReconcileFailure(workId, errKind, errMsg)
                if (errKind != PendingSyncErrorKind.AUTH_ERROR) {
                    workScheduler.schedulePendingFlush()
                }
            }
        }
    }

    override suspend fun queryCrossBookHits(
        workId: WorkId,
        queryText: String,
        sourcePassage: String?,
    ): Result<List<CrossBookHit>> {
        val paired = getPairedDesktopOrNull()
            ?: return Result.failure(AppFailureException(AppFailure.DesktopConnectionRequired("cross_book_search")))
        return runCatchingCancellable {
            desktopBridge.searchRelated(
                token = paired.second,
                baseUrl = paired.first,
                excludeWorkId = workId,
                query = queryText,
                sourceText = sourcePassage,
            )
        }.logFailure("DefaultSyncCoordinator", "queryCrossBookHits workId=${workId.raw}").recoverCatching { err ->
            if (err is CancellationException) throw err
            if (err is AppFailureException && err.failure is AppFailure.DesktopConnectionRequired) {
                throw err
            }
            throw AppFailureException(AppFailure.DesktopConnectionRequired("cross_book_search"))
        }
    }

    suspend fun configureWebDav(config: WebDavConfig, rawSecret: String?) {
        val normalized = SyncEndpointUrlPolicy.normalizeHttpBaseUrl(config.baseUrl)
        val cleanCfg = config.copy(baseUrl = normalized)
        if (!rawSecret.isNullOrBlank()) {
            secretVault.putSecret(SyncConfigStore.ALIAS_WEBDAV_SECRET, rawSecret.trim())
        }
        configStore.update { cfg ->
            cfg.copy(
                cloudBackend = CloudSyncBackend.WEBDAV,
                webDavConfig = cleanCfg,
                lastSyncSummary = "已启用 WebDAV 分片同步",
            )
        }
        if (pendingQueue.clearAuthErrors() > 0) {
            workScheduler.schedulePendingFlush()
        }
    }

    suspend fun configureS3R2(config: S3R2Config, rawSecretAccessKey: String?) {
        require(config.bucket.isNotBlank()) { "Bucket 不能为空" }
        require(config.accessKeyId.isNotBlank()) { "Access Key ID 不能为空" }
        val normalized = SyncEndpointUrlPolicy.normalizeHttpBaseUrl(config.endpointUrl)
        val cleanCfg = config.copy(endpointUrl = normalized, bucket = config.bucket.trim())
        if (!rawSecretAccessKey.isNullOrBlank()) {
            secretVault.putSecret(SyncConfigStore.ALIAS_S3R2_SECRET, rawSecretAccessKey.trim())
        }
        configStore.update { cfg ->
            cfg.copy(
                cloudBackend = CloudSyncBackend.S3_R2,
                s3R2Config = cleanCfg,
                lastSyncSummary = "已启用 S3 / R2 分片同步",
            )
        }
        if (pendingQueue.clearAuthErrors() > 0) {
            workScheduler.schedulePendingFlush()
        }
    }

    suspend fun disableCloudSync() {
        configStore.update { cfg ->
            cfg.copy(
                cloudBackend = CloudSyncBackend.NONE,
                lastSyncSummary = "已关闭云端分片同步",
            )
        }
    }

    private fun hasActiveSyncTarget(): Boolean {
        if (customStateSyncPort != null) return true
        val cfg = configStore.read()
        val hasCloudTarget = when (cfg.cloudBackend) {
            CloudSyncBackend.NONE -> false
            CloudSyncBackend.WEBDAV -> cfg.webDavConfig != null
            CloudSyncBackend.S3_R2 -> cfg.s3R2Config != null
        }
        val hasDesktopTarget =
            !cfg.desktopBaseUrl.isNullOrBlank() &&
                cfg.desktopPairedAtMs != null &&
                cachedHasDesktopToken != false
        return hasCloudTarget || hasDesktopTarget
    }

    fun scheduledWorkSyncCount(workId: WorkId): Long = workSyncSeq[workId.raw]?.get() ?: 0L

    override fun scheduleWorkSync(workId: WorkId) {
        if (!hasActiveSyncTarget()) return
        workSyncSeq.computeIfAbsent(workId.raw) { AtomicLong(0L) }.incrementAndGet()
        pendingQueue.enqueueReconcile(workId)
        val hasRunnable = pendingQueue.list().any { it.lastErrorKind != PendingSyncErrorKind.AUTH_ERROR }
        if (hasRunnable) {
            workScheduler.schedulePendingFlush()
        }
    }

    fun listPendingSyncDetails(): List<PendingSyncOpDetail> =
        pendingQueue.list().map { op ->
            PendingSyncOpDetail(
                id = op.id,
                workId = WorkId(op.workId),
                opKind = when (op) {
                    is PendingSyncOp.ReconcileWork -> SyncOpKind.RECONCILE_WORK
                    is PendingSyncOp.PullStudyPack -> SyncOpKind.PULL_STUDY_PACK
                },
                enqueuedAtMs = op.enqueuedAtMs,
                lastAttemptAtMs = op.lastAttemptAtMs,
                retryCount = op.retryCount,
                errorCategory = op.lastErrorKind.toPublicCategory(),
                errorMessage = op.lastErrorMessage,
            )
        }

    fun clearPendingQueue() {
        pendingQueue.clear()
    }

    suspend fun retryPendingOp(opId: String): Result<Unit> {
        val op = pendingQueue.list().firstOrNull { it.id == opId }
            ?: return Result.failure(NoSuchElementException("待同步任务不存在或已处理"))
        return when (op) {
            is PendingSyncOp.ReconcileWork -> {
                val res = reconcileWorkInternal(WorkId(op.workId), enqueueOnFailure = false)
                if (res.isSuccess) {
                    pendingQueue.remove(op.id)
                    Result.success(Unit)
                } else {
                    val err = res.exceptionOrNull()!!
                    val (kind, msg) = classifyPendingError(err)
                    pendingQueue.recordFailureById(op.id, kind, msg)
                    Result.failure(err)
                }
            }
            is PendingSyncOp.PullStudyPack -> {
                var ingested = false
                var failure: AppFailure? = null
                pullStudyPacksInternal(listOf(WorkId(op.workId)), enqueueOnFailure = false).collect { state ->
                    when (state) {
                        is BundleTransferState.Ingested -> ingested = true
                        is BundleTransferState.Failed -> failure = state.failure
                        is BundleTransferState.Downloading -> Unit
                    }
                }
                if (ingested) {
                    pendingQueue.remove(op.id)
                    Result.success(Unit)
                } else {
                    val ex = AppFailureException(failure ?: AppFailure.NetworkOrSyncConflict("重试拉取失败"))
                    val (kind, msg) = classifyPendingError(ex)
                    pendingQueue.recordFailureById(op.id, kind, msg)
                    Result.failure(ex)
                }
            }
        }
    }

    suspend fun testWebDavConnection(
        config: WebDavConfig,
        rawSecret: String?,
    ): CloudConnectionTestResult = testCloudPort {
        val cleanUrl = SyncEndpointUrlPolicy.normalizeHttpBaseUrl(config.baseUrl)
        val effectiveSecret = rawSecret?.trim()?.takeIf { it.isNotEmpty() }
            ?: secretVault.getSecret(SyncConfigStore.ALIAS_WEBDAV_SECRET)?.takeIf { it.isNotBlank() }
        if (customStateSyncPort != null) {
            customStateSyncPort
        } else {
            if (effectiveSecret == null) {
                throw AppFailureException(AppFailure.NetworkOrSyncConflict("请填写密码或令牌"))
            }
            val ephemeralVault = EphemeralSecretVault(effectiveSecret)
            WebDavShardAdapter(
                config = config.copy(baseUrl = cleanUrl),
                secretVault = ephemeralVault,
                secretAlias = "ephemeral",
                client = httpClient,
            )
        }
    }

    suspend fun testS3R2Connection(
        config: S3R2Config,
        rawSecretAccessKey: String?,
    ): CloudConnectionTestResult = testCloudPort {
        require(config.bucket.isNotBlank()) { "Bucket 不能为空" }
        require(config.accessKeyId.isNotBlank()) { "Access Key ID 不能为空" }
        val cleanUrl = SyncEndpointUrlPolicy.normalizeHttpBaseUrl(config.endpointUrl)
        val effectiveSecret = rawSecretAccessKey?.trim()?.takeIf { it.isNotEmpty() }
            ?: secretVault.getSecret(SyncConfigStore.ALIAS_S3R2_SECRET)?.takeIf { it.isNotBlank() }
        if (customStateSyncPort != null) {
            customStateSyncPort
        } else {
            if (effectiveSecret == null) {
                throw AppFailureException(AppFailure.NetworkOrSyncConflict("请填写 Secret Key"))
            }
            val ephemeralVault = EphemeralSecretVault(effectiveSecret)
            S3R2ShardAdapter(
                config = config.copy(endpointUrl = cleanUrl, bucket = config.bucket.trim()),
                secretVault = ephemeralVault,
                secretAlias = "ephemeral",
                client = httpClient,
            )
        }
    }

    private suspend fun testCloudPort(buildPort: suspend () -> StateSyncPort): CloudConnectionTestResult {
        val startedMs = System.currentTimeMillis()
        return try {
            val port = buildPort()
            port.probeConnection().getOrThrow()
            val elapsedMs = (System.currentTimeMillis() - startedMs).coerceAtLeast(1L)
            CloudConnectionTestResult(
                ok = true,
                latencyMs = elapsedMs,
                message = "连接测试成功 (${elapsedMs}ms) · 鉴权与目录探测通过",
                errorCategory = SyncErrorCategory.NONE,
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Throwable) {
            BanReadLog.w("DefaultSyncCoordinator", "testCloudPort failed", err)
            val elapsedMs = (System.currentTimeMillis() - startedMs).coerceAtLeast(1L)
            val (kind, msg) = classifyPendingError(err)
            val code = extractHttpCode(err.message.orEmpty())
            CloudConnectionTestResult(
                ok = false,
                latencyMs = elapsedMs,
                message = msg,
                errorCategory = kind.toPublicCategory(),
                httpCode = code,
            )
        }
    }

    suspend fun flushPendingQueue(): Boolean =
        flushPendingQueueDetailed(includeAuthBlocked = true).allDrained

    internal suspend fun flushPendingQueueDetailed(
        includeAuthBlocked: Boolean = false,
    ): FlushPendingOutcome {
        val snapshot = pendingQueue.list()
        if (snapshot.isEmpty()) return FlushPendingOutcome()
        var drainedCount = 0
        var transientFailureCount = 0
        var authFailureCount = 0
        var skippedAuthBlockedCount = 0
        for (op in snapshot) {
            if (!includeAuthBlocked && op.lastErrorKind == PendingSyncErrorKind.AUTH_ERROR) {
                skippedAuthBlockedCount++
                continue
            }
            when (op) {
                is PendingSyncOp.ReconcileWork -> {
                    val res = reconcileWorkInternal(WorkId(op.workId), enqueueOnFailure = false)
                    if (res.isSuccess) {
                        pendingQueue.remove(op.id)
                        drainedCount++
                    } else {
                        val (kind, msg) = classifyPendingError(res.exceptionOrNull())
                        pendingQueue.recordFailureById(op.id, kind, msg)
                        if (kind == PendingSyncErrorKind.AUTH_ERROR) {
                            authFailureCount++
                        } else {
                            transientFailureCount++
                        }
                    }
                }
                is PendingSyncOp.PullStudyPack -> {
                    var ingested = false
                    var failure: AppFailure? = null
                    pullStudyPacksInternal(listOf(WorkId(op.workId)), enqueueOnFailure = false).collect { state ->
                        when (state) {
                            is BundleTransferState.Ingested -> ingested = true
                            is BundleTransferState.Failed -> failure = state.failure
                            is BundleTransferState.Downloading -> Unit
                        }
                    }
                    if (ingested) {
                        pendingQueue.remove(op.id)
                        drainedCount++
                    } else {
                        val ex = failure?.let { AppFailureException(it) }
                        val (kind, msg) = classifyPendingError(ex)
                        pendingQueue.recordFailureById(op.id, kind, msg)
                        if (kind == PendingSyncErrorKind.AUTH_ERROR) {
                            authFailureCount++
                        } else {
                            transientFailureCount++
                        }
                    }
                }
            }
        }
        return FlushPendingOutcome(
            drainedCount = drainedCount,
            transientFailureCount = transientFailureCount,
            authFailureCount = authFailureCount,
            skippedAuthBlockedCount = skippedAuthBlockedCount,
        )
    }

    private fun classifyPendingError(err: Throwable?): Pair<PendingSyncErrorKind, String> {
        val failure = (err as? AppFailureException)?.failure
        val raw = when (failure) {
            is AppFailure.NetworkOrSyncConflict -> failure.message
            is AppFailure.ProviderAuthOrQuota -> failure.message
            is AppFailure.DesktopConnectionRequired -> "需要先配对桌面网关 (${failure.featureName})"
            is AppFailure.UnsupportedDrmOrFormat -> failure.reason
            is AppFailure.CapacityPreflightBlocked -> failure.reason
            is AppFailure.ScannedPdfNeedsOcr -> "扫描版 PDF 需要 OCR"
            null -> err?.message.orEmpty()
        }.trim()
        val lower = raw.lowercase()
        return when {
            "401" in lower || "403" in lower || "鉴权失败" in raw ||
                "unauthorized" in lower || "forbidden" in lower ->
                PendingSyncErrorKind.AUTH_ERROR to (raw.ifBlank { "401/403 账号或密码失效" })
            "timeout" in lower || "timed out" in lower || "超时" in raw ->
                PendingSyncErrorKind.TIMEOUT to (raw.ifBlank { "网络超时，请检查网络或服务状态" })
            "ssl" in lower || "tls" in lower || "unknownhost" in lower || "无法解析" in raw ||
                "无法连接" in raw || "failed to connect" in lower || "connect" in lower ->
                PendingSyncErrorKind.NETWORK_ERROR to (raw.ifBlank { "网络连接失败" })
            else ->
                PendingSyncErrorKind.OTHER to (raw.ifBlank { "同步失败，请稍后重试" })
        }
    }

    private fun extractHttpCode(text: String): Int? =
        Regex("""HTTP\s*(\d{3})""", RegexOption.IGNORE_CASE).find(text)?.groupValues?.get(1)?.toIntOrNull()

    private fun PendingSyncErrorKind.toPublicCategory(): SyncErrorCategory = when (this) {
        PendingSyncErrorKind.NONE -> SyncErrorCategory.NONE
        PendingSyncErrorKind.AUTH_ERROR -> SyncErrorCategory.AUTH_ERROR
        PendingSyncErrorKind.TIMEOUT -> SyncErrorCategory.TIMEOUT
        PendingSyncErrorKind.NETWORK_ERROR -> SyncErrorCategory.NETWORK_ERROR
        PendingSyncErrorKind.OTHER -> SyncErrorCategory.OTHER
    }

    private class EphemeralSecretVault(private val secret: String) : SecretVaultPort {
        override suspend fun putSecret(alias: String, plaintext: String) = Unit
        override suspend fun getSecret(alias: String): String = secret
        override suspend fun deleteSecret(alias: String) = Unit
    }

    suspend fun deleteAnnotationAndQueueSync(workId: WorkId, noteId: String) {
        readerEngine.deleteAnnotation(workId, noteId)
        scheduleWorkSync(workId)
    }

    override suspend fun purgeWorkSyncState(workId: WorkId) = withContext(ioDispatcher) {
        pendingQueue.removeByWorkId(workId)
        val downloadsDir = File(filesRoot, "sync/downloads")
        if (downloadsDir.isDirectory) {
            File(downloadsDir, "${workId.raw}.bcbook").delete()
            File(downloadsDir, "${workId.raw}.bcbook.part").delete()
            File(downloadsDir, "${workId.raw}.bcbook.part.etag").delete()
        }
        Unit
    }

    private fun resolveStateSyncPort(): StateSyncPort? {
        if (customStateSyncPort != null) return customStateSyncPort
        val cfg = configStore.read()
        return when (cfg.cloudBackend) {
            CloudSyncBackend.NONE -> null
            CloudSyncBackend.WEBDAV -> cfg.webDavConfig?.let { wd ->
                WebDavShardAdapter(
                    config = wd,
                    secretVault = secretVault,
                    secretAlias = SyncConfigStore.ALIAS_WEBDAV_SECRET,
                    client = httpClient,
                )
            }
            CloudSyncBackend.S3_R2 -> cfg.s3R2Config?.let { s3 ->
                S3R2ShardAdapter(
                    config = s3,
                    secretVault = secretVault,
                    secretAlias = SyncConfigStore.ALIAS_S3R2_SECRET,
                    client = httpClient,
                )
            }
        }
    }

    private suspend fun getPairedDesktopOrNull(): Pair<String, String>? {
        val baseUrl = configStore.read().desktopBaseUrl?.takeIf { it.isNotBlank() } ?: return null
        val token = secretVault.getSecret(SyncConfigStore.ALIAS_DESKTOP_TOKEN)?.takeIf { it.isNotBlank() }
        cachedHasDesktopToken = token != null
        if (token == null) return null
        return baseUrl to token
    }

    private suspend fun requirePairedDesktop(featureName: String): Pair<String, String> =
        getPairedDesktopOrNull()
            ?: throw AppFailureException(AppFailure.DesktopConnectionRequired(featureName))

    private fun isSameLocation(local: ReadingAnchor?, remote: ReadingAnchor): Boolean {
        if (local == null || local.ordinal != remote.ordinal) return false
        val localBlk = when (local) {
            is ReadingAnchor.BlockOffset -> local.blockId.value
            is ReadingAnchor.ReflowCfi -> local.blockId?.value
            is ReadingAnchor.PdfPage -> "page:${local.pageIndex}"
        }
        val remoteBlk = when (remote) {
            is ReadingAnchor.BlockOffset -> remote.blockId.value
            is ReadingAnchor.ReflowCfi -> remote.blockId?.value
            is ReadingAnchor.PdfPage -> "page:${remote.pageIndex}"
        }
        return localBlk != null && localBlk == remoteBlk
    }

    private suspend fun moveFileAtomically(src: File, dest: File) = withContext(ioDispatcher) {
        dest.parentFile?.mkdirs()
        runCatchingCancellable {
            Files.move(
                src.toPath(),
                dest.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        }.getOrElse {
            src.copyTo(dest, overwrite = true)
            src.delete()
        }
    }
}

internal data class FlushPendingOutcome(
    val drainedCount: Int = 0,
    val transientFailureCount: Int = 0,
    val authFailureCount: Int = 0,
    val skippedAuthBlockedCount: Int = 0,
) {
    val allDrained: Boolean
        get() = transientFailureCount == 0 && authFailureCount == 0 && skippedAuthBlockedCount == 0

    val hasRetryableFailures: Boolean
        get() = transientFailureCount > 0

    val hasOnlyAuthFailures: Boolean
        get() = !allDrained && !hasRetryableFailures
}
