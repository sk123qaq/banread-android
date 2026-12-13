package app.banread.app.ui.settings

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.ActivityCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import app.banread.model.observability.logFailure
import app.banread.model.observability.runCatchingCancellable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.banread.app.ui.theme.BanReadTheme
import app.banread.app.ui.components.BanReadIcons
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

@Composable
internal fun QrCameraScannerStage(
    paused: Boolean,
    torchEnabled: Boolean,
    onToggleTorch: () -> Unit,
    onPickAlbumQr: (() -> Unit)? = null,
    onPickOfflinePackage: (() -> Unit)? = null,
    onOpenManualPaste: () -> Unit,
    onQrDetected: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val palette = BanReadTheme.palette

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    var cameraRef by remember { mutableStateOf<Camera?>(null) }
    var cameraProviderRef by remember { mutableStateOf<ProcessCameraProvider?>(null) }
    val scannerDisposed = remember { AtomicBoolean(false) }
    val lastDecodedPayload = remember { AtomicReference<String?>(null) }
    val lastDecodedAtMs = remember { AtomicLong(0L) }

    val latestPaused by rememberUpdatedState(paused)
    val latestOnQrDetected by rememberUpdatedState(onQrDetected)

    var hasRequestedOnce by rememberSaveable { mutableStateOf(false) }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasCameraPermission = granted
        if (!granted) {
            hasRequestedOnce = true
        }
    }

    val activity = remember(context) { context.findActivityOrNull() }
    val isPermanentlyDenied = !hasCameraPermission &&
        hasRequestedOnce &&
        activity != null &&
        !ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.CAMERA)

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasCameraPermission = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.CAMERA,
                ) == PackageManager.PERMISSION_GRANTED
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(cameraRef, torchEnabled) {
        runCatchingCancellable {
            cameraRef?.cameraControl?.enableTorch(torchEnabled)
        }.logFailure("QrScannerView", "enableTorch")
    }

    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    DisposableEffect(Unit) {
        onDispose {
            // 相机绑定的是 Activity 生命周期而非本组合，离开扫码界面必须显式解绑，
            // 否则相机在其他界面继续打开（耗电/占用相机）。
            scannerDisposed.set(true)
            runCatching { cameraProviderRef?.unbindAll() }
                .logFailure("QrScannerView", "unbindAll")
            cameraRef = null
            cameraProviderRef = null
            analysisExecutor.shutdown()
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF0F1218)),
    ) {
        if (hasCameraPermission) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    val previewView = PreviewView(ctx).apply {
                        scaleType = PreviewView.ScaleType.FILL_CENTER
                    }
                    val providerFuture = ProcessCameraProvider.getInstance(ctx)
                    providerFuture.addListener(
                        {
                            runCatching {
                                if (scannerDisposed.get()) return@runCatching
                                val provider = providerFuture.get()
                                cameraProviderRef = provider
                                val preview = Preview.Builder().build().also {
                                    it.surfaceProvider = previewView.surfaceProvider
                                }
                                val analysis = ImageAnalysis.Builder()
                                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                                    .build()
                                    .also { imageAnalysis ->
                                        val frameDecoder = ReusableQrFrameDecoder()
                                        imageAnalysis.setAnalyzer(analysisExecutor) { imageProxy ->
                                            try {
                                                if (!latestPaused) {
                                                    val decoded = frameDecoder.decode(
                                                        imageProxy.planes.firstOrNull()?.buffer ?: return@setAnalyzer,
                                                        imageProxy.width,
                                                        imageProxy.height,
                                                        imageProxy.planes.first().rowStride,
                                                        imageProxy.planes.first().pixelStride,
                                                    )
                                                    if (!decoded.isNullOrBlank()) {
                                                        val now = System.currentTimeMillis()
                                                        if (decoded != lastDecodedPayload.get() || now - lastDecodedAtMs.get() > 2_500L) {
                                                            lastDecodedPayload.set(decoded)
                                                            lastDecodedAtMs.set(now)
                                                            previewView.post {
                                                                latestOnQrDetected(decoded)
                                                            }
                                                        }
                                                    }
                                                }
                                            } finally {
                                                imageProxy.close()
                                            }
                                        }
                                    }
                                provider.unbindAll()
                                val cam = provider.bindToLifecycle(
                                    lifecycleOwner,
                                    CameraSelector.DEFAULT_BACK_CAMERA,
                                    preview,
                                    analysis,
                                )
                                cameraRef = cam
                            }.logFailure("QrScannerView", "bindCamera")
                        },
                        ContextCompat.getMainExecutor(ctx),
                    )
                    previewView
                },
            )
            ScannerViewfinderOverlay(accentColor = palette.cinnabar)
        } else {
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = if (isPermanentlyDenied) {
                        "相机权限已被拒绝，请在系统设置中允许伴读使用相机"
                    } else {
                        "需要相机权限以扫描伴读二维码"
                    },
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Surface(
                    modifier = Modifier.clickable {
                        if (isPermanentlyDenied) {
                            runCatching {
                                context.startActivity(
                                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                        data = Uri.fromParts("package", context.packageName, null)
                                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    },
                                )
                            }
                        } else {
                            permissionLauncher.launch(Manifest.permission.CAMERA)
                        }
                    },
                    color = palette.cinnabar,
                    shape = RoundedCornerShape(999.dp),
                ) {
                    Text(
                        text = if (isPermanentlyDenied) "前往系统设置开启相机权限" else "授权相机",
                        color = palette.onAccent,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 9.dp),
                    )
                }
                Surface(
                    modifier = Modifier.clickable(onClick = onOpenManualPaste),
                    color = Color.White.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(999.dp),
                ) {
                    Text(
                        text = "手动输入配对链接",
                        color = Color.White,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
            }
        }

        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 26.dp, start = 16.dp, end = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (hasCameraPermission) {
                Surface(
                    color = Color.Black.copy(alpha = 0.45f),
                    shape = RoundedCornerShape(999.dp),
                ) {
                    Text(
                        text = "对准伴读二维码自动识别",
                        color = Color.White.copy(alpha = 0.9f),
                        fontSize = 11.5.sp,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                    )
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ScannerCircleAction(
                    glyph = "⚡",
                    icon = BanReadIcons.Torch,
                    label = "手电筒",
                    active = torchEnabled,
                    activeColor = palette.cinnabar,
                    onClick = onToggleTorch,
                )
                if (onPickAlbumQr != null) {
                    ScannerCircleAction(
                        glyph = "▣",
                        icon = BanReadIcons.QrCode,
                        label = "相册",
                        active = false,
                        activeColor = palette.cinnabar,
                        onClick = onPickAlbumQr,
                    )
                }
                if (onPickOfflinePackage != null) {
                    ScannerCircleAction(
                        glyph = "↓",
                        icon = BanReadIcons.Download,
                        label = "离线包",
                        active = false,
                        activeColor = palette.cinnabar,
                        onClick = onPickOfflinePackage,
                    )
                }
                ScannerCircleAction(
                    glyph = "⧉",
                    icon = BanReadIcons.LinkArrow,
                    label = "粘贴链接",
                    active = false,
                    activeColor = palette.cinnabar,
                    onClick = onOpenManualPaste,
                )
            }
        }
    }
}

@Composable
private fun ScannerCircleAction(
    glyph: String,
    icon: ImageVector? = null,
    label: String,
    active: Boolean,
    activeColor: Color,
    onClick: () -> Unit,
) {
    val palette = BanReadTheme.palette
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
        modifier = Modifier.clickable(onClick = onClick),
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(if (active) activeColor else Color.White.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (active) palette.onAccent else Color.White,
                    modifier = Modifier.size(20.dp),
                )
            } else {
                Text(
                    text = glyph,
                    color = if (active) palette.onAccent else Color.White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        Text(
            text = label,
            color = Color.White.copy(alpha = 0.9f),
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun ScannerViewfinderOverlay(accentColor: Color) {
    val isEink = BanReadTheme.palette.isEink
    val laserProgress = if (isEink) {
        0.5f
    } else {
        val infinite = rememberInfiniteTransition(label = "scanner_laser")
        infinite.animateFloat(
            initialValue = 0.08f,
            targetValue = 0.92f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 2000, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "laser_y",
        ).value
    }

    Canvas(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen },
    ) {
        val boxSide = (size.minDimension * 0.62f).coerceIn(180.dp.toPx(), 256.dp.toPx())
        val left = (size.width - boxSide) / 2f
        val top = (size.height - boxSide) / 2f - 28.dp.toPx()
        val cornerLen = 22.dp.toPx()
        val strokeW = 3.dp.toPx()

        drawRect(color = Color.Black.copy(alpha = 0.52f))
        drawRoundRect(
            color = Color.Transparent,
            topLeft = Offset(left, top),
            size = Size(boxSide, boxSide),
            cornerRadius = CornerRadius(14.dp.toPx(), 14.dp.toPx()),
            blendMode = BlendMode.Clear,
        )

        val right = left + boxSide
        val bottom = top + boxSide

        drawLine(accentColor, Offset(left, top), Offset(left + cornerLen, top), strokeW, StrokeCap.Round)
        drawLine(accentColor, Offset(left, top), Offset(left, top + cornerLen), strokeW, StrokeCap.Round)

        drawLine(accentColor, Offset(right - cornerLen, top), Offset(right, top), strokeW, StrokeCap.Round)
        drawLine(accentColor, Offset(right, top), Offset(right, top + cornerLen), strokeW, StrokeCap.Round)

        drawLine(accentColor, Offset(left, bottom - cornerLen), Offset(left, bottom), strokeW, StrokeCap.Round)
        drawLine(accentColor, Offset(left, bottom), Offset(left + cornerLen, bottom), strokeW, StrokeCap.Round)

        drawLine(accentColor, Offset(right - cornerLen, bottom), Offset(right, bottom), strokeW, StrokeCap.Round)
        drawLine(accentColor, Offset(right, bottom - cornerLen), Offset(right, bottom), strokeW, StrokeCap.Round)

        val laserY = top + boxSide * laserProgress
        drawLine(
            color = accentColor.copy(alpha = 0.9f),
            start = Offset(left + 12.dp.toPx(), laserY),
            end = Offset(right - 12.dp.toPx(), laserY),
            strokeWidth = 2.dp.toPx(),
            cap = StrokeCap.Round,
        )
    }
}

internal class ReusableQrFrameDecoder(
    private val hints: Map<DecodeHintType, Any> = QrCodeGenerator.qrDecodeHints,
) {
    private val reader = MultiFormatReader().apply { setHints(hints) }
    private var yBuffer = ByteArray(0)
    private var rowBuffer = ByteArray(0)

    fun decode(buffer: ByteBuffer, width: Int, height: Int, rowStride: Int, pixelStride: Int = 1): String? {
        val minRowBytes = if (pixelStride == 1) width else (width - 1) * pixelStride + 1
        require(width > 0 && height > 0 && pixelStride > 0 && rowStride >= minRowBytes)
        if (yBuffer.size < width * height) yBuffer = ByteArray(width * height)
        if (rowBuffer.size < rowStride) rowBuffer = ByteArray(rowStride)
        val limit = buffer.limit()
        if (pixelStride == 1) {
            if (rowStride == width) {
                if (limit < width * height) return null
                buffer.position(0)
                buffer.get(yBuffer, 0, width * height)
            } else {
                for (row in 0 until height) {
                    val rowStart = row * rowStride
                    if (rowStart > limit || limit - rowStart < width) return null
                    buffer.position(rowStart)
                    buffer.get(yBuffer, row * width, width)
                }
            }
        } else {
            for (row in 0 until height) {
                val rowStart = row * rowStride
                if (rowStart > limit) return null
                buffer.position(rowStart)
                val toRead = minOf(rowStride, buffer.remaining())
                if (toRead < minRowBytes) return null
                buffer.get(rowBuffer, 0, toRead)
                for (column in 0 until width) {
                    yBuffer[row * width + column] = rowBuffer[column * pixelStride]
                }
            }
        }
        return try {
            val source = PlanarYUVLuminanceSource(yBuffer, width, height, 0, 0, width, height, false)
            reader.decodeWithState(BinaryBitmap(HybridBinarizer(source))).text
        } catch (_: com.google.zxing.ReaderException) {
            null
        } finally {
            reader.reset()
        }
    }
}

private tailrec fun Context.findActivityOrNull(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivityOrNull()
    else -> null
}
