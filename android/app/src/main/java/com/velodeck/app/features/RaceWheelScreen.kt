package com.velodeck.app.features

import android.app.Activity
import android.view.Surface as AndroidSurface
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CenterFocusStrong
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.velodeck.app.MainActivity
import com.velodeck.app.core.ConnectionClient
import com.velodeck.app.core.DEFAULT_PEDAL_STEPS
import com.velodeck.app.core.ForzaTelemetry
import com.velodeck.app.core.PedalMode
import com.velodeck.app.core.Protocol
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

private data class RaceButtonSpec(
    val label: String,
    val sub: String,
    val bit: Int,
    val bgColor: Color,
    val borderColor: Color = VeloColors.BorderStrong
)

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
        sensor.config = next.steering
        client.saveRaceProfile(next, syncToPc = true)
    }

    BackHandler {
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
        sensor.config = profile.steering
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
            sensor.config = remote.steering
        }
    }

    // 100 Hz zero-GC binary packet loop + center-detent & full-lock haptic
    LaunchedEffect(Unit) {
        val buf = ByteArray(9)
        var prevSteer = 0f
        var fullLockArmed = true
        while (isActive) {
            val s = sensor.steerValue.value
            if (abs(prevSteer) > 0.08f && abs(s) < 0.01f) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            }
            if (abs(s) >= 0.96f && fullLockArmed) {
                fullLockArmed = false
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            } else if (abs(s) < 0.85f) {
                fullLockArmed = true
            }
            prevSteer = s
            Protocol.packRace(
                steer = s,
                throttle = throttleRef.floatValue,
                brake = brakeRef.floatValue,
                buttons = buttonMask.get(),
                out = buf
            )
            client.sendBinaryControl(buf, 9)
            delay(10)
        }
    }

    val leftButtons = remember(profile.layout) {
        if (profile.layout == RaceLayout.FORZA) {
            listOf(
                RaceButtonSpec("GEAR -", "X", XInputButtons.X, VeloColors.Elevated),
                RaceButtonSpec("HANDBRAKE", "A", XInputButtons.A, VeloColors.CrimsonMuted, VeloColors.Crimson),
                RaceButtonSpec("REWIND", "Y", XInputButtons.Y, VeloColors.AmberMuted, VeloColors.Amber)
            )
        } else {
            listOf(
                RaceButtonSpec("GEAR -", "LB", XInputButtons.LB, VeloColors.Elevated),
                RaceButtonSpec("HANDBRAKE", "A", XInputButtons.A, VeloColors.CrimsonMuted, VeloColors.Crimson),
                RaceButtonSpec("REWIND", "Y", XInputButtons.Y, VeloColors.AmberMuted, VeloColors.Amber)
            )
        }
    }

    val rightButtons = remember(profile.layout) {
        if (profile.layout == RaceLayout.FORZA) {
            listOf(
                RaceButtonSpec("GEAR +", "B", XInputButtons.B, VeloColors.CyanMuted, VeloColors.Cyan),
                RaceButtonSpec("CAMERA", "RB", XInputButtons.RB, VeloColors.Elevated),
                RaceButtonSpec("CLUTCH", "LB", XInputButtons.LB, VeloColors.Elevated)
            )
        } else {
            listOf(
                RaceButtonSpec("GEAR +", "RB", XInputButtons.RB, VeloColors.Elevated),
                RaceButtonSpec("NITRO", "B", XInputButtons.B, VeloColors.CyanMuted, VeloColors.Cyan),
                RaceButtonSpec("ACTION", "X", XInputButtons.X, VeloColors.Elevated)
            )
        }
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

                        IconButton(onClick = { showSettings = true }, modifier = Modifier.size(44.dp)) {
                            Icon(
                                Icons.Rounded.Tune,
                                contentDescription = "Steering Settings",
                                tint = VeloColors.TextPrimary
                            )
                        }
                    }
                }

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
                        leftButtons.forEach { btn ->
                            TactilePadButton(
                                label = btn.label,
                                sub = btn.sub,
                                bit = btn.bit,
                                maskRef = buttonMask,
                                bgColor = btn.bgColor,
                                borderColor = btn.borderColor
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .padding(horizontal = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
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

                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        horizontalAlignment = Alignment.End
                    ) {
                        rightButtons.forEach { btn ->
                            TactilePadButton(
                                label = btn.label,
                                sub = btn.sub,
                                bit = btn.bit,
                                maskRef = buttonMask,
                                bgColor = btn.bgColor,
                                borderColor = btn.borderColor
                            )
                        }
                    }
                }

                // Bottom utility bar (Map & Menu)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally)
                ) {
                    TactilePadButton(
                        label = "MAP",
                        sub = "BACK",
                        bit = XInputButtons.BACK,
                        maskRef = buttonMask,
                        bgColor = VeloColors.Elevated,
                        compact = true
                    )
                    TactilePadButton(
                        label = "MENU",
                        sub = "START",
                        bit = XInputButtons.START,
                        maskRef = buttonMask,
                        bgColor = VeloColors.Elevated,
                        compact = true
                    )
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
            onDismiss = { showSettings = false }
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
private fun TactilePadButton(
    label: String,
    sub: String,
    bit: Int,
    maskRef: AtomicInteger,
    bgColor: Color,
    borderColor: Color = VeloColors.BorderStrong,
    compact: Boolean = false
) {
    val haptic = LocalHapticFeedback.current
    var pressed by remember { mutableStateOf(false) }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (pressed) VeloColors.CyanMuted else bgColor,
        border = BorderStroke(1.dp, if (pressed) VeloColors.Cyan else borderColor),
        modifier = Modifier
            .width(if (compact) 114.dp else 112.dp)
            .height(if (compact) 44.dp else 48.dp)
            .pointerInput(bit) {
                awaitEachGesture {
                    var firedHaptic = false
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
                }
            }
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
