package com.velodeck.app.features

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.ScreenshotMonitor
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.velodeck.app.core.ConnectionClient
import com.velodeck.app.core.ControlTransportPath
import com.velodeck.app.core.MonitorInfo
import com.velodeck.app.core.RemoteCursorPosition
import com.velodeck.app.core.ScreenMath
import com.velodeck.app.ui.components.VeloBackdrop
import com.velodeck.app.ui.components.VeloGlassCard
import com.velodeck.app.ui.components.VeloScreenHeader
import com.velodeck.app.ui.theme.VeloColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.math.abs
import kotlin.math.hypot

private enum class PadGestureState {
    MAYBE_SINGLE,
    SINGLE_MOVE,
    DOUBLE_TAP_DRAG,
    MULTI_LOCKED
}

@Composable
fun TouchpadScreen(
    client: ConnectionClient,
    onBack: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    var config by remember { mutableStateOf(client.loadTouchpadConfig()) }
    var showSettings by remember { mutableStateOf(false) }
    var showKeyboard by remember { mutableStateOf(false) }
    var activeTouchPoints by remember { mutableStateOf<List<Offset>>(emptyList()) }
    var isDraggingVisual by remember { mutableStateOf(false) }
    val pingMs by client.pingMs.collectAsStateWithLifecycle()
    val monitors by client.monitors.collectAsStateWithLifecycle()
    val remoteCursor by client.remoteCursor.collectAsStateWithLifecycle()
    val uipiBlocked by client.uipiBlocked.collectAsStateWithLifecycle()
    var uipiDismissedForSession by remember { mutableStateOf(false) }
    val transportPath by client.controlTransportPath.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        client.sendInputSettings(config)
    }

    LaunchedEffect(config.showRemoteCursor, config.cursorMonitor, transportPath) {
        if (!config.showRemoteCursor || transportPath == ControlTransportPath.UDP_FAST) return@LaunchedEffect
        while (isActive) {
            client.requestCursorPosition(config.cursorMonitor)
            delay(110)
        }
    }

    VeloBackdrop(accent = VeloColors.Amber) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            val netLabel = if (transportPath == ControlTransportPath.UDP_FAST) "UDP" else "TCP"
            VeloScreenHeader(
                title = "Touchpad",
                subtitle = "$pingMs ms • $netLabel • Multi-touch",
                onBack = onBack,
                trailing = {
                    Surface(
                        onClick = { showKeyboard = !showKeyboard },
                        shape = RoundedCornerShape(12.dp),
                        color = if (showKeyboard) VeloColors.CyanMuted else VeloColors.Elevated,
                        border = BorderStroke(1.dp, if (showKeyboard) VeloColors.Cyan else VeloColors.BorderStrong),
                        modifier = Modifier.size(44.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.Rounded.Keyboard,
                                contentDescription = "Keyboard",
                                tint = if (showKeyboard) VeloColors.Cyan else VeloColors.TextPrimary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    Surface(
                        onClick = { showSettings = true },
                        shape = RoundedCornerShape(12.dp),
                        color = VeloColors.Elevated,
                        border = BorderStroke(1.dp, VeloColors.BorderStrong),
                        modifier = Modifier.size(44.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.Rounded.Tune,
                                contentDescription = "Sensitivity Settings",
                                tint = VeloColors.TextPrimary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            )

            if (uipiBlocked && !uipiDismissedForSession) {
                Surface(
                    onClick = { uipiDismissedForSession = true },
                    shape = RoundedCornerShape(12.dp),
                    color = VeloColors.AmberMuted.copy(alpha = 0.7f),
                    border = BorderStroke(1.dp, VeloColors.Amber.copy(alpha = 0.65f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(start = 12.dp, top = 8.dp, end = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Admin window focused · run VeloDeck as Admin on PC to control it",
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodySmall,
                            color = VeloColors.Amber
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

            val density = LocalDensity.current
            val latestDensity by rememberUpdatedState(density.density)
            val latestConfig by rememberUpdatedState(config)
            val moveSlopPx = with(density) { 2.5.dp.toPx() }
            val tapSlopPx = with(density) { 7.dp.toPx() }

            // Precision Multi-Touch Trackpad Surface with Locked Gesture State Machine
            VeloGlassCard(
                accent = if (isDraggingVisual) VeloColors.Amber else VeloColors.Cyan,
                cornerRadius = 22.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .pointerInput(Unit) {
                        var lastSingleTapUpTime = 0L
                        awaitEachGesture {
                            val firstDown = awaitFirstDown(requireUnconsumed = false)
                            firstDown.consume()
                            var state = PadGestureState.MAYBE_SINGLE
                            var maxPointers = 1
                            var totalMoved = 0f
                            val startPos = firstDown.position
                            var prevPos = startPos
                            var prevTimeMs = firstDown.uptimeMillis
                            var speedEma = 0f
                            var pendingDx = 0f
                            var pendingDy = 0f
                            var lastMoveSendMs = 0L
                            var pendingScrollDx = 0f
                            var pendingScrollDy = 0f
                            var lastScrollSendMs = 0L
                            var prevCentroid = Offset.Zero
                            var multiStartCentroid = Offset.Zero
                            var threeFingerFired = false
                            var dragDownSent = false
                            val startTime = System.currentTimeMillis()
                            var isDoubleTapCandidate = (startTime - lastSingleTapUpTime) < 260L
                            var completedNormally = false
                            activeTouchPoints = listOf(startPos)

                            fun flushPendingMove(force: Boolean, nowMs: Long) {
                                if (abs(pendingDx) > 0.03f || abs(pendingDy) > 0.03f) {
                                    if (force || nowMs - lastMoveSendMs >= 6L) {
                                        lastMoveSendMs = nowMs
                                        client.sendMouseMoveFast(pendingDx, pendingDy)
                                        pendingDx = 0f
                                        pendingDy = 0f
                                    }
                                }
                            }

                            fun flushPendingScroll(force: Boolean, nowMs: Long) {
                                if (abs(pendingScrollDx) > 0.02f || abs(pendingScrollDy) > 0.02f) {
                                    if (force || nowMs - lastScrollSendMs >= 8L) {
                                        lastScrollSendMs = nowMs
                                        client.sendMouseScroll(pendingScrollDx, pendingScrollDy)
                                        pendingScrollDx = 0f
                                        pendingScrollDy = 0f
                                    }
                                }
                            }

                            try {
                                while (true) {
                                val event = awaitPointerEvent()
                                val active = event.changes.filter { it.pressed }
                                maxPointers = maxOf(maxPointers, active.size)
                                event.changes.forEach { it.consume() }
                                activeTouchPoints = active.map { it.position }

                                if (active.isEmpty()) {
                                    isDraggingVisual = false
                                    activeTouchPoints = emptyList()
                                    val nowUp = event.changes.maxOfOrNull { it.uptimeMillis } ?: System.currentTimeMillis()
                                    flushPendingMove(force = true, nowMs = nowUp)
                                    flushPendingScroll(force = true, nowMs = nowUp)
                                    val elapsed = System.currentTimeMillis() - startTime
                                    if (dragDownSent) {
                                        client.sendMouseClick("left", "up")
                                    } else if (elapsed < 260L && totalMoved < tapSlopPx) {
                                        when (maxPointers) {
                                            1 -> {
                                                client.sendMouseClick("left", "click")
                                                lastSingleTapUpTime = System.currentTimeMillis()
                                            }
                                            2 -> client.sendMouseClick("right", "click")
                                            3 -> {
                                                client.sendMouseClick("middle", "click")
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            }
                                        }
                                    }
                                    completedNormally = true
                                    break
                                }

                                if (active.size >= 2 && state != PadGestureState.MULTI_LOCKED) {
                                    val nowMs = active.maxOf { it.uptimeMillis }
                                    flushPendingMove(force = true, nowMs = nowMs)
                                    if (dragDownSent) {
                                        client.sendMouseClick("left", "up")
                                        dragDownSent = false
                                    }
                                    isDraggingVisual = false
                                    state = PadGestureState.MULTI_LOCKED
                                    isDoubleTapCandidate = false
                                    val c = avgCentroid(active.map { it.position })
                                    prevCentroid = c
                                    multiStartCentroid = c
                                    continue
                                }

                                if (state == PadGestureState.MULTI_LOCKED) {
                                    val c = avgCentroid(active.map { it.position })
                                    val dx = c.x - prevCentroid.x
                                    val dy = c.y - prevCentroid.y
                                    totalMoved += hypot(dx, dy)
                                    prevCentroid = c
                                    val nowMs = active.maxOf { it.uptimeMillis }

                                    if (active.size >= 3 && !threeFingerFired) {
                                        val netX = c.x - multiStartCentroid.x
                                        val netY = c.y - multiStartCentroid.y
                                        if (abs(netY) > 52f || abs(netX) > 64f) {
                                            threeFingerFired = true
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            if (abs(netY) >= abs(netX)) {
                                                client.sendKeyCombo(if (netY < 0f) "win_tab" else "win_d")
                                            } else {
                                                client.sendKeyCombo("alt_tab")
                                            }
                                        }
                                    } else if (active.size == 2) {
                                        if (abs(dy) > 0.4f || abs(dx) > 0.4f) {
                                            pendingScrollDx += ScreenMath.applyScrollCurve(dx, latestDensity)
                                            pendingScrollDy += ScreenMath.applyScrollCurve(dy, latestDensity)
                                            flushPendingScroll(force = false, nowMs = nowMs)
                                        }
                                    }
                                    continue
                                }

                                // Single pointer handling
                                val ptr = active[0]
                                val pos = ptr.position
                                val dx = pos.x - prevPos.x
                                val dy = pos.y - prevPos.y
                                val dtSec = ((ptr.uptimeMillis - prevTimeMs).coerceAtLeast(1L)) / 1000f
                                prevTimeMs = ptr.uptimeMillis
                                val stepDist = hypot(dx, dy)
                                totalMoved += stepDist
                                prevPos = pos

                                if (state == PadGestureState.MAYBE_SINGLE) {
                                    if (totalMoved >= moveSlopPx) {
                                        val initDtSec = ((ptr.uptimeMillis - firstDown.uptimeMillis).coerceAtLeast(1L)) / 1000f
                                        val res = ScreenMath.scaleTouchDelta(
                                            dxPx = pos.x - startPos.x,
                                            dyPx = pos.y - startPos.y,
                                            dtSec = initDtSec,
                                            density = latestDensity,
                                            zoom = 1f,
                                            acceleration = latestConfig.acceleration && client.supportsMouseStatePacket(),
                                            precisionMode = false,
                                            prevSpeedDpPerSec = speedEma
                                        )
                                        speedEma = res.speedDpPerSec
                                        if (isDoubleTapCandidate) {
                                            state = PadGestureState.DOUBLE_TAP_DRAG
                                            dragDownSent = true
                                            isDraggingVisual = true
                                            client.sendMouseClick("left", "down")
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        } else {
                                            state = PadGestureState.SINGLE_MOVE
                                        }
                                        pendingDx += res.dx
                                        pendingDy += res.dy
                                        flushPendingMove(force = true, nowMs = ptr.uptimeMillis)
                                    }
                                    continue
                                }

                                if (state == PadGestureState.SINGLE_MOVE || state == PadGestureState.DOUBLE_TAP_DRAG) {
                                    if (abs(dx) > 0.05f || abs(dy) > 0.05f) {
                                        val res = ScreenMath.scaleTouchDelta(
                                            dxPx = dx,
                                            dyPx = dy,
                                            dtSec = dtSec,
                                            density = latestDensity,
                                            zoom = 1f,
                                            acceleration = latestConfig.acceleration && client.supportsMouseStatePacket(),
                                            precisionMode = false,
                                            prevSpeedDpPerSec = speedEma
                                        )
                                        speedEma = res.speedDpPerSec
                                        pendingDx += res.dx
                                        pendingDy += res.dy
                                        flushPendingMove(force = false, nowMs = ptr.uptimeMillis)
                                    }
                                }
                            }
                            } finally {
                                if (!completedNormally) {
                                    isDraggingVisual = false
                                    activeTouchPoints = emptyList()
                                    if (abs(pendingDx) > 0.03f || abs(pendingDy) > 0.03f) {
                                        client.sendMouseMoveFast(pendingDx, pendingDy)
                                    }
                                    if (dragDownSent) {
                                        client.sendMouseClick("left", "up")
                                    }
                                }
                            }
                        }
                    }
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .drawWithCache {
                                val step = 24.dp.toPx()
                                val radius = 1.2.dp.toPx()
                                val dotColor = Color.White.copy(alpha = 0.065f)
                                onDrawBehind {
                                    var x = step
                                    while (x < size.width) {
                                        var y = step
                                        while (y < size.height) {
                                            drawCircle(
                                                color = dotColor,
                                                radius = radius,
                                                center = Offset(x, y)
                                            )
                                            y += step
                                        }
                                        x += step
                                    }
                                }
                            }
                    )
                    TouchHaloCanvas(
                        pointsProvider = { activeTouchPoints },
                        isDragging = isDraggingVisual
                    )

                    Row(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(horizontal = 12.dp, vertical = 12.dp)
                            .graphicsLayer { alpha = if (activeTouchPoints.isEmpty()) 0.85f else 0.25f },
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        GestureHintChip("1F Cursor / Click")
                        GestureHintChip("2F Scroll / Right")
                        GestureHintChip("3F Desktop")
                    }

                    if (config.showRemoteCursor) {
                        CursorMiniMap(
                            cursor = remoteCursor,
                            monitor = monitors.firstOrNull { it.index == config.cursorMonitor }
                                ?: monitors.firstOrNull(),
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(12.dp)
                        )
                    }
                }
            }

            // Tactile Left / Middle / Right Click Bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MouseHoldBar("Left Click", "left", client, Modifier.weight(1.3f))
                MouseHoldBar("Middle", "middle", client, Modifier.weight(0.7f))
                MouseHoldBar("Right Click", "right", client, Modifier.weight(1f))
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MacroChip("Vol -", Icons.AutoMirrored.Rounded.VolumeDown, Modifier.weight(1f)) { client.sendKeyCombo("vol_down") }
                MacroChip("Mute", Icons.AutoMirrored.Rounded.VolumeOff, Modifier.weight(1f)) { client.sendKeyCombo("vol_mute") }
                MacroChip("Vol +", Icons.AutoMirrored.Rounded.VolumeUp, Modifier.weight(1f)) { client.sendKeyCombo("vol_up") }
                MacroChip("Alt+Tab", Icons.Rounded.SwapHoriz, Modifier.weight(1f)) { client.sendKeyCombo("alt_tab") }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MacroChip("Previous", Icons.Rounded.FastRewind, Modifier.weight(1f)) { client.sendKeyCombo("media_prev") }
                MacroChip("Play", Icons.Rounded.PlayArrow, Modifier.weight(1f)) { client.sendKeyCombo("media_play") }
                MacroChip("Next", Icons.Rounded.FastForward, Modifier.weight(1f)) { client.sendKeyCombo("media_next") }
                MacroChip("Desktop", Icons.Rounded.DesktopWindows, Modifier.weight(1f)) { client.sendKeyCombo("win_d") }
                MacroChip("Screen", Icons.Rounded.ScreenshotMonitor, Modifier.weight(1f)) { client.sendKeyCombo("screenshot") }
            }
        }

        PcKeyboardBar(
            client = client,
            visible = showKeyboard,
            onClose = { showKeyboard = false },
            modifier = Modifier.fillMaxSize()
        )
    }

    if (showSettings) {
        TouchpadSettingsSheet(
            config = config,
            monitors = monitors,
            showCursorMap = true,
            onConfigChange = { next ->
                config = next
                client.saveTouchpadConfig(next)
            },
            onDismiss = { showSettings = false }
        )
    }
}

@Composable
private fun TouchHaloCanvas(
    pointsProvider: () -> List<Offset>,
    isDragging: Boolean
) {
    Canvas(modifier = Modifier.fillMaxSize()) {
        val points = pointsProvider()
        if (points.isEmpty()) return@Canvas
        val haloColor = if (isDragging) VeloColors.Amber else VeloColors.Cyan
        val haloRadius = 46.dp.toPx()
        val dotRadius = 7.dp.toPx()
        points.forEach { pt ->
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(haloColor.copy(alpha = 0.42f), Color.Transparent),
                    center = pt,
                    radius = haloRadius
                ),
                radius = haloRadius,
                center = pt
            )
            drawCircle(
                color = haloColor.copy(alpha = 0.9f),
                radius = dotRadius,
                center = pt
            )
        }
    }
}

@Composable
private fun CursorMiniMap(
    cursor: RemoteCursorPosition?,
    monitor: MonitorInfo?,
    modifier: Modifier = Modifier
) {
    val aspect = if (monitor != null && monitor.height > 0) {
        monitor.width.toFloat() / monitor.height.toFloat()
    } else {
        16f / 9f
    }
    val span = (122f / aspect.coerceIn(1.1f, 3.4f)).coerceIn(46f, 92f)

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = VeloColors.Canvas.copy(alpha = 0.82f),
        border = BorderStroke(1.dp, VeloColors.Cyan.copy(alpha = 0.38f)),
        modifier = modifier.width(122.dp)
    ) {
        Column(
            modifier = Modifier.padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "PC CURSOR",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = VeloColors.Cyan
                )
                Text(
                    text = "M${cursor?.monitor ?: monitor?.index ?: 1}",
                    style = MaterialTheme.typography.labelSmall,
                    color = VeloColors.TextSecondary
                )
            }
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(span.dp)
            ) {
                val radius = CornerRadius(6.dp.toPx(), 6.dp.toPx())
                drawRoundRect(color = VeloColors.Surface, cornerRadius = radius)
                drawRoundRect(
                    color = VeloColors.BorderStrong,
                    cornerRadius = radius,
                    style = Stroke(width = 1.dp.toPx())
                )
                drawLine(
                    color = Color.White.copy(alpha = 0.07f),
                    start = Offset(size.width / 2f, 0f),
                    end = Offset(size.width / 2f, size.height),
                    strokeWidth = 1.dp.toPx()
                )
                drawLine(
                    color = Color.White.copy(alpha = 0.07f),
                    start = Offset(0f, size.height / 2f),
                    end = Offset(size.width, size.height / 2f),
                    strokeWidth = 1.dp.toPx()
                )
                val c = cursor
                if (c != null) {
                    val px = c.nx.coerceIn(0f, 1f) * size.width
                    val py = c.ny.coerceIn(0f, 1f) * size.height
                    drawCircle(
                        color = VeloColors.Amber.copy(alpha = 0.30f),
                        radius = 9.dp.toPx(),
                        center = Offset(px, py)
                    )
                    drawCircle(
                        color = VeloColors.Amber,
                        radius = 3.6.dp.toPx(),
                        center = Offset(px, py)
                    )
                    drawCircle(
                        color = Color.White,
                        radius = 1.3.dp.toPx(),
                        center = Offset(px, py)
                    )
                }
            }
        }
    }
}

@Composable
private fun GestureHintChip(text: String) {
    Surface(
        shape = CircleShape,
        color = VeloColors.Glass,
        border = BorderStroke(1.dp, VeloColors.Border)
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            style = MaterialTheme.typography.bodySmall,
            color = VeloColors.TextSecondary
        )
    }
}

private fun avgCentroid(points: List<Offset>): Offset {
    var sx = 0f
    var sy = 0f
    points.forEach { sx += it.x; sy += it.y }
    val n = points.size.coerceAtLeast(1)
    return Offset(sx / n, sy / n)
}

@Composable
private fun MouseHoldBar(
    label: String,
    button: String,
    client: ConnectionClient,
    modifier: Modifier = Modifier
) {
    var pressed by remember { mutableStateOf(false) }
    val bgBrush = Brush.verticalGradient(
        colors = if (pressed) {
            listOf(VeloColors.CyanMuted, VeloColors.SurfaceBottom)
        } else {
            listOf(VeloColors.SurfaceTop, VeloColors.SurfaceBottom)
        }
    )
    Surface(
        modifier = modifier
            .height(50.dp)
            .pointerInput(button) {
                awaitEachGesture {
                    while (true) {
                        val event = awaitPointerEvent()
                        val down = event.changes.any { it.pressed }
                        event.changes.forEach { it.consume() }
                        if (down && !pressed) {
                            pressed = true
                            client.sendMouseClick(button, "down")
                        } else if (!down) {
                            if (pressed) {
                                pressed = false
                                client.sendMouseClick(button, "up")
                            }
                            break
                        }
                    }
                }
            },
        shape = RoundedCornerShape(13.dp),
        color = Color.Transparent,
        border = BorderStroke(1.dp, if (pressed) VeloColors.Cyan else VeloColors.BorderStrong)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(bgBrush),
            contentAlignment = Alignment.Center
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
private fun MacroChip(
    label: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        modifier = modifier.height(54.dp),
        shape = RoundedCornerShape(13.dp),
        color = Color.Transparent,
        border = BorderStroke(1.dp, VeloColors.BorderStrong)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Brush.verticalGradient(listOf(VeloColors.SurfaceTop, VeloColors.SurfaceBottom))),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp), tint = VeloColors.Cyan)
            Text(label, style = MaterialTheme.typography.bodySmall, maxLines = 1)
        }
    }
}
