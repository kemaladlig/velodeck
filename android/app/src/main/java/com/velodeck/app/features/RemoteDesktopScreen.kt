package com.velodeck.app.features

import android.app.Activity
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Monitor
import androidx.compose.material.icons.rounded.Mouse
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.OpenWith
import androidx.compose.material.icons.rounded.PanTool
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.ZoomOutMap
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.velodeck.app.core.ConnectionClient
import com.velodeck.app.core.ControlTransportPath
import com.velodeck.app.core.CursorPacket
import com.velodeck.app.core.Protocol
import com.velodeck.app.core.ScreenMath
import com.velodeck.app.core.ScreenStreamState
import com.velodeck.app.ui.components.VeloActionToast
import com.velodeck.app.ui.components.veloScreenBackground
import com.velodeck.app.ui.theme.VeloColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.hypot
import kotlinx.coroutines.flow.collect

private enum class ScreenGestureState {
    MAYBE_SINGLE,
    SINGLE_MOVE,
    TOUCH_DRAG,
    LONG_PRESS_DONE,
    MULTI_UNDECIDED,
    MULTI_SCROLL,
    MULTI_ZOOM_PAN
}

private enum class OrientationLock(val label: String, val androidVal: Int) {
    AUTO("Auto", ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR),
    LANDSCAPE("Landscape", ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE),
    PORTRAIT("Portrait", ActivityInfo.SCREEN_ORIENTATION_PORTRAIT)
}

private enum class StreamPreset(
    val label: String,
    val width: Int,
    val height: Int,
    val fps: Int,
    val quality: Int
) {
    HD_30("720p 30", 1280, 720, 30, 72),
    HD_60("720p 60", 1280, 720, 60, 70),
    FHD_30("1080p", 1920, 1080, 30, 78)
}

private enum class FollowZoomMode(val label: String, val zoom: Float) {
    OFF("Follow", 1f),
    MEDIUM("2.2x", 2.2f),
    CLOSE("3.2x", 3.2f)
}

@Composable
fun RemoteDesktopScreen(
    client: ConnectionClient,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val haptic = LocalHapticFeedback.current

    // Default to Mouse mode at 60 FPS with Windows' real native cursor rendered on PC frames
    var touchMode by remember { mutableStateOf(false) }
    var viewOnly by remember { mutableStateOf(false) }
    var followZoomMode by remember { mutableStateOf(FollowZoomMode.OFF) }
    var streamPreset by rememberSaveable { mutableStateOf(StreamPreset.HD_60) }
    var autoQuality by rememberSaveable { mutableStateOf(true) }
    var precisionMode by rememberSaveable { mutableStateOf(false) }
    var controlsOnLeft by rememberSaveable { mutableStateOf(false) }
    var showHud by remember { mutableStateOf(true) }
    var showKeyboard by remember { mutableStateOf(false) }
    var showQuickBar by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var activeMonitor by remember { mutableIntStateOf(1) }
    var backGuardVisible by remember { mutableStateOf(false) }
    var backPressTs by remember { mutableLongStateOf(0L) }
    var orientationLock by remember { mutableStateOf(OrientationLock.AUTO) }
    var tpConfig by remember { mutableStateOf(client.loadTouchpadConfig()) }
    var dragLocked by remember { mutableStateOf(false) }
    var toastMessage by remember { mutableStateOf<String?>(null) }
    var uipiToastVisible by remember { mutableStateOf(false) }
    var uipiDismissedForSession by remember { mutableStateOf(false) }
    var lastUipiShownMs by remember { mutableLongStateOf(0L) }
    val showHudLatest by rememberUpdatedState(showHud)
    val monitors by client.monitors.collectAsStateWithLifecycle()
    val pingMs by client.pingMs.collectAsStateWithLifecycle()
    val sessionId by client.sessionId.collectAsStateWithLifecycle()
    val screenStreamState by client.screenStreamState.collectAsStateWithLifecycle()
    val uipiBlocked by client.uipiBlocked.collectAsStateWithLifecycle()
    val secureDesktopActive by client.secureDesktopActive.collectAsStateWithLifecycle()
    val transportPath by client.controlTransportPath.collectAsStateWithLifecycle()
    var liveFps by remember { mutableIntStateOf(0) }
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    val currentStreamPreset by rememberUpdatedState(streamPreset)

    BackHandler {
        if (showKeyboard) {
            showKeyboard = false
            return@BackHandler
        }
        val now = System.currentTimeMillis()
        if (now - backPressTs < 2000L) {
            onBack()
        } else {
            backPressTs = now
            backGuardVisible = true
        }
    }

    LaunchedEffect(backGuardVisible) {
        if (backGuardVisible) {
            delay(2000)
            backGuardVisible = false
        }
    }

    LaunchedEffect(toastMessage) {
        if (toastMessage != null) {
            delay(1700)
            toastMessage = null
        }
    }

    LaunchedEffect(uipiToastVisible) {
        if (uipiToastVisible) {
            delay(4000)
            uipiToastVisible = false
        }
    }

    LaunchedEffect(showHud) {
        if (!showHud) {
            uipiToastVisible = false
        }
    }

    LaunchedEffect(uipiBlocked, viewOnly) {
        if (!uipiBlocked || viewOnly) {
            uipiToastVisible = false
        } else if (!uipiDismissedForSession && showHudLatest) {
            val now = System.currentTimeMillis()
            if (now - lastUipiShownMs >= 20_000L) {
                lastUipiShownMs = now
                uipiToastVisible = true
            }
        }
    }

    fun maybeRemindUipiBlocked() {
        if (uipiBlocked && !viewOnly && showHud && !uipiDismissedForSession && !uipiToastVisible) {
            val now = System.currentTimeMillis()
            if (now - lastUipiShownMs >= 12_000L) {
                lastUipiShownMs = now
                uipiToastVisible = true
            }
        }
    }

    LaunchedEffect(client, clipboard) {
        client.remoteClipboard.collect { text ->
            if (text.isNotEmpty()) {
                clipboard.setText(AnnotatedString(text))
                toastMessage = "PC clipboard copied to phone"
            } else {
                toastMessage = "PC clipboard is empty"
            }
        }
    }

    LaunchedEffect(autoQuality) {
        var highLatencySince = 0L
        var lowLatencySince = 0L
        var lastAdjustmentAt = 0L
        while (true) {
            delay(1500)
            if (!autoQuality) continue
            val rtt = client.pingMs.value
            if (rtt <= 0) continue
            if (rtt >= 180) {
                if (highLatencySince == 0L) highLatencySince = System.currentTimeMillis()
                lowLatencySince = 0L
            } else if (rtt <= 80) {
                if (lowLatencySince == 0L) lowLatencySince = System.currentTimeMillis()
                highLatencySince = 0L
            } else {
                highLatencySince = 0L
                lowLatencySince = 0L
            }

            val now = System.currentTimeMillis()
            if (now - lastAdjustmentAt < 12_000L) continue
            val direction = when {
                highLatencySince != 0L && now - highLatencySince >= 4_500L -> -1
                lowLatencySince != 0L && now - lowLatencySince >= 9_000L -> 1
                else -> 0
            }
            if (direction == 0) continue

            val nextPreset = if (direction < 0) {
                when (currentStreamPreset) {
                    StreamPreset.FHD_30 -> StreamPreset.HD_60
                    StreamPreset.HD_60, StreamPreset.HD_30 -> StreamPreset.HD_30
                }
            } else {
                when (currentStreamPreset) {
                    StreamPreset.HD_30 -> StreamPreset.HD_60
                    StreamPreset.HD_60, StreamPreset.FHD_30 -> currentStreamPreset
                }
            }
            if (nextPreset != currentStreamPreset) {
                streamPreset = nextPreset
                lastAdjustmentAt = now
                toastMessage = if (direction < 0) {
                    "High latency — stream reduced to ${streamPreset.label}"
                } else {
                    "Connection stable — stream raised to ${streamPreset.label}"
                }
            }
            highLatencySince = 0L
            lowLatencySince = 0L
        }
    }

    var zoom by remember { mutableFloatStateOf(1f) }
    var panX by remember { mutableFloatStateOf(0f) }
    var panY by remember { mutableFloatStateOf(0f) }

    val animZoom by animateFloatAsState(
        targetValue = zoom,
        animationSpec = tween(durationMillis = 85),
        label = "follow_zoom"
    )
    val animPanX by animateFloatAsState(
        targetValue = panX,
        animationSpec = tween(durationMillis = 85),
        label = "follow_pan_x"
    )
    val animPanY by animateFloatAsState(
        targetValue = panY,
        animationSpec = tween(durationMillis = 85),
        label = "follow_pan_y"
    )
    val renderZoom = if (followZoomMode != FollowZoomMode.OFF) animZoom else zoom
    val renderPanX = if (followZoomMode != FollowZoomMode.OFF) animPanX else panX
    val renderPanY = if (followZoomMode != FollowZoomMode.OFF) animPanY else panY

    var cursorX by remember { mutableFloatStateOf(0.5f) }
    var cursorY by remember { mutableFloatStateOf(0.5f) }
    // Latest PC-reported cursor from the ~120 Hz `VC` stream; null until the server sends one
    // (older servers only embed the cursor in each JPEG header). Used strictly for follow-zoom/pan.
    val cursorTarget = remember { MutableStateFlow<CursorPacket?>(null) }

    var ripplePos by remember { mutableStateOf<Offset?>(null) }
    var rippleColor by remember { mutableStateOf(VeloColors.Cyan) }
    var rippleTs by remember { mutableLongStateOf(0L) }
    var rippleAlpha by remember { mutableFloatStateOf(0f) }

    val frameChannel = remember { Channel<ByteArray>(Channel.CONFLATED) }
    var activeBitmap by remember { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(Unit) {
        client.sendInputSettings(tpConfig, precision = precisionMode)
    }

    LaunchedEffect(precisionMode) {
        client.sendPrecisionMode(precisionMode)
    }

    LaunchedEffect(orientationLock) {
        activity?.requestedOrientation = orientationLock.androidVal
    }

    DisposableEffect(Unit) {
        onDispose {
            client.setUdpCursorListener(null)
            client.sendPrecisionMode(false)
            if (dragLocked) {
                client.sendMouseClick("left", "up")
            }
            client.stopScreenStream()
            frameChannel.close()
        }
    }

    DisposableEffect(sessionId) {
        client.setUdpCursorListener { cursor ->
            cursorTarget.value = cursor
        }
        val initPreset = streamPreset
        client.startScreenStream(
            width = initPreset.width,
            height = initPreset.height,
            fps = initPreset.fps,
            quality = initPreset.quality,
            monitor = activeMonitor
        ) { bytes ->
            val cursor = Protocol.parseCursorPacket(bytes)
            if (cursor != null) {
                cursorTarget.value = cursor
            } else {
                frameChannel.trySend(bytes)
            }
        }
        onDispose { }
    }

    LaunchedEffect(streamPreset, activeMonitor) {
        client.updateScreenConfig(
            width = streamPreset.width,
            height = streamPreset.height,
            fps = streamPreset.fps,
            quality = streamPreset.quality,
            monitor = activeMonitor
        )
    }

    LaunchedEffect(Unit) {
        val pool = arrayOfNulls<Bitmap>(2)
        var slot = 0
        var fpsWindowStart = System.currentTimeMillis()
        var fpsFrames = 0
        for (raw in frameChannel) {
            val frame = Protocol.parseScreenFrame(raw)
            if (cursorTarget.value == null) {
                cursorX = frame.cursorX
                cursorY = frame.cursorY
            }

            val reusable = pool[slot]
            val decoded = withContext(Dispatchers.Default) {
                val opts = BitmapFactory.Options().apply {
                    inMutable = true
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                    if (reusable != null && !reusable.isRecycled) {
                        inBitmap = reusable
                    }
                }
                try {
                    BitmapFactory.decodeByteArray(raw, frame.jpegOffset, frame.jpegLength, opts)
                } catch (_: IllegalArgumentException) {
                    BitmapFactory.decodeByteArray(
                        raw,
                        frame.jpegOffset,
                        frame.jpegLength,
                        BitmapFactory.Options().apply {
                            inMutable = true
                            inPreferredConfig = Bitmap.Config.ARGB_8888
                        }
                    )
                }
            }
            client.sendScreenAck()
            if (decoded != null) {
                pool[slot] = decoded
                slot = 1 - slot
                activeBitmap = decoded
                fpsFrames++
                val elapsedFps = System.currentTimeMillis() - fpsWindowStart
                if (elapsedFps >= 1000L) {
                    liveFps = ((fpsFrames * 1000f) / elapsedFps).toInt().coerceAtLeast(0)
                    fpsFrames = 0
                    fpsWindowStart = System.currentTimeMillis()
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        var lastNanos = 0L
        while (true) {
            withFrameNanos { frameNanos ->
                val target = cursorTarget.value
                val dt = if (lastNanos == 0L) 0f else (frameNanos - lastNanos) / 1_000_000_000f
                lastNanos = frameNanos
                if (target != null) {
                    val nx = if (abs(target.x - cursorX) < 0.0003f) target.x
                    else ScreenMath.smoothCursor(cursorX, target.x, dt, tauSec = 0.006f)
                    val ny = if (abs(target.y - cursorY) < 0.0003f) target.y
                    else ScreenMath.smoothCursor(cursorY, target.y, dt, tauSec = 0.006f)
                    if (nx != cursorX) cursorX = nx
                    if (ny != cursorY) cursorY = ny
                }
            }
        }
    }

    LaunchedEffect(rippleTs) {
        if (rippleTs > 0L) {
            rippleAlpha = 1f
            repeat(12) {
                delay(20)
                rippleAlpha = (1f - (it + 1) / 12f).coerceAtLeast(0f)
            }
            rippleAlpha = 0f
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .veloScreenBackground(VeloColors.Cobalt)
    ) {
        val density = LocalDensity.current
        val boxW = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
        val boxH = with(density) { maxHeight.toPx() }.coerceAtLeast(1f)
        val moveSlopTouchPx = with(density) { 4.5.dp.toPx() }
        val moveSlopMousePx = with(density) { 2.5.dp.toPx() }
        val tapSlopPx = with(density) { 10.dp.toPx() }
        val mouseTapSlopPx = with(density) { 5.5.dp.toPx() }
        val edgeMarginPx = with(density) { 48.dp.toPx() }

        val bmp = activeBitmap
        if (bmp == null) {
            Column(
                modifier = Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                CircularProgressIndicator(color = VeloColors.Cyan)
                Text("Loading PC screen...", style = MaterialTheme.typography.bodyMedium)
            }
        } else {
            val viewport = ScreenMath.computeViewport(boxW, boxH, bmp.width, bmp.height)

            LaunchedEffect(followZoomMode, cursorX, cursorY, zoom, viewport) {
                if (followZoomMode != FollowZoomMode.OFF) {
                    val (px, py) = ScreenMath.panToCenterCursor(cursorX, cursorY, viewport, zoom)
                    panX = px
                    panY = py
                }
            }

            // Keep live state fresh inside pointerInput(Unit) so frames/rotations/mode switches never break gestures
            val latestTouchMode by rememberUpdatedState(touchMode)
            val latestViewOnly by rememberUpdatedState(viewOnly)
            val latestFollowZoomMode by rememberUpdatedState(followZoomMode)
            val latestRemindUipi by rememberUpdatedState(::maybeRemindUipiBlocked)
            val latestMonitor by rememberUpdatedState(activeMonitor)
            val latestViewport by rememberUpdatedState(viewport)
            val latestDragLocked by rememberUpdatedState(dragLocked)
            val latestDensity by rememberUpdatedState(density.density)
            val latestRenderZoom by rememberUpdatedState(renderZoom)
            val latestRenderPanX by rememberUpdatedState(renderPanX)
            val latestRenderPanY by rememberUpdatedState(renderPanY)
            val latestAcceleration by rememberUpdatedState(tpConfig.acceleration)
            val latestZoom by rememberUpdatedState(zoom)
            val latestPanX by rememberUpdatedState(panX)
            val latestPanY by rememberUpdatedState(panY)
            val latestPrecisionMode by rememberUpdatedState(precisionMode)

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            val firstDown = awaitFirstDown(requireUnconsumed = false)
                            firstDown.consume()
                            val startTs = System.currentTimeMillis()
                            val startPos = firstDown.position
                            var prevPos = firstDown.position
                            var prevTimeMs = firstDown.uptimeMillis
                            var speedEma = 0f

                            var state = ScreenGestureState.MAYBE_SINGLE
                            var maxPointers = 1
                            var totalMoved = 0f
                            var multiTotalPan = 0f
                            var pinchAccum = 0f
                            var multiStartCentroid = Offset.Zero
                            var dragDownSent = false
                            var longPressSent = false
                            var lastAbsSendMs = 0L
                            var lastRelSendMs = 0L
                            var pendingRelDx = 0f
                            var pendingRelDy = 0f
                            var pendingScrollDx = 0f
                            var pendingScrollDy = 0f
                            var lastScrollSendMs = 0L
                            var completedNormally = false

                            try {
                                while (true) {
                                val event = if (state == ScreenGestureState.MAYBE_SINGLE && !longPressSent && !latestViewOnly) {
                                    val remaining = (520L - (System.currentTimeMillis() - startTs)).coerceAtLeast(1L)
                                    val timedEvent = withTimeoutOrNull(remaining) { awaitPointerEvent() }
                                    if (timedEvent == null) {
                                        if (totalMoved < tapSlopPx) {
                                            longPressSent = true
                                            state = ScreenGestureState.LONG_PRESS_DONE
                                            val vp = latestViewport
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            if (latestTouchMode) {
                                                val (nx, ny) = ScreenMath.screenToNormalized(
                                                    startPos.x, startPos.y, vp, latestRenderZoom, latestRenderPanX, latestRenderPanY
                                                )
                                                client.sendMouseAbsFast(nx, ny, "right_click", latestMonitor)
                                                ripplePos = startPos
                                            } else {
                                                client.sendMouseClick("right", "click")
                                                val (cx, cy) = ScreenMath.normalizedToScreen(
                                                    cursorX, cursorY, vp, latestRenderZoom, latestRenderPanX, latestRenderPanY
                                                )
                                                ripplePos = Offset(cx, cy)
                                            }
                                            latestRemindUipi()
                                            rippleColor = VeloColors.Amber
                                            rippleTs = System.currentTimeMillis()
                                        }
                                        continue
                                    }
                                    timedEvent
                                } else {
                                    awaitPointerEvent()
                                }

                                val vp = latestViewport
                                val active = event.changes.filter { it.pressed }
                                maxPointers = maxOf(maxPointers, active.size)

                                if (active.isEmpty()) {
                                    event.changes.forEach { it.consume() }
                                    if (latestViewOnly) {
                                        if (dragDownSent) {
                                            client.sendMouseClick("left", "up")
                                        }
                                        completedNormally = true
                                        break
                                    }
                                    if (abs(pendingRelDx) > 0.03f || abs(pendingRelDy) > 0.03f) {
                                        client.sendMouseMoveFast(pendingRelDx, pendingRelDy)
                                        pendingRelDx = 0f
                                        pendingRelDy = 0f
                                    }
                                    if (abs(pendingScrollDx) > 0.02f || abs(pendingScrollDy) > 0.02f) {
                                        client.sendMouseScroll(pendingScrollDx, pendingScrollDy)
                                        pendingScrollDx = 0f
                                        pendingScrollDy = 0f
                                    }
                                    val elapsed = System.currentTimeMillis() - startTs
                                    val isMouseQuickTap = !latestTouchMode &&
                                        !longPressSent &&
                                        !dragDownSent &&
                                        (state == ScreenGestureState.MAYBE_SINGLE ||
                                            (state == ScreenGestureState.SINGLE_MOVE && elapsed < 160L && totalMoved < mouseTapSlopPx))
                                    val isTouchTap = latestTouchMode &&
                                        state == ScreenGestureState.MAYBE_SINGLE &&
                                        !longPressSent &&
                                        totalMoved < tapSlopPx
                                    val isTwoFingerTap = state == ScreenGestureState.MULTI_UNDECIDED &&
                                        maxPointers == 2 &&
                                        !longPressSent &&
                                        elapsed < 300L &&
                                        multiTotalPan < tapSlopPx * 1.6f &&
                                        pinchAccum < 0.08f
                                    if (dragDownSent) {
                                        val liftPos = event.changes.firstOrNull()?.position ?: prevPos
                                        if (latestTouchMode) {
                                            val (nx, ny) = ScreenMath.screenToNormalized(
                                                liftPos.x, liftPos.y, vp, latestRenderZoom, latestRenderPanX, latestRenderPanY
                                            )
                                            client.sendMouseAbsFast(nx, ny, "up", latestMonitor)
                                        } else {
                                            client.sendMouseClick("left", "up")
                                        }
                                    } else if (isTouchTap || isMouseQuickTap) {
                                        if (latestTouchMode) {
                                            val (nx, ny) = ScreenMath.screenToNormalized(
                                                startPos.x, startPos.y, vp, latestRenderZoom, latestRenderPanX, latestRenderPanY
                                            )
                                            client.sendMouseAbsFast(nx, ny, "click", latestMonitor)
                                            ripplePos = startPos
                                            rippleColor = VeloColors.Cyan
                                            rippleTs = System.currentTimeMillis()
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        } else if (latestDragLocked) {
                                            dragLocked = false
                                            client.sendMouseClick("left", "up")
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        } else {
                                            client.sendMouseClick("left", "click")
                                            val (cx, cy) = ScreenMath.normalizedToScreen(
                                                cursorX, cursorY, vp, latestRenderZoom, latestRenderPanX, latestRenderPanY
                                            )
                                            ripplePos = Offset(cx, cy)
                                            rippleColor = VeloColors.Cyan
                                            rippleTs = System.currentTimeMillis()
                                        }
                                    } else if (isTwoFingerTap) {
                                        if (latestTouchMode) {
                                            val (nx, ny) = ScreenMath.screenToNormalized(
                                                multiStartCentroid.x, multiStartCentroid.y, vp, latestRenderZoom, latestRenderPanX, latestRenderPanY
                                            )
                                            client.sendMouseAbsFast(nx, ny, "right_click", latestMonitor)
                                            ripplePos = multiStartCentroid
                                        } else {
                                            client.sendMouseClick("right", "click")
                                            val (cx, cy) = ScreenMath.normalizedToScreen(
                                                cursorX, cursorY, vp, latestRenderZoom, latestRenderPanX, latestRenderPanY
                                            )
                                            ripplePos = Offset(cx, cy)
                                        }
                                        rippleColor = VeloColors.Amber
                                        rippleTs = System.currentTimeMillis()
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                    if (isTouchTap || isMouseQuickTap || isTwoFingerTap) {
                                        latestRemindUipi()
                                    }
                                    completedNormally = true
                                    break
                                }

                                // Transition cleanly to 2-finger mode if 2nd finger lands
                                if (active.size >= 2 &&
                                    state != ScreenGestureState.MULTI_UNDECIDED &&
                                    state != ScreenGestureState.MULTI_SCROLL &&
                                    state != ScreenGestureState.MULTI_ZOOM_PAN
                                ) {
                                    if (abs(pendingRelDx) > 0.03f || abs(pendingRelDy) > 0.03f) {
                                        client.sendMouseMoveFast(pendingRelDx, pendingRelDy)
                                        pendingRelDx = 0f
                                        pendingRelDy = 0f
                                    }
                                    if (dragDownSent) {
                                        if (latestTouchMode) {
                                            val (nx, ny) = ScreenMath.screenToNormalized(
                                                prevPos.x, prevPos.y, vp, latestRenderZoom, latestRenderPanX, latestRenderPanY
                                            )
                                            client.sendMouseAbsFast(nx, ny, "up", latestMonitor)
                                        } else {
                                            client.sendMouseClick("left", "up")
                                        }
                                        dragDownSent = false
                                    }
                                    multiStartCentroid = avgScreenCentroid(active)
                                    multiTotalPan = 0f
                                    pinchAccum = 0f
                                    state = ScreenGestureState.MULTI_UNDECIDED
                                    event.changes.forEach { it.consume() }
                                    continue
                                }

                                if (state == ScreenGestureState.MULTI_UNDECIDED ||
                                    state == ScreenGestureState.MULTI_SCROLL ||
                                    state == ScreenGestureState.MULTI_ZOOM_PAN
                                ) {
                                    if (active.size >= 2) {
                                        val z = event.calculateZoom()
                                        val pan = event.calculatePan()
                                        val centroid = event.calculateCentroid(useCurrent = true)
                                        pinchAccum += abs(z - 1f)
                                        multiTotalPan += hypot(pan.x, pan.y)

                                        if (state == ScreenGestureState.MULTI_UNDECIDED) {
                                            if (latestViewOnly) {
                                                if (pinchAccum > 0.04f || multiTotalPan > moveSlopTouchPx * 1.2f) {
                                                    state = ScreenGestureState.MULTI_ZOOM_PAN
                                                }
                                            } else if (pinchAccum > 0.08f || (multiTotalPan > moveSlopTouchPx * 1.2f && latestZoom > 1.04f && latestFollowZoomMode == FollowZoomMode.OFF)) {
                                                state = ScreenGestureState.MULTI_ZOOM_PAN
                                            } else if (multiTotalPan > moveSlopTouchPx * 1.2f) {
                                                state = ScreenGestureState.MULTI_SCROLL
                                            }
                                        }

                                        when (state) {
                                            ScreenGestureState.MULTI_SCROLL -> {
                                                if (abs(pan.x) > 0.4f || abs(pan.y) > 0.4f) {
                                                    val dScale = latestDensity.coerceAtLeast(1f)
                                                    pendingScrollDx += ScreenMath.applyScrollCurve(pan.x, dScale)
                                                    pendingScrollDy += ScreenMath.applyScrollCurve(pan.y, dScale)
                                                    val nowMs = active.maxOf { it.uptimeMillis }
                                                    if (nowMs - lastScrollSendMs >= 8L) {
                                                        lastScrollSendMs = nowMs
                                                        client.sendMouseScroll(pendingScrollDx, pendingScrollDy)
                                                        pendingScrollDx = 0f
                                                        pendingScrollDy = 0f
                                                    }
                                                }
                                            }
                                            ScreenGestureState.MULTI_ZOOM_PAN -> {
                                                val prevZoom = latestZoom
                                                val newZoom = (prevZoom * z).coerceIn(1f, 4f)
                                                if (latestFollowZoomMode != FollowZoomMode.OFF) {
                                                    zoom = newZoom
                                                    if (newZoom <= 1.05f) {
                                                        followZoomMode = FollowZoomMode.OFF
                                                        zoom = 1f
                                                        panX = 0f
                                                        panY = 0f
                                                    } else {
                                                        val (px, py) = ScreenMath.panToCenterCursor(
                                                            cursorX, cursorY, vp, newZoom
                                                        )
                                                        panX = px
                                                        panY = py
                                                    }
                                                } else {
                                                    val ratio = newZoom / prevZoom
                                                    val (nextPanX, nextPanY) = ScreenMath.zoomPanAroundCentroid(
                                                        panX = latestPanX,
                                                        panY = latestPanY,
                                                        centroidX = centroid.x,
                                                        centroidY = centroid.y,
                                                        panDeltaX = pan.x,
                                                        panDeltaY = pan.y,
                                                        zoomRatio = ratio,
                                                        zoom = newZoom,
                                                        vp = vp
                                                    )
                                                    zoom = newZoom
                                                    panX = nextPanX
                                                    panY = nextPanY
                                                }
                                            }
                                            else -> Unit
                                        }
                                    }
                                    event.changes.forEach { it.consume() }
                                    continue
                                }

                                if (state == ScreenGestureState.LONG_PRESS_DONE) {
                                    event.changes.forEach { it.consume() }
                                    continue
                                }

                                // Single-finger path
                                val ptr = active[0]
                                val pos = ptr.position
                                ptr.consume()

                                val dx = pos.x - prevPos.x
                                val dy = pos.y - prevPos.y
                                val dtSec = ((ptr.uptimeMillis - prevTimeMs).coerceAtLeast(1L)) / 1000f
                                prevTimeMs = ptr.uptimeMillis
                                totalMoved += hypot(dx, dy)
                                prevPos = pos

                                val activeMoveSlop = if (latestTouchMode || latestViewOnly) moveSlopTouchPx else moveSlopMousePx
                                if (state == ScreenGestureState.MAYBE_SINGLE && totalMoved >= activeMoveSlop) {
                                    if (latestViewOnly) {
                                        state = ScreenGestureState.SINGLE_MOVE
                                        if (latestZoom > 1.02f && latestFollowZoomMode == FollowZoomMode.OFF) {
                                            val (clampedX, clampedY) = ScreenMath.clampPan(
                                                latestPanX + (pos.x - startPos.x),
                                                latestPanY + (pos.y - startPos.y),
                                                vp,
                                                latestZoom
                                            )
                                            panX = clampedX
                                            panY = clampedY
                                        }
                                    } else if (latestTouchMode) {
                                        state = ScreenGestureState.TOUCH_DRAG
                                        dragDownSent = true
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        val (snx, sny) = ScreenMath.screenToNormalized(
                                            startPos.x, startPos.y, vp, latestRenderZoom, latestRenderPanX, latestRenderPanY
                                        )
                                        client.sendMouseAbsFast(snx, sny, "down", latestMonitor)
                                        val (nx, ny) = ScreenMath.screenToNormalized(
                                            pos.x, pos.y, vp, latestRenderZoom, latestRenderPanX, latestRenderPanY
                                        )
                                        lastAbsSendMs = ptr.uptimeMillis
                                        client.sendMouseAbsFast(nx, ny, "move", latestMonitor)
                                    } else {
                                        val initDtSec = ((ptr.uptimeMillis - firstDown.uptimeMillis).coerceAtLeast(1L)) / 1000f
                                        val res = ScreenMath.scaleTouchDelta(
                                            dxPx = pos.x - startPos.x,
                                            dyPx = pos.y - startPos.y,
                                            dtSec = initDtSec,
                                            density = latestDensity,
                                            zoom = latestZoom,
                                            acceleration = latestAcceleration && client.supportsMouseStatePacket(),
                                            precisionMode = latestPrecisionMode,
                                            prevSpeedDpPerSec = speedEma
                                        )
                                        speedEma = res.speedDpPerSec
                                        state = ScreenGestureState.SINGLE_MOVE
                                        lastRelSendMs = ptr.uptimeMillis
                                        client.sendMouseMoveFast(res.dx, res.dy)
                                    }
                                    continue
                                }

                                when (state) {
                                    ScreenGestureState.TOUCH_DRAG -> {
                                        val (nx, ny) = ScreenMath.screenToNormalized(
                                            pos.x, pos.y, vp, latestRenderZoom, latestRenderPanX, latestRenderPanY
                                        )
                                        val nowMs = ptr.uptimeMillis
                                        if (nowMs - lastAbsSendMs >= 8L) {
                                            lastAbsSendMs = nowMs
                                            client.sendMouseAbsFast(nx, ny, "move", latestMonitor)
                                        }
                                    }
                                    ScreenGestureState.SINGLE_MOVE -> {
                                        if (latestViewOnly) {
                                            if (latestZoom > 1.02f && latestFollowZoomMode == FollowZoomMode.OFF) {
                                                val (clampedX, clampedY) = ScreenMath.clampPan(
                                                    latestPanX + dx,
                                                    latestPanY + dy,
                                                    vp,
                                                    latestZoom
                                                )
                                                panX = clampedX
                                                panY = clampedY
                                            }
                                        } else {
                                            if (abs(dx) > 0.05f || abs(dy) > 0.05f) {
                                                val res = ScreenMath.scaleTouchDelta(
                                                    dxPx = dx,
                                                    dyPx = dy,
                                                    dtSec = dtSec,
                                                    density = latestDensity,
                                                    zoom = latestZoom,
                                                    acceleration = latestAcceleration && client.supportsMouseStatePacket(),
                                                    precisionMode = latestPrecisionMode,
                                                    prevSpeedDpPerSec = speedEma
                                                )
                                                speedEma = res.speedDpPerSec
                                                pendingRelDx += res.dx
                                                pendingRelDy += res.dy

                                                val nowMs = ptr.uptimeMillis
                                                if (nowMs - lastRelSendMs >= 6L) {
                                                    lastRelSendMs = nowMs
                                                    client.sendMouseMoveFast(pendingRelDx, pendingRelDy)
                                                    pendingRelDx = 0f
                                                    pendingRelDy = 0f
                                                }
                                            }
                                            if (latestZoom > 1.05f && latestFollowZoomMode == FollowZoomMode.OFF) {
                                                val (cx, cy) = ScreenMath.normalizedToScreen(
                                                    cursorX, cursorY, vp, latestZoom, latestPanX, latestPanY
                                                )
                                                var rawPanX = latestPanX
                                                var rawPanY = latestPanY
                                                if (cx < edgeMarginPx) rawPanX += (edgeMarginPx - cx) * 0.25f
                                                if (cx > vp.boxW - edgeMarginPx) rawPanX -= (cx - (vp.boxW - edgeMarginPx)) * 0.25f
                                                if (cy < edgeMarginPx) rawPanY += (edgeMarginPx - cy) * 0.25f
                                                if (cy > vp.boxH - edgeMarginPx) rawPanY -= (cy - (vp.boxH - edgeMarginPx)) * 0.25f
                                                val (clampedX, clampedY) = ScreenMath.clampPan(rawPanX, rawPanY, vp, latestZoom)
                                                panX = clampedX
                                                panY = clampedY
                                            }
                                        }
                                    }
                                    else -> Unit
                                }
                            }
                            } finally {
                                if (!completedNormally) {
                                    if (abs(pendingRelDx) > 0.05f || abs(pendingRelDy) > 0.05f) {
                                        client.sendMouseMoveFast(pendingRelDx, pendingRelDy)
                                    }
                                    if (dragDownSent) {
                                        if (latestTouchMode) {
                                            val (nx, ny) = ScreenMath.screenToNormalized(
                                                prevPos.x, prevPos.y, latestViewport, latestRenderZoom, latestRenderPanX, latestRenderPanY
                                            )
                                            client.sendMouseAbsFast(nx, ny, "up", latestMonitor)
                                        } else {
                                            client.sendMouseClick("left", "up")
                                        }
                                    }
                                }
                            }
                        }
                    }
            ) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = "PC Screen",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = renderZoom
                            scaleY = renderZoom
                            translationX = renderPanX
                            translationY = renderPanY
                        }
                )

                TapRippleCanvas(
                    ripplePos = ripplePos,
                    rippleColor = rippleColor,
                    rippleAlpha = rippleAlpha
                )
            }
        }

        // Collapsible Floating HUD Pill
        if (showHud) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = VeloColors.Canvas.copy(alpha = 0.88f),
                border = BorderStroke(1.dp, VeloColors.BorderStrong),
                modifier = Modifier
                    .safeDrawingPadding()
                    .padding(8.dp)
                    .align(Alignment.TopCenter)
            ) {
                Row(
                    modifier = Modifier
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    IconButton(onClick = onBack, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = VeloColors.TextPrimary)
                    }
                    Surface(
                        onClick = {
                            if (dragLocked) {
                                dragLocked = false
                                client.sendMouseClick("left", "up")
                            }
                            if (viewOnly) {
                                viewOnly = false
                            } else {
                                touchMode = !touchMode
                            }
                            if (touchMode && followZoomMode != FollowZoomMode.OFF) {
                                followZoomMode = FollowZoomMode.OFF
                                zoom = 1f
                                panX = 0f
                                panY = 0f
                            }
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            toastMessage = if (touchMode) {
                                "Touch: tap to click · drag to select"
                            } else {
                                "Mouse: move · tap left · hold right · two-finger scroll/pinch"
                            }
                        },
                        shape = RoundedCornerShape(999.dp),
                        color = if (viewOnly) VeloColors.Surface else VeloColors.CyanMuted
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                if (touchMode) Icons.Rounded.TouchApp else Icons.Rounded.Mouse,
                                contentDescription = null,
                                tint = if (viewOnly) VeloColors.TextSecondary else VeloColors.Cyan,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = if (touchMode) "Touch" else "Mouse",
                                style = MaterialTheme.typography.labelLarge,
                                color = if (viewOnly) VeloColors.TextSecondary else VeloColors.Cyan
                            )
                        }
                    }
                    Surface(
                        onClick = {
                            if (dragLocked) {
                                dragLocked = false
                                client.sendMouseClick("left", "up")
                            }
                            viewOnly = !viewOnly
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            toastMessage = if (viewOnly) {
                                "View only: pinch/drag to zoom & pan · PC input paused"
                            } else {
                                "Control resumed (${if (touchMode) "Touch" else "Mouse"})"
                            }
                        },
                        shape = RoundedCornerShape(999.dp),
                        color = if (viewOnly) VeloColors.CyanMuted else VeloColors.Surface,
                        border = if (viewOnly) BorderStroke(1.dp, VeloColors.Cyan.copy(alpha = 0.7f)) else null
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                Icons.Rounded.PanTool,
                                contentDescription = "View Only",
                                tint = if (viewOnly) VeloColors.Cyan else VeloColors.TextSecondary,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = "View",
                                style = MaterialTheme.typography.labelLarge,
                                color = if (viewOnly) VeloColors.Cyan else VeloColors.TextPrimary
                            )
                        }
                    }
                    Surface(
                        onClick = {
                            val entries = FollowZoomMode.entries
                            val next = entries[(followZoomMode.ordinal + 1) % entries.size]
                            followZoomMode = next
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            if (next != FollowZoomMode.OFF) {
                                viewOnly = false
                                touchMode = false
                                zoom = next.zoom
                                val vpNow = ScreenMath.computeViewport(
                                    boxW, boxH,
                                    bmp?.width ?: 1280,
                                    bmp?.height ?: 720
                                )
                                val (px, py) = ScreenMath.panToCenterCursor(cursorX, cursorY, vpNow, next.zoom)
                                panX = px
                                panY = py
                                toastMessage = "Cursor Zoom ${next.label} — drag, tap = left click"
                            } else {
                                zoom = 1f
                                panX = 0f
                                panY = 0f
                                toastMessage = "Fullscreen view"
                            }
                        },
                        shape = RoundedCornerShape(999.dp),
                        color = if (followZoomMode != FollowZoomMode.OFF) VeloColors.AmberMuted else VeloColors.Surface,
                        border = if (followZoomMode != FollowZoomMode.OFF) BorderStroke(1.dp, VeloColors.Amber.copy(alpha = 0.6f)) else null
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Icon(
                                Icons.Rounded.MyLocation,
                                contentDescription = "Cursor Zoom",
                                tint = if (followZoomMode != FollowZoomMode.OFF) VeloColors.Amber else VeloColors.TextSecondary,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = followZoomMode.label,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (followZoomMode != FollowZoomMode.OFF) VeloColors.Amber else VeloColors.TextPrimary
                            )
                        }
                    }
                    Surface(
                        onClick = {
                            val entries = StreamPreset.entries
                            streamPreset = entries[(streamPreset.ordinal + 1) % entries.size]
                            autoQuality = false
                            toastMessage = "Manual stream: ${streamPreset.label}"
                        },
                        shape = RoundedCornerShape(999.dp),
                        color = VeloColors.Surface
                    ) {
                        Text(
                            text = streamPreset.label,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (autoQuality) VeloColors.Emerald else VeloColors.Amber
                        )
                    }
                    Surface(
                        onClick = {
                            autoQuality = !autoQuality
                            toastMessage = if (autoQuality) "Automatic stream quality on" else "Manual stream quality"
                        },
                        shape = RoundedCornerShape(999.dp),
                        color = if (autoQuality) VeloColors.Emerald.copy(alpha = 0.18f) else VeloColors.Surface,
                        border = if (autoQuality) BorderStroke(1.dp, VeloColors.Emerald.copy(alpha = 0.6f)) else null
                    ) {
                        Text(
                            text = "Auto",
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                            style = MaterialTheme.typography.labelMedium,
                            color = if (autoQuality) VeloColors.Emerald else VeloColors.TextSecondary
                        )
                    }
                    Surface(
                        onClick = {
                            val entries = OrientationLock.entries
                            orientationLock = entries[(orientationLock.ordinal + 1) % entries.size]
                        },
                        shape = RoundedCornerShape(999.dp),
                        color = VeloColors.Surface
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Icon(Icons.Rounded.ScreenRotation, contentDescription = null, tint = VeloColors.TextSecondary, modifier = Modifier.size(14.dp))
                            Text(orientationLock.label, style = MaterialTheme.typography.bodySmall, color = VeloColors.TextPrimary)
                        }
                    }
                    if (zoom > 1.02f) {
                        IconButton(
                            onClick = {
                                followZoomMode = FollowZoomMode.OFF
                                zoom = 1f
                                panX = 0f
                                panY = 0f
                            },
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(Icons.Rounded.ZoomOutMap, contentDescription = "1x Reset", tint = VeloColors.Cyan, modifier = Modifier.size(17.dp))
                        }
                    }
                    IconButton(onClick = { showQuickBar = !showQuickBar }, modifier = Modifier.size(34.dp)) {
                        Icon(
                            Icons.Rounded.Bolt,
                            contentDescription = "Quick Controls",
                            tint = if (showQuickBar) VeloColors.Cyan else VeloColors.TextPrimary,
                            modifier = Modifier.size(17.dp)
                        )
                    }
                    Surface(
                        onClick = {
                            precisionMode = !precisionMode
                            toastMessage = if (precisionMode) {
                                "Precision mouse on — slower, finer movement"
                            } else {
                                "Precision mouse off"
                            }
                        },
                        shape = RoundedCornerShape(999.dp),
                        color = if (precisionMode) VeloColors.CyanMuted else VeloColors.Surface,
                        border = if (precisionMode) BorderStroke(1.dp, VeloColors.Cyan) else null
                    ) {
                        Text(
                            text = if (precisionMode) "Precise" else "Normal",
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 7.dp),
                            style = MaterialTheme.typography.labelMedium,
                            color = if (precisionMode) VeloColors.Cyan else VeloColors.TextSecondary
                        )
                    }
                    IconButton(onClick = { showSettings = true }, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Rounded.Tune, contentDescription = "Settings", tint = VeloColors.TextPrimary, modifier = Modifier.size(17.dp))
                    }
                    IconButton(onClick = { showKeyboard = !showKeyboard }, modifier = Modifier.size(34.dp)) {
                        Icon(
                            Icons.Rounded.Keyboard,
                            contentDescription = "Keyboard",
                            tint = if (showKeyboard) VeloColors.Cyan else VeloColors.TextPrimary,
                            modifier = Modifier.size(17.dp)
                        )
                    }
                    val netLabel = if (transportPath == ControlTransportPath.UDP_FAST) "UDP" else "TCP"
                    Text(
                        text = "${liveFps}f · ${pingMs}ms · $netLabel",
                        style = MaterialTheme.typography.bodySmall,
                        color = when {
                            pingMs >= 250 -> VeloColors.Crimson
                            pingMs >= 120 -> VeloColors.Amber
                            else -> VeloColors.Emerald
                        },
                        modifier = Modifier.padding(horizontal = 4.dp)
                    )
                    IconButton(onClick = { showHud = false }, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Rounded.VisibilityOff, contentDescription = "Hide", tint = VeloColors.TextSecondary, modifier = Modifier.size(17.dp))
                    }
                }
            }
        } else {
            Surface(
                shape = CircleShape,
                color = VeloColors.Canvas.copy(alpha = 0.72f),
                border = BorderStroke(1.dp, VeloColors.BorderStrong),
                modifier = Modifier
                    .safeDrawingPadding()
                    .padding(10.dp)
                    .align(Alignment.TopEnd)
            ) {
                IconButton(onClick = { showHud = true }, modifier = Modifier.size(38.dp)) {
                    Icon(Icons.Rounded.Visibility, contentDescription = "Show Menu", tint = VeloColors.Cyan, modifier = Modifier.size(18.dp))
                }
            }
        }

        if (showQuickBar && showHud) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = VeloColors.Canvas.copy(alpha = 0.90f),
                border = BorderStroke(1.dp, VeloColors.BorderStrong),
                modifier = Modifier
                    .safeDrawingPadding()
                    .padding(top = 60.dp)
                    .align(Alignment.TopCenter)
            ) {
                Row(
                    modifier = Modifier                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { client.sendKeyCombo("vol_down") }, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.AutoMirrored.Rounded.VolumeDown, contentDescription = "Volume Down", tint = VeloColors.Cyan, modifier = Modifier.size(18.dp))
                    }
                    IconButton(onClick = { client.sendKeyCombo("vol_mute") }, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.AutoMirrored.Rounded.VolumeOff, contentDescription = "Mute", tint = VeloColors.Amber, modifier = Modifier.size(18.dp))
                    }
                    IconButton(onClick = { client.sendKeyCombo("vol_up") }, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.AutoMirrored.Rounded.VolumeUp, contentDescription = "Volume Up", tint = VeloColors.Cyan, modifier = Modifier.size(18.dp))
                    }
                    IconButton(onClick = { client.sendKeyCombo("media_play") }, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = "Play/Pause", tint = VeloColors.Emerald, modifier = Modifier.size(18.dp))
                    }
                    IconButton(onClick = { client.sendKeyCombo("alt_tab") }, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Rounded.SwapHoriz, contentDescription = "Alt+Tab", tint = VeloColors.TextPrimary, modifier = Modifier.size(18.dp))
                    }
                    IconButton(onClick = { client.sendKeyCombo("task_manager") }, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Rounded.Memory, contentDescription = "Task Manager", tint = VeloColors.TextPrimary, modifier = Modifier.size(18.dp))
                    }
                    if (monitors.size > 1) {
                        IconButton(
                            onClick = { activeMonitor = (activeMonitor % monitors.size) + 1 },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(Icons.Rounded.Monitor, contentDescription = "Switch Monitor", tint = VeloColors.Cyan, modifier = Modifier.size(18.dp))
                        }
                    }
                    IconButton(onClick = { client.sendSystemAction("lock_pc") }, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Rounded.Lock, contentDescription = "Lock PC", tint = VeloColors.Crimson, modifier = Modifier.size(18.dp))
                    }
                    QuickKeyChip("Esc") { client.sendKeyAction("escape", "tap") }
                    QuickKeyChip("Tab") { client.sendKeyAction("tab", "tap") }
                    QuickKeyChip("Win") { client.sendKeyAction("win", "tap") }
                    QuickKeyChip("F11") { client.sendKeyAction("f11", "tap") }
                    QuickKeyChip("2x") {
                        client.sendMouseClick("left", "click")
                        client.sendMouseClick("left", "click")
                    }
                    QuickKeyChip("Mid") { client.sendMouseClick("middle", "click") }
                    IconButton(
                        onClick = {
                            val text = clipboard.getText()?.text
                            when {
                                text.isNullOrEmpty() -> toastMessage = "Phone clipboard is empty"
                                text.length > 16_384 -> toastMessage = "Clipboard text exceeds 16 KB"
                                else -> {
                                    client.sendClipboardText(text)
                                    toastMessage = "Phone clipboard sent to PC"
                                }
                            }
                        },
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = "Send phone clipboard to PC", tint = VeloColors.Cyan, modifier = Modifier.size(18.dp))
                    }
                    IconButton(
                        onClick = {
                            client.requestClipboardText()
                            toastMessage = "Requesting PC clipboard…"
                        },
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(Icons.Rounded.ContentPaste, contentDescription = "Copy PC clipboard to phone", tint = VeloColors.Amber, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }

        // Compact bottom-right mouse & drag-lock pill
        if (showHud && !showKeyboard && !viewOnly) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = VeloColors.Canvas.copy(alpha = 0.88f),
                border = BorderStroke(1.dp, if (dragLocked) VeloColors.Amber else VeloColors.BorderStrong),
                modifier = Modifier
                    .safeDrawingPadding()
                    .padding(12.dp)
                    .align(if (controlsOnLeft) Alignment.BottomStart else Alignment.BottomEnd)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = {
                            controlsOnLeft = !controlsOnLeft
                            toastMessage = if (controlsOnLeft) "Mouse controls moved left" else "Mouse controls moved right"
                        },
                        modifier = Modifier.size(44.dp)
                    ) {
                        Icon(
                            Icons.Rounded.SwapHoriz,
                            contentDescription = if (controlsOnLeft) "Move mouse controls right" else "Move mouse controls left",
                            tint = VeloColors.Cyan
                        )
                    }
                    HoldMouseButton(label = "Left", client = client)
                    Surface(
                        onClick = {
                            val next = !dragLocked
                            dragLocked = next
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            client.sendMouseClick("left", if (next) "down" else "up")
                            maybeRemindUipiBlocked()
                            toastMessage = if (next) "Drag lock on" else "Drag released"
                        },
                        shape = RoundedCornerShape(999.dp),
                        color = if (dragLocked) VeloColors.AmberMuted else VeloColors.Surface,
                        border = BorderStroke(1.dp, if (dragLocked) VeloColors.Amber else VeloColors.Border),
                        modifier = Modifier.height(44.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                Icons.Rounded.OpenWith,
                                contentDescription = "Drag",
                                tint = if (dragLocked) VeloColors.Amber else VeloColors.TextPrimary,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = "Drag",
                                style = MaterialTheme.typography.labelLarge,
                                color = if (dragLocked) VeloColors.Amber else VeloColors.TextPrimary
                            )
                        }
                    }
                    Surface(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            client.sendMouseClick("right", "click")
                            maybeRemindUipiBlocked()
                        },
                        shape = RoundedCornerShape(999.dp),
                        color = VeloColors.Surface,
                        border = BorderStroke(1.dp, VeloColors.Border),
                        modifier = Modifier.height(44.dp)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.padding(horizontal = 10.dp)
                        ) {
                            Text("Right", style = MaterialTheme.typography.labelLarge, color = VeloColors.TextPrimary)
                        }
                    }
                }
            }
        }

        val bannerTopPadding = when {
            showQuickBar && showHud -> 108.dp
            showHud -> 62.dp
            else -> 16.dp
        }

        VeloActionToast(
            message = toastMessage,
            accent = if (dragLocked) VeloColors.Amber else VeloColors.Cyan,
            modifier = Modifier
                .safeDrawingPadding()
                .padding(top = bannerTopPadding)
                .align(Alignment.TopCenter)
        )

        val showStreamBanner = screenStreamState == ScreenStreamState.RECONNECTING || secureDesktopActive
        if (showStreamBanner) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = VeloColors.Canvas.copy(alpha = 0.92f),
                border = BorderStroke(1.dp, VeloColors.Amber),
                modifier = Modifier
                    .safeDrawingPadding()
                    .padding(top = bannerTopPadding, start = 16.dp, end = 16.dp)
                    .align(Alignment.TopCenter)
            ) {
                Text(
                    text = if (screenStreamState == ScreenStreamState.RECONNECTING) {
                        "Screen stream interrupted · reconnecting…"
                    } else {
                        "Windows UAC prompt open · confirm on PC to resume"
                    },
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    style = MaterialTheme.typography.labelMedium,
                    color = VeloColors.Amber
                )
            }
        }

        AnimatedVisibility(
            visible = !showStreamBanner && toastMessage == null && uipiToastVisible && uipiBlocked && !viewOnly && showHud && !uipiDismissedForSession,
            enter = fadeIn(tween(180)) + slideInVertically(tween(180)) { -it / 2 },
            exit = fadeOut(tween(180)),
            modifier = Modifier
                .safeDrawingPadding()
                .padding(top = bannerTopPadding, start = 16.dp, end = 16.dp)
                .align(Alignment.TopCenter)
        ) {
            Surface(
                onClick = {
                    uipiToastVisible = false
                    uipiDismissedForSession = true
                },
                shape = RoundedCornerShape(999.dp),
                color = VeloColors.Canvas.copy(alpha = 0.92f),
                border = BorderStroke(1.dp, VeloColors.Amber.copy(alpha = 0.85f))
            ) {
                Row(
                    modifier = Modifier.padding(start = 12.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "Admin window focused · run VeloDeck as Admin on PC to control it",
                        style = MaterialTheme.typography.labelMedium,
                        color = VeloColors.Amber,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Dismiss notice",
                        tint = VeloColors.Amber,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }

        if (backGuardVisible) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = VeloColors.Canvas.copy(alpha = 0.92f),
                border = BorderStroke(1.dp, VeloColors.Amber),
                modifier = Modifier
                    .safeDrawingPadding()
                    .padding(bottom = 18.dp)
                    .align(Alignment.BottomCenter)
            ) {
                Text(
                    text = "Press back again to exit",
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = VeloColors.Amber
                )
            }
        }

        PcKeyboardBar(
            client = client,
            visible = showKeyboard,
            onClose = { showKeyboard = false },
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .align(Alignment.BottomCenter)
        )
    }

    if (showSettings) {
        TouchpadSettingsSheet(
            config = tpConfig,
            showCursorMap = false,
            onConfigChange = { next ->
                tpConfig = next
                client.saveTouchpadConfig(next)
            },
            onDismiss = { showSettings = false }
        )
    }
}

@Composable
private fun HoldMouseButton(
    label: String,
    client: ConnectionClient
) {
    var pressed by remember { mutableStateOf(false) }
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = if (pressed) VeloColors.CyanMuted else VeloColors.Surface,
        border = BorderStroke(1.dp, if (pressed) VeloColors.Cyan else VeloColors.Border),
        modifier = Modifier
            .height(44.dp)
            .pointerInput(Unit) {
                awaitEachGesture {
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val down = event.changes.any { it.pressed }
                            event.changes.forEach { it.consume() }
                            if (down && !pressed) {
                                pressed = true
                                client.sendMouseClick("left", "down")
                            } else if (!down) {
                                if (pressed) {
                                    pressed = false
                                    client.sendMouseClick("left", "up")
                                }
                                break
                            }
                        }
                    } finally {
                        if (pressed) {
                            pressed = false
                            client.sendMouseClick("left", "up")
                        }
                    }
                }
            }
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 12.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = if (pressed) VeloColors.Cyan else VeloColors.TextPrimary
            )
        }
    }
}

@Composable
private fun QuickKeyChip(label: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(8.dp),
        color = VeloColors.Surface,
        border = BorderStroke(1.dp, VeloColors.BorderStrong),
        modifier = Modifier.height(32.dp)
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 8.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = VeloColors.TextPrimary)
        }
    }
}

@Composable
private fun TapRippleCanvas(
    ripplePos: Offset?,
    rippleColor: Color,
    rippleAlpha: Float
) {
    if (ripplePos == null || rippleAlpha <= 0f) return
    Canvas(modifier = Modifier.fillMaxSize()) {
        drawCircle(
            color = rippleColor.copy(alpha = rippleAlpha),
            radius = (1f - rippleAlpha) * 24.dp.toPx() + 8.dp.toPx(),
            center = ripplePos,
            style = Stroke(width = 2.5.dp.toPx())
        )
    }
}

private fun avgScreenCentroid(points: List<PointerInputChange>): Offset {
    var sx = 0f
    var sy = 0f
    points.forEach { sx += it.position.x; sy += it.position.y }
    val n = points.size.coerceAtLeast(1)
    return Offset(sx / n, sy / n)
}
