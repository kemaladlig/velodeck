package com.velodeck.app.features

import android.app.Activity
import android.view.Surface as AndroidSurface
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CenterFocusStrong
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Gamepad
import androidx.compose.material.icons.rounded.OpenWith
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.velodeck.app.MainActivity
import com.velodeck.app.core.ConnectionClient
import com.velodeck.app.core.DEFAULT_PEDAL_STEPS
import com.velodeck.app.core.ForzaTelemetry
import com.velodeck.app.core.PedalMode
import com.velodeck.app.core.Protocol
import com.velodeck.app.core.RaceButtonCatalog
import com.velodeck.app.core.RaceButtonDefaults
import com.velodeck.app.core.RaceButtonSlot
import com.velodeck.app.core.RaceLayout
import com.velodeck.app.core.RacePresets
import com.velodeck.app.core.RaceProfile
import com.velodeck.app.core.SteeringMath
import com.velodeck.app.core.SteeringSensor
import com.velodeck.app.core.XInputButtons
import com.velodeck.app.ui.components.VeloActionToast
import com.velodeck.app.ui.components.VeloVirtualPadToggle
import com.velodeck.app.ui.components.veloScreenBackground
import com.velodeck.app.ui.theme.VeloColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private fun raceSlotColors(accent: String): Pair<Color, Color> = when (accent) {
    "cyan" -> VeloColors.CyanMuted to VeloColors.Cyan
    "emerald" -> VeloColors.EmeraldMuted to VeloColors.Emerald
    "amber" -> VeloColors.AmberMuted to VeloColors.Amber
    "crimson" -> VeloColors.CrimsonMuted to VeloColors.Crimson
    "violet" -> VeloColors.VioletMuted to VeloColors.Violet
    else -> VeloColors.Elevated to VeloColors.BorderStrong
}

@Composable
fun RaceWheelScreen(
    client: ConnectionClient,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val sensor = remember {
        SteeringSensor(context) {
            @Suppress("DEPRECATION")
            activity?.windowManager?.defaultDisplay?.rotation ?: AndroidSurface.ROTATION_90
        }
    }

    var profile by remember { mutableStateOf(client.loadRaceProfile()) }
    val customPresets by client.customRacePresets.collectAsStateWithLifecycle()
    val volumeShifterEnabled by client.volumeShifterEnabled.collectAsStateWithLifecycle()
    val telemetryHudEnabled by client.telemetryHudEnabled.collectAsStateWithLifecycle()
    val telemetryHapticsEnabled by client.telemetryHapticsEnabled.collectAsStateWithLifecycle()
    val telemetry by client.telemetry.collectAsStateWithLifecycle()
    var showSettings by remember { mutableStateOf(false) }
    var showQuickPresets by remember { mutableStateOf(false) }
    var showButtonEditor by remember { mutableStateOf(false) }
    var layoutEditMode by remember { mutableStateOf(false) }
    var selectedLayoutSlotId by remember { mutableStateOf<String?>(null) }
    var navMode by remember { mutableStateOf(false) }
    val latestNavMode by rememberUpdatedState(navMode)
    val latestLayoutEditMode by rememberUpdatedState(layoutEditMode)
    var toastMessage by remember { mutableStateOf<String?>(null) }

    val throttleRef = remember { mutableFloatStateOf(0f) }
    val brakeRef = remember { mutableFloatStateOf(0f) }
    val buttonMask = remember { AtomicInteger(0) }
    val pingMs by client.pingMs.collectAsStateWithLifecycle()
    val virtualPadConnected by client.virtualPadConnected.collectAsStateWithLifecycle()
    val haptic = LocalHapticFeedback.current
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    var backGuardVisible by remember { mutableStateOf(false) }
    var backPressTs by remember { mutableLongStateOf(0L) }
    var lastTelHapticTs by remember { mutableLongStateOf(0L) }

    val applyLocalProfile = { next: RaceProfile ->
        profile = next
        sensor.updateConfig(next.steering)
        client.saveRaceProfile(next, syncToPc = true)
    }

    BackHandler {
        if (layoutEditMode) {
            layoutEditMode = false
            selectedLayoutSlotId = null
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
            delay(1600)
            toastMessage = null
        }
    }

    DisposableEffect(Unit) {
        sensor.updateConfig(profile.steering)
        sensor.start()
        onDispose {
            sensor.stop()
            client.sendBinaryControl(Protocol.packRace(0f, 0f, 0f, 0))
        }
    }

    // Opt-in physical volume keys -> paddle shifters
    DisposableEffect(volumeShifterEnabled, profile.layout) {
        val mainAct = activity as? MainActivity
        if (volumeShifterEnabled && mainAct != null) {
            mainAct.volumeKeyHandler = { isUp ->
                val bit = when {
                    profile.layout == RaceLayout.FORZA && isUp -> XInputButtons.B
                    profile.layout == RaceLayout.FORZA -> XInputButtons.X
                    isUp -> XInputButtons.RB
                    else -> XInputButtons.LB
                }
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                scope.launch {
                    buttonMask.getAndUpdate { it or bit }
                    delay(110)
                    buttonMask.getAndUpdate { it and bit.inv() }
                }
                true
            }
        }
        onDispose {
            if (mainAct != null) mainAct.volumeKeyHandler = null
        }
    }

    // Opt-in telemetry redline & ABS haptic cue
    LaunchedEffect(telemetry, telemetryHudEnabled, telemetryHapticsEnabled) {
        val t = telemetry
        if (telemetryHudEnabled && telemetryHapticsEnabled && t != null && t.isRaceOn) {
            val now = System.currentTimeMillis()
            if (now - lastTelHapticTs >= 240L && (t.rpmRatio >= 0.93f || (t.tireSlip > 1.35f && brakeRef.floatValue > 0.25f))) {
                lastTelHapticTs = now
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            }
        }
    }

    // Sync initial profile to PC and listen for live updates from the PC Dashboard
    LaunchedEffect(Unit) {
        client.sendRaceSettings(profile)
        client.remoteRaceProfile.collect { remote ->
            profile = remote
            sensor.updateConfig(remote.steering)
        }
    }

    // 100 Hz zero-GC binary packet loop + center-detent & full-lock haptic
    LaunchedEffect(Unit) {
        val buf = ByteArray(9)
        var prevSteer = 0f
        var fullLockArmed = true
        while (isActive) {
            val paused = latestNavMode || latestLayoutEditMode
            val s = if (paused) 0f else sensor.steerValue.value
            if (!paused) {
                if (abs(prevSteer) > 0.08f && abs(s) < 0.01f) {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                }
                if (abs(s) >= 0.96f && fullLockArmed) {
                    fullLockArmed = false
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                } else if (abs(s) < 0.85f) {
                    fullLockArmed = true
                }
            }
            prevSteer = s
            Protocol.packRace(
                steer = s,
                throttle = if (latestLayoutEditMode) 0f else throttleRef.floatValue,
                brake = if (latestLayoutEditMode) 0f else brakeRef.floatValue,
                buttons = if (latestLayoutEditMode) 0 else buttonMask.get(),
                out = buf
            )
            client.sendBinaryControl(buf, 9)
            delay(10)
        }
    }

    val resolvedSlots = remember(profile.buttonSlots, profile.layout) {
        profile.resolvedButtonSlots()
    }
    val leftSlots = remember(resolvedSlots) {
        resolvedSlots.filter {
            it.visible && RaceButtonDefaults.effectiveZone(it) == "left" && (it.posX == null || it.posY == null)
        }
    }
    val rightSlots = remember(resolvedSlots) {
        resolvedSlots.filter {
            it.visible && RaceButtonDefaults.effectiveZone(it) == "right" && (it.posX == null || it.posY == null)
        }
    }
    val bottomSlots = remember(resolvedSlots) {
        resolvedSlots.filter {
            it.visible && RaceButtonDefaults.effectiveZone(it) == "bottom" && (it.posX == null || it.posY == null)
        }
    }
    val floatingSlots = remember(resolvedSlots) {
        resolvedSlots.filter { it.visible && it.posX != null && it.posY != null }
    }
    val currentResolvedSlots by rememberUpdatedState(resolvedSlots)
    val currentProfile by rememberUpdatedState(profile)
    fun commitSlotUpdate(updated: RaceButtonSlot) {
        val next = currentResolvedSlots.map { if (it.slotId == updated.slotId) updated else it }
        applyLocalProfile(currentProfile.copy(buttonSlots = next))
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .veloScreenBackground(VeloColors.Cyan)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            AnalogPedalStrip(
                label = "BRAKE",
                subLabel = "LT",
                accent = VeloColors.Crimson,
                valueState = brakeRef,
                pedalMode = profile.pedalMode,
                pedalSteps = profile.pedalSteps,
                modifier = Modifier
                    .width(118.dp)
                    .fillMaxHeight(0.92f)
            )

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                // Top HUD
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        IconButton(onClick = onBack, modifier = Modifier.size(44.dp)) {
                            Icon(
                                Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = "Back",
                                tint = VeloColors.TextPrimary
                            )
                        }
                        VeloVirtualPadToggle(
                            connected = virtualPadConnected,
                            onToggle = { next ->
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                client.setVirtualPadConnected(next)
                                toastMessage = if (next) "Connecting virtual pad" else "Virtual pad disconnected"
                            }
                        )
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = VeloColors.Surface,
                            border = BorderStroke(1.dp, VeloColors.Border)
                        ) {
                            Text(
                                text = "$pingMs ms",
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                style = MaterialTheme.typography.bodySmall,
                                color = VeloColors.Emerald
                            )
                        }
                        Surface(
                            onClick = { showQuickPresets = true },
                            shape = RoundedCornerShape(999.dp),
                            color = VeloColors.Surface,
                            border = BorderStroke(1.dp, VeloColors.BorderStrong)
                        ) {
                            Text(
                                text = RacePresets.labelFor(profile.presetId, customPresets),
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                style = MaterialTheme.typography.bodySmall,
                                color = VeloColors.TextPrimary,
                                maxLines = 1
                            )
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        QuickSensitivityStepper(
                            sensitivity = profile.steering.sensitivity,
                            onStep = { delta ->
                                val stepped = ((profile.steering.sensitivity + delta) * 100f).roundToInt() / 100f
                                val clamped = stepped.coerceIn(0.50f, 2.00f)
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                applyLocalProfile(
                                    profile.copy(
                                        presetId = "custom",
                                        steering = profile.steering.copy(sensitivity = clamped)
                                    )
                                )
                                toastMessage = String.format(Locale.US, "Sensitivity: %.2fx", clamped)
                            },
                            onOpenSettings = { showSettings = true }
                        )

                        Surface(
                            onClick = {
                                sensor.calibrateCenter()
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                toastMessage = "Steering centered"
                            },
                            shape = RoundedCornerShape(999.dp),
                            color = VeloColors.CyanMuted,
                            border = BorderStroke(1.dp, VeloColors.Cyan.copy(alpha = 0.5f)),
                            modifier = Modifier.height(44.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.CenterFocusStrong,
                                    contentDescription = null,
                                    tint = VeloColors.Cyan,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    "Center",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = VeloColors.Cyan
                                )
                            }
                        }

                        IconButton(onClick = { showButtonEditor = true }, modifier = Modifier.size(44.dp)) {
                            Icon(
                                Icons.Rounded.Edit,
                                contentDescription = "Customize Buttons",
                                tint = VeloColors.TextPrimary
                            )
                        }

                        IconButton(onClick = { showSettings = true }, modifier = Modifier.size(44.dp)) {
                            Icon(
                                Icons.Rounded.Tune,
                                contentDescription = "Steering Settings",
                                tint = VeloColors.TextPrimary
                            )
                        }
                    }
                }

                // Middle + Bottom wrapped in one BoxWithConstraints so freely positioned buttons
                // can live anywhere between Brake and Throttle below the Top HUD.
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                ) {
                    val density = LocalDensity.current
                    val areaW = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
                    val areaH = with(density) { maxHeight.toPx() }.coerceAtLeast(1f)
                    var areaOrigin by remember { mutableStateOf(Offset.Zero) }
                    val slotRoots = remember { androidx.compose.runtime.mutableStateMapOf<String, Offset>() }

                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .onGloballyPositioned { areaOrigin = it.positionInRoot() },
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        // Middle: Left Action Cluster + Steering Gauge + Right Action Cluster
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                horizontalAlignment = Alignment.Start
                            ) {
                                leftSlots.forEach { slot ->
                                    val (bg, border) = raceSlotColors(slot.accent)
                                    EditableRaceSlotWrapper(
                                        slot = slot,
                                        compact = false,
                                        layoutEditMode = layoutEditMode,
                                        selected = selectedLayoutSlotId == slot.slotId,
                                        areaW = areaW,
                                        areaH = areaH,
                                        areaOrigin = areaOrigin,
                                        slotRoot = slotRoots[slot.slotId],
                                        onReportRoot = { slotRoots[slot.slotId] = it },
                                        onSelect = { selectedLayoutSlotId = slot.slotId },
                                        onCommit = ::commitSlotUpdate
                                    ) {
                                        TactilePadButton(
                                            label = slot.label,
                                            sub = RaceButtonCatalog.shortLabelFor(slot.bit),
                                            bit = slot.bit,
                                            maskRef = buttonMask,
                                            bgColor = bg,
                                            borderColor = border,
                                            widthScale = slot.widthScale,
                                            heightScale = slot.heightScale,
                                            interactive = !layoutEditMode
                                        )
                                    }
                                }
                            }

                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .padding(horizontal = 6.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                if (navMode) {
                                    RaceMenuNavPad(maskRef = buttonMask)
                                } else {
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        val liveTel = telemetry
                                        if (telemetryHudEnabled && liveTel != null && liveTel.isRaceOn) {
                                            TelemetryHudStrip(liveTel)
                                        }
                                        SteeringGauge(
                                            sensor = sensor,
                                            deadzone = profile.steering.deadzone
                                        )
                                    }
                                }
                            }

                            Column(
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                horizontalAlignment = Alignment.End
                            ) {
                                rightSlots.forEach { slot ->
                                    val (bg, border) = raceSlotColors(slot.accent)
                                    EditableRaceSlotWrapper(
                                        slot = slot,
                                        compact = false,
                                        layoutEditMode = layoutEditMode,
                                        selected = selectedLayoutSlotId == slot.slotId,
                                        areaW = areaW,
                                        areaH = areaH,
                                        areaOrigin = areaOrigin,
                                        slotRoot = slotRoots[slot.slotId],
                                        onReportRoot = { slotRoots[slot.slotId] = it },
                                        onSelect = { selectedLayoutSlotId = slot.slotId },
                                        onCommit = ::commitSlotUpdate
                                    ) {
                                        TactilePadButton(
                                            label = slot.label,
                                            sub = RaceButtonCatalog.shortLabelFor(slot.bit),
                                            bit = slot.bit,
                                            maskRef = buttonMask,
                                            bgColor = bg,
                                            borderColor = border,
                                            widthScale = slot.widthScale,
                                            heightScale = slot.heightScale,
                                            interactive = !layoutEditMode
                                        )
                                    }
                                }
                            }
                        }

                        // Bottom utility bar (Custom bottom slots + Menu Nav D-Pad toggle)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            bottomSlots.take(1).forEach { slot ->
                                val (bg, border) = raceSlotColors(slot.accent)
                                EditableRaceSlotWrapper(
                                    slot = slot,
                                    compact = true,
                                    layoutEditMode = layoutEditMode,
                                    selected = selectedLayoutSlotId == slot.slotId,
                                    areaW = areaW,
                                    areaH = areaH,
                                    areaOrigin = areaOrigin,
                                    slotRoot = slotRoots[slot.slotId],
                                    onReportRoot = { slotRoots[slot.slotId] = it },
                                    onSelect = { selectedLayoutSlotId = slot.slotId },
                                    onCommit = ::commitSlotUpdate
                                ) {
                                    TactilePadButton(
                                        label = slot.label,
                                        sub = RaceButtonCatalog.shortLabelFor(slot.bit),
                                        bit = slot.bit,
                                        maskRef = buttonMask,
                                        bgColor = bg,
                                        borderColor = border,
                                        compact = true,
                                        widthScale = slot.widthScale,
                                        heightScale = slot.heightScale,
                                        interactive = !layoutEditMode
                                    )
                                }
                            }
                            Surface(
                                onClick = {
                                    navMode = !navMode
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    toastMessage = if (navMode) {
                                        "Menu navigation ON (wheel centered)"
                                    } else {
                                        "Driving mode"
                                    }
                                },
                                shape = RoundedCornerShape(14.dp),
                                color = if (navMode) VeloColors.CyanMuted else VeloColors.Surface,
                                border = BorderStroke(1.dp, if (navMode) VeloColors.Cyan else VeloColors.BorderStrong),
                                modifier = Modifier.height(44.dp)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Icon(
                                        Icons.Rounded.Gamepad,
                                        contentDescription = if (navMode) "Exit Menu Navigation" else "Menu Navigation",
                                        tint = if (navMode) VeloColors.Cyan else VeloColors.TextPrimary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = if (navMode) "DRIVE" else "NAV",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = if (navMode) VeloColors.Cyan else VeloColors.TextPrimary,
                                        fontSize = 12.sp
                                    )
                                }
                            }
                            bottomSlots.drop(1).forEach { slot ->
                                val (bg, border) = raceSlotColors(slot.accent)
                                EditableRaceSlotWrapper(
                                    slot = slot,
                                    compact = true,
                                    layoutEditMode = layoutEditMode,
                                    selected = selectedLayoutSlotId == slot.slotId,
                                    areaW = areaW,
                                    areaH = areaH,
                                    areaOrigin = areaOrigin,
                                    slotRoot = slotRoots[slot.slotId],
                                    onReportRoot = { slotRoots[slot.slotId] = it },
                                    onSelect = { selectedLayoutSlotId = slot.slotId },
                                    onCommit = ::commitSlotUpdate
                                ) {
                                    TactilePadButton(
                                        label = slot.label,
                                        sub = RaceButtonCatalog.shortLabelFor(slot.bit),
                                        bit = slot.bit,
                                        maskRef = buttonMask,
                                        bgColor = bg,
                                        borderColor = border,
                                        compact = true,
                                        widthScale = slot.widthScale,
                                        heightScale = slot.heightScale,
                                        interactive = !layoutEditMode
                                    )
                                }
                            }
                        }
                    }

                    // Freely positioned buttons rendered on top of the center play area
                    floatingSlots.forEach { slot ->
                        val isCompact = RaceButtonDefaults.effectiveZone(slot) == "bottom"
                        val (bg, border) = raceSlotColors(slot.accent)
                        val btnWPx = with(density) { ((if (isCompact) 96f else 112f) * slot.widthScale).coerceAtLeast(60f).dp.toPx() }
                        val btnHPx = with(density) { ((if (isCompact) 44f else 48f) * slot.heightScale).coerceAtLeast(34f).dp.toPx() }
                        val maxX = (areaW - btnWPx).coerceAtLeast(0f)
                        val maxY = (areaH - btnHPx).coerceAtLeast(0f)
                        val xPx = ((slot.posX ?: 0f) * areaW).coerceIn(0f, maxX)
                        val yPx = ((slot.posY ?: 0f) * areaH).coerceIn(0f, maxY)
                        Box(
                            modifier = Modifier.offset { IntOffset(xPx.roundToInt(), yPx.roundToInt()) }
                        ) {
                            EditableRaceSlotWrapper(
                                slot = slot,
                                compact = isCompact,
                                layoutEditMode = layoutEditMode,
                                selected = selectedLayoutSlotId == slot.slotId,
                                areaW = areaW,
                                areaH = areaH,
                                areaOrigin = areaOrigin,
                                slotRoot = Offset(areaOrigin.x + xPx, areaOrigin.y + yPx),
                                onReportRoot = {},
                                onSelect = { selectedLayoutSlotId = slot.slotId },
                                onCommit = ::commitSlotUpdate
                            ) {
                                TactilePadButton(
                                    label = slot.label,
                                    sub = RaceButtonCatalog.shortLabelFor(slot.bit),
                                    bit = slot.bit,
                                    maskRef = buttonMask,
                                    bgColor = bg,
                                    borderColor = border,
                                    compact = isCompact,
                                    widthScale = slot.widthScale,
                                    heightScale = slot.heightScale,
                                    interactive = !layoutEditMode
                                )
                            }
                        }
                    }

                    if (layoutEditMode) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = VeloColors.Canvas.copy(alpha = 0.94f),
                            border = BorderStroke(1.dp, VeloColors.Cyan),
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .padding(top = 6.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(start = 12.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(Icons.Rounded.OpenWith, contentDescription = null, tint = VeloColors.Cyan, modifier = Modifier.size(16.dp))
                                Text(
                                    text = "Drag buttons to move · corner handle to resize",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = VeloColors.TextPrimary
                                )
                                TextButton(
                                    onClick = {
                                        val docked = resolvedSlots.map { it.copy(posX = null, posY = null, widthScale = 1f, heightScale = 1f) }
                                        applyLocalProfile(profile.copy(buttonSlots = docked))
                                        toastMessage = "Buttons reset to dock"
                                    }
                                ) {
                                    Text("Reset Pos", color = VeloColors.Amber)
                                }
                                TextButton(
                                    onClick = {
                                        layoutEditMode = false
                                        selectedLayoutSlotId = null
                                    }
                                ) {
                                    Text("Done", color = VeloColors.Cyan, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }

            AnalogPedalStrip(
                label = "THROTTLE",
                subLabel = "RT",
                accent = VeloColors.Emerald,
                valueState = throttleRef,
                pedalMode = profile.pedalMode,
                pedalSteps = profile.pedalSteps,
                modifier = Modifier
                    .width(118.dp)
                    .fillMaxHeight(0.92f)
            )
        }

        VeloActionToast(
            message = toastMessage,
            accent = VeloColors.Cyan,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 58.dp)
        )

        if (backGuardVisible) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = VeloColors.Canvas.copy(alpha = 0.92f),
                border = BorderStroke(1.dp, VeloColors.Amber),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 14.dp)
            ) {
                Text(
                    text = "Press back again to leave the race",
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = VeloColors.Amber
                )
            }
        }
    }

    if (showQuickPresets) {
        AlertDialog(
            onDismissRequest = { showQuickPresets = false },
            containerColor = VeloColors.SurfaceTop,
            title = { Text("Quick Profile Select", fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    (RacePresets.all + customPresets).forEach { preset ->
                        val active = profile.presetId == preset.id
                        Surface(
                            onClick = {
                                val next = if (preset.isCustom) {
                                    preset.profile
                                } else {
                                    preset.profile.copy(
                                        steering = preset.profile.steering.copy(invert = profile.steering.invert)
                                    )
                                }
                                applyLocalProfile(next)
                                showQuickPresets = false
                                toastMessage = "Profile: ${preset.label}"
                            },
                            shape = RoundedCornerShape(12.dp),
                            color = if (active) VeloColors.CyanMuted else VeloColors.Elevated,
                            border = BorderStroke(1.dp, if (active) VeloColors.Cyan else VeloColors.BorderStrong),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column {
                                    Text(
                                        text = if (preset.isCustom) "★ ${preset.label}" else preset.label,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = if (active) VeloColors.Cyan else VeloColors.TextPrimary
                                    )
                                    Text(
                                        text = preset.subtitle,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = VeloColors.TextSecondary
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showQuickPresets = false
                        showSettings = true
                    }
                ) {
                    Text("Detailed Settings", color = VeloColors.Cyan, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showQuickPresets = false }) {
                    Text("Close", color = VeloColors.TextSecondary)
                }
            }
        )
    }

    if (showSettings) {
        RaceSettingsSheet(
            profile = profile,
            customPresets = customPresets,
            sensor = sensor,
            volumeShifterEnabled = volumeShifterEnabled,
            telemetryHudEnabled = telemetryHudEnabled,
            telemetryHapticsEnabled = telemetryHapticsEnabled,
            onVolumeShifterChange = { client.setVolumeShifterEnabled(it) },
            onTelemetryHudChange = { client.setTelemetryHudEnabled(it) },
            onTelemetryHapticsChange = { client.setTelemetryHapticsEnabled(it) },
            onExportPresetJson = {
                val label = RacePresets.labelFor(profile.presetId, customPresets)
                val json = client.exportPresetJson(label, profile)
                clipboard.setText(AnnotatedString(json))
                toastMessage = "Profile JSON copied to clipboard"
            },
            onImportPresetJson = { raw ->
                val imported = client.importPresetJson(raw)
                if (imported != null) {
                    applyLocalProfile(imported.profile)
                    toastMessage = "Imported: ${imported.label}"
                } else {
                    toastMessage = "Invalid profile JSON"
                }
            },
            onProfileChange = applyLocalProfile,
            onSaveCustomPreset = { name, overwriteId ->
                val saved = client.saveCustomRacePreset(name, profile, overwriteId)
                applyLocalProfile(saved.profile)
                toastMessage = if (overwriteId != null) {
                    "Updated: ${saved.label}"
                } else {
                    "Saved: ${saved.label}"
                }
            },
            onRenameCustomPreset = { id, newName ->
                if (client.renameCustomRacePreset(id, newName)) {
                    toastMessage = "Name updated: ${newName.trim()}"
                }
            },
            onDeleteCustomPreset = { id ->
                if (client.deleteCustomRacePreset(id)) {
                    applyLocalProfile(profile.copy(presetId = "custom"))
                    toastMessage = "Profile deleted"
                }
            },
            onOpenButtonEditor = {
                showSettings = false
                showButtonEditor = true
            },
            onDismiss = { showSettings = false }
        )
    }

    if (showButtonEditor) {
        RaceButtonEditorDialog(
            layout = profile.layout,
            slots = resolvedSlots,
            onSaveSlots = { nextSlots ->
                applyLocalProfile(profile.copy(buttonSlots = nextSlots))
                toastMessage = "Wheel buttons updated"
            },
            onEnterDragMode = { nextSlots ->
                applyLocalProfile(profile.copy(buttonSlots = nextSlots))
                showButtonEditor = false
                layoutEditMode = true
                toastMessage = "Drag buttons to move or resize"
            },
            onResetLayout = { targetLayout ->
                applyLocalProfile(profile.copy(layout = targetLayout, buttonSlots = emptyList()))
                toastMessage = "Reset to ${targetLayout.shortLabel}"
            },
            onDismiss = { showButtonEditor = false }
        )
    }
}

@Composable
private fun TelemetryHudStrip(tel: ForzaTelemetry) {
    val activeLeds = (tel.rpmRatio * 8f).roundToInt().coerceIn(0, 8)
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = VeloColors.Surface.copy(alpha = 0.92f),
        border = BorderStroke(1.dp, VeloColors.BorderStrong)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "G:${tel.gear}",
                style = MaterialTheme.typography.labelLarge,
                color = VeloColors.Amber,
                fontWeight = FontWeight.Bold
            )
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                for (i in 0 until 8) {
                    val lit = i < activeLeds
                    val ledColor = when {
                        !lit -> VeloColors.Elevated
                        i >= 6 -> VeloColors.Crimson
                        i >= 4 -> VeloColors.Amber
                        else -> VeloColors.Emerald
                    }
                    Box(
                        modifier = Modifier
                            .width(9.dp)
                            .height(6.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(ledColor)
                    )
                }
            }
            Text(
                text = "${tel.speedKmh.roundToInt()} km/h",
                style = MaterialTheme.typography.labelLarge,
                color = VeloColors.Cyan,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
private fun QuickSensitivityStepper(
    sensitivity: Float,
    onStep: (Float) -> Unit,
    onOpenSettings: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = VeloColors.Surface,
        border = BorderStroke(1.dp, VeloColors.BorderStrong),
        modifier = Modifier.height(44.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 4.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .clickable { onStep(-0.10f) }
            ) {
                Icon(
                    Icons.Rounded.Remove,
                    contentDescription = "Decrease sensitivity",
                    tint = VeloColors.TextPrimary,
                    modifier = Modifier.size(16.dp)
                )
            }
            Text(
                text = String.format(Locale.US, "%.2fx", sensitivity),
                style = MaterialTheme.typography.labelLarge,
                color = VeloColors.Cyan,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onOpenSettings)
                    .padding(horizontal = 6.dp, vertical = 6.dp)
            )
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .clickable { onStep(0.10f) }
            ) {
                Icon(
                    Icons.Rounded.Add,
                    contentDescription = "Increase sensitivity",
                    tint = VeloColors.TextPrimary,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

@Composable
private fun SteeringGauge(
    sensor: SteeringSensor,
    deadzone: Float
) {
    val steer by sensor.steerValue.collectAsStateWithLifecycle()
    val angleDeg by sensor.wheelAngleDeg.collectAsStateWithLifecycle()
    val clampedSteer = steer.coerceIn(-1f, 1f)
    val absSteer = abs(clampedSteer)
    val arcColor = when {
        absSteer >= 0.92f -> VeloColors.Amber
        else -> VeloColors.Cyan
    }

    Box(contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.size(168.dp)) {
            val strokeWidth = 13.dp.toPx()
            val inset = strokeWidth / 2f + 6.dp.toPx()
            val arcSize = Size(size.width - inset * 2, size.height - inset * 2)
            val topLeft = Offset(inset, inset)

            // Outer track
            drawArc(
                color = Color(0x16FFFFFF),
                startAngle = 135f,
                sweepAngle = 270f,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
            )

            // Subtle deadzone band at top center
            val dzSweep = (deadzone * 120f).coerceIn(2f, 28f)
            drawArc(
                color = Color(0x28F59E0B),
                startAngle = 270f - dzSweep,
                sweepAngle = dzSweep * 2f,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = strokeWidth, cap = StrokeCap.Butt)
            )

            // Active steer sweep
            drawArc(
                color = arcColor,
                startAngle = 270f,
                sweepAngle = clampedSteer * 120f,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
            )

            val rad = Math.toRadians((clampedSteer * 90f - 90f).toDouble())
            val radius = arcSize.width / 2f - 16.dp.toPx()
            val cx = size.width / 2f
            val cy = size.height / 2f
            drawLine(
                color = VeloColors.Amber,
                start = Offset(cx, cy),
                end = Offset(
                    cx + (radius * cos(rad)).toFloat(),
                    cy + (radius * sin(rad)).toFloat()
                ),
                strokeWidth = 3.5.dp.toPx(),
                cap = StrokeCap.Round
            )
            drawCircle(
                color = VeloColors.Elevated,
                radius = 10.dp.toPx(),
                center = Offset(cx, cy)
            )
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(top = 74.dp)
        ) {
            val degInt = angleDeg.roundToInt()
            Text(
                text = if (degInt > 0) "+${degInt}°" else "${degInt}°",
                fontSize = 21.sp,
                fontWeight = FontWeight.Bold,
                color = VeloColors.TextPrimary
            )
            val pct = (absSteer * 100f).roundToInt()
            val dirLabel = when {
                pct < 2 -> "CENTER"
                clampedSteer > 0f -> "RIGHT %$pct"
                else -> "LEFT %$pct"
            }
            Text(
                text = dirLabel,
                style = MaterialTheme.typography.labelMedium,
                color = if (pct < 2) VeloColors.TextSecondary else arcColor
            )
        }
    }
}

@Composable
private fun AnalogPedalStrip(
    label: String,
    subLabel: String,
    accent: Color,
    valueState: MutableFloatState,
    pedalMode: PedalMode,
    pedalSteps: List<Int> = DEFAULT_PEDAL_STEPS,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val pct = (valueState.floatValue * 100).roundToInt()
    val cleanSteps = remember(pedalSteps) { SteeringMath.sanitizePedalSteps(pedalSteps) }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(22.dp))
            .background(VeloColors.Surface)
            .pointerInput(pedalMode, cleanSteps) {
                awaitEachGesture {
                    var wasMax = false
                    var firedInitial = false
                    var lastSteppedVal = -1f
                    while (true) {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.filter { it.pressed }
                        if (pressed.isEmpty()) {
                            valueState.floatValue = 0f
                            break
                        }
                        val ptr = pressed.first()
                        ptr.consume()
                        if (!firedInitial) {
                            firedInitial = true
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                        val h = size.height.toFloat().coerceAtLeast(1f)
                        val normalized = SteeringMath.mapPedalTouch(ptr.position.y, h, pedalMode, cleanSteps)
                        if (pedalMode == PedalMode.STEPPED_3) {
                            if (lastSteppedVal >= 0f && normalized != lastSteppedVal) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            lastSteppedVal = normalized
                        } else {
                            if (normalized >= 0.99f && !wasMax) {
                                wasMax = true
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            } else if (normalized < 0.94f) {
                                wasMax = false
                            }
                        }
                        valueState.floatValue = normalized
                    }
                }
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val v = valueState.floatValue
            val fillHeight = size.height * v
            if (fillHeight > 1f) {
                when (pedalMode) {
                    PedalMode.ANALOG_UP, PedalMode.STEPPED_3 -> {
                        drawRect(
                            brush = Brush.verticalGradient(
                                colors = listOf(accent.copy(alpha = 0.78f), accent.copy(alpha = 0.28f))
                            ),
                            topLeft = Offset(0f, size.height - fillHeight),
                            size = Size(size.width, fillHeight)
                        )
                    }
                    PedalMode.ANALOG_DOWN, PedalMode.DIGITAL -> {
                        drawRect(
                            brush = Brush.verticalGradient(
                                colors = listOf(accent.copy(alpha = 0.28f), accent.copy(alpha = 0.78f))
                            ),
                            topLeft = Offset(0f, 0f),
                            size = Size(size.width, fillHeight)
                        )
                    }
                }
            }

            if (pedalMode == PedalMode.STEPPED_3) {
                val n = cleanSteps.size
                for (i in 1 until n) {
                    val y = size.height * i / n.toFloat()
                    drawLine(
                        color = Color(0x45FFFFFF),
                        start = Offset(10.dp.toPx(), y),
                        end = Offset(size.width - 10.dp.toPx(), y),
                        strokeWidth = 1.4.dp.toPx()
                    )
                }
            } else if (pedalMode == PedalMode.ANALOG_UP) {
                val fullY = size.height * 0.18f
                val halfY = size.height * 0.59f
                drawLine(
                    color = Color(0x40FFFFFF),
                    start = Offset(14.dp.toPx(), fullY),
                    end = Offset(size.width - 14.dp.toPx(), fullY),
                    strokeWidth = 1.2.dp.toPx()
                )
                drawLine(
                    color = Color(0x20FFFFFF),
                    start = Offset(22.dp.toPx(), halfY),
                    end = Offset(size.width - 22.dp.toPx(), halfY),
                    strokeWidth = 1.dp.toPx()
                )
            } else if (pedalMode == PedalMode.ANALOG_DOWN) {
                val fullY = size.height * 0.72f
                drawLine(
                    color = Color(0x40FFFFFF),
                    start = Offset(14.dp.toPx(), fullY),
                    end = Offset(size.width - 14.dp.toPx(), fullY),
                    strokeWidth = 1.2.dp.toPx()
                )
            }

            drawRoundRect(
                color = if (v > 0f) accent else VeloColors.BorderStrong,
                style = Stroke(width = 2.dp.toPx()),
                cornerRadius = CornerRadius(22.dp.toPx())
            )
        }

        if (pedalMode == PedalMode.STEPPED_3) {
            Column(modifier = Modifier.fillMaxSize()) {
                cleanSteps.reversed().forEach { bandPct ->
                    val bandActive = pct == bandPct
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp),
                        contentAlignment = Alignment.CenterEnd
                    ) {
                        Text(
                            text = "%$bandPct",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = if (bandActive) VeloColors.TextPrimary else VeloColors.TextSecondary.copy(alpha = 0.65f)
                        )
                    }
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(label, style = MaterialTheme.typography.labelLarge, color = accent)
                Text(
                    text = "%$pct",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    color = VeloColors.TextPrimary
                )
            }
            Text(
                text = when (pedalMode) {
                    PedalMode.DIGITAL -> "FULL"
                    PedalMode.STEPPED_3 -> "STEPPED"
                    PedalMode.ANALOG_UP -> "▲ $subLabel"
                    PedalMode.ANALOG_DOWN -> "▼ $subLabel"
                },
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
private fun EditableRaceSlotWrapper(
    slot: RaceButtonSlot,
    compact: Boolean,
    layoutEditMode: Boolean,
    selected: Boolean,
    areaW: Float,
    areaH: Float,
    areaOrigin: Offset,
    slotRoot: Offset?,
    onReportRoot: (Offset) -> Unit,
    onSelect: () -> Unit,
    onCommit: (RaceButtonSlot) -> Unit,
    content: @Composable () -> Unit
) {
    val density = LocalDensity.current
    val baseW = if (compact) 96f else 112f
    val baseH = if (compact) 44f else 48f
    val latestSlot by rememberUpdatedState(slot)
    val latestRoot by rememberUpdatedState(slotRoot)
    val latestOrigin by rememberUpdatedState(areaOrigin)
    val latestAreaW by rememberUpdatedState(areaW)
    val latestAreaH by rememberUpdatedState(areaH)
    var dragDx by remember { mutableFloatStateOf(0f) }
    var dragDy by remember { mutableFloatStateOf(0f) }

    Box(
        modifier = Modifier
            .onGloballyPositioned { coords ->
                onReportRoot(coords.positionInRoot())
            }
            .offset {
                if (layoutEditMode && (dragDx != 0f || dragDy != 0f)) {
                    IntOffset(dragDx.roundToInt(), dragDy.roundToInt())
                } else {
                    IntOffset.Zero
                }
            }
            .then(
                if (layoutEditMode) {
                    Modifier.pointerInput(slot.slotId) {
                        detectDragGestures(
                            onDragStart = {
                                onSelect()
                                dragDx = 0f
                                dragDy = 0f
                            },
                            onDragCancel = {
                                dragDx = 0f
                                dragDy = 0f
                            },
                            onDragEnd = {
                                val s = latestSlot
                                val origin = latestOrigin
                                val startRoot = latestRoot ?: Offset(
                                    origin.x + (s.posX ?: 0f) * latestAreaW,
                                    origin.y + (s.posY ?: 0f) * latestAreaH
                                )
                                val nx = ((startRoot.x - origin.x + dragDx) / latestAreaW).coerceIn(0f, 1f)
                                val ny = ((startRoot.y - origin.y + dragDy) / latestAreaH).coerceIn(0f, 1f)
                                dragDx = 0f
                                dragDy = 0f
                                onCommit(s.copy(posX = nx, posY = ny))
                            },
                            onDrag = { change, amount ->
                                change.consume()
                                dragDx += amount.x
                                dragDy += amount.y
                            }
                        )
                    }
                } else {
                    Modifier
                }
            )
    ) {
        content()
        if (layoutEditMode) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .clip(RoundedCornerShape(14.dp))
                    .background(
                        if (selected) VeloColors.Cyan.copy(alpha = 0.16f)
                        else Color.Transparent
                    )
            )
            // Bottom-right corner drag handle for resizing button width/height
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(22.dp)
                    .clip(RoundedCornerShape(topStart = 8.dp, bottomEnd = 12.dp))
                    .background(VeloColors.Cyan)
                    .pointerInput(slot.slotId, compact) {
                        val baseWPx = with(density) { baseW.dp.toPx() }.coerceAtLeast(1f)
                        val baseHPx = with(density) { baseH.dp.toPx() }.coerceAtLeast(1f)
                        var accW = 0f
                        var accH = 0f
                        detectDragGestures(
                            onDragStart = {
                                onSelect()
                                accW = latestSlot.widthScale
                                accH = latestSlot.heightScale
                            },
                            onDrag = { change, amount ->
                                change.consume()
                                accW = (accW + amount.x / baseWPx).coerceIn(0.60f, 1.75f)
                                accH = (accH + amount.y / baseHPx).coerceIn(0.65f, 1.85f)
                                onCommit(latestSlot.copy(widthScale = accW, heightScale = accH))
                            }
                        )
                    }
            ) {
                Canvas(modifier = Modifier.size(10.dp)) {
                    drawLine(VeloColors.Canvas, Offset(size.width * 0.15f, size.height * 0.85f), Offset(size.width * 0.85f, size.height * 0.15f), 1.8.dp.toPx())
                    drawLine(VeloColors.Canvas, Offset(size.width * 0.52f, size.height * 0.85f), Offset(size.width * 0.85f, size.height * 0.52f), 1.8.dp.toPx())
                }
            }
        }
    }
}

@Composable
private fun TactilePadButton(
    label: String,
    sub: String,
    bit: Int,
    maskRef: AtomicInteger,
    bgColor: Color,
    borderColor: Color = VeloColors.BorderStrong,
    compact: Boolean = false,
    widthScale: Float = 1.0f,
    heightScale: Float = 1.0f,
    interactive: Boolean = true
) {
    val haptic = LocalHapticFeedback.current
    var pressed by remember { mutableStateOf(false) }
    val widthDp = ((if (compact) 96f else 112f) * widthScale).coerceAtLeast(60f).dp
    val heightDp = ((if (compact) 44f else 48f) * heightScale).coerceAtLeast(34f).dp

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (pressed) VeloColors.CyanMuted else bgColor,
        border = BorderStroke(1.dp, if (pressed || !interactive) VeloColors.Cyan else borderColor),
        modifier = Modifier
            .width(widthDp)
            .height(heightDp)
            .then(
                if (interactive) {
                    Modifier.pointerInput(bit) {
                        awaitEachGesture {
                            var firedHaptic = false
                            try {
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val anyPressed = event.changes.any { it.pressed }
                                    event.changes.forEach { it.consume() }
                                    pressed = anyPressed
                                    if (anyPressed) {
                                        if (!firedHaptic) {
                                            firedHaptic = true
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        }
                                        maskRef.updateAndGet { it or bit }
                                    } else {
                                        maskRef.updateAndGet { it and bit.inv() }
                                        break
                                    }
                                }
                            } finally {
                                pressed = false
                                maskRef.updateAndGet { it and bit.inv() }
                            }
                        }
                    }
                } else {
                    Modifier
                }
            )
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1, fontSize = 12.sp)
            Text(sub, style = MaterialTheme.typography.bodySmall, fontSize = 10.sp)
        }
    }
}

@Composable
private fun RaceMenuNavPad(maskRef: AtomicInteger) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = "MENU NAVIGATION · WHEEL CENTERED",
            style = MaterialTheme.typography.labelSmall,
            color = VeloColors.Cyan
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // 4-way D-Pad
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                NavPadKey("▲", XInputButtons.DPAD_UP, maskRef, VeloColors.Elevated, VeloColors.BorderStrong, 48)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    NavPadKey("◀", XInputButtons.DPAD_LEFT, maskRef, VeloColors.Elevated, VeloColors.BorderStrong, 48)
                    NavPadKey("▼", XInputButtons.DPAD_DOWN, maskRef, VeloColors.Elevated, VeloColors.BorderStrong, 48)
                    NavPadKey("▶", XInputButtons.DPAD_RIGHT, maskRef, VeloColors.Elevated, VeloColors.BorderStrong, 48)
                }
            }
            // Quick menu buttons (OK / Back / Tabs)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    NavPadKey("A OK", XInputButtons.A, maskRef, VeloColors.EmeraldMuted, VeloColors.Emerald, 62)
                    NavPadKey("B BACK", XInputButtons.B, maskRef, VeloColors.CrimsonMuted, VeloColors.Crimson, 62)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    NavPadKey("LB", XInputButtons.LB, maskRef, VeloColors.Elevated, VeloColors.BorderStrong, 62)
                    NavPadKey("RB", XInputButtons.RB, maskRef, VeloColors.Elevated, VeloColors.BorderStrong, 62)
                }
            }
        }
    }
}

@Composable
private fun NavPadKey(
    label: String,
    bit: Int,
    maskRef: AtomicInteger,
    bgColor: Color,
    borderColor: Color,
    widthDp: Int
) {
    val haptic = LocalHapticFeedback.current
    var pressed by remember { mutableStateOf(false) }
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (pressed) VeloColors.CyanMuted else bgColor,
        border = BorderStroke(1.dp, if (pressed) VeloColors.Cyan else borderColor),
        modifier = Modifier
            .width(widthDp.dp)
            .height(44.dp)
            .pointerInput(bit) {
                awaitEachGesture {
                    var fired = false
                    try {
                        while (true) {
                            val ev = awaitPointerEvent()
                            val down = ev.changes.any { it.pressed }
                            ev.changes.forEach { it.consume() }
                            pressed = down
                            if (down) {
                                if (!fired) {
                                    fired = true
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                }
                                maskRef.updateAndGet { it or bit }
                            } else {
                                maskRef.updateAndGet { it and bit.inv() }
                                break
                            }
                        }
                    } finally {
                        pressed = false
                        maskRef.updateAndGet { it and bit.inv() }
                    }
                }
            }
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontSize = 12.sp,
                color = if (pressed) VeloColors.Cyan else VeloColors.TextPrimary
            )
        }
    }
}

@Composable
private fun RaceButtonEditorDialog(
    layout: RaceLayout,
    slots: List<RaceButtonSlot>,
    onSaveSlots: (List<RaceButtonSlot>) -> Unit,
    onEnterDragMode: (List<RaceButtonSlot>) -> Unit,
    onResetLayout: (RaceLayout) -> Unit,
    onDismiss: () -> Unit
) {
    var editingSlots by remember(slots) { mutableStateOf(slots) }
    var selectedSlotId by remember { mutableStateOf<String?>(slots.firstOrNull()?.slotId) }
    val selectedSlot = editingSlots.firstOrNull { it.slotId == selectedSlotId }

    fun updateSlot(updated: RaceButtonSlot) {
        editingSlots = editingSlots.map { if (it.slotId == updated.slotId) updated else it }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = VeloColors.SurfaceTop,
        title = { Text("Customize Wheel Buttons", fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 380.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Select a slot to customize binding, zone, size, color, or drag it freely on screen.",
                    style = MaterialTheme.typography.bodySmall,
                    color = VeloColors.TextSecondary
                )
                Surface(
                    onClick = { onEnterDragMode(editingSlots) },
                    shape = RoundedCornerShape(10.dp),
                    color = VeloColors.CyanMuted,
                    border = BorderStroke(1.dp, VeloColors.Cyan),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Rounded.OpenWith, contentDescription = null, tint = VeloColors.Cyan, modifier = Modifier.size(16.dp))
                        Text(
                            text = "Move & Resize On Screen",
                            style = MaterialTheme.typography.labelLarge,
                            color = VeloColors.Cyan
                        )
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    editingSlots.chunked(2).forEach { pair ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            pair.forEach { slot ->
                                val isSelected = slot.slotId == selectedSlotId
                                val (_, borderCol) = raceSlotColors(slot.accent)
                                Surface(
                                    onClick = { selectedSlotId = slot.slotId },
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (isSelected) VeloColors.CyanMuted else VeloColors.Elevated,
                                    border = BorderStroke(
                                        1.dp,
                                        if (isSelected) VeloColors.Cyan else borderCol
                                    ),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = if (slot.visible) slot.label else "${slot.label} (Hidden)",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = if (slot.visible) VeloColors.TextPrimary else VeloColors.TextSecondary,
                                            maxLines = 1
                                        )
                                        Text(
                                            text = RaceButtonCatalog.shortLabelFor(slot.bit),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = VeloColors.Cyan
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                if (selectedSlot != null) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = VeloColors.Canvas,
                        border = BorderStroke(1.dp, VeloColors.BorderStrong)
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Show Button", style = MaterialTheme.typography.bodyMedium)
                                Switch(
                                    checked = selectedSlot.visible,
                                    onCheckedChange = { updateSlot(selectedSlot.copy(visible = it)) }
                                )
                            }
                            OutlinedTextField(
                                value = selectedSlot.label,
                                onValueChange = { updateSlot(selectedSlot.copy(label = it.take(14))) },
                                label = { Text("Label") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Text("Xbox Button", style = MaterialTheme.typography.labelLarge, color = VeloColors.TextSecondary)
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                RaceButtonCatalog.options.chunked(5).forEach { rowOpts ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        rowOpts.forEach { opt ->
                                            val active = selectedSlot.bit == opt.bit
                                            Surface(
                                                onClick = { updateSlot(selectedSlot.copy(bit = opt.bit)) },
                                                shape = RoundedCornerShape(8.dp),
                                                color = if (active) VeloColors.CyanMuted else VeloColors.Elevated,
                                                border = BorderStroke(1.dp, if (active) VeloColors.Cyan else VeloColors.Border),
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .height(36.dp)
                                            ) {
                                                Box(contentAlignment = Alignment.Center) {
                                                    Text(
                                                        text = opt.shortLabel,
                                                        style = MaterialTheme.typography.labelMedium,
                                                        color = if (active) VeloColors.Cyan else VeloColors.TextPrimary
                                                    )
                                                }
                                            }
                                        }
                                        repeat(5 - rowOpts.size) {
                                            Spacer(Modifier.weight(1f))
                                        }
                                    }
                                }
                            }
                            Text("Color", style = MaterialTheme.typography.labelLarge, color = VeloColors.TextSecondary)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                RaceButtonCatalog.accentKeys.forEach { key ->
                                    val active = selectedSlot.accent == key
                                    val (bg, border) = raceSlotColors(key)
                                    Surface(
                                        onClick = { updateSlot(selectedSlot.copy(accent = key)) },
                                        shape = RoundedCornerShape(8.dp),
                                        color = bg,
                                        border = BorderStroke(if (active) 2.dp else 1.dp, if (active) VeloColors.Cyan else border),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(32.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Text(
                                                text = key.take(3).uppercase(),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = VeloColors.TextPrimary
                                            )
                                        }
                                    }
                                }
                            }
                            Text("Dock Zone", style = MaterialTheme.typography.labelLarge, color = VeloColors.TextSecondary)
                            val effZone = RaceButtonDefaults.effectiveZone(selectedSlot)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                listOf("left" to "Left", "bottom" to "Bottom", "right" to "Right").forEach { (zoneKey, zoneLabel) ->
                                    val active = selectedSlot.posX == null && effZone == zoneKey
                                    Surface(
                                        onClick = {
                                            updateSlot(selectedSlot.copy(zone = zoneKey, posX = null, posY = null))
                                        },
                                        shape = RoundedCornerShape(8.dp),
                                        color = if (active) VeloColors.CyanMuted else VeloColors.Elevated,
                                        border = BorderStroke(1.dp, if (active) VeloColors.Cyan else VeloColors.BorderStrong),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(34.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Text(
                                                text = zoneLabel,
                                                style = MaterialTheme.typography.labelMedium,
                                                color = if (active) VeloColors.Cyan else VeloColors.TextPrimary
                                            )
                                        }
                                    }
                                }
                            }
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Width", style = MaterialTheme.typography.labelLarge, color = VeloColors.TextSecondary)
                                Text("${(selectedSlot.widthScale * 100f).roundToInt()}%", style = MaterialTheme.typography.labelLarge, color = VeloColors.Cyan)
                            }
                            Slider(
                                value = selectedSlot.widthScale.coerceIn(0.60f, 1.75f),
                                onValueChange = { updateSlot(selectedSlot.copy(widthScale = it)) },
                                valueRange = 0.60f..1.75f,
                                colors = SliderDefaults.colors(thumbColor = VeloColors.Cyan, activeTrackColor = VeloColors.Cyan)
                            )
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Height", style = MaterialTheme.typography.labelLarge, color = VeloColors.TextSecondary)
                                Text("${(selectedSlot.heightScale * 100f).roundToInt()}%", style = MaterialTheme.typography.labelLarge, color = VeloColors.Cyan)
                            }
                            Slider(
                                value = selectedSlot.heightScale.coerceIn(0.65f, 1.85f),
                                onValueChange = { updateSlot(selectedSlot.copy(heightScale = it)) },
                                valueRange = 0.65f..1.85f,
                                colors = SliderDefaults.colors(thumbColor = VeloColors.Cyan, activeTrackColor = VeloColors.Cyan)
                            )
                            if (selectedSlot.posX != null && selectedSlot.posY != null) {
                                TextButton(
                                    onClick = { updateSlot(selectedSlot.copy(posX = null, posY = null)) }
                                ) {
                                    Text("Auto-Dock Position", color = VeloColors.Amber)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onSaveSlots(editingSlots)
                    onDismiss()
                }
            ) {
                Text("Save", color = VeloColors.Cyan, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            Row {
                TextButton(
                    onClick = {
                        onResetLayout(layout)
                        onDismiss()
                    }
                ) {
                    Text("Reset", color = VeloColors.Amber)
                }
                TextButton(onClick = onDismiss) {
                    Text("Cancel", color = VeloColors.TextSecondary)
                }
            }
        }
    )
}
