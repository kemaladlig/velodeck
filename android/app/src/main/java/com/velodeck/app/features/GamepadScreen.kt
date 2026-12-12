package com.velodeck.app.features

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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.velodeck.app.core.ConnectionClient
import com.velodeck.app.core.Protocol
import com.velodeck.app.core.XInputButtons
import com.velodeck.app.ui.components.VeloVirtualPadToggle
import com.velodeck.app.ui.components.veloScreenBackground
import com.velodeck.app.ui.theme.VeloColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.hypot

@Composable
fun GamepadScreen(
    client: ConnectionClient,
    onBack: () -> Unit
) {
    val lx = remember { mutableFloatStateOf(0f) }
    val ly = remember { mutableFloatStateOf(0f) }
    val rx = remember { mutableFloatStateOf(0f) }
    val ry = remember { mutableFloatStateOf(0f) }
    val lt = remember { mutableFloatStateOf(0f) }
    val rt = remember { mutableFloatStateOf(0f) }
    val mask = remember { AtomicInteger(0) }
    val pingMs by client.pingMs.collectAsStateWithLifecycle()
    val virtualPadConnected by client.virtualPadConnected.collectAsStateWithLifecycle()

    DisposableEffect(Unit) {
        onDispose {
            client.sendBinaryControl(Protocol.packGamepad(0f, 0f, 0f, 0f, 0f, 0f, 0))
        }
    }

    LaunchedEffect(Unit) {
        val buf = ByteArray(15)
        while (isActive) {
            Protocol.packGamepad(
                lx = lx.floatValue,
                ly = ly.floatValue,
                rx = rx.floatValue,
                ry = ry.floatValue,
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
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack, modifier = Modifier.size(38.dp)) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = VeloColors.TextPrimary)
                }
                VeloVirtualPadToggle(
                    connected = virtualPadConnected,
                    onToggle = { client.setVirtualPadConnected(it) }
                )
                TriggerButton("LT", lt, VeloColors.Crimson)
                HoldButton("LB", XInputButtons.LB, mask, 72, 42)
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                HoldButton("BACK", XInputButtons.BACK, mask, 68, 36)
                Text("$pingMs ms", style = MaterialTheme.typography.bodySmall, color = VeloColors.Emerald)
                HoldButton("START", XInputButtons.START, mask, 68, 36)
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                HoldButton("RB", XInputButtons.RB, mask, 72, 42)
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
                VirtualThumbstick(label = "L", xState = lx, yState = ly, modifier = Modifier.size(164.dp))
                DpadCluster(mask = mask)
            }

            // Right: Right Stick + ABXY Diamond
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                VirtualThumbstick(label = "R", xState = rx, yState = ry, modifier = Modifier.size(150.dp))
                AbxyCluster(mask = mask)
            }
        }
    }
}

@Composable
private fun VirtualThumbstick(
    label: String,
    xState: MutableFloatState,
    yState: MutableFloatState,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .pointerInput(Unit) {
                awaitEachGesture {
                    while (true) {
                        val event = awaitPointerEvent()
                        val ptr = event.changes.firstOrNull { it.pressed }
                        if (ptr == null) {
                            xState.floatValue = 0f
                            yState.floatValue = 0f
                            break
                        }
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
                center.x + xState.floatValue * travel,
                center.y - yState.floatValue * travel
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
