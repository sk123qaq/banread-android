package app.banread.app

import android.content.Intent
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import app.banread.app.ui.components.BanReadSeal
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.Alignment
import androidx.compose.material3.Text
import androidx.compose.animation.togetherWith
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.AnimatedContent
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.compose.viewModel
import app.banread.app.di.BanReadAppContainer
import app.banread.app.ui.bookshelf.BookshelfScreen
import app.banread.app.ui.bookshelf.BookshelfViewModel
import app.banread.app.ui.companion.CompanionDetent
import app.banread.app.ui.companion.CompanionScopeChoice
import app.banread.app.ui.companion.CompanionSheetOverlay
import app.banread.app.data.resolveEffectiveReaderTheme
import app.banread.app.ui.companion.CompanionUiState
import app.banread.app.ui.companion.CompanionViewModel
import app.banread.app.ui.detail.BookDetailScreen
import app.banread.app.ui.detail.BookDetailViewModel
import app.banread.app.ui.pdf.PdfReaderScreen
import app.banread.app.ui.pdf.PdfReaderViewModel
import app.banread.app.ui.reader.ReflowReaderScreen
import app.banread.app.ui.reader.ReflowReaderViewModel
import app.banread.app.ui.settings.SettingsScreen
import app.banread.app.ui.settings.SettingsViewModel
import app.banread.app.ui.theme.BanReadPalettes
import app.banread.app.ui.theme.BanReadTheme
import app.banread.model.ChapterOrdinal
import app.banread.model.ReadingAnchor
import app.banread.model.ReadingSurfaceMode
import app.banread.model.ToolId
import app.banread.model.WorkId
import app.banread.reader.VolumeKeyPager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

sealed interface BanReadRoute {
    data object Bookshelf : BanReadRoute
    data object Settings : BanReadRoute
    data class BookDetail(val workId: WorkId) : BanReadRoute
    data class ReflowReader(val workId: WorkId, val forceReopen: Boolean = false) : BanReadRoute
    data class PdfReader(val workId: WorkId) : BanReadRoute
}

internal fun BanReadRoute.encodeForSave(): String = when (this) {
    BanReadRoute.Bookshelf -> "bookshelf"
    BanReadRoute.Settings -> "settings"
    is BanReadRoute.BookDetail -> "detail|${workId.raw}"
    is BanReadRoute.ReflowReader -> "reflow|${workId.raw}|${if (forceReopen) 1 else 0}"
    is BanReadRoute.PdfReader -> "pdf|${workId.raw}"
}

internal fun decodeBanReadRoute(encoded: String): BanReadRoute? {
    if (encoded == "bookshelf") return BanReadRoute.Bookshelf
    if (encoded == "settings") return BanReadRoute.Settings
    val parts = encoded.split('|', limit = 2)
    if (parts.size != 2 || parts[1].isEmpty()) return null
    return when (parts[0]) {
        "detail" -> BanReadRoute.BookDetail(WorkId(parts[1]))
        "pdf" -> BanReadRoute.PdfReader(WorkId(parts[1]))
        "reflow" -> {
            val payload = parts[1]
            val flagSeparator = payload.lastIndexOf('|')
            if (flagSeparator <= 0) return null
            BanReadRoute.ReflowReader(
                workId = WorkId(payload.substring(0, flagSeparator)),
                forceReopen = payload.substring(flagSeparator + 1) == "1",
            )
        }
        else -> null
    }
}

internal const val NAV_DEDUPE_WINDOW_MS = 750L

internal class NavigationDedupe(private val windowMs: Long = NAV_DEDUPE_WINDOW_MS) {
    private var lastRoute: BanReadRoute? = null
    private var lastAtMs = 0L

    fun shouldNavigate(route: BanReadRoute, nowMs: Long): Boolean {
        val duplicate = route == lastRoute && nowMs - lastAtMs in 0 until windowMs
        if (!duplicate) {
            lastRoute = route
            lastAtMs = nowMs
        }
        return !duplicate
    }

    // Backing out (or returning to the shelf) makes the same target legal again right away; without
    // this a re-open inside the window would be swallowed as a double tap.
    fun reset() {
        lastRoute = null
        lastAtMs = 0L
    }
}

internal val banReadBackStackSaver = listSaver<SnapshotStateList<BanReadRoute>, String>(
    save = { stack -> stack.map { it.encodeForSave() } },
    restore = { encoded ->
        val restored = encoded.mapNotNull { decodeBanReadRoute(it) }
        val routes = restored.ifEmpty { listOf(BanReadRoute.Bookshelf) }
        mutableStateListOf<BanReadRoute>().apply { addAll(routes) }
    },
)

class MainActivity : ComponentActivity() {

    private lateinit var appContainer: BanReadAppContainer
    private var activePrevPageAction: (() -> Unit)? = null
    private var activeNextPageAction: (() -> Unit)? = null
    private val pendingExternalPayload = mutableStateOf<String?>(null)

    private val volumeKeyPager = VolumeKeyPager(
        isReaderActive = false,
        isEnabled = false,
        onPrevPage = { activePrevPageAction?.invoke() },
        onNextPage = { activeNextPageAction?.invoke() },
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        appContainer = (application as BanReadApplication).container
        appContainer.warmupOnBackground()
        extractIncomingShareOrPair(intent)?.let { pendingExternalPayload.value = it }

        setContent {
            val prefs by appContainer.appPreferences.state.collectAsState()
            val incomingPayload by pendingExternalPayload
            val systemInDark = isSystemInDarkTheme()
            val effectiveTheme = resolveEffectiveReaderTheme(
                selectedTheme = prefs.theme,
                followSystemDark = prefs.followSystemDark,
                systemIsDark = systemInDark,
            )
            val isDarkTheme = BanReadPalettes.forTheme(effectiveTheme).isDark

            LaunchedEffect(isDarkTheme) {
                val barStyle = if (isDarkTheme) {
                    SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                } else {
                    SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                }
                enableEdgeToEdge(
                    statusBarStyle = barStyle,
                    navigationBarStyle = barStyle,
                )
            }

            BanReadTheme(readerTheme = effectiveTheme) {
                BanReadAppRoot(
                    container = appContainer,
                    volumeTurnEnabled = prefs.volumeKeyPageTurn,
                    incomingExternalPayload = incomingPayload,
                    onConsumeIncomingPayload = { pendingExternalPayload.value = null },
                    onBindReaderVolumePager = { isActive, isEnabled, prev, next ->
                        volumeKeyPager.isReaderActive = isActive
                        volumeKeyPager.isEnabled = isEnabled
                        activePrevPageAction = prev
                        activeNextPageAction = next
                    },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        extractIncomingShareOrPair(intent)?.let { pendingExternalPayload.value = it }
    }

    private fun extractIncomingShareOrPair(intent: Intent?): String? {
        if (intent == null) return null
        when (intent.action) {
            Intent.ACTION_VIEW -> {
                val data = intent.data?.toString()?.trim()
                if (!data.isNullOrEmpty()) return data
            }
            Intent.ACTION_SEND -> {
                val streamUri: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
                if (streamUri != null) return streamUri.toString()
                val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim()
                if (!sharedText.isNullOrEmpty()) return sharedText
            }
        }
        return null
    }

    override fun onPause() {
        super.onPause()
        if (::appContainer.isInitialized) {
            lifecycleScope.launch {
                appContainer.flushPendingProgressIfInitialized()
            }
        }
    }

    override fun onStop() {
        super.onStop()
        if (::appContainer.isInitialized) {
            runCatching {
                kotlinx.coroutines.runBlocking {
                    kotlinx.coroutines.withTimeoutOrNull(500L) {
                        appContainer.flushPendingProgressIfInitialized()
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        if (::appContainer.isInitialized) {
            appContainer.releaseActivityViews()
        }
        super.onDestroy()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (volumeKeyPager.onKeyDown(keyCode, event?.repeatCount ?: 0)) {
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        if (volumeKeyPager.onKeyUp(keyCode)) {
            return true
        }
        return super.onKeyUp(keyCode, event)
    }
}

private data class PendingCompanionOpenRequest(
    val workId: WorkId,
    val ordinal: ChapterOrdinal,
    val selectionAnchor: ReadingAnchor?,
    val selectedText: String,
    val toolId: ToolId?,
    val selectedBlockIds: List<app.banread.model.BlockId> = emptyList(),
    val onJumpedToReader: (ReadingAnchor) -> Unit,
)

@Composable
private fun BanReadAppRoot(
    container: BanReadAppContainer,
    volumeTurnEnabled: Boolean,
    incomingExternalPayload: String?,
    onConsumeIncomingPayload: () -> Unit,
    onBindReaderVolumePager: (
        isReaderActive: Boolean,
        isEnabled: Boolean,
        onPrev: (() -> Unit)?,
        onNext: (() -> Unit)?,
    ) -> Unit,
) {
    val backStack = rememberSaveable(saver = banReadBackStackSaver) {
        mutableStateListOf<BanReadRoute>(BanReadRoute.Bookshelf)
    }
    val navigationDedupe = remember { NavigationDedupe() }
    val currentRoute = backStack.last()
    val context = LocalContext.current

    LaunchedEffect(incomingExternalPayload) {
        if (!incomingExternalPayload.isNullOrBlank()) {
            if (backStack.lastOrNull() != BanReadRoute.Settings) {
                backStack.add(BanReadRoute.Settings)
            }
        }
    }

    var bookshelfDeps by remember(container) {
        mutableStateOf(container.bookshelfDepsIfReady())
    }
    LaunchedEffect(container) {
        if (bookshelfDeps == null) {
            bookshelfDeps = container.awaitBookshelfDeps()
        }
    }

    var companionActivated by rememberSaveable { mutableStateOf(false) }
    var pendingCompanionOpen by remember { mutableStateOf<PendingCompanionOpenRequest?>(null) }
    // 进入书籍即创建 ViewModel，保证置顶段落、缓存绿点与按章问答在抽屉打开前就已预读；
    // 书架冷启动路径仍然不分配任何伴读对象。
    val companionVm: CompanionViewModel? = if (companionActivated || currentRoute is BanReadRoute.ReflowReader) {
        viewModel(
            key = "companion_shared",
            factory = CompanionViewModel.factory(
                companionEngine = container.companionEngine,
                libraryVault = container.libraryVault,
                readerEngine = container.reflowReaderEngine,
                profileRegistry = container.profileRegistry,
                vizHostController = container.vizHostController,
            ),
        )
    } else {
        null
    }
    val emptyCompanionFlow = remember { MutableStateFlow(CompanionUiState()) }
    val companionState by (companionVm?.uiState ?: emptyCompanionFlow).collectAsState()

    LaunchedEffect(companionVm, pendingCompanionOpen) {
        val vm = companionVm ?: return@LaunchedEffect
        val req = pendingCompanionOpen ?: return@LaunchedEffect
        pendingCompanionOpen = null
        vm.openSheet(
            workId = req.workId,
            currentOrdinal = req.ordinal,
            detent = CompanionDetent.HALF,
            selectionAnchor = req.selectionAnchor,
            selectedText = req.selectedText,
            initialToolId = req.toolId,
            selectedBlockIds = req.selectedBlockIds,
            onJumpedToReader = req.onJumpedToReader,
        )
    }

    fun navigateTo(route: BanReadRoute) {
        if (backStack.lastOrNull() == route) return
        if (!navigationDedupe.shouldNavigate(route, SystemClock.elapsedRealtime())) {
            return
        }
        if (route == BanReadRoute.Bookshelf) {
            backStack.clear()
            backStack.add(BanReadRoute.Bookshelf)
            navigationDedupe.reset()
        } else {
            backStack.add(route)
        }
    }

    fun popBack() {
        if (backStack.size > 1) {
            backStack.removeAt(backStack.lastIndex)
            navigationDedupe.reset()
        }
    }

    BackHandler(enabled = backStack.size > 1 || companionState.detent != CompanionDetent.CLOSED) {
        val vm = companionVm
        when {
            vm != null && companionState.isFullscreenVizOpen -> vm.setFullscreenVizOpen(false)
            vm != null && (companionState.detent == CompanionDetent.FULL || companionState.detent == CompanionDetent.HALF) -> {
                vm.setDetent(CompanionDetent.PEEK)
            }
            vm != null && companionState.detent == CompanionDetent.PEEK -> {
                vm.setDetent(CompanionDetent.CLOSED)
            }
            else -> popBack()
        }
    }

    DisposableEffect(currentRoute, volumeTurnEnabled) {
        if (currentRoute !is BanReadRoute.ReflowReader && currentRoute !is BanReadRoute.PdfReader) {
            onBindReaderVolumePager(false, volumeTurnEnabled, null, null)
        }
        onDispose {}
    }

    val routePalette = BanReadTheme.palette
    AnimatedContent(
        targetState = currentRoute,
        contentKey = { route ->
            when (route) {
                is BanReadRoute.ReflowReader -> "reflow|${route.workId.raw}"
                is BanReadRoute.BookDetail -> "detail|${route.workId.raw}"
                is BanReadRoute.PdfReader -> "pdf|${route.workId.raw}"
                BanReadRoute.Bookshelf -> "bookshelf"
                BanReadRoute.Settings -> "settings"
            }
        },
        transitionSpec = {
            if (routePalette.isEink) {
                EnterTransition.None togetherWith ExitTransition.None
            } else {
                fadeIn(animationSpec = routePalette.tweenSpec()) togetherWith
                    fadeOut(animationSpec = routePalette.tweenSpec())
            }
        },
        label = "banread_route",
    ) { route ->
        when (route) {
        BanReadRoute.Bookshelf -> {
            val loadedDeps = bookshelfDeps
            if (loadedDeps == null) {
                BanReadWarmupPlaceholder()
            } else {
                val (vault, registry) = loadedDeps
                val bookshelfVm: BookshelfViewModel = viewModel(
                    key = "bookshelf",
                    factory = BookshelfViewModel.factory(
                        libraryVault = vault,
                        profileRegistry = registry,
                        onPurgeWorkState = container::purgeDeletedWorkState,
                    ),
                )
                BookshelfScreen(
                    viewModel = bookshelfVm,
                    onOpenBook = { summary ->
                        navigateTo(BanReadRoute.BookDetail(summary.workId))
                    },
                    onOpenSettings = {
                        if (currentRoute != BanReadRoute.Settings) {
                            navigateTo(BanReadRoute.Settings)
                        }
                    },
                )
            }
        }

        BanReadRoute.Settings -> {
            val loadedDeps = bookshelfDeps
            if (loadedDeps == null) {
                BanReadWarmupPlaceholder()
            } else {
                val settingsVm: SettingsViewModel = viewModel(
                    key = "settings",
                    factory = SettingsViewModel.factory(
                        aiRuntime = container.aiRuntime,
                        fontManager = container.fontManager,
                        appPreferences = container.appPreferences,
                        syncCoordinator = container.syncCoordinator,
                        shareCoordinator = container.shareCoordinator,
                        libraryVault = loadedDeps.first,
                        readerEngine = container.reflowReaderEngine,
                    ),
                )
                LaunchedEffect(incomingExternalPayload) {
                    if (!incomingExternalPayload.isNullOrBlank()) {
                        settingsVm.handleIncomingExternalUri(incomingExternalPayload)
                        onConsumeIncomingPayload()
                    }
                }
                SettingsScreen(
                    viewModel = settingsVm,
                    onOpenBookshelf = { navigateTo(BanReadRoute.Bookshelf) },
                )
            }
        }

        is BanReadRoute.BookDetail -> {
            val loadedDeps = bookshelfDeps
            if (loadedDeps == null) {
                BanReadWarmupPlaceholder()
            } else {
                val (vault, registry) = loadedDeps
                val detailVm: BookDetailViewModel = viewModel(
                    key = "detail_${route.workId.raw}",
                    factory = BookDetailViewModel.factory(
                        workId = route.workId,
                        libraryVault = vault,
                        readerEngine = container.reflowReaderEngine,
                        profileRegistry = registry,
                        pdfReaderEngine = container.pdfReaderEngine,
                    ),
                )
                LaunchedEffect(route.workId) {
                    container.foliateWebAdapter.prewarm(context)
                    detailVm.refresh()
                }
                BookDetailScreen(
                    viewModel = detailVm,
                    onBack = { popBack() },
                    onNavigateToReader = { mode ->
                        if (mode == ReadingSurfaceMode.PDF_FIXED) {
                            navigateTo(BanReadRoute.PdfReader(route.workId))
                        } else {
                            navigateTo(BanReadRoute.ReflowReader(route.workId))
                        }
                    },
                )
            }
        }

        is BanReadRoute.ReflowReader -> {
            val readerVm: ReflowReaderViewModel = viewModel(
                key = "reflow_${route.workId.raw}",
                factory = ReflowReaderViewModel.factory(
                    workId = route.workId,
                    libraryVault = container.libraryVault,
                    readerEngine = container.reflowReaderEngine,
                    surfaceController = container.reflowSurfaceController,
                    fontManager = container.fontManager,
                    appPreferences = container.appPreferences,
                    syncCoordinator = container.syncCoordinator,
                ),
            )

            LaunchedEffect(route.workId, route.forceReopen) {
                if (route.forceReopen) {
                    readerVm.reopenSurface()
                    val idx = backStack.lastIndex
                    if (idx >= 0 && backStack[idx] == route) {
                        backStack[idx] = route.copy(forceReopen = false)
                    }
                } else {
                    readerVm.syncPreferencesAndOutline()
                }
            }

            DisposableEffect(route.workId, volumeTurnEnabled) {
                onBindReaderVolumePager(
                    true,
                    volumeTurnEnabled,
                    { readerVm.onPrevPage() },
                    { readerVm.onNextPage() },
                )
                onDispose {
                    onBindReaderVolumePager(false, volumeTurnEnabled, null, null)
                }
            }

            val companionHighlightBlockId = if (
                companionState.detent != CompanionDetent.CLOSED &&
                companionState.workId == route.workId &&
                companionState.scopeChoice == CompanionScopeChoice.SELECTION
            ) {
                when (val anchor = companionState.selectionAnchor) {
                    is ReadingAnchor.ReflowCfi -> anchor.blockId
                    is ReadingAnchor.BlockOffset -> anchor.blockId
                    else -> null
                }
            } else {
                null
            }
            LaunchedEffect(companionHighlightBlockId) {
                readerVm.setActiveHighlightBlock(companionHighlightBlockId)
            }

            val readerUiState by readerVm.uiState.collectAsState()
            val activeReaderOrdinal = readerUiState.sessionState.currentCursor?.ordinal
            LaunchedEffect(route.workId, activeReaderOrdinal) {
                val ordinal = activeReaderOrdinal ?: return@LaunchedEffect
                companionVm?.syncReaderChapter(route.workId, ordinal)
            }

            val workScopedPins = if (companionState.workId == route.workId) {
                companionState.pinnedBlocks
            } else {
                emptyList()
            }
            val companionPinsJson = remember(workScopedPins) {
                encodeCompanionPinsJson(workScopedPins)
            }
            ReflowReaderScreen(
                viewModel = readerVm,
                foliateWebAdapter = container.foliateWebAdapter,
                onBackToDetail = {
                    companionVm?.setDetent(CompanionDetent.CLOSED)
                    popBack()
                },
                onReaderChapterChanged = { ordinal ->
                    companionVm?.onReaderChapterChanged(ordinal)
                },
                companionRunningCount = companionState.runningTaskCount,
                companionHasUnreadDone = companionState.hasUnreadBackgroundCompletion,
                companionPinsJson = companionPinsJson,
                onOpenCompanionPin = { ordinal, blockId, toolId ->
                    val pinAnchor = ReadingAnchor.BlockOffset(
                        ordinal = ordinal,
                        blockId = blockId,
                        charStart = 0,
                        charEnd = 0,
                        snippet = "",
                    )
                    // Reuse the passage the pinned result answered; a blank one (legacy row or
                    // the ask chip) keeps the block label so the sheet still has a scope.
                    val pinSelectedText = resolvePinSelectedText(
                        pins = workScopedPins,
                        blockId = blockId,
                        toolId = toolId,
                        fallback = "[${blockId.value}]",
                    )
                    val existingVm = companionVm
                    if (existingVm != null) {
                        existingVm.openSheet(
                            workId = route.workId,
                            currentOrdinal = ordinal,
                            detent = CompanionDetent.HALF,
                            selectionAnchor = pinAnchor,
                            selectedText = pinSelectedText,
                            initialToolId = toolId,
                            selectedBlockIds = listOf(blockId),
                            onJumpedToReader = { readerVm.markJumpedFromCompanion() },
                        )
                    } else {
                        companionActivated = true
                        pendingCompanionOpen = PendingCompanionOpenRequest(
                            workId = route.workId,
                            ordinal = ordinal,
                            selectionAnchor = pinAnchor,
                            selectedText = pinSelectedText,
                            toolId = toolId,
                            selectedBlockIds = listOf(blockId),
                            onJumpedToReader = { readerVm.markJumpedFromCompanion() },
                        )
                    }
                },
                onOpenCompanion = { ordinal, selAnchor, selText, toolId, selBlockIds ->
                    val existingVm = companionVm
                    if (existingVm != null) {
                        existingVm.openSheet(
                            workId = route.workId,
                            currentOrdinal = ordinal,
                            detent = CompanionDetent.HALF,
                            selectionAnchor = selAnchor,
                            selectedText = selText,
                            initialToolId = toolId,
                            selectedBlockIds = selBlockIds,
                            onJumpedToReader = {
                                readerVm.markJumpedFromCompanion()
                            },
                        )
                    } else {
                        companionActivated = true
                        pendingCompanionOpen = PendingCompanionOpenRequest(
                            workId = route.workId,
                            ordinal = ordinal,
                            selectionAnchor = selAnchor,
                            selectedText = selText,
                            toolId = toolId,
                            selectedBlockIds = selBlockIds,
                            onJumpedToReader = {
                                readerVm.markJumpedFromCompanion()
                            },
                        )
                    }
                },
                companionOverlay = {
                    val activeCompanionVm = companionVm
                    if (activeCompanionVm != null &&
                        (companionActivated || companionState.detent != CompanionDetent.CLOSED)
                    ) {
                        CompanionSheetOverlay(
                            viewModel = activeCompanionVm,
                            vizHostController = container.vizHostController,
                            onOpenProviderConfig = {
                                if (currentRoute != BanReadRoute.Settings) {
                                    navigateTo(BanReadRoute.Settings)
                                }
                            },
                        )
                    }
                },
            )
        }

        is BanReadRoute.PdfReader -> {
            val pdfVm: PdfReaderViewModel = viewModel(
                key = "pdf_${route.workId.raw}",
                factory = PdfReaderViewModel.factory(
                    workId = route.workId,
                    libraryVault = container.libraryVault,
                    readerEngine = container.pdfReaderEngine,
                    pdfSurfaceController = container.pdfSurfaceController,
                    companionEngine = container.companionEngine,
                    appPreferences = container.appPreferences,
                    syncCoordinator = container.syncCoordinator,
                ),
            )

            DisposableEffect(route.workId, volumeTurnEnabled) {
                onBindReaderVolumePager(
                    true,
                    volumeTurnEnabled,
                    { pdfVm.prevPage() },
                    { pdfVm.nextPage() },
                )
                onDispose {
                    onBindReaderVolumePager(false, volumeTurnEnabled, null, null)
                }
            }

            PdfReaderScreen(
                viewModel = pdfVm,
                onBack = { popBack() },
                onSwitchedToReflow = {
                    backStack[backStack.lastIndex] = BanReadRoute.ReflowReader(route.workId, forceReopen = true)
                },
                onOpenSettingsForVision = {
                    navigateTo(BanReadRoute.Settings)
                },
            )
        }
    }
    }
}

@Composable
private fun BanReadWarmupPlaceholder() {
    val palette = BanReadTheme.palette
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.paper),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            BanReadSeal(size = 56.dp)
            Text(
                text = "伴读",
                color = palette.ink,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = "正在准备书库…",
                color = palette.ink3,
                fontSize = 12.sp,
            )
        }
    }
}

internal fun resolvePinSelectedText(
    pins: List<app.banread.model.CompanionBlockPin>,
    blockId: app.banread.model.BlockId,
    toolId: app.banread.model.ToolId?,
    fallback: String,
): String = pins.firstOrNull { it.blockId == blockId }
    ?.tools
    ?.firstOrNull { it.toolId == toolId }
    ?.selectedText
    ?.takeIf { it.isNotBlank() }
    ?: fallback

private fun encodeCompanionPinsJson(pins: List<app.banread.model.CompanionBlockPin>): String {
    if (pins.isEmpty()) return "[]"
    val labelMap = mapOf(
        "critique" to "细读",
        "explain" to "解释",
        "translate" to "翻译",
        "diagram" to "图解",
    )
    val arr = org.json.JSONArray()
    for (pin in pins) {
        val chips = org.json.JSONArray()
        for (tool in pin.tools) {
            val chip = org.json.JSONObject()
            chip.put("toolId", tool.toolId.raw)
            chip.put("label", labelMap[tool.toolId.raw] ?: tool.toolId.raw)
            chips.put(chip)
        }
        if (pin.qaCount > 0) {
            val qaChip = org.json.JSONObject()
            qaChip.put("toolId", "ask")
            qaChip.put("label", "追问 ${pin.qaCount}")
            chips.put(qaChip)
        }
        if (chips.length() > 0) {
            val obj = org.json.JSONObject()
            obj.put("blockId", pin.blockId.value)
            obj.put("chips", chips)
            arr.put(obj)
        }
    }
    return arr.toString()
}
