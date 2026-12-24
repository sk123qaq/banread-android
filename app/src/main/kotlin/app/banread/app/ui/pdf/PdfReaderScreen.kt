package app.banread.app.ui.pdf

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.banread.app.ui.components.RemoteCursorBannerCard
import app.banread.app.ui.theme.BanReadTheme

@Composable
fun PdfReaderScreen(
    viewModel: PdfReaderViewModel,
    onBack: () -> Unit,
    onSwitchedToReflow: () -> Unit,
    onOpenSettingsForVision: () -> Unit,
    onOpenArchive: () -> Unit = {},
) {
    val state by viewModel.uiState.collectAsState()
    val palette = BanReadTheme.palette
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(state.shouldSwitchToReflowScreen) {
        if (state.shouldSwitchToReflowScreen) {
            viewModel.consumeSwitchToReflowScreen()
            onSwitchedToReflow()
        }
    }

    LaunchedEffect(state.statusBanner) {
        val msg = state.statusBanner ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.clearStatusBanner()
    }

    DisposableEffect(viewModel) {
        viewModel.onSurfaceAttached()
        onDispose { viewModel.onSurfaceDetached() }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.paperDeep)
            .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal)),
    ) {
        val errorMessage = state.renderErrorMessage
        if (errorMessage != null) {
            PdfRenderErrorCard(
                message = errorMessage,
                onRetry = viewModel::retryLoadOrRender,
                onBack = onBack,
            )
        } else {
            val rendered = state.renderedPage
            if (rendered != null) {
                PdfPageStage(state = state, viewModel = viewModel)
            } else if (state.isLoading) {
                CircularProgressIndicator(
                    color = palette.cinnabar,
                    modifier = Modifier.align(Alignment.Center),
                )
            }
        }

        if (errorMessage == null) {
            val remoteBanner = state.remoteCursorBanner
            if (remoteBanner != null) {
                RemoteCursorBannerCard(
                    message = remoteBanner.message,
                    onJump = viewModel::jumpToRemoteCursor,
                    onIgnore = viewModel::dismissRemoteCursorBanner,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .statusBarsPadding()
                        .padding(horizontal = 12.dp, vertical = 58.dp),
                )
            }
            if (state.hudVisible) {
                PdfHud(
                    state = state,
                    onBack = onBack,
                    onOpenArchive = onOpenArchive,
                    viewModel = viewModel,
                )
            } else {
                PdfMiniChrome(state = state, viewModel = viewModel)
            }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding(),
        )
    }

    if (state.showPageJumpDialog) {
        PdfPageJumpDialog(
            pageCount = state.viewportState.pageCount,
            currentPage = state.viewportState.pageIndex,
            onConfirm = { target ->
                viewModel.dismissPageJumpDialog()
                viewModel.jumpToPage(target - 1)
            },
            onDismiss = viewModel::dismissPageJumpDialog,
        )
    }

    if (state.showThemeSheet) {
        PdfThemeSheet(
            currentTheme = state.currentTheme,
            onSelect = { theme ->
                viewModel.applyTheme(theme)
                viewModel.dismissThemeSheet()
            },
            onDismiss = viewModel::dismissThemeSheet,
        )
    }

    if (state.showVlmPromptDialog) {
        ScannedCropPromptDialog(
            pageIndex = state.viewportState.pageIndex,
            onSubmit = { q -> viewModel.submitScannedRegionQuestion(q) },
            onDismiss = viewModel::clearCropSelection,
        )
    }

    if (state.showVlmResultSheet) {
        PdfVlmResultSheet(
            state = state,
            viewModel = viewModel,
            onOpenSettingsForVision = onOpenSettingsForVision,
        )
    }
}
