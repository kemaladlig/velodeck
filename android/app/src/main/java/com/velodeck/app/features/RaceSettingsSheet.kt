package com.velodeck.app.features

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.ui.text.input.KeyboardType
import com.velodeck.app.core.DEFAULT_PEDAL_STEPS
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.velodeck.app.core.CurveTemplates
import com.velodeck.app.core.DEFAULT_CUSTOM_CURVE
import com.velodeck.app.core.PedalMode
import com.velodeck.app.core.RaceLayout
import com.velodeck.app.core.RacePresets
import com.velodeck.app.core.RacePreset
import com.velodeck.app.core.RaceProfile
import com.velodeck.app.core.SteeringConfig
import com.velodeck.app.core.SteeringMath
import com.velodeck.app.core.SteeringSensor
import com.velodeck.app.ui.theme.VeloColors
import java.util.Locale
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RaceSettingsSheet(
    profile: RaceProfile,
    customPresets: List<RacePreset>,
    sensor: SteeringSensor,
    volumeShifterEnabled: Boolean,
    telemetryHudEnabled: Boolean,
    telemetryHapticsEnabled: Boolean,
    onVolumeShifterChange: (Boolean) -> Unit,
    onTelemetryHudChange: (Boolean) -> Unit,
    onTelemetryHapticsChange: (Boolean) -> Unit,
    onExportPresetJson: () -> Unit,
    onImportPresetJson: (String) -> Unit,
    onProfileChange: (RaceProfile) -> Unit,
    onSaveCustomPreset: (name: String, overwriteId: String?) -> Unit,
    onRenameCustomPreset: (id: String, newName: String) -> Unit,
    onDeleteCustomPreset: (id: String) -> Unit,
    onOpenButtonEditor: () -> Unit = {},
    onDismiss: () -> Unit
) {
    val cfg = profile.steering
    val sensorCapabilities = remember(sensor) { sensor.queryCapabilities() }
    val activeCustom = remember(profile.presetId, customPresets) {
        customPresets.firstOrNull { it.id == profile.presetId }
    }
    var isDraggingCurve by remember { mutableStateOf(false) }
    var showSaveDialog by remember { mutableStateOf(false) }
    var showRenameDialog by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var showImportDialog by remember { mutableStateOf(false) }
    var dialogName by remember { mutableStateOf("") }
    var importText by remember { mutableStateOf("") }

    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { !isDraggingCurve }
    )
    val updateSteering = { next: SteeringConfig ->
        onProfileChange(profile.copy(presetId = "custom", steering = next))
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = VeloColors.Surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState(), enabled = !isDraggingCurve)
                .padding(horizontal = 24.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Steering & Pedal Settings", style = MaterialTheme.typography.titleLarge)
                    Text(
                        text = activeCustom?.subtitle
                            ?: RacePresets.byId(profile.presetId)?.subtitle
                            ?: "Personalized steering response",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = if (profile.presetId == "custom") VeloColors.AmberMuted else VeloColors.CyanMuted,
                    border = BorderStroke(
                        1.dp,
                        (if (profile.presetId == "custom") VeloColors.Amber else VeloColors.Cyan).copy(alpha = 0.45f)
                    )
                ) {
                    Text(
                        text = RacePresets.labelFor(profile.presetId, customPresets),
                        style = MaterialTheme.typography.labelLarge,
                        color = if (profile.presetId == "custom") VeloColors.Amber else VeloColors.Cyan,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                    )
                }
            }

            // Built-in + Custom Presets
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                RacePresets.all.forEach { preset ->
                    val active = profile.presetId == preset.id
                    PresetChip(
                        label = preset.label,
                        selected = active,
                        onClick = {
                            onProfileChange(
                                preset.profile.copy(
                                    steering = preset.profile.steering.copy(
                                        invert = cfg.invert,
                                        sensorSource = cfg.sensorSource
                                    )
                                )
                            )
                        }
                    )
                }
                customPresets.forEach { preset ->
                    val active = profile.presetId == preset.id
                    PresetChip(
                        label = preset.label,
                        selected = active,
                        isCustom = true,
                        onClick = { onProfileChange(preset.profile) }
                    )
                }
            }

            // Custom Preset Action Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ActionPillButton(
                    label = "Save Profile",
                    icon = Icons.Rounded.BookmarkAdd,
                    accent = VeloColors.Cyan,
                    onClick = {
                        dialogName = if (activeCustom != null) {
                            "${activeCustom.label} Copy".take(28)
                        } else {
                            "Custom Profile ${customPresets.size + 1}"
                        }
                        showSaveDialog = true
                    }
                )
                if (activeCustom != null) {
                    ActionPillButton(
                        label = "Update",
                        icon = Icons.Rounded.Save,
                        accent = VeloColors.Emerald,
                        onClick = { onSaveCustomPreset(activeCustom.label, activeCustom.id) }
                    )
                    ActionPillButton(
                        label = "Rename",
                        icon = Icons.Rounded.Edit,
                        accent = VeloColors.TextPrimary,
                        onClick = {
                            dialogName = activeCustom.label
                            showRenameDialog = true
                        }
                    )
                    ActionPillButton(
                        label = "Delete",
                        icon = Icons.Rounded.DeleteOutline,
                        accent = VeloColors.Crimson,
                        onClick = { showDeleteConfirm = true }
                    )
                }
                ActionPillButton(
                    label = "Share",
                    icon = Icons.Rounded.ContentCopy,
                    accent = VeloColors.TextSecondary,
                    onClick = onExportPresetJson
                )
                ActionPillButton(
                    label = "Import",
                    icon = Icons.Rounded.ContentPaste,
                    accent = VeloColors.TextSecondary,
                    onClick = {
                        importText = ""
                        showImportDialog = true
                    }
                )
                ActionPillButton(
                    label = "Defaults",
                    icon = Icons.Rounded.RestartAlt,
                    accent = VeloColors.Amber,
                    onClick = {
                        val def = RacePresets.all.first().profile
                        onProfileChange(def)
                    }
                )
            }

            SteeringCurveEditor(
                config = cfg,
                sensor = sensor,
                onConfigChange = updateSteering,
                onDraggingChange = { isDraggingCurve = it }
            )

            SensorSourcePicker(
                selected = cfg.sensorSource,
                capabilities = sensorCapabilities,
                sensor = sensor,
                showLiveMeter = false,
                onSelect = { nextSource ->
                    updateSteering(cfg.copy(sensorSource = nextSource))
                }
            )

            SettingSlider(
                title = "Steering Sensitivity",
                valueText = String.format(Locale.US, "%.2fx", cfg.sensitivity),
                value = cfg.sensitivity,
                range = 0.50f..2.00f,
                onValueChange = { updateSteering(cfg.copy(sensitivity = it)) }
            )
            SettingSlider(
                title = "Full Steering Angle",
                valueText = "${cfg.maxAngleDeg.roundToInt()}°",
                value = cfg.maxAngleDeg,
                range = 25f..90f,
                onValueChange = { updateSteering(cfg.copy(maxAngleDeg = it)) }
            )
            SettingSlider(
                title = "Inner Deadzone",
                valueText = "%${(cfg.deadzone * 100).roundToInt()}",
                value = cfg.deadzone,
                range = 0f..0.20f,
                onValueChange = { updateSteering(cfg.copy(deadzone = it)) }
            )
            SettingSlider(
                title = if (cfg.customCurveEnabled) {
                    "Center Smoothing (manual curve active)"
                } else {
                    "Center Smoothing (Linearity)"
                },
                valueText = String.format(Locale.US, "%.2f", cfg.linearity),
                value = cfg.linearity,
                range = 0.70f..2.50f,
                onValueChange = {
                    updateSteering(cfg.copy(linearity = it, customCurveEnabled = false))
                }
            )
            SettingSlider(
                title = "Jitter Filter (Adaptive)",
                valueText = "%${(cfg.smoothing * 100).roundToInt()}",
                value = cfg.smoothing,
                range = 0f..0.65f,
                onValueChange = { updateSteering(cfg.copy(smoothing = it)) }
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Invert Direction", style = MaterialTheme.typography.bodyMedium)
                Switch(
                    checked = cfg.invert,
                    onCheckedChange = { updateSteering(cfg.copy(invert = it)) }
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Pedal Mode", style = MaterialTheme.typography.labelLarge, color = VeloColors.TextSecondary)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PedalMode.entries.chunked(2).forEach { pair ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            pair.forEach { mode ->
                                PresetChip(
                                    label = mode.shortLabel,
                                    selected = profile.pedalMode == mode,
                                    modifier = Modifier.weight(1f),
                                    onClick = { onProfileChange(profile.copy(presetId = "custom", pedalMode = mode)) }
                                )
                            }
                        }
                    }
                }
                if (profile.pedalMode == PedalMode.STEPPED_3) {
                    Spacer(Modifier.height(4.dp))
                    PedalStepsEditor(
                        steps = profile.pedalSteps,
                        onStepsChange = { nextSteps ->
                            onProfileChange(profile.copy(presetId = "custom", pedalSteps = nextSteps))
                        }
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Button Layout", style = MaterialTheme.typography.labelLarge, color = VeloColors.TextSecondary)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    RaceLayout.entries.forEach { layout ->
                        PresetChip(
                            label = layout.shortLabel,
                            selected = profile.layout == layout,
                            modifier = Modifier.weight(1f),
                            onClick = { onProfileChange(profile.copy(presetId = "custom", layout = layout)) }
                        )
                    }
                }
                ActionPillButton(
                    label = "Customize Wheel Buttons",
                    icon = Icons.Rounded.Edit,
                    accent = VeloColors.Cyan,
                    onClick = onOpenButtonEditor
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Optional Racing Features", style = MaterialTheme.typography.labelLarge, color = VeloColors.TextSecondary)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Volume-Key Shifting (Vol+ / Vol-)", style = MaterialTheme.typography.bodyMedium)
                        Text("Shifts up/down like physical paddles", style = MaterialTheme.typography.bodySmall, color = VeloColors.TextSecondary)
                    }
                    Switch(checked = volumeShifterEnabled, onCheckedChange = onVolumeShifterChange)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Forza Live Telemetry HUD (UDP 5300)", style = MaterialTheme.typography.bodyMedium)
                        Text("Shows gear, RPM and speed when Data Out is enabled", style = MaterialTheme.typography.bodySmall, color = VeloColors.TextSecondary)
                    }
                    Switch(checked = telemetryHudEnabled, onCheckedChange = onTelemetryHudChange)
                }
                if (telemetryHudEnabled) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Telemetry Haptics (Redline & ABS)", style = MaterialTheme.typography.bodyMedium)
                            Text("Light haptics at high RPM and tire slip", style = MaterialTheme.typography.bodySmall, color = VeloColors.TextSecondary)
                        }
                        Switch(checked = telemetryHapticsEnabled, onCheckedChange = onTelemetryHapticsChange)
                    }
                }
            }

            Surface(
                shape = RoundedCornerShape(12.dp),
                color = VeloColors.CyanMuted.copy(alpha = 0.45f),
                border = BorderStroke(1.dp, VeloColors.Cyan.copy(alpha = 0.25f))
            ) {
                Text(
                    text = "Forza tip: leave in-game steering inner deadzone = 0, outer = 100, linearity = 50 and tune everything here.",
                    style = MaterialTheme.typography.bodySmall,
                    color = VeloColors.TextPrimary,
                    modifier = Modifier.padding(12.dp)
                )
            }

            Spacer(Modifier.height(16.dp))
        }
    }

    if (showSaveDialog) {
        AlertDialog(
            onDismissRequest = { showSaveDialog = false },
            containerColor = VeloColors.SurfaceTop,
            title = { Text("Save Custom Profile", fontWeight = FontWeight.Bold) },
            text = {
                OutlinedTextField(
                    value = dialogName,
                    onValueChange = { dialogName = it.take(28) },
                    label = { Text("Profile Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showSaveDialog = false
                        onSaveCustomPreset(dialogName, null)
                    }
                ) {
                    Text("Save", color = VeloColors.Cyan, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showSaveDialog = false }) {
                    Text("Cancel", color = VeloColors.TextSecondary)
                }
            }
        )
    }

    if (showRenameDialog && activeCustom != null) {
        AlertDialog(
            onDismissRequest = { showRenameDialog = false },
            containerColor = VeloColors.SurfaceTop,
            title = { Text("Rename Profile", fontWeight = FontWeight.Bold) },
            text = {
                OutlinedTextField(
                    value = dialogName,
                    onValueChange = { dialogName = it.take(28) },
                    label = { Text("New Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showRenameDialog = false
                        onRenameCustomPreset(activeCustom.id, dialogName)
                    }
                ) {
                    Text("Save", color = VeloColors.Cyan, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showRenameDialog = false }) {
                    Text("Cancel", color = VeloColors.TextSecondary)
                }
            }
        )
    }

    if (showDeleteConfirm && activeCustom != null) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            containerColor = VeloColors.SurfaceTop,
            title = { Text("Delete profile?", fontWeight = FontWeight.Bold) },
            text = { Text("\"${activeCustom.label}\" will be permanently deleted.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteConfirm = false
                        onDeleteCustomPreset(activeCustom.id)
                    }
                ) {
                    Text("Delete", color = VeloColors.Crimson, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text("Cancel", color = VeloColors.TextSecondary)
                }
            }
        )
    }

    if (showImportDialog) {
        AlertDialog(
            onDismissRequest = { showImportDialog = false },
            containerColor = VeloColors.SurfaceTop,
            title = { Text("Import Profile JSON", fontWeight = FontWeight.Bold) },
            text = {
                OutlinedTextField(
                    value = importText,
                    onValueChange = { importText = it },
                    label = { Text("Shared JSON") },
                    minLines = 3,
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showImportDialog = false
                        onImportPresetJson(importText)
                    }
                ) {
                    Text("Load", color = VeloColors.Cyan, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showImportDialog = false }) {
                    Text("Cancel", color = VeloColors.TextSecondary)
                }
            }
        )
    }
}

@Composable
private fun SteeringCurveEditor(
    config: SteeringConfig,
    sensor: SteeringSensor,
    onConfigChange: (SteeringConfig) -> Unit,
    onDraggingChange: (Boolean) -> Unit
) {
    val rawDeg by sensor.rawRelativeDeg.collectAsStateWithLifecycle()
    val liveSteer by sensor.steerValue.collectAsStateWithLifecycle()
    val haptic = LocalHapticFeedback.current
    var activeHandle by remember { mutableIntStateOf(-1) }

    val latestConfig by rememberUpdatedState(config)
    val latestOnChange by rememberUpdatedState(onConfigChange)
    val latestOnDrag by rememberUpdatedState(onDraggingChange)

    val sanitizedPts = SteeringMath.sanitizeCustomCurve(config.customCurve)

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = VeloColors.Canvas,
        border = BorderStroke(1.dp, VeloColors.BorderStrong)
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Steering Response Curve", style = MaterialTheme.typography.labelLarge, color = VeloColors.TextSecondary)
                    val readout = if (activeHandle in 0..3) {
                        val xp = (activeHandle + 1) * 25
                        val yp = (sanitizedPts[activeHandle] * 100f).roundToInt()
                        "%$xp Input → %$yp Output"
                    } else {
                        String.format(
                            Locale.US,
                            "Input: %+.1f°  •  Output: %%%d",
                            rawDeg,
                            (liveSteer * 100f).roundToInt()
                        )
                    }
                    Text(
                        text = readout,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (activeHandle >= 0) VeloColors.Amber else VeloColors.Cyan,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SmallModeChip(
                        label = "Automatic",
                        selected = !config.customCurveEnabled,
                        onClick = { onConfigChange(config.copy(customCurveEnabled = false)) }
                    )
                    SmallModeChip(
                        label = "Manual Curve",
                        selected = config.customCurveEnabled,
                        onClick = { onConfigChange(config.copy(customCurveEnabled = true)) }
                    )
                }
            }

            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(168.dp)
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val w = size.width.toFloat().coerceAtLeast(1f)
                            val h = size.height.toFloat().coerceAtLeast(1f)
                            val padX = 14.dp.toPx()
                            val padY = 12.dp.toPx()
                            val cx = w / 2f
                            val cy = h / 2f
                            val halfW = (w - padX * 2f) / 2f
                            val halfH = (h - padY * 2f) / 2f
                            val hitRadius = 30.dp.toPx()

                            val curCfg = latestConfig
                            val ptsNow = SteeringMath.sanitizeCustomCurve(curCfg.customCurve)
                            var grabbedIdx = -1
                            var grabbedSide = 1f
                            var bestDist = hitRadius

                            for (i in 0 until 4) {
                                val xf = (i + 1) * 0.25f
                                val yf = if (curCfg.customCurveEnabled) {
                                    ptsNow[i]
                                } else {
                                    xf.pow(curCfg.linearity.coerceIn(0.6f, 3.0f))
                                }
                                val rx = cx + xf * halfW
                                val ry = cy - yf * halfH
                                val dRight = hypot(down.position.x - rx, down.position.y - ry)
                                if (dRight < bestDist) {
                                    bestDist = dRight
                                    grabbedIdx = i
                                    grabbedSide = 1f
                                }
                                val lx = cx - xf * halfW
                                val ly = cy + yf * halfH
                                val dLeft = hypot(down.position.x - lx, down.position.y - ly)
                                if (dLeft < bestDist) {
                                    bestDist = dLeft
                                    grabbedIdx = i
                                    grabbedSide = -1f
                                }
                            }

                            if (grabbedIdx < 0) return@awaitEachGesture

                            down.consume()
                            activeHandle = grabbedIdx
                            latestOnDrag(true)
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)

                            val working = ptsNow.toMutableList()
                            fun updateFromY(py: Float) {
                                val rawY = if (grabbedSide > 0f) (cy - py) / halfH else (py - cy) / halfH
                                val minAllowed = if (grabbedIdx == 3) {
                                    maxOf(0.35f, working[2])
                                } else if (grabbedIdx == 0) {
                                    0f
                                } else {
                                    working[grabbedIdx - 1]
                                }
                                val maxAllowed = if (grabbedIdx == 3) 1f else working[grabbedIdx + 1]
                                val clamped = ((rawY.coerceIn(minAllowed, maxAllowed) * 100f).roundToInt() / 100f)
                                working[grabbedIdx] = clamped
                                val cleaned = SteeringMath.sanitizeCustomCurve(working)
                                latestOnChange(
                                    latestConfig.copy(
                                        customCurveEnabled = true,
                                        customCurve = cleaned
                                    )
                                )
                            }
                            updateFromY(down.position.y)

                            try {
                                while (true) {
                                    val ev = awaitPointerEvent()
                                    val pressed = ev.changes.filter { it.pressed }
                                    if (pressed.isEmpty()) break
                                    val ptr = pressed.first()
                                    ptr.consume()
                                    updateFromY(ptr.position.y)
                                }
                            } finally {
                                activeHandle = -1
                                latestOnDrag(false)
                            }
                        }
                    }
            ) {
                val w = size.width
                val h = size.height
                val padX = 14.dp.toPx()
                val padY = 12.dp.toPx()
                val cx = w / 2f
                val cy = h / 2f
                val halfW = (w - padX * 2f) / 2f
                val halfH = (h - padY * 2f) / 2f
                val maxA = config.maxAngleDeg.coerceIn(25f, 90f)

                // Grid lines at 25/50/75/100%
                for (frac in listOf(0.25f, 0.5f, 0.75f, 1.0f)) {
                    for (sign in listOf(-1f, 1f)) {
                        val vx = cx + sign * frac * halfW
                        drawLine(Color(0x14FFFFFF), Offset(vx, padY), Offset(vx, h - padY), strokeWidth = 1.dp.toPx())
                        val hy = cy - sign * frac * halfH
                        drawLine(Color(0x14FFFFFF), Offset(padX, hy), Offset(w - padX, hy), strokeWidth = 1.dp.toPx())
                    }
                }

                // Deadzone band around center
                val dzHalfWidth = ((config.deadzone / config.sensitivity.coerceAtLeast(0.5f)) * halfW).coerceIn(0f, halfW)
                if (dzHalfWidth > 1f) {
                    drawRect(
                        color = VeloColors.Amber.copy(alpha = 0.09f),
                        topLeft = Offset(cx - dzHalfWidth, padY),
                        size = Size(dzHalfWidth * 2f, h - padY * 2f)
                    )
                }

                // Main axes
                drawLine(Color(0x30FFFFFF), Offset(padX, cy), Offset(w - padX, cy), strokeWidth = 1.dp.toPx())
                drawLine(Color(0x30FFFFFF), Offset(cx, padY), Offset(cx, h - padY), strokeWidth = 1.dp.toPx())

                // Symmetric response curve across [-1, +1]
                val path = Path()
                val steps = 64
                for (i in 0..steps) {
                    val normX = (i.toFloat() / steps) * 2f - 1f
                    val mag = kotlin.math.abs(normX)
                    val outMag = if (config.customCurveEnabled) {
                        SteeringMath.evaluateCustomCurve(mag, sanitizedPts)
                    } else {
                        mag.pow(config.linearity.coerceIn(0.6f, 3.0f))
                    }
                    val outY = if (normX >= 0f) outMag else -outMag
                    val px = cx + normX * halfW
                    val py = cy - outY * halfH
                    if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                }
                drawPath(
                    path = path,
                    color = VeloColors.Cyan,
                    style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round)
                )

                // Control points (left mirrored ghost + right interactive handles)
                for (i in 0 until 4) {
                    val xf = (i + 1) * 0.25f
                    val yf = if (config.customCurveEnabled) {
                        sanitizedPts[i]
                    } else {
                        xf.pow(config.linearity.coerceIn(0.6f, 3.0f))
                    }
                    val lx = cx - xf * halfW
                    val ly = cy + yf * halfH
                    drawCircle(
                        color = VeloColors.Cyan.copy(alpha = 0.28f),
                        radius = 4.5.dp.toPx(),
                        center = Offset(lx, ly)
                    )

                    val rx = cx + xf * halfW
                    val ry = cy - yf * halfH
                    val isActive = activeHandle == i
                    if (isActive) {
                        drawCircle(
                            color = VeloColors.Amber.copy(alpha = 0.28f),
                            radius = 13.dp.toPx(),
                            center = Offset(rx, ry)
                        )
                    }
                    drawCircle(
                        color = VeloColors.Canvas,
                        radius = (if (isActive) 8.5.dp else 7.dp).toPx(),
                        center = Offset(rx, ry)
                    )
                    drawCircle(
                        color = if (isActive) VeloColors.Amber else VeloColors.Cyan,
                        radius = (if (isActive) 6.5.dp else 5.dp).toPx(),
                        center = Offset(rx, ry)
                    )
                }

                // Live tilt marker dot
                val clampedNorm = (rawDeg / maxA).coerceIn(-1f, 1f)
                val dotX = cx + clampedNorm * halfW
                val dotY = cy - liveSteer.coerceIn(-1f, 1f) * halfH
                drawCircle(
                    color = VeloColors.Amber.copy(alpha = 0.28f),
                    radius = 10.dp.toPx(),
                    center = Offset(dotX, dotY)
                )
                drawCircle(
                    color = VeloColors.Amber,
                    radius = 4.5.dp.toPx(),
                    center = Offset(dotX, dotY)
                )
            }

            // Quick Curve Templates + Reset
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CurveTemplates.all.forEach { tpl ->
                    SmallModeChip(
                        label = tpl.label,
                        selected = config.customCurveEnabled && sanitizedPts == tpl.points,
                        onClick = {
                            onConfigChange(
                                config.copy(
                                    customCurveEnabled = true,
                                    customCurve = tpl.points
                                )
                            )
                        }
                    )
                }
                SmallModeChip(
                    label = "Reset",
                    selected = false,
                    onClick = {
                        onConfigChange(
                            config.copy(
                                customCurveEnabled = true,
                                customCurve = DEFAULT_CUSTOM_CURVE
                            )
                        )
                    }
                )
            }
        }
    }
}

@Composable
private fun SmallModeChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(8.dp),
        color = if (selected) VeloColors.CyanMuted else VeloColors.Elevated,
        border = BorderStroke(1.dp, if (selected) VeloColors.Cyan else VeloColors.BorderStrong),
        modifier = Modifier.height(34.dp)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 10.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = if (selected) VeloColors.Cyan else VeloColors.TextSecondary,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun ActionPillButton(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    accent: Color,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = VeloColors.Elevated,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.4f)),
        modifier = Modifier.height(38.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(15.dp))
            Text(label, style = MaterialTheme.typography.labelMedium, color = accent, maxLines = 1)
        }
    }
}

@Composable
private fun SettingSlider(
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
            value = value,
            onValueChange = onValueChange,
            valueRange = range,
            colors = SliderDefaults.colors(
                thumbColor = VeloColors.Cyan,
                activeTrackColor = VeloColors.Cyan
            )
        )
    }
}

@Composable
fun PedalStepsEditor(
    steps: List<Int>,
    onStepsChange: (List<Int>) -> Unit
) {
    val clean = SteeringMath.sanitizePedalSteps(steps)
    var inputVal by remember { mutableStateOf("") }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = VeloColors.Canvas,
        border = BorderStroke(1.dp, VeloColors.BorderStrong),
        modifier = Modifier.fillMaxWidth()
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
                Text(
                    text = "Step Percentages (${clean.size}/6)",
                    style = MaterialTheme.typography.labelLarge,
                    color = VeloColors.TextPrimary
                )
                Text(
                    text = clean.joinToString(" / ") { "%$it" },
                    style = MaterialTheme.typography.bodySmall,
                    color = VeloColors.Cyan,
                    fontWeight = FontWeight.SemiBold
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                clean.forEach { stepPct ->
                    Surface(
                        onClick = {
                            if (clean.size > 2) {
                                onStepsChange(SteeringMath.sanitizePedalSteps(clean.filterNot { it == stepPct }))
                            }
                        },
                        shape = RoundedCornerShape(999.dp),
                        color = VeloColors.CyanMuted,
                        border = BorderStroke(1.dp, VeloColors.Cyan.copy(alpha = 0.5f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = "%$stepPct",
                                style = MaterialTheme.typography.labelLarge,
                                color = VeloColors.Cyan
                            )
                            if (clean.size > 2) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Remove %$stepPct",
                                    tint = VeloColors.TextPrimary,
                                    modifier = Modifier.size(13.dp)
                                )
                            }
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = inputVal,
                    onValueChange = { raw -> inputVal = raw.filter { it.isDigit() }.take(3) },
                    label = { Text("Percent (5–100)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f)
                )
                Surface(
                    onClick = {
                        val parsed = inputVal.toIntOrNull()
                        if (parsed != null && parsed in 5..100) {
                            onStepsChange(SteeringMath.sanitizePedalSteps(clean + parsed))
                            inputVal = ""
                        }
                    },
                    shape = RoundedCornerShape(10.dp),
                    color = VeloColors.EmeraldMuted,
                    border = BorderStroke(1.dp, VeloColors.Emerald),
                    modifier = Modifier.height(48.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, tint = VeloColors.Emerald, modifier = Modifier.size(16.dp))
                        Text("Add", style = MaterialTheme.typography.labelLarge, color = VeloColors.Emerald)
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(
                    "25/50/100" to DEFAULT_PEDAL_STEPS,
                    "20/40/60/80/100" to listOf(20, 40, 60, 80, 100),
                    "30/60/100" to listOf(30, 60, 100),
                    "15/35/70/100" to listOf(15, 35, 70, 100)
                ).forEach { (label, presetList) ->
                    SmallModeChip(
                        label = label,
                        selected = clean == presetList,
                        onClick = { onStepsChange(presetList) }
                    )
                }
            }
        }
    }
}

@Composable
private fun PresetChip(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    isCustom: Boolean = false,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        modifier = modifier.height(44.dp),
        shape = RoundedCornerShape(10.dp),
        color = if (selected) VeloColors.CyanMuted else VeloColors.Elevated,
        border = BorderStroke(
            1.dp,
            if (selected) VeloColors.Cyan else VeloColors.BorderStrong
        )
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
            modifier = Modifier.padding(horizontal = 12.dp)
        ) {
            if (isCustom) {
                Icon(
                    imageVector = Icons.Rounded.Star,
                    contentDescription = null,
                    tint = if (selected) VeloColors.Cyan else VeloColors.Amber,
                    modifier = Modifier.size(13.dp)
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = if (selected) VeloColors.Cyan else VeloColors.TextSecondary,
                maxLines = 1,
                fontSize = 12.sp
            )
        }
    }
}
