package com.velodeck.app.features

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.YuvImage
import android.hardware.camera2.CaptureRequest
import android.util.Range
import android.util.Size
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Cameraswitch
import androidx.compose.material.icons.rounded.FlashOff
import androidx.compose.material.icons.rounded.FlashOn
import androidx.compose.material.icons.rounded.Flip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size as ComposeSize
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.velodeck.app.core.ConnectionClient
import com.velodeck.app.core.ConnectionStatus
import com.velodeck.app.ui.components.veloScreenBackground
import com.velodeck.app.ui.theme.VeloColors
import kotlinx.coroutines.delay
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

private enum class CameraPreset(
    val label: String,
    val sub: String,
    val width: Int,
    val height: Int,
    val fps: Int,
    val quality: Int
) {
    FLUID("Smooth", "720p • 60 FPS", 1280, 720, 60, 78),
    BALANCED("Balanced", "1080p • 30 FPS", 1920, 1080, 30, 82),
    MAX("Maximum", "1080p • 60 FPS", 1920, 1080, 60, 78)
}

@OptIn(ExperimentalCamera2Interop::class)
@Composable
fun CameraStreamScreen(
    client: ConnectionClient,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val connStatus by client.status.collectAsStateWithLifecycle()
    val isUsbTransport = (connStatus as? ConnectionStatus.Connected)?.transport == "usb"

    var hasCameraPerm by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> hasCameraPerm = granted }

    var useFront by remember { mutableStateOf(true) }
    var mirrorHorizontal by remember { mutableStateOf(true) }
    var crop169 by remember { mutableStateOf(true) }
    var zoomRatio by remember { mutableFloatStateOf(1f) }
    var oledDim by remember { mutableStateOf(false) }
    var focusPoint by remember { mutableStateOf<Offset?>(null) }
    var focusTs by remember { mutableLongStateOf(0L) }
    var focusAlpha by remember { mutableFloatStateOf(0f) }
    var preset by remember { mutableStateOf(CameraPreset.BALANCED) }
    var torchOn by remember { mutableStateOf(false) }
    var streaming by remember { mutableStateOf(false) }
    var liveFps by remember { mutableIntStateOf(0) }
    var liveMbps by remember { mutableFloatStateOf(0f) }
    var liveQuality by remember { mutableIntStateOf(preset.quality) }
    var droppedPerSec by remember { mutableIntStateOf(0) }

    val executor = remember { Executors.newSingleThreadExecutor() }
    val previewView = remember { PreviewView(context) }
    var boundCamera by remember { mutableStateOf<Camera?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            client.stopCameraStream()
            executor.shutdown()
        }
    }

    LaunchedEffect(torchOn, boundCamera, useFront) {
        boundCamera?.cameraControl?.enableTorch(torchOn && !useFront)
    }

    LaunchedEffect(zoomRatio, boundCamera) {
        val state = boundCamera?.cameraInfo?.zoomState?.value
        val clamped = if (state != null) zoomRatio.coerceIn(state.minZoomRatio, state.maxZoomRatio) else zoomRatio
        boundCamera?.cameraControl?.setZoomRatio(clamped)
    }

    LaunchedEffect(focusTs) {
        if (focusTs > 0L) {
            focusAlpha = 1f
            delay(500)
            repeat(10) {
                delay(25)
                focusAlpha = (1f - (it + 1) / 10f).coerceAtLeast(0f)
            }
            focusAlpha = 0f
        }
    }

    LaunchedEffect(streaming, preset) {
        if (streaming) {
            client.startCameraStream(preset.width, preset.height, preset.fps)
            liveQuality = preset.quality
        } else {
            client.stopCameraStream()
            liveFps = 0
            liveMbps = 0f
            droppedPerSec = 0
        }
    }

    if (hasCameraPerm) {
        LaunchedEffect(useFront, preset) {
            val provider = ProcessCameraProvider.getInstance(context).get()
            val selector = if (useFront) {
                CameraSelector.DEFAULT_FRONT_CAMERA
            } else {
                CameraSelector.DEFAULT_BACK_CAMERA
            }

            val targetSize = Size(preset.width, preset.height)
            val resSelector = ResolutionSelector.Builder()
                .setResolutionStrategy(
                    ResolutionStrategy(targetSize, ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)
                )
                .build()

            val preview = Preview.Builder()
                .setResolutionSelector(resSelector)
                .build()
                .also { it.surfaceProvider = previewView.surfaceProvider }

            val analysisBuilder = ImageAnalysis.Builder()
                .setResolutionSelector(resSelector)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)

            Camera2Interop.Extender(analysisBuilder).setCaptureRequestOption(
                CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE,
                Range(minOf(30, preset.fps), preset.fps)
            )

            val analysis = analysisBuilder.build()
            var windowStart = System.currentTimeMillis()
            var windowFrames = 0
            var windowBytes = 0L
            var windowDrops = 0
            var adaptiveQuality = preset.quality
            val baos = ExposedByteArrayOutputStream(180 * 1024)
            val nv21Scratch = Nv21Scratch()

            analysis.setAnalyzer(executor) { image ->
                try {
                    if (streaming) {
                        val queueBytes = client.cameraQueueSizeBytes()
                        if (queueBytes > 280_000L) {
                            windowDrops++
                            adaptiveQuality = (adaptiveQuality - 6).coerceAtLeast(56)
                        } else {
                            if (queueBytes > 130_000L) {
                                adaptiveQuality = (adaptiveQuality - 4).coerceAtLeast(56)
                            } else if (queueBytes < 32_000L && adaptiveQuality < preset.quality) {
                                adaptiveQuality = (adaptiveQuality + 2).coerceAtMost(preset.quality)
                            }

                            val nv21 = yuv420ToNv21(image, nv21Scratch)
                            val rotQuarters = ((image.imageInfo.rotationDegrees / 90) and 0x03)
                            val cropRect = computeCameraCropRect(image.width, image.height, rotQuarters, crop169)
                            val flags = if (mirrorHorizontal) 1 else 0

                            baos.reset()
                            baos.write('V'.code)
                            baos.write('D'.code)
                            baos.write(rotQuarters)
                            baos.write(flags)

                            val yuvImage = YuvImage(nv21, ImageFormat.NV21, image.width, image.height, null)
                            yuvImage.compressToJpeg(cropRect, adaptiveQuality, baos)

                            val ok = client.sendCameraFrame(baos.internalBuffer(), baos.size(), 280_000L)
                            if (ok) {
                                windowFrames++
                                windowBytes += baos.size().toLong()
                            } else {
                                windowDrops++
                            }
                        }
                        val now = System.currentTimeMillis()
                        val elapsed = now - windowStart
                        if (elapsed >= 1000L) {
                            liveFps = windowFrames
                            liveMbps = (windowBytes * 8f) / (elapsed * 1000f)
                            liveQuality = adaptiveQuality
                            droppedPerSec = windowDrops
                            windowFrames = 0
                            windowBytes = 0L
                            windowDrops = 0
                            windowStart = now
                        }
                    }
                } finally {
                    image.close()
                }
            }

            runCatching {
                provider.unbindAll()
                boundCamera = provider.bindToLifecycle(lifecycleOwner, selector, preview, analysis)
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .veloScreenBackground(VeloColors.Emerald)
    ) {
        if (!hasCameraPerm) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Text("Camera permission is required for the virtual camera.", style = MaterialTheme.typography.titleMedium)
                OutlinedButton(
                    onClick = { permLauncher.launch(Manifest.permission.CAMERA) },
                    modifier = Modifier.padding(top = 12.dp)
                ) {
                    Text("Allow")
                }
            }
        } else {
            // CameraX PreviewView already mirrors front camera by default
            val flipPreview = mirrorHorizontal != useFront
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(boundCamera) {
                        detectTapGestures { offset ->
                            val pt = previewView.meteringPointFactory.createPoint(offset.x, offset.y)
                            val action = FocusMeteringAction.Builder(pt)
                                .setAutoCancelDuration(3, TimeUnit.SECONDS)
                                .build()
                            boundCamera?.cameraControl?.startFocusAndMetering(action)
                            focusPoint = offset
                            focusTs = System.currentTimeMillis()
                        }
                    }
            ) {
                AndroidView(
                    factory = { previewView },
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { scaleX = if (flipPreview) -1f else 1f }
                )
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val fp = focusPoint
                    if (fp != null && focusAlpha > 0f) {
                        val s = 54.dp.toPx()
                        drawRect(
                            color = VeloColors.Cyan.copy(alpha = focusAlpha),
                            topLeft = Offset(fp.x - s / 2f, fp.y - s / 2f),
                            size = ComposeSize(s, s),
                            style = Stroke(width = 2.dp.toPx())
                        )
                    }
                }
            }
        }

        // Top Floating HUD
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .safeDrawingPadding()
                .padding(16.dp)
                .align(Alignment.TopCenter),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(shape = CircleShape, color = VeloColors.Canvas.copy(alpha = 0.72f)) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = VeloColors.TextPrimary)
                }
            }

            Surface(
                shape = RoundedCornerShape(999.dp),
                color = VeloColors.Canvas.copy(alpha = 0.78f),
                border = BorderStroke(
                    1.dp,
                    when {
                        !streaming -> VeloColors.BorderStrong
                        droppedPerSec >= 3 -> VeloColors.Amber
                        else -> VeloColors.Emerald
                    }
                )
            ) {
                val hudText = if (streaming) {
                    val mbpsTxt = String.format(java.util.Locale.US, "%.1f", liveMbps)
                    "LIVE • $liveFps FPS • ${mbpsTxt} Mbps • Q$liveQuality"
                } else {
                    "READY"
                }
                Text(
                    text = hudText,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.labelLarge,
                    color = when {
                        !streaming -> VeloColors.TextPrimary
                        droppedPerSec >= 3 -> VeloColors.Amber
                        else -> VeloColors.Emerald
                    }
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Surface(
                    shape = CircleShape,
                    color = if (crop169) VeloColors.CyanMuted else VeloColors.Canvas.copy(alpha = 0.72f),
                    border = if (crop169) BorderStroke(1.dp, VeloColors.Cyan) else null
                ) {
                    IconButton(onClick = { crop169 = !crop169 }) {
                        Icon(
                            Icons.Rounded.AspectRatio,
                            contentDescription = "16:9 Landscape Webcam",
                            tint = if (crop169) VeloColors.Cyan else VeloColors.TextPrimary
                        )
                    }
                }
                Surface(
                    shape = CircleShape,
                    color = if (mirrorHorizontal) VeloColors.CyanMuted else VeloColors.Canvas.copy(alpha = 0.72f),
                    border = if (mirrorHorizontal) BorderStroke(1.dp, VeloColors.Cyan) else null
                ) {
                    IconButton(onClick = { mirrorHorizontal = !mirrorHorizontal }) {
                        Icon(
                            Icons.Rounded.Flip,
                            contentDescription = "Mirror Image",
                            tint = if (mirrorHorizontal) VeloColors.Cyan else VeloColors.TextPrimary
                        )
                    }
                }
                if (!useFront) {
                    Surface(shape = CircleShape, color = VeloColors.Canvas.copy(alpha = 0.72f)) {
                        IconButton(onClick = { torchOn = !torchOn }) {
                            Icon(
                                if (torchOn) Icons.Rounded.FlashOn else Icons.Rounded.FlashOff,
                                contentDescription = "Flash",
                                tint = if (torchOn) VeloColors.Amber else VeloColors.TextPrimary
                            )
                        }
                    }
                }
                Surface(shape = CircleShape, color = VeloColors.Canvas.copy(alpha = 0.72f)) {
                    IconButton(onClick = { oledDim = true }) {
                        Icon(Icons.Rounded.Bedtime, contentDescription = "Dim Screen", tint = VeloColors.TextSecondary)
                    }
                }
                Surface(shape = CircleShape, color = VeloColors.Canvas.copy(alpha = 0.72f)) {
                    IconButton(onClick = {
                        val nextFront = !useFront
                        useFront = nextFront
                        mirrorHorizontal = nextFront
                        if (nextFront) torchOn = false
                    }) {
                        Icon(Icons.Rounded.Cameraswitch, contentDescription = "Switch Camera", tint = VeloColors.TextPrimary)
                    }
                }
            }
        }

        // Bottom Controls Dock — Zoom + 3 crystal-clear presets
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = VeloColors.Canvas.copy(alpha = 0.85f),
            border = BorderStroke(1.dp, VeloColors.BorderStrong),
            modifier = Modifier
                .fillMaxWidth()
                .safeDrawingPadding()
                .padding(16.dp)
                .align(Alignment.BottomCenter)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(1f to "1x", 1.5f to "1.5x", 2f to "2x", 3f to "3x").forEach { (z, lbl) ->
                        val active = kotlin.math.abs(zoomRatio - z) < 0.1f
                        Surface(
                            onClick = { zoomRatio = z },
                            modifier = Modifier.weight(1f).height(34.dp),
                            shape = RoundedCornerShape(9.dp),
                            color = if (active) VeloColors.CyanMuted else VeloColors.Surface,
                            border = BorderStroke(1.dp, if (active) VeloColors.Cyan else VeloColors.Border)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(lbl, style = MaterialTheme.typography.bodySmall, color = if (active) VeloColors.Cyan else VeloColors.TextPrimary)
                            }
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CameraPreset.entries.forEach { item ->
                        PresetPill(
                            title = item.label,
                            subtitle = item.sub,
                            active = preset == item,
                            modifier = Modifier.weight(1f),
                            onClick = { preset = item }
                        )
                    }
                }

                if (streaming && droppedPerSec >= 3 && !isUsbTransport) {
                    Text(
                        text = "Wi-Fi is busy — USB (ADB) recommended for smooth 1080p60",
                        style = MaterialTheme.typography.bodySmall,
                        color = VeloColors.Amber
                    )
                }

                Button(
                    onClick = { streaming = !streaming },
                    enabled = hasCameraPerm,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (streaming) VeloColors.Crimson else VeloColors.Emerald,
                        contentColor = if (streaming) VeloColors.TextPrimary else VeloColors.Canvas
                    )
                ) {
                    Text(
                        text = if (streaming) "Stop Virtual Camera" else "Start Virtual Camera",
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        if (oledDim) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
                    .pointerInput(Unit) {
                        detectTapGestures(onDoubleTap = { oledDim = false })
                    },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (streaming) "Live • Double tap to wake" else "Screen dimmed • Double tap to wake",
                    style = MaterialTheme.typography.bodySmall,
                    color = VeloColors.TextSecondary.copy(alpha = 0.45f)
                )
            }
        }
    }
}

@Composable
private fun PresetPill(
    title: String,
    subtitle: String,
    active: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        modifier = modifier.height(52.dp),
        shape = RoundedCornerShape(12.dp),
        color = if (active) VeloColors.CyanMuted else VeloColors.Surface,
        border = BorderStroke(1.dp, if (active) VeloColors.Cyan else VeloColors.BorderStrong)
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                color = if (active) VeloColors.Cyan else VeloColors.TextPrimary
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = if (active) VeloColors.Cyan.copy(alpha = 0.85f) else VeloColors.TextSecondary,
                maxLines = 1
            )
        }
    }
}

private class ExposedByteArrayOutputStream(size: Int) : ByteArrayOutputStream(size) {
    fun internalBuffer(): ByteArray = buf
}

private class Nv21Scratch {
    var nv21: ByteArray = ByteArray(0)
    var vRow: ByteArray = ByteArray(0)
    var uRow: ByteArray = ByteArray(0)
}

private fun computeCameraCropRect(
    width: Int,
    height: Int,
    rotQuarters: Int,
    crop169: Boolean
): Rect {
    val evenW = width and 1.inv()
    val evenH = height and 1.inv()
    if (!crop169 || evenW < 4 || evenH < 4) {
        return Rect(0, 0, evenW.coerceAtLeast(width), evenH.coerceAtLeast(height))
    }
    // After rotating by 90/270 degrees on PC, sensor width & height swap
    val targetSensorRatio = if ((rotQuarters and 1) == 1) 9.0 / 16.0 else 16.0 / 9.0
    val curRatio = evenW.toDouble() / evenH.toDouble()
    if (kotlin.math.abs(curRatio - targetSensorRatio) < 0.02) {
        return Rect(0, 0, evenW, evenH)
    }
    val cropW: Int
    val cropH: Int
    if (curRatio > targetSensorRatio) {
        cropH = evenH
        cropW = kotlin.math.round(evenH * targetSensorRatio).toInt().coerceIn(2, evenW) and 1.inv()
    } else {
        cropW = evenW
        cropH = kotlin.math.round(evenW / targetSensorRatio).toInt().coerceIn(2, evenH) and 1.inv()
    }
    val left = ((evenW - cropW) / 2) and 1.inv()
    val top = ((evenH - cropH) / 2) and 1.inv()
    return Rect(left, top, left + cropW, top + cropH)
}

private fun yuv420ToNv21(image: ImageProxy, scratch: Nv21Scratch): ByteArray {
    val width = image.width
    val height = image.height
    val ySize = width * height
    val totalSize = ySize + ySize / 2
    if (scratch.nv21.size != totalSize) {
        scratch.nv21 = ByteArray(totalSize)
    }
    val out = scratch.nv21

    val yPlane = image.planes[0]
    val uPlane = image.planes[1]
    val vPlane = image.planes[2]

    val yBuf = yPlane.buffer
    val uBuf = uPlane.buffer
    val vBuf = vPlane.buffer

    val yRowStride = yPlane.rowStride
    val yPixelStride = yPlane.pixelStride

    var pos = 0
    if (yPixelStride == 1 && yRowStride == width) {
        yBuf.position(0)
        yBuf.get(out, 0, ySize)
        pos = ySize
    } else {
        for (row in 0 until height) {
            val rowOffset = row * yRowStride
            if (yPixelStride == 1) {
                yBuf.position(rowOffset)
                yBuf.get(out, pos, width)
                pos += width
            } else {
                for (col in 0 until width) {
                    out[pos++] = yBuf.get(rowOffset + col * yPixelStride)
                }
            }
        }
    }

    val chromaHeight = height / 2
    val chromaWidth = width / 2
    val vRowStride = vPlane.rowStride
    val uRowStride = uPlane.rowStride
    val vPixelStride = vPlane.pixelStride
    val uPixelStride = uPlane.pixelStride

    val vNeeded = (chromaWidth - 1) * vPixelStride + 1
    val uNeeded = (chromaWidth - 1) * uPixelStride + 1
    if (scratch.vRow.size < vNeeded) scratch.vRow = ByteArray(vNeeded)
    if (scratch.uRow.size < uNeeded) scratch.uRow = ByteArray(uNeeded)
    val vRow = scratch.vRow
    val uRow = scratch.uRow

    for (row in 0 until chromaHeight) {
        vBuf.position(row * vRowStride)
        vBuf.get(vRow, 0, vNeeded)
        uBuf.position(row * uRowStride)
        uBuf.get(uRow, 0, uNeeded)
        if (vPixelStride == 2 && uPixelStride == 2) {
            var src = 0
            for (col in 0 until chromaWidth) {
                out[pos++] = vRow[src]
                out[pos++] = uRow[src]
                src += 2
            }
        } else {
            for (col in 0 until chromaWidth) {
                out[pos++] = vRow[col * vPixelStride]
                out[pos++] = uRow[col * uPixelStride]
            }
        }
    }
    return out
}
