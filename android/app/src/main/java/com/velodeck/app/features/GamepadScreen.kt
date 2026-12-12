package com.velodeck.app.features

import android.app.Activity
import android.view.Surface as AndroidSurface
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CenterFocusStrong
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.velodeck.app.core.ConnectionClient
import com.velodeck.app.core.GamepadMotionConfig
import com.velodeck.app.core.GamepadMotionTarget
import com.velodeck.app.core.Protocol
import com.velodeck.app.core.SteeringConfig
import com.velodeck.app.core.SteeringSensor
import com.velodeck.app.core.XInputButtons
import com.velodeck.app.ui.components.VeloVirtualPadToggle
import com.velodeck.app.ui.components.veloScreenBackground
import com.velodeck.app.ui.theme.VeloColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.hypot
import kotlin.math.roundToInt

@Composable
fun GamepadScreen(
    client: ConnectionClient,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val haptic = LocalHapticFeedback.current
    val sensor = remember {
        SteeringSensor(context) {
            @Suppress("DEPRECATION")
            activity?.windowManager?.defaultDisplay?.rotation ?: AndroidSurface.ROTATION_90
        }
    }

    var motionCfg by remember { mutableStateOf(client.loadGamepadMotionConfig()) }
    var showMotionSheet by remember { mutableStateOf(false) }
    val latestMotionCfg by rememberUpdatedState(motionCfg)

    val lx = remember { mutableFloatStateOf(0f) }
    val ly = remember { mutableFloatStateOf(0f) }
    val rx = remember { mutableFloatStateOf(0f) }
    val ry = remember { mutableFloatStateOf(0f) }
    val displayLx = remember { mutableFloatStateOf(0f) }
    val displayLy = remember { mutableFloatStateOf(0f) }
    val displayRx = remember { mutableFloatStateOf(0f) }
    val displayRy = remember { mutableFloatStateOf(0f) }
    val leftStickTouched = remember { mutableStateOf(false) }
    val rightStickTouched = remember { mutableStateOf(false) }
    val lt = remember { mutableFloatStateOf(0f) }
    val rt = remember { mutableFloatStateOf(0f) }
    val mask = remember { AtomicInteger(0) }
    val pingMs by client.pingMs.collectAsStateWithLifecycle()
    val virtualPadConnected by client.virtualPadConnected.collectAsStateWithLifecycle()

    DisposableEffect(motionCfg.enabled) {
        if (motionCfg.enabled) {
            sensor.updateConfig(motionCfg.steering)
            sensor.start()
        } else {
            sensor.stop()
        }
        onDispose {
            sensor.stop()
        }
    }

    LaunchedEffect(motionCfg.steering) {
        sensor.updateConfig(motionCfg.steering)
    }

    DisposableEffect(Unit) {
        onDispose {
            sensor.stop()
            client.sendBinaryControl(Protocol.packGamepad(0f, 0f, 0f, 0f, 0f, 0f, 0))
        }
    }

    LaunchedEffect(Unit) {
        val buf = ByteArray(15)
        while (isActive) {
            val mCfg = latestMotionCfg
            val sRoll = if (mCfg.enabled) sensor.steerValue.value else 0f
            val sPitch = if (mCfg.enabled && mCfg.target.is2D) sensor.pitchValue.value else 0f

            val outLx = when {
                leftStickTouched.value -> lx.floatValue
                mCfg.enabled && (mCfg.target == GamepadMotionTarget.LEFT_STICK_X || mCfg.target == GamepadMotionTarget.LEFT_STICK_XY) -> sRoll
                else -> lx.floatValue
            }
            val outLy = when {
                leftStickTouched.value -> ly.floatValue
                mCfg.enabled && mCfg.target == GamepadMotionTarget.LEFT_STICK_XY -> sPitch
                else -> ly.floatValue
            }
            val outRx = when {
                rightStickTouched.value -> rx.floatValue
                mCfg.enabled && (mCfg.target == GamepadMotionTarget.RIGHT_STICK_X || mCfg.target == GamepadMotionTarget.RIGHT_STICK_XY) -> sRoll
                else -> rx.floatValue
            }
            val outRy = when {
                rightStickTouched.value -> ry.floatValue
                mCfg.enabled && mCfg.target == GamepadMotionTarget.RIGHT_STICK_XY -> sPitch
                else -> ry.floatValue
            }

            displayLx.floatValue = outLx
            displayLy.floatValue = outLy
            displayRx.floatValue = outRx
            displayRy.floatValue = outRy

            Protocol.packGamepad(
                lx = outLx,
                ly = outLy,
                rx = outRx,
                ry = outRy,
                lt = lt.floatValue,
                rt = rt.floatValue,
                buttons = mask.get(),
                out = buf
            )
            client.sendBinaryControl(buf, 15)
            delay(12)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .veloScreenBackground(VeloColors.Cyan)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        // Shoulder & Top Bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack, modifier = Modifier.size(38.dp)) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = VeloColors.TextPrimary)
                }
                VeloVirtualPadToggle(
                    connected = virtualPadConnected,
                    onToggle = { client.setVirtualPadConnected(it) }
                )
                TriggerButton("LT", lt, VeloColors.Crimson)
                HoldButton("LB", XInputButtons.LB, mask, 64, 42)
            }

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                HoldButton("BACK", XInputButtons.BACK, mask, 56, 36)
                Surface(
                    onClick = { showMotionSheet = true },
                    shape = RoundedCornerShape(999.dp),
                    color = if (motionCfg.enabled) VeloColors.CyanMuted else VeloColors.Surface,
                    border = BorderStroke(1.dp, if (motionCfg.enabled) VeloColors.Cyan else VeloColors.BorderStrong),
                    modifier = Modifier.height(36.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            Icons.Rounded.ScreenRotation,
                            contentDescription = "Motion Sensor",
                            tint = if (motionCfg.enabled) VeloColors.Cyan else VeloColors.TextSecondary,
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = if (motionCfg.enabled) motionCfg.target.wireName.uppercase() else "Sensor",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (motionCfg.enabled) VeloColors.Cyan else VeloColors.TextPrimary
                        )
                    }
                }
                if (motionCfg.enabled) {
                    IconButton(
                        onClick = {
                            sensor.calibrateCenter()
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            Icons.Rounded.CenterFocusStrong,
                            contentDescription = "Center Sensor",
                            tint = VeloColors.Cyan,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                Text("$pingMs ms", style = MaterialTheme.typography.bodySmall, color = VeloColors.Emerald)
                HoldButton("START", XInputButtons.START, mask, 56, 36)
            }

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                HoldButton("RB", XInputButtons.RB, mask, 64, 42)
                TriggerButton("RT", rt, VeloColors.Emerald)
            }
        }

        // Main Controls Row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Left: Virtual Stick + D-pad
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                VirtualThumbstick(
                    label = "L",
                    xState = lx,
                    yState = ly,
                    displayX = displayLx.floatValue,
                    displayY = displayLy.floatValue,
                    onTouchStateChange = { leftStickTouched.value = it },
                    modifier = Modifier.size(164.dp)
                )
                DpadCluster(mask = mask)
            }

            // Right: Right Stick + ABXY Diamond
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                VirtualThumbstick(
                    label = "R",
                    xState = rx,
                    yState = ry,
                    displayX = displayRx.floatValue,
                    displayY = displayRy.floatValue,
                    onTouchStateChange = { rightStickTouched.value = it },
                    modifier = Modifier.size(150.dp)
                )
                AbxyCluster(mask = mask)
            }
        }
    }

    if (showMotionSheet) {
        GamepadMotionSheet(
            config = motionCfg,
            sensor = sensor,
            onConfigChange = { next ->
                motionCfg = next
                client.saveGamepadMotionConfig(next)
            },
            onCenter = {
                sensor.calibrateCenter()
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            },
            onDismiss = { showMotionSheet = false }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GamepadMotionSheet(
    config: GamepadMotionConfig,
    sensor: SteeringSensor,
    onConfigChange: (GamepadMotionConfig) -> Unit,
    onCenter: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val capabilities = remember(sensor) { sensor.queryCapabilities() }
    val s = config.steering

    fun patchSteering(next: SteeringConfig) {
        onConfigChange(config.copy(steering = next))
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = VeloColors.Surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Gamepad Motion Sensor", style = MaterialTheme.typography.titleLarge)
                    Text(
                        text = "Steer or look with phone tilt while touching any stick overrides it",
                        style = MaterialTheme.typography.bodySmall,
                        color = VeloColors.TextSecondary
                    )
                }
                Switch(
                    checked = config.enabled,
                    onCheckedChange = { onConfigChange(config.copy(enabled = it)) }
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Target Analog Stick", style = MaterialTheme.typography.labelLarge, color = VeloColors.TextSecondary)
                GamepadMotionTarget.entries.chunked(2).forEach { pair ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        pair.forEach { target ->
                            val active = config.target == target
                            Surface(
                                onClick = { onConfigChange(config.copy(target = target)) },
                                shape = RoundedCornerShape(10.dp),
                                color = if (active) VeloColors.CyanMuted else VeloColors.Elevated,
                                border = BorderStroke(1.dp, if (active) VeloColors.Cyan else VeloColors.BorderStrong),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(
                                    text = target.label,
                                    textAlign = TextAlign.Center,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (active) VeloColors.Cyan else VeloColors.TextPrimary,
                                    modifier = Modifier.padding(vertical = 10.dp, horizontal = 6.dp)
                                )
                            }
                        }
                    }
                }
            }

            SensorSourcePicker(
                selected = s.sensorSource,
                capabilities = capabilities,
                sensor = sensor,
                showLiveMeter = config.enabled,
                onSelect = { nextSrc -> patchSteering(s.copy(sensorSource = nextSrc)) }
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onCenter) {
                    Text("Center Now", color = VeloColors.Cyan, fontWeight = FontWeight.Bold)
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Invert", style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = s.invert, onCheckedChange = { patchSteering(s.copy(invert = it)) })
                }
            }

            GamepadMotionSlider(
                title = "Sensitivity",
                valueText = String.format(Locale.US, "%.2fx", s.sensitivity),
                value = s.sensitivity,
                range = 0.50f..2.00f,
                onValueChange = { patchSteering(s.copy(sensitivity = it)) }
            )
            GamepadMotionSlider(
                title = "Full Tilt Angle",
                valueText = "${s.maxAngleDeg.roundToInt()}°",
                value = s.maxAngleDeg,
                range = 25f..90f,
                onValueChange = { patchSteering(s.copy(maxAngleDeg = it)) }
            )
            GamepadMotionSlider(
                title = "Inner Deadzone",
                valueText = "%${(s.deadzone * 100).roundToInt()}",
                value = s.deadzone,
                range = 0f..0.20f,
                onValueChange = { patchSteering(s.copy(deadzone = it)) }
            )
            GamepadMotionSlider(
                title = "Smoothing",
                valueText = "%${(s.smoothing * 100).roundToInt()}",
                value = s.smoothing,
                range = 0f..0.65f,
                onValueChange = { patchSteering(s.copy(smoothing = it)) }
            )

            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun GamepadMotionSlider(
    title: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit
) {
    Column {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(valueText, style = MaterialTheme.typography.labelLarge, color = VeloColors.Cyan)
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onValueChange,
            valueRange = range,
            colors = SliderDefaults.colors(thumbColor = VeloColors.Cyan, activeTrackColor = VeloColors.Cyan)
        )
    }
}

@Composable
private fun VirtualThumbstick(
    label: String,
    xState: MutableFloatState,
    yState: MutableFloatState,
    displayX: Float,
    displayY: Float,
    onTouchStateChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .pointerInput(Unit) {
                awaitEachGesture {
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val ptr = event.changes.firstOrNull { it.pressed }
                            if (ptr == null) {
                                onTouchStateChange(false)
                                xState.floatValue = 0f
                                yState.floatValue = 0f
                                break
                            }
                            onTouchStateChange(true)
                            ptr.consume()
                            val cx = size.width / 2f
                            val cy = size.height / 2f
                            val maxR = (size.width.coerceAtMost(size.height) / 2f) * 0.72f
                            val dx = ptr.position.x - cx
                            val dy = ptr.position.y - cy
                            val dist = hypot(dx, dy).coerceAtLeast(1f)
                            val clamped = dist.coerceAtMost(maxR)
                            val nx = (dx / dist) * (clamped / maxR)
                            val ny = -(dy / dist) * (clamped / maxR) // Up is +1 in XInput
                            xState.floatValue = nx.coerceIn(-1f, 1f)
                            yState.floatValue = ny.coerceIn(-1f, 1f)
                        }
                    } finally {
                        onTouchStateChange(false)
                        xState.floatValue = 0f
                        yState.floatValue = 0f
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val radius = size.minDimension / 2f - 4.dp.toPx()
            val center = Offset(size.width / 2f, size.height / 2f)
            drawCircle(color = VeloColors.Surface, radius = radius, center = center)
            drawCircle(
                color = VeloColors.BorderStrong,
                radius = radius,
                center = center,
                style = Stroke(width = 2.dp.toPx())
            )
            val travel = radius * 0.62f
            val knobCenter = Offset(
                center.x + displayX * travel,
                center.y - displayY * travel
            )
            drawCircle(color = VeloColors.Elevated, radius = 30.dp.toPx(), center = knobCenter)
            drawCircle(
                color = VeloColors.Cyan,
                radius = 30.dp.toPx(),
                center = knobCenter,
                style = Stroke(width = 2.5.dp.toPx())
            )
        }
        Text(label, style = MaterialTheme.typography.bodySmall, color = VeloColors.TextSecondary)
    }
}

@Composable
private fun DpadCluster(mask: AtomicInteger) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        HoldButton("▲", XInputButtons.DPAD_UP, mask, 48, 44)
        Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
            HoldButton("◀", XInputButtons.DPAD_LEFT, mask, 48, 44)
            HoldButton("▶", XInputButtons.DPAD_RIGHT, mask, 48, 44)
        }
        HoldButton("▼", XInputButtons.DPAD_DOWN, mask, 48, 44)
    }
}

@Composable
private fun AbxyCluster(mask: AtomicInteger) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        RoundFaceButton("Y", XInputButtons.Y, mask, Color(0xFFFACC15))
        Row(horizontalArrangement = Arrangement.spacedBy(42.dp)) {
            RoundFaceButton("X", XInputButtons.X, mask, VeloColors.Cyan)
            RoundFaceButton("B", XInputButtons.B, mask, VeloColors.Crimson)
        }
        RoundFaceButton("A", XInputButtons.A, mask, VeloColors.Emerald)
    }
}

@Composable
private fun RoundFaceButton(
    label: String,
    bit: Int,
    maskRef: AtomicInteger,
    accent: Color
) {
    var pressed by remember { mutableStateOf(false) }
    Surface(
        shape = CircleShape,
        color = if (pressed) accent.copy(alpha = 0.35f) else VeloColors.Surface,
        border = BorderStroke(1.5.dp, if (pressed) accent else accent.copy(alpha = 0.55f)),
        modifier = Modifier
            .size(54.dp)
            .pointerInput(bit) {
                awaitEachGesture {
                    while (true) {
                        val event = awaitPointerEvent()
                        val down = event.changes.any { it.pressed }
                        event.changes.forEach { it.consume() }
                        pressed = down
                        if (down) maskRef.updateAndGet { it or bit }
                        else {
                            maskRef.updateAndGet { it and bit.inv() }
                            break
                        }
                    }
                }
            }
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(label, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = accent)
        }
    }
}

@Composable
private fun HoldButton(
    label: String,
    bit: Int,
    maskRef: AtomicInteger,
    widthDp: Int,
    heightDp: Int
) {
    var pressed by remember { mutableStateOf(false) }
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (pressed) VeloColors.CyanMuted else VeloColors.Surface,
        border = BorderStroke(1.dp, if (pressed) VeloColors.Cyan else VeloColors.BorderStrong),
        modifier = Modifier
            .width(widthDp.dp)
            .height(heightDp.dp)
            .pointerInput(bit) {
                awaitEachGesture {
                    while (true) {
                        val event = awaitPointerEvent()
                        val down = event.changes.any { it.pressed }
                        event.changes.forEach { it.consume() }
                        pressed = down
                        if (down) maskRef.updateAndGet { it or bit }
                        else {
                            maskRef.updateAndGet { it and bit.inv() }
                            break
                        }
                    }
                }
            }
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(label, style = MaterialTheme.typography.labelLarge, fontSize = 12.sp)
        }
    }
}

@Composable
private fun TriggerButton(
    label: String,
    valueState: MutableFloatState,
    accent: Color
) {
    val active = valueState.floatValue > 0.5f
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (active) accent.copy(alpha = 0.28f) else VeloColors.Surface,
        border = BorderStroke(1.dp, if (active) accent else VeloColors.BorderStrong),
        modifier = Modifier
            .width(72.dp)
            .height(42.dp)
            .pointerInput(label) {
                awaitEachGesture {
                    while (true) {
                        val event = awaitPointerEvent()
                        val down = event.changes.any { it.pressed }
                        event.changes.forEach { it.consume() }
                        valueState.floatValue = if (down) 1f else 0f
                        if (!down) break
                    }
                }
            }
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(label, style = MaterialTheme.typography.labelLarge, color = accent)
        }
    }
}
