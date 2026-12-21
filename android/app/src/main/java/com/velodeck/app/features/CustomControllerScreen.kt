package com.velodeck.app.features

import android.app.Activity
import android.view.Surface as AndroidSurface
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.CenterFocusStrong
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.GridOn
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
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
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.velodeck.app.core.ConnectionClient
import com.velodeck.app.core.ControllerOutputMode
import com.velodeck.app.core.CustomControllerLayout
import com.velodeck.app.core.CustomControllerMath
import com.velodeck.app.core.CustomControllerPresets
import com.velodeck.app.core.CustomMotionConfig
import com.velodeck.app.core.CustomMotionTarget
import com.velodeck.app.core.CustomWidget
import com.velodeck.app.core.KeyboardKeyCatalog
import com.velodeck.app.core.CustomWidgetType
import com.velodeck.app.core.DEFAULT_PEDAL_STEPS
import com.velodeck.app.core.PedalMode
import com.velodeck.app.core.Protocol
import com.velodeck.app.core.SliderBehavior
import com.velodeck.app.core.SteeringMath
import com.velodeck.app.core.SteeringSensor
import com.velodeck.app.core.SteeringSensorSource
import com.velodeck.app.core.WidgetAccent
import com.velodeck.app.core.WidgetBinding
import com.velodeck.app.core.WidgetOutput
import com.velodeck.app.core.WidgetShape
import com.velodeck.app.core.XInputButtons
import com.velodeck.app.core.ZoneMode
import com.velodeck.app.ui.components.VeloActionToast
import com.velodeck.app.ui.components.VeloVirtualPadToggle
import com.velodeck.app.ui.components.veloScreenBackground
import com.velodeck.app.ui.theme.VeloColors
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private fun accentColor(accent: WidgetAccent): Color = when (accent) {
    WidgetAccent.CYAN -> VeloColors.Cyan
    WidgetAccent.EMERALD -> VeloColors.Emerald
    WidgetAccent.AMBER -> VeloColors.Amber
    WidgetAccent.CRIMSON -> VeloColors.Crimson
    WidgetAccent.VIOLET -> VeloColors.Violet
    WidgetAccent.NEUTRAL -> VeloColors.TextSecondary
}

private fun composeShape(shape: WidgetShape): Shape = when (shape) {
    WidgetShape.ROUND -> CircleShape
    WidgetShape.PILL -> RoundedCornerShape(999.dp)
    WidgetShape.RECT -> RoundedCornerShape(16.dp)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CustomControllerScreen(
    client: ConnectionClient,
    onBack: () -> Unit
) {
    val pingMs by client.pingMs.collectAsStateWithLifecycle()
    val virtualPadConnected by client.virtualPadConnected.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val activity = context as? Activity
    val sensor = remember {
        SteeringSensor(context) {
            @Suppress("DEPRECATION")
            activity?.windowManager?.defaultDisplay?.rotation ?: AndroidSurface.ROTATION_90
        }
    }
    val haptic = LocalHapticFeedback.current
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current

    var layouts by remember {
        mutableStateOf(CustomControllerMath.decodeLayouts(client.loadCustomControllerLayoutsJson()))
    }
    var activeLayoutId by remember { mutableStateOf(client.loadActiveCustomLayoutId()) }
    val activeLayout = layouts.firstOrNull { it.id == activeLayoutId } ?: layouts.first()

    LaunchedEffect(activeLayout.id) {
        if (activeLayoutId != activeLayout.id) {
            activeLayoutId = activeLayout.id
            client.saveActiveCustomLayoutId(activeLayout.id)
        }
    }

    var editMode by remember { mutableStateOf(false) }
    // Play-mode HUD auto-hide: the top bar shows briefly when entering play,
    // then disappears so it neither covers the canvas nor catches stray
    // thumbs mid-race. A tiny top-edge handle brings it back on tap.
    var hudVisible by remember { mutableStateOf(true) }
    var selectedWidgetId by remember { mutableStateOf<String?>(null) }
    var showAddPalette by remember { mutableStateOf(false) }
    var showLayoutManager by remember { mutableStateOf(false) }
    var showMotionSheet by remember { mutableStateOf(false) }
    var showInspector by remember { mutableStateOf(false) }
    var showImportDialog by remember { mutableStateOf(false) }
    var showRenameDialog by remember { mutableStateOf(false) }
    var showSaveAsDialog by remember { mutableStateOf(false) }
    var showResetConfirm by remember { mutableStateOf<String?>(null) }
    var saveAsText by remember { mutableStateOf("") }
    var renameText by remember { mutableStateOf("") }
    var importText by remember { mutableStateOf("") }
    var toastMsg by remember { mutableStateOf<String?>(null) }
    var backPressTs by remember { mutableLongStateOf(0L) }
    var backGuardVisible by remember { mutableStateOf(false) }
    var canvasSize by remember { mutableStateOf(IntSize(1, 1)) }

    val outputs = remember { mutableStateMapOf<String, WidgetOutput>() }

    // Key specs ("shift+w") currently held by KEY_BUTTON widgets, so leaving
    // play mode / disposing the screen can release them all on the PC.
    val heldCustomKeys = remember { mutableSetOf<String>() }

    val latestLayouts by rememberUpdatedState(layouts)
    val latestActiveId by rememberUpdatedState(activeLayout.id)
    val latestSelectedId by rememberUpdatedState(selectedWidgetId)

    fun persistLayouts(updated: List<CustomControllerLayout>, selectId: String? = null) {
        val clean = updated.map { CustomControllerMath.sanitizeLayout(it) }
            .ifEmpty { CustomControllerPresets.all }
        layouts = clean
        client.saveCustomControllerLayoutsJson(CustomControllerMath.encodeLayouts(clean))
        if (selectId != null) {
            activeLayoutId = selectId
            client.saveActiveCustomLayoutId(selectId)
        }
    }

    fun updateActiveLayoutInMemory(transform: (CustomControllerLayout) -> CustomControllerLayout) {
        val curId = latestActiveId
        val curList = latestLayouts
        layouts = curList.map { if (it.id == curId) CustomControllerMath.sanitizeLayout(transform(it)) else it }
    }

    fun updateActiveLayout(transform: (CustomControllerLayout) -> CustomControllerLayout) {
        val curId = latestActiveId
        val curList = latestLayouts
        val target = curList.firstOrNull { it.id == curId } ?: return
        val nextLayout = CustomControllerMath.sanitizeLayout(transform(target))
        val replaced = curList.map { if (it.id == curId) nextLayout else it }
        persistLayouts(replaced, nextLayout.id)
    }

    fun clearAllOutputsAndNeutral() {
        heldCustomKeys.toList().forEach { spec -> client.sendKeyboardHold(spec, "up") }
        heldCustomKeys.clear()
        outputs.clear()
        client.sendBinaryControl(Protocol.packRace(0f, 0f, 0f, 0))
        client.sendBinaryControl(Protocol.packGamepad(0f, 0f, 0f, 0f, 0f, 0f, 0))
    }

    LaunchedEffect(toastMsg) {
        if (toastMsg != null) {
            delay(1700)
            toastMsg = null
        }
    }

    BackHandler {
        if (showMotionSheet) {
            showMotionSheet = false
            return@BackHandler
        }
        if (showInspector) {
            showInspector = false
            return@BackHandler
        }
        if (editMode) {
            editMode = false
            selectedWidgetId = null
            return@BackHandler
        }
        if (hudVisible) {
            hudVisible = false
            return@BackHandler
        }
        val now = System.currentTimeMillis()
        if (now - backPressTs < 1500L) {
            clearAllOutputsAndNeutral()
            onBack()
        } else {
            backPressTs = now
            backGuardVisible = true
        }
    }

    LaunchedEffect(backPressTs) {
        if (backPressTs > 0L) {
            delay(1500L)
            backGuardVisible = false
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            sensor.stop()
            clearAllOutputsAndNeutral()
        }
    }

    DisposableEffect(editMode, activeLayout.id, activeLayout.motion.enabled, showMotionSheet) {
        if (activeLayout.motion.enabled && (!editMode || showMotionSheet)) {
            sensor.updateConfig(activeLayout.motion.toSteeringConfig())
            sensor.start()
        } else {
            sensor.stop()
        }
        onDispose {
            sensor.stop()
        }
    }

    LaunchedEffect(activeLayout.motion) {
        sensor.updateConfig(activeLayout.motion.toSteeringConfig())
    }

    // Reset outputs cleanly when entering or leaving Edit Mode or switching layouts
    LaunchedEffect(editMode, activeLayout.id, activeLayout.outputMode) {
        clearAllOutputsAndNeutral()
        if (!editMode) {
            selectedWidgetId = null
            showInspector = false
        }
    }

    // Entering play mode briefly shows the HUD, then it auto-hides. Tapping the
    // top-edge handle re-shows it for another few seconds.
    LaunchedEffect(editMode) {
        if (!editMode) hudVisible = true
    }
    LaunchedEffect(editMode, hudVisible) {
        if (!editMode && hudVisible) {
            delay(3500)
            hudVisible = false
        }
    }

    // 60 Hz continuous binary control transmission during Play Mode
    val latestLayoutState = rememberUpdatedState(activeLayout)
    LaunchedEffect(editMode, activeLayout.id, activeLayout.outputMode) {
        if (editMode) return@LaunchedEffect
        val raceBuf = ByteArray(9)
        val padBuf = ByteArray(15)
        while (isActive) {
            val cur = latestLayoutState.value
            val motionRoll = if (cur.motion.enabled) sensor.steerValue.value else 0f
            val motionPitch = if (cur.motion.enabled && cur.motion.target.is2D) sensor.pitchValue.value else 0f
            if (cur.outputMode == ControllerOutputMode.RACE) {
                val frame = CustomControllerMath.aggregateRace(
                    widgets = cur.widgets,
                    outputs = outputs,
                    motionRoll = motionRoll,
                    motion = cur.motion
                )
                Protocol.packRace(frame.steer, frame.throttle, frame.brake, frame.buttons, raceBuf)
                client.sendBinaryControl(raceBuf, 9)
            } else {
                val frame = CustomControllerMath.aggregateGamepad(
                    widgets = cur.widgets,
                    outputs = outputs,
                    motionRoll = motionRoll,
                    motionPitch = motionPitch,
                    motion = cur.motion
                )
                Protocol.packGamepad(
                    lx = frame.lx,
                    ly = frame.ly,
                    rx = frame.rx,
                    ry = frame.ry,
                    lt = frame.lt,
                    rt = frame.rt,
                    buttons = frame.buttons,
                    out = padBuf
                )
                client.sendBinaryControl(padBuf, 15)
            }
            delay(16)
        }
    }

    val selectedWidget = activeLayout.widgets.firstOrNull { it.id == selectedWidgetId }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .veloScreenBackground(VeloColors.Violet)
    ) {
        // Compact Studio / HUD Top Bar (hidden while playing; see hudVisible)
        if (editMode || hudVisible) {
        Surface(
            color = VeloColors.Surface,
            border = BorderStroke(1.dp, VeloColors.BorderStrong),
            modifier = Modifier
                .fillMaxWidth()
                .height(46.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    IconButton(
                        onClick = {
                            clearAllOutputsAndNeutral()
                            onBack()
                        },
                        modifier = Modifier.size(34.dp)
                    ) {
                        Icon(
                            Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back",
                            tint = VeloColors.TextPrimary,
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    Surface(
                        onClick = { showLayoutManager = true },
                        shape = RoundedCornerShape(999.dp),
                        color = VeloColors.Elevated,
                        border = BorderStroke(1.dp, VeloColors.BorderStrong)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                Icons.Rounded.Tune,
                                contentDescription = null,
                                tint = VeloColors.Violet,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = activeLayout.name,
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = if (activeLayout.outputMode == ControllerOutputMode.RACE) "WHEEL" else "XBOX",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (activeLayout.outputMode == ControllerOutputMode.RACE) VeloColors.Cyan else VeloColors.Emerald
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End)
                ) {
                    VeloVirtualPadToggle(
                        connected = virtualPadConnected,
                        onToggle = { next ->
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            client.setVirtualPadConnected(next)
                            toastMsg = if (next) {
                                "Connecting virtual controller"
                            } else {
                                "Virtual controller disconnected"
                            }
                        }
                    )
                    Surface(
                        onClick = { showMotionSheet = true },
                        shape = RoundedCornerShape(999.dp),
                        color = if (activeLayout.motion.enabled) VeloColors.CyanMuted else VeloColors.Elevated,
                        border = BorderStroke(1.dp, if (activeLayout.motion.enabled) VeloColors.Cyan else VeloColors.BorderStrong)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                Icons.Rounded.ScreenRotation,
                                contentDescription = "Motion Sensor",
                                tint = if (activeLayout.motion.enabled) VeloColors.Cyan else VeloColors.TextSecondary,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = if (activeLayout.motion.enabled) activeLayout.motion.target.wireName.uppercase() else "Sensor",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (activeLayout.motion.enabled) VeloColors.Cyan else VeloColors.TextPrimary
                            )
                        }
                    }
                    if (activeLayout.motion.enabled) {
                        IconButton(
                            onClick = {
                                sensor.calibrateCenter()
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                toastMsg = "Sensor centered"
                            },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                Icons.Rounded.CenterFocusStrong,
                                contentDescription = "Center Sensor",
                                tint = VeloColors.Cyan,
                                modifier = Modifier.size(17.dp)
                            )
                        }
                    }
                    if (editMode) {
                        Surface(
                            onClick = { showAddPalette = true },
                            shape = RoundedCornerShape(999.dp),
                            color = VeloColors.EmeraldMuted,
                            border = BorderStroke(1.dp, VeloColors.Emerald)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(Icons.Rounded.Add, contentDescription = null, tint = VeloColors.Emerald, modifier = Modifier.size(15.dp))
                                Text("Add", style = MaterialTheme.typography.labelLarge, color = VeloColors.Emerald)
                            }
                        }

                        Surface(
                            onClick = {
                                updateActiveLayout { it.copy(gridSnap = !it.gridSnap) }
                            },
                            shape = RoundedCornerShape(999.dp),
                            color = if (activeLayout.gridSnap) VeloColors.CyanMuted else VeloColors.Elevated,
                            border = BorderStroke(1.dp, if (activeLayout.gridSnap) VeloColors.Cyan else VeloColors.BorderStrong)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.GridOn,
                                    contentDescription = "Grid",
                                    tint = if (activeLayout.gridSnap) VeloColors.Cyan else VeloColors.TextSecondary,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    "Grid",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (activeLayout.gridSnap) VeloColors.Cyan else VeloColors.TextSecondary
                                )
                            }
                        }

                        if (selectedWidget != null) {
                            Surface(
                                onClick = { showInspector = true },
                                shape = RoundedCornerShape(999.dp),
                                color = VeloColors.AmberMuted,
                                border = BorderStroke(1.dp, VeloColors.Amber)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(Icons.Rounded.Settings, contentDescription = null, tint = VeloColors.Amber, modifier = Modifier.size(14.dp))
                                    Text("Properties", style = MaterialTheme.typography.bodySmall, color = VeloColors.Amber, fontWeight = FontWeight.Bold)
                                }
                            }
                            IconButton(
                                onClick = {
                                    val copyId = "w_${System.currentTimeMillis()}"
                                    val copyWidget = CustomControllerMath.clampWidget(
                                        selectedWidget.copy(
                                            id = copyId,
                                            x = (selectedWidget.x + 0.04f).coerceAtMost(0.92f),
                                            y = (selectedWidget.y + 0.04f).coerceAtMost(0.92f)
                                        ),
                                        gridSnap = activeLayout.gridSnap
                                    )
                                    updateActiveLayout { it.copy(widgets = it.widgets + copyWidget) }
                                    selectedWidgetId = copyId
                                },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy", tint = VeloColors.TextPrimary, modifier = Modifier.size(16.dp))
                            }
                            IconButton(
                                onClick = {
                                    val delId = selectedWidget.id
                                    updateActiveLayout { l -> l.copy(widgets = l.widgets.filterNot { it.id == delId }) }
                                    selectedWidgetId = null
                                },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete", tint = VeloColors.Crimson, modifier = Modifier.size(17.dp))
                            }
                        }
                    } else {
                        Text(
                            text = "$pingMs ms",
                            style = MaterialTheme.typography.bodySmall,
                            color = VeloColors.Emerald,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    Surface(
                        onClick = {
                            editMode = !editMode
                            if (editMode && selectedWidgetId == null && activeLayout.widgets.isNotEmpty()) {
                                selectedWidgetId = activeLayout.widgets.first().id
                            }
                        },
                        shape = RoundedCornerShape(999.dp),
                        color = if (editMode) VeloColors.Emerald else VeloColors.VioletMuted,
                        border = BorderStroke(1.dp, if (editMode) VeloColors.Emerald else VeloColors.Violet)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                imageVector = if (editMode) Icons.Rounded.PlayArrow else Icons.Rounded.Edit,
                                contentDescription = null,
                                tint = if (editMode) VeloColors.Canvas else VeloColors.Violet,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = if (editMode) "Play" else "Edit",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = if (editMode) VeloColors.Canvas else VeloColors.Violet
                            )
                        }
                    }
                }
            }
        }
        }

        // Main Interactive Controller / Studio Canvas
        val density = LocalDensity.current
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .onSizeChanged { canvasSize = it }
                .pointerInput(editMode, canvasSize) {
                    if (!editMode) return@pointerInput
                    val cw = canvasSize.width.toFloat().coerceAtLeast(1f)
                    val ch = canvasSize.height.toFloat().coerceAtLeast(1f)
                    val touchSlop = with(density) { 8.dp.toPx() }
                    val handleHitPx = with(density) { 44.dp.toPx() }
                    var lastTapTime = 0L
                    var lastTapWidgetId: String? = null

                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        down.consume()
                        val curLayout = latestLayouts.firstOrNull { it.id == latestActiveId } ?: return@awaitEachGesture
                        val startPos = down.position

                        var targetWidget: CustomWidget? = null
                        var isResize = false

                        val selWidget = curLayout.widgets.firstOrNull { it.id == latestSelectedId }
                        if (selWidget != null) {
                            val rightPx = (selWidget.x + selWidget.w) * cw
                            val bottomPx = (selWidget.y + selWidget.h) * ch
                            if (abs(startPos.x - rightPx) <= handleHitPx && abs(startPos.y - bottomPx) <= handleHitPx) {
                                targetWidget = selWidget
                                isResize = true
                            }
                        }

                        if (targetWidget == null) {
                            if (selWidget != null) {
                                val l = selWidget.x * cw
                                val t = selWidget.y * ch
                                val r = l + selWidget.w * cw
                                val b = t + selWidget.h * ch
                                if (startPos.x in l..r && startPos.y in t..b) {
                                    targetWidget = selWidget
                                }
                            }
                        }

                        if (targetWidget == null) {
                            targetWidget = curLayout.widgets.asReversed().firstOrNull { w ->
                                val l = w.x * cw
                                val t = w.y * ch
                                val r = l + w.w * cw
                                val b = t + w.h * ch
                                startPos.x in l..r && startPos.y in t..b
                            }
                        }

                        if (targetWidget == null) {
                            selectedWidgetId = null
                            while (true) {
                                val ev = awaitPointerEvent()
                                ev.changes.forEach { it.consume() }
                                if (ev.changes.none { it.pressed }) break
                            }
                            return@awaitEachGesture
                        }

                        selectedWidgetId = targetWidget.id
                        val initialWidget = targetWidget
                        var maxMoved = 0f
                        var didMutate = false

                        while (true) {
                            val ev = awaitPointerEvent()
                            val ptr = ev.changes.firstOrNull { it.pressed }
                            if (ptr == null) {
                                ev.changes.forEach { it.consume() }
                                break
                            }
                            ptr.consume()
                            val deltaX = ptr.position.x - startPos.x
                            val deltaY = ptr.position.y - startPos.y
                            maxMoved = maxOf(maxMoved, kotlin.math.hypot(deltaX, deltaY))
                            if (maxMoved >= touchSlop) {
                                didMutate = true
                                val dx = deltaX / cw
                                val dy = deltaY / ch
                                val updated = if (isResize) {
                                    CustomControllerMath.clampWidget(
                                        initialWidget.copy(w = initialWidget.w + dx, h = initialWidget.h + dy),
                                        gridSnap = false
                                    )
                                } else {
                                    CustomControllerMath.clampWidget(
                                        initialWidget.copy(x = initialWidget.x + dx, y = initialWidget.y + dy),
                                        gridSnap = false
                                    )
                                }
                                updateActiveLayoutInMemory { l ->
                                    l.copy(widgets = l.widgets.map { if (it.id == updated.id) updated else it })
                                }
                            }
                        }

                        if (didMutate) {
                            val layoutNow = latestLayouts.firstOrNull { it.id == latestActiveId }
                            if (layoutNow != null) {
                                val snap = layoutNow.gridSnap
                                val finalLayout = if (snap) {
                                    layoutNow.copy(
                                        widgets = layoutNow.widgets.map {
                                            if (it.id == initialWidget.id) CustomControllerMath.clampWidget(it, gridSnap = true) else it
                                        }
                                    )
                                } else {
                                    layoutNow
                                }
                                persistLayouts(
                                    latestLayouts.map { if (it.id == finalLayout.id) finalLayout else it },
                                    finalLayout.id
                                )
                            }
                        } else {
                            val now = System.currentTimeMillis()
                            if (lastTapWidgetId == initialWidget.id && (now - lastTapTime) < 320L) {
                                showInspector = true
                                lastTapTime = 0L
                                lastTapWidgetId = null
                            } else {
                                lastTapTime = now
                                lastTapWidgetId = initialWidget.id
                            }
                        }
                    }
                }
        ) {
            if (editMode && activeLayout.gridSnap) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val stepX = size.width / 10f
                    val stepY = size.height / 10f
                    for (i in 1..9) {
                        val color = if (i == 5) Color(0x2838BDF8) else Color(0x14FFFFFF)
                        val stroke = if (i == 5) 1.3.dp.toPx() else 0.8.dp.toPx()
                        drawLine(color, Offset(stepX * i, 0f), Offset(stepX * i, size.height), stroke)
                        drawLine(color, Offset(0f, stepY * i), Offset(size.width, stepY * i), stroke)
                    }
                }
            }

            if (activeLayout.widgets.isEmpty()) {
                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("Canvas is empty", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Use 'Edit' -> '+ Add' to place buttons, sliders, areas, pedals or keyboard keys.",
                        style = MaterialTheme.typography.bodySmall,
                        color = VeloColors.TextSecondary
                    )
                }
            }

            val cw = canvasSize.width.toFloat().coerceAtLeast(1f)
            val ch = canvasSize.height.toFloat().coerceAtLeast(1f)

            activeLayout.widgets.forEach { widget ->
                key(widget.id) {
                    val isSelected = editMode && selectedWidgetId == widget.id

                    val pxX = (widget.x * cw).roundToInt()
                    val pxY = (widget.y * ch).roundToInt()
                    val wDp = with(density) { (widget.w * cw).toDp() }
                    val hDp = with(density) { (widget.h * ch).toDp() }

                    Box(
                        modifier = Modifier
                            .offset { IntOffset(pxX, pxY) }
                            .size(wDp, hDp)
                    ) {
                        RenderCustomWidget(
                            widget = widget,
                            editMode = editMode,
                            selected = isSelected,
                            output = outputs[widget.id] ?: WidgetOutput(),
                            onOutputChange = { next -> outputs[widget.id] = next },
                            onKeyboardKey = { spec, down ->
                                if (down) {
                                    heldCustomKeys.add(spec)
                                    client.sendKeyboardHold(spec, "down")
                                } else {
                                    heldCustomKeys.remove(spec)
                                    client.sendKeyboardHold(spec, "up")
                                }
                            },
                            onHaptic = { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
                        )

                        if (isSelected) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .size(28.dp)
                                    .clip(RoundedCornerShape(topStart = 10.dp, bottomEnd = 10.dp))
                                    .background(VeloColors.Cyan.copy(alpha = 0.92f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Canvas(modifier = Modifier.size(14.dp)) {
                                    drawLine(VeloColors.Canvas, Offset(size.width * 0.2f, size.height * 0.85f), Offset(size.width * 0.85f, size.height * 0.2f), 2.dp.toPx())
                                    drawLine(VeloColors.Canvas, Offset(size.width * 0.55f, size.height * 0.85f), Offset(size.width * 0.85f, size.height * 0.55f), 2.dp.toPx())
                                }
                            }
                        }
                    }
                }
            }

            if (editMode && selectedWidget == null && activeLayout.widgets.isNotEmpty()) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = VeloColors.Surface.copy(alpha = 0.88f),
                    border = BorderStroke(1.dp, VeloColors.BorderStrong),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 10.dp)
                ) {
                    Text(
                        text = "Drag: move • Tap: select & resize • Double tap: properties",
                        style = MaterialTheme.typography.bodySmall,
                        color = VeloColors.TextSecondary,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
            }

            VeloActionToast(
                message = toastMsg,
                accent = VeloColors.Cyan,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 12.dp)
            )

            if (backGuardVisible) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = VeloColors.Canvas.copy(alpha = 0.92f),
                    border = BorderStroke(1.dp, VeloColors.Amber),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 12.dp)
                ) {
                    Text(
                        text = "Press back again to exit",
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = VeloColors.Amber
                    )
                }
            }

            if (!editMode && !hudVisible) {
                // Tiny top-edge handle: the only way back to the HUD while
                // playing, small enough to never catch a stray racing thumb.
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .size(width = 56.dp, height = 22.dp)
                        .clickable { hudVisible = true }
                        .semantics { contentDescription = "Show top menu" },
                    contentAlignment = Alignment.TopCenter
                ) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = VeloColors.TextSecondary.copy(alpha = 0.45f),
                        modifier = Modifier
                            .padding(top = 4.dp)
                            .size(width = 36.dp, height = 5.dp)
                    ) {}
                }
                if (activeLayout.motion.enabled) {
                    Surface(
                        onClick = {
                            sensor.calibrateCenter()
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            toastMsg = "Sensor centered"
                        },
                        shape = RoundedCornerShape(999.dp),
                        color = VeloColors.Canvas.copy(alpha = 0.72f),
                        border = BorderStroke(1.dp, VeloColors.Cyan.copy(alpha = 0.6f)),
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = 6.dp, end = 8.dp)
                    ) {
                        Icon(
                            Icons.Rounded.CenterFocusStrong,
                            contentDescription = "Center Sensor",
                            tint = VeloColors.Cyan,
                            modifier = Modifier
                                .padding(7.dp)
                                .size(16.dp)
                        )
                    }
                }
            }
        }
    }

    if (showAddPalette) {
        AlertDialog(
            onDismissRequest = { showAddPalette = false },
            containerColor = VeloColors.SurfaceTop,
            title = { Text("Add Control Element", fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        onClick = {
                            val ts = System.currentTimeMillis()
                            val leftBtn = CustomControllerMath.clampWidget(
                                CustomWidget(
                                    id = "w_${ts}_l", type = CustomWidgetType.BUTTON, binding = WidgetBinding.STEER_LEFT,
                                    label = "LEFT ◀", x = 0.04f, y = 0.44f, w = 0.20f, h = 0.42f,
                                    shape = WidgetShape.RECT, accent = WidgetAccent.CYAN
                                ),
                                gridSnap = activeLayout.gridSnap
                            )
                            val rightBtn = CustomControllerMath.clampWidget(
                                CustomWidget(
                                    id = "w_${ts}_r", type = CustomWidgetType.BUTTON, binding = WidgetBinding.STEER_RIGHT,
                                    label = "RIGHT ▶", x = 0.26f, y = 0.44f, w = 0.20f, h = 0.42f,
                                    shape = WidgetShape.RECT, accent = WidgetAccent.CYAN
                                ),
                                gridSnap = activeLayout.gridSnap
                            )
                            updateActiveLayout { it.copy(widgets = it.widgets + leftBtn + rightBtn) }
                            selectedWidgetId = leftBtn.id
                            showAddPalette = false
                            toastMsg = "Left / right steering buttons added"
                        },
                        shape = RoundedCornerShape(12.dp),
                        color = VeloColors.CyanMuted,
                        border = BorderStroke(1.dp, VeloColors.Cyan),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                            Text("Left / Right Steering Button Pair", style = MaterialTheme.typography.labelLarge, color = VeloColors.Cyan)
                            Text("Adds separate Left ◀ and Right ▶ buttons instead of a wheel", style = MaterialTheme.typography.bodySmall, color = VeloColors.TextPrimary)
                        }
                    }

                    CustomWidgetType.entries.forEach { wType ->
                        Surface(
                            onClick = {
                                val newId = "w_${System.currentTimeMillis()}"
                                val defaultBinding = WidgetBinding.allowedFor(wType).first()
                                val created = when (wType) {
                                    CustomWidgetType.BUTTON -> CustomWidget(
                                        id = newId, type = wType, binding = defaultBinding,
                                        label = defaultBinding.label, x = 0.42f, y = 0.38f, w = 0.14f, h = 0.22f,
                                        shape = WidgetShape.RECT, accent = WidgetAccent.CYAN
                                    )
                                    CustomWidgetType.SLIDER -> CustomWidget(
                                        id = newId, type = wType, binding = WidgetBinding.STEER,
                                        label = "SLIDER", x = 0.25f, y = 0.36f, w = 0.42f, h = 0.26f,
                                        shape = WidgetShape.PILL, accent = WidgetAccent.CYAN, horizontal = true
                                    )
                                    CustomWidgetType.TOUCH_ZONE -> CustomWidget(
                                        id = newId, type = wType, binding = WidgetBinding.STEER,
                                        label = "TOUCH AREA", x = 0.24f, y = 0.20f, w = 0.36f, h = 0.56f,
                                        shape = WidgetShape.RECT, accent = WidgetAccent.VIOLET
                                    )
                                    CustomWidgetType.PEDAL -> CustomWidget(
                                        id = newId, type = wType, binding = WidgetBinding.THROTTLE,
                                        label = "THROTTLE", x = 0.44f, y = 0.12f, w = 0.13f, h = 0.72f,
                                        shape = WidgetShape.RECT, accent = WidgetAccent.EMERALD,
                                        pedalMode = PedalMode.STEPPED_3.wireName
                                    )
                                    CustomWidgetType.THUMBSTICK -> CustomWidget(
                                        id = newId, type = wType, binding = WidgetBinding.LEFT_STICK,
                                        label = "L", x = 0.36f, y = 0.26f, w = 0.22f, h = 0.48f,
                                        shape = WidgetShape.ROUND, accent = WidgetAccent.CYAN
                                    )
                                    CustomWidgetType.DPAD -> CustomWidget(
                                        id = newId, type = wType, binding = WidgetBinding.DPAD_CLUSTER,
                                        label = "D-PAD", x = 0.38f, y = 0.28f, w = 0.18f, h = 0.42f,
                                        shape = WidgetShape.RECT, accent = WidgetAccent.NEUTRAL
                                    )
                                    CustomWidgetType.KEY_BUTTON -> CustomWidget(
                                        id = newId, type = wType, binding = defaultBinding,
                                        label = "W", x = 0.42f, y = 0.38f, w = 0.14f, h = 0.24f,
                                        shape = WidgetShape.RECT, accent = WidgetAccent.AMBER,
                                        keyboardKey = "w"
                                    )
                                }
                                val clamped = CustomControllerMath.clampWidget(created, gridSnap = activeLayout.gridSnap)
                                updateActiveLayout { it.copy(widgets = it.widgets + clamped) }
                                selectedWidgetId = clamped.id
                                showAddPalette = false
                                showInspector = true
                            },
                            shape = RoundedCornerShape(12.dp),
                            color = VeloColors.Elevated,
                            border = BorderStroke(1.dp, VeloColors.BorderStrong),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                                Text(wType.label, style = MaterialTheme.typography.labelLarge, color = VeloColors.Cyan)
                                Text(wType.description, style = MaterialTheme.typography.bodySmall, color = VeloColors.TextSecondary)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showAddPalette = false }) {
                    Text("Close", color = VeloColors.TextSecondary)
                }
            }
        )
    }

    if (showInspector && selectedWidget != null) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        val cur = selectedWidget
        fun patchWidget(newWidget: CustomWidget) {
            val clamped = CustomControllerMath.clampWidget(newWidget, gridSnap = activeLayout.gridSnap)
            updateActiveLayout { l -> l.copy(widgets = l.widgets.map { if (it.id == clamped.id) clamped else it }) }
        }
        // Keep the caption in sync with the chosen key unless the user typed a custom one.
        fun keyCaptionFor(old: CustomWidget, newKey: String, newMods: String): String {
            val oldDisplay = CustomControllerMath.keyboardDisplay(old)
            return if (old.label == oldDisplay || old.label.isBlank()) {
                KeyboardKeyCatalog.displaySpec(newKey, newMods)
            } else {
                old.label
            }
        }
        ModalBottomSheet(
            onDismissRequest = { showInspector = false },
            sheetState = sheetState,
            containerColor = VeloColors.SurfaceTop
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("${cur.type.label} Properties", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    TextButton(onClick = {
                        patchWidget(
                            cur.copy(
                                toggleMode = false,
                                sliderBehavior = SliderBehavior.AUTO_CENTER,
                                zoneMode = ZoneMode.ABSOLUTE,
                                pedalSteps = DEFAULT_PEDAL_STEPS,
                                sensitivity = 1.0f,
                                deadzone = 0.04f,
                                stepped = false,
                                steerStrength = 1.0f,
                                steerStepped = false,
                                steerSteps = listOf(35, 70, 100),
                                keyboardKey = "w",
                                keyboardMods = ""
                            )
                        )
                        toastMsg = "Element reset to defaults"
                    }) {
                        Text("Defaults", color = VeloColors.Amber, fontWeight = FontWeight.SemiBold)
                    }
                    TextButton(onClick = { showInspector = false }) {
                        Text("Done", color = VeloColors.Cyan, fontWeight = FontWeight.Bold)
                    }
                }

                OutlinedTextField(
                    value = cur.label,
                    onValueChange = { patchWidget(cur.copy(label = it.take(24))) },
                    label = { Text("Label") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Text("Bound Output (Button / Axis)", style = MaterialTheme.typography.labelLarge, color = VeloColors.TextSecondary)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    WidgetBinding.allowedFor(cur.type).forEach { b ->
                        val active = cur.binding == b
                        Surface(
                            onClick = {
                                val nextLabel = if (cur.label == cur.binding.label) b.label else cur.label
                                patchWidget(cur.copy(binding = b, label = nextLabel))
                            },
                            shape = RoundedCornerShape(10.dp),
                            color = if (active) VeloColors.CyanMuted else VeloColors.Elevated,
                            border = BorderStroke(1.dp, if (active) VeloColors.Cyan else VeloColors.BorderStrong)
                        ) {
                            Text(
                                text = b.label,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (active) VeloColors.Cyan else VeloColors.TextPrimary,
                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp)
                            )
                        }
                    }
                }

                // Type-specific options
                when (cur.type) {
                    CustomWidgetType.BUTTON -> {
                        if (cur.binding.isSteerButton) {
                            val pctInt = (cur.steerStrength.coerceIn(0.05f, 1.0f) * 100f).roundToInt()
                            val cleanSteerSteps = SteeringMath.sanitizePedalSteps(cur.steerSteps)
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Turn Percentage", style = MaterialTheme.typography.labelLarge, color = VeloColors.TextSecondary)
                                Text(
                                    text = if (cur.steerStepped) {
                                        cleanSteerSteps.joinToString("% / ") + "%"
                                    } else {
                                        "%$pctInt"
                                    },
                                    style = MaterialTheme.typography.labelLarge,
                                    color = VeloColors.Cyan
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                                listOf(25, 50, 75, 100).forEach { presetPct ->
                                    val active = !cur.steerStepped && pctInt == presetPct
                                    Surface(
                                        onClick = {
                                            patchWidget(
                                                cur.copy(
                                                    steerStepped = false,
                                                    steerStrength = presetPct / 100f
                                                )
                                            )
                                        },
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(10.dp),
                                        color = if (active) VeloColors.CyanMuted else VeloColors.Elevated,
                                        border = BorderStroke(1.dp, if (active) VeloColors.Cyan else VeloColors.BorderStrong)
                                    ) {
                                        Text(
                                            text = "%$presetPct",
                                            textAlign = TextAlign.Center,
                                            style = MaterialTheme.typography.labelLarge,
                                            color = if (active) VeloColors.Cyan else VeloColors.TextPrimary,
                                            modifier = Modifier.padding(vertical = 8.dp)
                                        )
                                    }
                                }
                            }
                            if (!cur.steerStepped) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Surface(
                                        onClick = {
                                            val nextPct = (pctInt - 5).coerceIn(5, 100)
                                            patchWidget(cur.copy(steerStrength = nextPct / 100f))
                                        },
                                        shape = RoundedCornerShape(10.dp),
                                        color = VeloColors.Elevated,
                                        border = BorderStroke(1.dp, VeloColors.BorderStrong),
                                        modifier = Modifier.size(40.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(Icons.Rounded.Remove, contentDescription = "Decrease 5%", tint = VeloColors.TextPrimary, modifier = Modifier.size(18.dp))
                                        }
                                    }
                                    Slider(
                                        value = pctInt.toFloat(),
                                        onValueChange = {
                                            val snapped = it.roundToInt().coerceIn(5, 100)
                                            patchWidget(cur.copy(steerStrength = snapped / 100f))
                                        },
                                        valueRange = 5f..100f,
                                        modifier = Modifier.weight(1f),
                                        colors = SliderDefaults.colors(thumbColor = VeloColors.Cyan, activeTrackColor = VeloColors.Cyan)
                                    )
                                    Surface(
                                        onClick = {
                                            val nextPct = (pctInt + 5).coerceIn(5, 100)
                                            patchWidget(cur.copy(steerStrength = nextPct / 100f))
                                        },
                                        shape = RoundedCornerShape(10.dp),
                                        color = VeloColors.Elevated,
                                        border = BorderStroke(1.dp, VeloColors.BorderStrong),
                                        modifier = Modifier.size(40.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(Icons.Rounded.Add, contentDescription = "Increase 5%", tint = VeloColors.TextPrimary, modifier = Modifier.size(18.dp))
                                        }
                                    }
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Stepped Zones", style = MaterialTheme.typography.bodyMedium)
                                    Text("Split this button into multiple turn % zones", style = MaterialTheme.typography.bodySmall, color = VeloColors.TextSecondary)
                                }
                                Switch(
                                    checked = cur.steerStepped,
                                    onCheckedChange = { patchWidget(cur.copy(steerStepped = it)) }
                                )
                            }
                            if (cur.steerStepped) {
                                val stepPresets = listOf(
                                    listOf(25, 50, 100),
                                    listOf(35, 70, 100),
                                    listOf(20, 40, 60, 100)
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                                    stepPresets.forEach { preset ->
                                        val active = cleanSteerSteps == preset
                                        Surface(
                                            onClick = { patchWidget(cur.copy(steerSteps = preset)) },
                                            modifier = Modifier.weight(1f),
                                            shape = RoundedCornerShape(10.dp),
                                            color = if (active) VeloColors.CyanMuted else VeloColors.Elevated,
                                            border = BorderStroke(1.dp, if (active) VeloColors.Cyan else VeloColors.BorderStrong)
                                        ) {
                                            Text(
                                                text = preset.joinToString("/"),
                                                textAlign = TextAlign.Center,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = if (active) VeloColors.Cyan else VeloColors.TextPrimary,
                                                modifier = Modifier.padding(vertical = 8.dp, horizontal = 4.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column {
                                    Text("Toggle Mode", style = MaterialTheme.typography.bodyMedium)
                                    Text("Stays latched while on; press again to release", style = MaterialTheme.typography.bodySmall, color = VeloColors.TextSecondary)
                                }
                                Switch(checked = cur.toggleMode, onCheckedChange = { patchWidget(cur.copy(toggleMode = it)) })
                            }
                        }
                    }
                    CustomWidgetType.KEY_BUTTON -> {
                        Text("Keyboard Key", style = MaterialTheme.typography.labelLarge, color = VeloColors.TextSecondary)
                        Text(
                            text = "Current: ${CustomControllerMath.keyboardDisplay(cur)}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = VeloColors.Cyan
                        )
                        Text("Modifiers (Ctrl/Shift/Alt/Win)", style = MaterialTheme.typography.bodySmall, color = VeloColors.TextSecondary)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            KeyboardKeyCatalog.modifiers.forEach { mod ->
                                val active = KeyboardKeyCatalog.modsList(cur.keyboardMods).contains(mod.wire)
                                Surface(
                                    onClick = {
                                        val nextMods = KeyboardKeyCatalog.normalizeMods(
                                            KeyboardKeyCatalog.modsList(cur.keyboardMods).toMutableSet()
                                                .apply { if (active) remove(mod.wire) else add(mod.wire) }
                                                .joinToString(",")
                                        )
                                        patchWidget(
                                            cur.copy(
                                                keyboardMods = nextMods,
                                                label = keyCaptionFor(cur, cur.keyboardKey, nextMods)
                                            )
                                        )
                                    },
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (active) VeloColors.CyanMuted else VeloColors.Elevated,
                                    border = BorderStroke(1.dp, if (active) VeloColors.Cyan else VeloColors.BorderStrong)
                                ) {
                                    Text(
                                        text = mod.label,
                                        textAlign = TextAlign.Center,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (active) VeloColors.Cyan else VeloColors.TextPrimary,
                                        modifier = Modifier.padding(vertical = 8.dp)
                                    )
                                }
                            }
                        }
                        Text("Key", style = MaterialTheme.typography.bodySmall, color = VeloColors.TextSecondary)
                        KeyboardKeyCatalog.keys.chunked(6).forEach { rowKeys ->
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                                rowKeys.forEach { opt ->
                                    val active = cur.keyboardKey == opt.wire
                                    Surface(
                                        onClick = {
                                            patchWidget(
                                                cur.copy(
                                                    keyboardKey = opt.wire,
                                                    label = keyCaptionFor(cur, opt.wire, cur.keyboardMods)
                                                )
                                            )
                                        },
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(10.dp),
                                        color = if (active) VeloColors.CyanMuted else VeloColors.Elevated,
                                        border = BorderStroke(1.dp, if (active) VeloColors.Cyan else VeloColors.BorderStrong)
                                    ) {
                                        Text(
                                            text = opt.label,
                                            textAlign = TextAlign.Center,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = if (active) VeloColors.Cyan else VeloColors.TextPrimary,
                                            modifier = Modifier.padding(vertical = 7.dp)
                                        )
                                    }
                                }
                                repeat(6 - rowKeys.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                        Text(
                            text = "Pick a key and combine it with modifiers (e.g. Shift+W).",
                            style = MaterialTheme.typography.bodySmall,
                            color = VeloColors.TextSecondary
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text("Toggle Mode", style = MaterialTheme.typography.bodyMedium)
                                Text("Stays latched while on; press again to release", style = MaterialTheme.typography.bodySmall, color = VeloColors.TextSecondary)
                            }
                            Switch(checked = cur.toggleMode, onCheckedChange = { patchWidget(cur.copy(toggleMode = it)) })
                        }
                    }
                    CustomWidgetType.SLIDER -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Horizontal Slider", style = MaterialTheme.typography.bodyMedium)
                            Switch(checked = cur.horizontal, onCheckedChange = { patchWidget(cur.copy(horizontal = it)) })
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Auto-center on release", style = MaterialTheme.typography.bodyMedium)
                            Switch(
                                checked = cur.sliderBehavior == SliderBehavior.AUTO_CENTER,
                                onCheckedChange = {
                                    patchWidget(cur.copy(sliderBehavior = if (it) SliderBehavior.AUTO_CENTER else SliderBehavior.STICKY))
                                }
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Snap to Steps", style = MaterialTheme.typography.bodyMedium)
                            Switch(checked = cur.stepped, onCheckedChange = { patchWidget(cur.copy(stepped = it)) })
                        }
                        if (cur.stepped) {
                            PedalStepsEditor(
                                steps = cur.pedalSteps,
                                onStepsChange = { patchWidget(cur.copy(pedalSteps = it)) }
                            )
                        }
                    }
                    CustomWidgetType.TOUCH_ZONE -> {
                        Text("Area Behavior", style = MaterialTheme.typography.labelLarge, color = VeloColors.TextSecondary)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            ZoneMode.entries.forEach { zm ->
                                val active = cur.zoneMode == zm
                                Surface(
                                    onClick = { patchWidget(cur.copy(zoneMode = zm)) },
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (active) VeloColors.CyanMuted else VeloColors.Elevated,
                                    border = BorderStroke(1.dp, if (active) VeloColors.Cyan else VeloColors.BorderStrong)
                                ) {
                                    Text(
                                        text = zm.label,
                                        textAlign = TextAlign.Center,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (active) VeloColors.Cyan else VeloColors.TextPrimary,
                                        modifier = Modifier.padding(vertical = 8.dp)
                                    )
                                }
                            }
                        }
                    }
                    CustomWidgetType.PEDAL -> {
                        Text("Pedal Mode", style = MaterialTheme.typography.labelLarge, color = VeloColors.TextSecondary)
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            PedalMode.entries.chunked(2).forEach { pair ->
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                    pair.forEach { pm ->
                                        val active = cur.pedalMode == pm.wireName
                                        Surface(
                                            onClick = { patchWidget(cur.copy(pedalMode = pm.wireName)) },
                                            modifier = Modifier.weight(1f),
                                            shape = RoundedCornerShape(10.dp),
                                            color = if (active) VeloColors.CyanMuted else VeloColors.Elevated,
                                            border = BorderStroke(1.dp, if (active) VeloColors.Cyan else VeloColors.BorderStrong)
                                        ) {
                                            Text(
                                                text = pm.shortLabel,
                                                textAlign = TextAlign.Center,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = if (active) VeloColors.Cyan else VeloColors.TextPrimary,
                                                modifier = Modifier.padding(vertical = 8.dp)
                                            )
                                        }
                                    }
                                }
                            }
                            if (cur.pedalMode == PedalMode.STEPPED_3.wireName) {
                                PedalStepsEditor(
                                    steps = cur.pedalSteps,
                                    onStepsChange = { patchWidget(cur.copy(pedalSteps = it)) }
                                )
                            }
                        }
                    }
                    else -> Unit
                }

                if (cur.type == CustomWidgetType.SLIDER || cur.type == CustomWidgetType.TOUCH_ZONE) {
                    Column {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Sensitivity", style = MaterialTheme.typography.bodySmall)
                            Text(String.format(Locale.US, "%.2fx", cur.sensitivity), style = MaterialTheme.typography.bodySmall, color = VeloColors.Cyan)
                        }
                        Slider(
                            value = cur.sensitivity,
                            onValueChange = { patchWidget(cur.copy(sensitivity = it)) },
                            valueRange = 0.5f..2.2f,
                            colors = SliderDefaults.colors(thumbColor = VeloColors.Cyan, activeTrackColor = VeloColors.Cyan)
                        )
                    }
                    Column {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Center Deadzone", style = MaterialTheme.typography.bodySmall)
                            Text("%${(cur.deadzone * 100).roundToInt()}", style = MaterialTheme.typography.bodySmall, color = VeloColors.Cyan)
                        }
                        Slider(
                            value = cur.deadzone,
                            onValueChange = { patchWidget(cur.copy(deadzone = it)) },
                            valueRange = 0f..0.20f,
                            colors = SliderDefaults.colors(thumbColor = VeloColors.Cyan, activeTrackColor = VeloColors.Cyan)
                        )
                    }
                }

                // Shape & Color
                Text("Shape & Color", style = MaterialTheme.typography.labelLarge, color = VeloColors.TextSecondary)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    WidgetShape.entries.forEach { sh ->
                        val active = cur.shape == sh
                        Surface(
                            onClick = { patchWidget(cur.copy(shape = sh)) },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp),
                            color = if (active) VeloColors.CyanMuted else VeloColors.Elevated,
                            border = BorderStroke(1.dp, if (active) VeloColors.Cyan else VeloColors.BorderStrong)
                        ) {
                            Text(
                                text = sh.label,
                                textAlign = TextAlign.Center,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (active) VeloColors.Cyan else VeloColors.TextPrimary,
                                modifier = Modifier.padding(vertical = 7.dp)
                            )
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    WidgetAccent.entries.forEach { ac ->
                        val c = accentColor(ac)
                        val active = cur.accent == ac
                        Surface(
                            onClick = { patchWidget(cur.copy(accent = ac)) },
                            shape = CircleShape,
                            color = c.copy(alpha = 0.30f),
                            border = BorderStroke(if (active) 2.5.dp else 1.dp, if (active) Color.White else c),
                            modifier = Modifier.size(34.dp)
                        ) {
                            if (active) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(Icons.Rounded.Check, contentDescription = ac.label, tint = Color.White, modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }
                }

                // Exact Width & Height sliders
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.weight(1f)) {
                        Text("Width: %${(cur.w * 100).roundToInt()}", style = MaterialTheme.typography.bodySmall)
                        Slider(
                            value = cur.w,
                            onValueChange = { patchWidget(cur.copy(w = it)) },
                            valueRange = 0.06f..0.85f
                        )
                    }
                    Column(Modifier.weight(1f)) {
                        Text("Height: %${(cur.h * 100).roundToInt()}", style = MaterialTheme.typography.bodySmall)
                        Slider(
                            value = cur.h,
                            onValueChange = { patchWidget(cur.copy(h = it)) },
                            valueRange = 0.08f..0.90f
                        )
                    }
                }

                Spacer(Modifier.height(12.dp))
            }
        }
    }

    if (showLayoutManager) {
        AlertDialog(
            onDismissRequest = { showLayoutManager = false },
            containerColor = VeloColors.SurfaceTop,
            title = { Text("Controller Layouts", fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("Active Output Mode", style = MaterialTheme.typography.labelLarge, color = VeloColors.TextSecondary)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        ControllerOutputMode.entries.forEach { om ->
                            val active = activeLayout.outputMode == om
                            Surface(
                                onClick = { updateActiveLayout { it.copy(outputMode = om) } },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(10.dp),
                                color = if (active) VeloColors.CyanMuted else VeloColors.Elevated,
                                border = BorderStroke(1.dp, if (active) VeloColors.Cyan else VeloColors.BorderStrong)
                            ) {
                                Text(
                                    text = om.label,
                                    textAlign = TextAlign.Center,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (active) VeloColors.Cyan else VeloColors.TextPrimary,
                                    modifier = Modifier.padding(vertical = 8.dp, horizontal = 6.dp)
                                )
                            }
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                        Surface(
                            onClick = {
                                saveAsText = "${activeLayout.name} Preset".take(28)
                                showSaveAsDialog = true
                            },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp),
                            color = VeloColors.CyanMuted,
                            border = BorderStroke(1.dp, VeloColors.Cyan)
                        ) {
                            Row(
                                modifier = Modifier.padding(vertical = 7.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Rounded.BookmarkAdd, contentDescription = null, tint = VeloColors.Cyan, modifier = Modifier.size(14.dp))
                                Text("Save Preset", style = MaterialTheme.typography.bodySmall, color = VeloColors.Cyan, fontWeight = FontWeight.Bold)
                            }
                        }
                        if (CustomControllerPresets.defaultById(activeLayout.id) != null) {
                            Surface(
                                onClick = { showResetConfirm = "single" },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(10.dp),
                                color = VeloColors.AmberMuted,
                                border = BorderStroke(1.dp, VeloColors.Amber)
                            ) {
                                Row(
                                    modifier = Modifier.padding(vertical = 7.dp),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.Rounded.RestartAlt, contentDescription = null, tint = VeloColors.Amber, modifier = Modifier.size(14.dp))
                                    Text("Reset to Defaults", style = MaterialTheme.typography.bodySmall, color = VeloColors.Amber, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                        Surface(
                            onClick = {
                                renameText = activeLayout.name
                                showRenameDialog = true
                            },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp),
                            color = VeloColors.Elevated,
                            border = BorderStroke(1.dp, VeloColors.BorderStrong)
                        ) {
                            Text("Rename", textAlign = TextAlign.Center, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 7.dp))
                        }
                        Surface(
                            onClick = {
                                val clone = activeLayout.copy(
                                    id = "usr_${System.currentTimeMillis()}",
                                    name = "${activeLayout.name} Copy".take(28)
                                )
                                persistLayouts(layouts + clone, clone.id)
                                toastMsg = "Layout duplicated"
                            },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp),
                            color = VeloColors.Elevated,
                            border = BorderStroke(1.dp, VeloColors.BorderStrong)
                        ) {
                            Text("Copy", textAlign = TextAlign.Center, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 7.dp))
                        }
                        Surface(
                            onClick = {
                                clipboard.setText(AnnotatedString(CustomControllerMath.encodeSingleLayout(activeLayout)))
                                toastMsg = "Layout JSON copied to clipboard"
                            },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp),
                            color = VeloColors.Elevated,
                            border = BorderStroke(1.dp, VeloColors.BorderStrong)
                        ) {
                            Text("Share", textAlign = TextAlign.Center, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 7.dp))
                        }
                        Surface(
                            onClick = {
                                importText = ""
                                showImportDialog = true
                            },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp),
                            color = VeloColors.Elevated,
                            border = BorderStroke(1.dp, VeloColors.BorderStrong)
                        ) {
                            Text("Import", textAlign = TextAlign.Center, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 7.dp))
                        }
                    }

                    Text("Saved Layouts", style = MaterialTheme.typography.labelLarge, color = VeloColors.TextSecondary)
                    layouts.forEach { item ->
                        val active = item.id == activeLayout.id
                        Surface(
                            onClick = {
                                activeLayoutId = item.id
                                client.saveActiveCustomLayoutId(item.id)
                                selectedWidgetId = null
                                showLayoutManager = false
                            },
                            shape = RoundedCornerShape(12.dp),
                            color = if (active) VeloColors.CyanMuted else VeloColors.Elevated,
                            border = BorderStroke(1.dp, if (active) VeloColors.Cyan else VeloColors.BorderStrong),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(item.name, style = MaterialTheme.typography.labelLarge, color = if (active) VeloColors.Cyan else VeloColors.TextPrimary)
                                    Text(
                                        "${item.outputMode.label} • ${item.widgets.size} widgets",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = VeloColors.TextSecondary
                                    )
                                }
                                if (layouts.size > 1) {
                                    IconButton(
                                        onClick = {
                                            val remaining = layouts.filterNot { it.id == item.id }
                                            persistLayouts(remaining, remaining.first().id)
                                        },
                                        modifier = Modifier.size(30.dp)
                                    ) {
                                        Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete", tint = VeloColors.Crimson, modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                        }
                    }

                    Text("Create from Template", style = MaterialTheme.typography.labelLarge, color = VeloColors.TextSecondary)
                    CustomControllerPresets.all.forEach { tpl ->
                        Surface(
                            onClick = {
                                val created = tpl.copy(id = "usr_${System.currentTimeMillis()}")
                                persistLayouts(layouts + created, created.id)
                                selectedWidgetId = null
                                showLayoutManager = false
                                toastMsg = "Added: ${created.name}"
                            },
                            shape = RoundedCornerShape(10.dp),
                            color = VeloColors.Surface,
                            border = BorderStroke(1.dp, VeloColors.Border),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "+ ${tpl.name}",
                                style = MaterialTheme.typography.bodySmall,
                                color = VeloColors.TextPrimary,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                            )
                        }
                    }

                    Surface(
                        onClick = { showResetConfirm = "all" },
                        shape = RoundedCornerShape(10.dp),
                        color = VeloColors.CrimsonMuted,
                        border = BorderStroke(1.dp, VeloColors.Crimson.copy(alpha = 0.6f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Rounded.RestartAlt, contentDescription = null, tint = VeloColors.Crimson, modifier = Modifier.size(16.dp))
                            Text("Restore All Default Presets", style = MaterialTheme.typography.bodySmall, color = VeloColors.Crimson, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showLayoutManager = false }) {
                    Text("Close", color = VeloColors.Cyan, fontWeight = FontWeight.Bold)
                }
            }
        )
    }

    if (showRenameDialog) {
        AlertDialog(
            onDismissRequest = { showRenameDialog = false },
            containerColor = VeloColors.SurfaceTop,
            title = { Text("Rename Layout", fontWeight = FontWeight.Bold) },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it.take(32) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    if (renameText.isNotBlank()) {
                        updateActiveLayout { it.copy(name = renameText.trim()) }
                    }
                    showRenameDialog = false
                }) {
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

    if (showImportDialog) {
        AlertDialog(
            onDismissRequest = { showImportDialog = false },
            containerColor = VeloColors.SurfaceTop,
            title = { Text("Import Layout JSON", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = importText,
                        onValueChange = { importText = it },
                        label = { Text("Shared JSON text") },
                        minLines = 3,
                        maxLines = 5,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Surface(
                        onClick = {
                            importText = clipboard.getText()?.text.orEmpty()
                        },
                        shape = RoundedCornerShape(8.dp),
                        color = VeloColors.Elevated
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(Icons.Rounded.ContentPaste, contentDescription = null, tint = VeloColors.Cyan, modifier = Modifier.size(15.dp))
                            Text("Paste from Clipboard", style = MaterialTheme.typography.bodySmall, color = VeloColors.Cyan)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val decoded = CustomControllerMath.decodeSingleLayout(importText)
                    if (decoded != null) {
                        val imported = decoded.copy(id = "usr_${System.currentTimeMillis()}")
                        persistLayouts(layouts + imported, imported.id)
                        showImportDialog = false
                        showLayoutManager = false
                        toastMsg = "Imported: ${imported.name}"
                    } else {
                        toastMsg = "Invalid layout JSON"
                    }
                }) {
                    Text("Load", color = VeloColors.Emerald, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showImportDialog = false }) {
                    Text("Cancel", color = VeloColors.TextSecondary)
                }
            }
        )
    }

    if (showSaveAsDialog) {
        AlertDialog(
            onDismissRequest = { showSaveAsDialog = false },
            containerColor = VeloColors.SurfaceTop,
            title = { Text("Save New Preset", fontWeight = FontWeight.Bold) },
            text = {
                OutlinedTextField(
                    value = saveAsText,
                    onValueChange = { saveAsText = it.take(32) },
                    label = { Text("Preset Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val clean = saveAsText.trim().ifBlank { "Custom Preset" }
                    val created = activeLayout.copy(
                        id = "usr_${System.currentTimeMillis()}",
                        name = clean
                    )
                    persistLayouts(layouts + created, created.id)
                    showSaveAsDialog = false
                    showLayoutManager = false
                    toastMsg = "Saved: $clean"
                }) {
                    Text("Save", color = VeloColors.Cyan, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showSaveAsDialog = false }) {
                    Text("Cancel", color = VeloColors.TextSecondary)
                }
            }
        )
    }

    if (showResetConfirm != null) {
        val resetMode = showResetConfirm
        val defaultMatch = CustomControllerPresets.defaultById(activeLayout.id)
        AlertDialog(
            onDismissRequest = { showResetConfirm = null },
            containerColor = VeloColors.SurfaceTop,
            title = {
                Text(
                    if (resetMode == "all") "Load Default Presets?" else "Reset Layout to Default?",
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    if (resetMode == "all") {
                        "All default templates will be restored to factory settings. Your custom layouts are kept."
                    } else {
                        "\"${activeLayout.name}\" will be reset to its factory layout."
                    }
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    if (resetMode == "all") {
                        val defaultIds = CustomControllerPresets.all.map { it.id }.toSet()
                        val customOnly = layouts.filterNot { it.id in defaultIds }
                        val restored = CustomControllerPresets.all + customOnly
                        persistLayouts(restored, CustomControllerPresets.all.first().id)
                        selectedWidgetId = null
                        toastMsg = "Default presets restored"
                    } else if (defaultMatch != null) {
                        persistLayouts(layouts.map { if (it.id == defaultMatch.id) defaultMatch else it }, defaultMatch.id)
                        selectedWidgetId = null
                        toastMsg = "Layout reset to default"
                    }
                    showResetConfirm = null
                    showLayoutManager = false
                }) {
                    Text("Reset", color = VeloColors.Amber, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetConfirm = null }) {
                    Text("Cancel", color = VeloColors.TextSecondary)
                }
            }
        )
    }

    if (showMotionSheet) {
        CustomMotionSettingsSheet(
            outputMode = activeLayout.outputMode,
            config = activeLayout.motion,
            sensor = sensor,
            onConfigChange = { nextMotion ->
                updateActiveLayout { it.copy(motion = nextMotion) }
            },
            onCenter = {
                sensor.calibrateCenter()
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                toastMsg = "Sensor centered"
            },
            onDismiss = { showMotionSheet = false }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CustomMotionSettingsSheet(
    outputMode: ControllerOutputMode,
    config: CustomMotionConfig,
    sensor: SteeringSensor,
    onConfigChange: (CustomMotionConfig) -> Unit,
    onCenter: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val capabilities = remember(sensor) { sensor.queryCapabilities() }
    val targetOptions = remember(outputMode) {
        if (outputMode == ControllerOutputMode.RACE) {
            listOf(CustomMotionTarget.STEER)
        } else {
            CustomMotionTarget.entries.filterNot { it == CustomMotionTarget.STEER }
        }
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
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Phone Motion Sensor", style = MaterialTheme.typography.titleLarge)
                    Text(
                        text = "Tilt phone to steer or aim while touch controls still override when pressed",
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
                Text("Target Axis", style = MaterialTheme.typography.labelLarge, color = VeloColors.TextSecondary)
                targetOptions.chunked(2).forEach { pair ->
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
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }

            SensorSourcePicker(
                selected = SteeringSensorSource.fromWire(config.sensorSource),
                capabilities = capabilities,
                sensor = sensor,
                showLiveMeter = config.enabled,
                onSelect = { src -> onConfigChange(config.copy(sensorSource = src.wireName)) }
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
                    Switch(
                        checked = config.invert,
                        onCheckedChange = { onConfigChange(config.copy(invert = it)) }
                    )
                }
            }

            CustomMotionSlider("Sensitivity", String.format(Locale.US, "%.2fx", config.sensitivity), config.sensitivity, 0.50f..2.00f) {
                onConfigChange(config.copy(sensitivity = it))
            }
            CustomMotionSlider("Full Tilt Angle", "${config.maxAngleDeg.roundToInt()}°", config.maxAngleDeg, 25f..90f) {
                onConfigChange(config.copy(maxAngleDeg = it))
            }
            CustomMotionSlider("Inner Deadzone", "%${(config.deadzone * 100f).roundToInt()}", config.deadzone, 0f..0.20f) {
                onConfigChange(config.copy(deadzone = it))
            }
            CustomMotionSlider("Linearity Curve", String.format(Locale.US, "%.2f", config.linearity), config.linearity, 0.70f..2.50f) {
                onConfigChange(config.copy(linearity = it))
            }
            CustomMotionSlider("Smoothing", "%${(config.smoothing * 100f).roundToInt()}", config.smoothing, 0f..0.65f) {
                onConfigChange(config.copy(smoothing = it))
            }

            Spacer(Modifier.height(14.dp))
        }
    }
}

@Composable
private fun CustomMotionSlider(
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
private fun RenderCustomWidget(
    widget: CustomWidget,
    editMode: Boolean,
    selected: Boolean,
    output: WidgetOutput,
    onOutputChange: (WidgetOutput) -> Unit,
    onKeyboardKey: (String, Boolean) -> Unit = { _, _ -> },
    onHaptic: () -> Unit
) {
    val accent = accentColor(widget.accent)
    val shape = composeShape(widget.shape)
    val curWidget by rememberUpdatedState(widget)

    when (widget.type) {
        CustomWidgetType.BUTTON -> {
            val active = output.buttonMask != 0 || abs(output.x) > 0.01f
            Surface(
                shape = shape,
                color = when {
                    active -> accent.copy(alpha = 0.28f)
                    else -> VeloColors.Surface
                },
                border = BorderStroke(
                    width = if (selected) 2.2.dp else if (active) 2.dp else 1.2.dp,
                    color = if (selected) VeloColors.Cyan else if (active) accent else VeloColors.BorderStrong
                ),
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        if (!editMode) {
                            Modifier.pointerInput(
                                widget.id,
                                widget.binding,
                                widget.toggleMode,
                                widget.steerStrength,
                                widget.steerStepped,
                                widget.steerSteps
                            ) {
                                awaitEachGesture {
                                    var wasDown = false
                                    var lastSteerOut = 0f
                                    var toggled = output.buttonMask != 0
                                    try {
                                        while (true) {
                                            val ev = awaitPointerEvent()
                                            val pressedChanges = ev.changes.filter { it.pressed }
                                            val down = pressedChanges.isNotEmpty()
                                            ev.changes.forEach { it.consume() }
                                            val binding = curWidget.binding
                                            if (binding.isSteerButton) {
                                                if (down) {
                                                    val ptr = pressedChanges.first()
                                                    val nextVal = CustomControllerMath.mapSteerButtonOutput(
                                                        touchX = ptr.position.x,
                                                        width = size.width.toFloat(),
                                                        widget = curWidget
                                                    )
                                                    if (!wasDown || (curWidget.steerStepped && abs(nextVal - lastSteerOut) > 0.01f)) {
                                                        wasDown = true
                                                        lastSteerOut = nextVal
                                                        onHaptic()
                                                    }
                                                    onOutputChange(WidgetOutput(x = nextVal))
                                                } else {
                                                    onOutputChange(WidgetOutput())
                                                    break
                                                }
                                                continue
                                            }
                                            val bit = binding.buttonBit
                                            if (curWidget.toggleMode) {
                                                if (down && !wasDown) {
                                                    wasDown = true
                                                    toggled = !toggled
                                                    onHaptic()
                                                    onOutputChange(WidgetOutput(buttonMask = if (toggled) bit else 0))
                                                } else if (!down) {
                                                    break
                                                }
                                            } else {
                                                if (down) {
                                                    if (!wasDown) {
                                                        wasDown = true
                                                        onHaptic()
                                                    }
                                                    onOutputChange(WidgetOutput(buttonMask = bit))
                                                } else {
                                                    onOutputChange(WidgetOutput(buttonMask = 0))
                                                    break
                                                }
                                            }
                                        }
                                    } finally {
                                        if (curWidget.binding.isSteerButton || !curWidget.toggleMode) {
                                            onOutputChange(WidgetOutput())
                                        }
                                    }
                                }
                            }
                        } else {
                            Modifier
                        }
                    )
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    if (widget.binding.isSteerButton && widget.steerStepped) {
                        val clean = SteeringMath.sanitizePedalSteps(widget.steerSteps)
                        val ordered = if (widget.binding == WidgetBinding.STEER_LEFT) clean.reversed() else clean
                        Row(modifier = Modifier.fillMaxSize()) {
                            ordered.forEachIndexed { idx, zonePct ->
                                val zoneActive = active && abs(abs(output.x) - zonePct / 100f) < 0.02f
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxSize()
                                        .background(if (zoneActive) accent.copy(alpha = 0.24f) else Color.Transparent)
                                        .padding(bottom = 4.dp),
                                    contentAlignment = Alignment.BottomCenter
                                ) {
                                    Text(
                                        text = "%$zonePct",
                                        fontSize = 9.sp,
                                        fontWeight = if (zoneActive) FontWeight.Bold else FontWeight.Medium,
                                        color = if (zoneActive) accent else VeloColors.TextSecondary
                                    )
                                }
                                if (idx < ordered.lastIndex) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .weight(0.01f, fill = false)
                                    )
                                }
                            }
                        }
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text(
                            text = widget.label,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = if (active) accent else VeloColors.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (widget.binding.isSteerButton && !widget.steerStepped) {
                            val pctText = "%${(widget.steerStrength.coerceIn(0.05f, 1.0f) * 100f).roundToInt()}"
                            Text(
                                text = pctText,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (active) accent else VeloColors.Cyan
                            )
                        } else if (widget.toggleMode) {
                            Text(
                                text = if (active) "LOCKED" else "LATCH",
                                fontSize = 9.sp,
                                color = if (active) accent else VeloColors.TextSecondary
                            )
                        }
                    }
                }
            }
        }

        CustomWidgetType.KEY_BUTTON -> {
            var pressed by remember(widget.id) { mutableStateOf(false) }
            Surface(
                shape = shape,
                color = if (pressed) accent.copy(alpha = 0.28f) else VeloColors.Surface,
                border = BorderStroke(
                    width = if (selected) 2.2.dp else if (pressed) 2.dp else 1.2.dp,
                    color = if (selected) VeloColors.Cyan else if (pressed) accent else VeloColors.BorderStrong
                ),
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        if (!editMode) {
                            Modifier.pointerInput(
                                widget.id,
                                widget.keyboardKey,
                                widget.keyboardMods,
                                widget.toggleMode
                            ) {
                                awaitEachGesture {
                                    var gestureDown = false
                                    try {
                                        while (true) {
                                            val ev = awaitPointerEvent()
                                            val downNow = ev.changes.any { it.pressed }
                                            ev.changes.forEach { it.consume() }
                                            val spec = CustomControllerMath.keyboardSpec(curWidget)
                                            if (curWidget.toggleMode) {
                                                if (downNow && !gestureDown) {
                                                    gestureDown = true
                                                    onHaptic()
                                                    if (pressed) {
                                                        onKeyboardKey(spec, false)
                                                        pressed = false
                                                    } else {
                                                        onKeyboardKey(spec, true)
                                                        pressed = true
                                                    }
                                                } else if (!downNow) {
                                                    break
                                                }
                                            } else {
                                                if (downNow && !gestureDown) {
                                                    gestureDown = true
                                                    onHaptic()
                                                    pressed = true
                                                    onKeyboardKey(spec, true)
                                                } else if (!downNow) {
                                                    if (gestureDown) {
                                                        onKeyboardKey(spec, false)
                                                    }
                                                    gestureDown = false
                                                    pressed = false
                                                    break
                                                }
                                            }
                                        }
                                    } finally {
                                        // Gesture cancelled (widget removed / finger slid away):
                                        // never leave a key stuck down on the PC.
                                        if (gestureDown && !curWidget.toggleMode) {
                                            onKeyboardKey(CustomControllerMath.keyboardSpec(curWidget), false)
                                            pressed = false
                                        }
                                    }
                                }
                            }
                        } else {
                            Modifier
                        }
                    )
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = widget.label,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = if (pressed) accent else VeloColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = if (widget.toggleMode) {
                            if (pressed) "ON" else "LATCH"
                        } else {
                            CustomControllerMath.keyboardDisplay(widget)
                        },
                        fontSize = 9.sp,
                        color = if (pressed) accent else VeloColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        CustomWidgetType.SLIDER -> {
            val bidir = widget.binding.isBidirectional
            val value = if (bidir) output.x else output.unit
            val pct = (value * 100f).roundToInt()

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(shape)
                    .background(VeloColors.Surface)
                    .then(
                        if (!editMode) {
                            Modifier.pointerInput(
                                widget.id,
                                widget.horizontal,
                                widget.binding,
                                widget.sliderBehavior,
                                widget.stepped,
                                widget.pedalSteps,
                                widget.sensitivity,
                                widget.deadzone
                            ) {
                                awaitEachGesture {
                                    var fired = false
                                    var lastSnap = Float.NaN
                                    while (true) {
                                        val ev = awaitPointerEvent()
                                        val ptr = ev.changes.firstOrNull { it.pressed }
                                        if (ptr == null) {
                                            if (curWidget.sliderBehavior == SliderBehavior.AUTO_CENTER) {
                                                onOutputChange(WidgetOutput())
                                            }
                                            break
                                        }
                                        ptr.consume()
                                        if (!fired) {
                                            fired = true
                                            onHaptic()
                                        }
                                        val span = if (curWidget.horizontal) size.width.toFloat() else size.height.toFloat()
                                        val pos = if (curWidget.horizontal) ptr.position.x else ptr.position.y
                                        val mapped = CustomControllerMath.mapSliderTouch(
                                            localPos = pos,
                                            span = span,
                                            horizontal = curWidget.horizontal,
                                            bidirectional = curWidget.binding.isBidirectional,
                                            deadzone = curWidget.deadzone,
                                            sensitivity = curWidget.sensitivity,
                                            stepped = curWidget.stepped,
                                            steps = curWidget.pedalSteps
                                        )
                                        if (curWidget.stepped && !lastSnap.isNaN() && mapped != lastSnap) {
                                            onHaptic()
                                        }
                                        lastSnap = mapped
                                        if (curWidget.binding.isBidirectional) {
                                            onOutputChange(WidgetOutput(x = mapped))
                                        } else {
                                            onOutputChange(WidgetOutput(unit = mapped))
                                        }
                                    }
                                }
                            }
                        } else {
                            Modifier
                        }
                    )
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val corner = if (widget.shape == WidgetShape.PILL) CornerRadius(size.minDimension / 2f) else CornerRadius(16.dp.toPx())
                    if (widget.horizontal) {
                        if (bidir) {
                            val cx = size.width / 2f
                            drawLine(Color(0x45FFFFFF), Offset(cx, 8.dp.toPx()), Offset(cx, size.height - 8.dp.toPx()), 1.5.dp.toPx())
                            if (abs(value) > 0.01f) {
                                val fillW = (size.width / 2f) * abs(value)
                                val left = if (value >= 0f) cx else cx - fillW
                                drawRect(accent.copy(alpha = 0.34f), Offset(left, 0f), Size(fillW, size.height))
                            }
                            val thumbX = ((value + 1f) * 0.5f).coerceIn(0.06f, 0.94f) * size.width
                            drawCircle(accent, radius = (size.height * 0.24f).coerceIn(10.dp.toPx(), 24.dp.toPx()), center = Offset(thumbX, size.height / 2f))
                        } else {
                            val fillW = size.width * value.coerceIn(0f, 1f)
                            if (fillW > 1f) {
                                drawRect(accent.copy(alpha = 0.34f), Offset(0f, 0f), Size(fillW, size.height))
                            }
                            val thumbX = value.coerceIn(0.06f, 0.94f) * size.width
                            drawCircle(accent, radius = (size.height * 0.24f).coerceIn(10.dp.toPx(), 24.dp.toPx()), center = Offset(thumbX, size.height / 2f))
                        }
                    } else {
                        if (bidir) {
                            val cy = size.height / 2f
                            drawLine(Color(0x45FFFFFF), Offset(8.dp.toPx(), cy), Offset(size.width - 8.dp.toPx(), cy), 1.5.dp.toPx())
                            if (abs(value) > 0.01f) {
                                val fillH = (size.height / 2f) * abs(value)
                                val top = if (value >= 0f) cy - fillH else cy
                                drawRect(accent.copy(alpha = 0.34f), Offset(0f, top), Size(size.width, fillH))
                            }
                            val thumbY = (1f - (value + 1f) * 0.5f).coerceIn(0.06f, 0.94f) * size.height
                            drawCircle(accent, radius = (size.width * 0.24f).coerceIn(10.dp.toPx(), 24.dp.toPx()), center = Offset(size.width / 2f, thumbY))
                        } else {
                            val fillH = size.height * value.coerceIn(0f, 1f)
                            if (fillH > 1f) {
                                drawRect(accent.copy(alpha = 0.34f), Offset(0f, size.height - fillH), Size(size.width, fillH))
                            }
                            val thumbY = (1f - value).coerceIn(0.06f, 0.94f) * size.height
                            drawCircle(accent, radius = (size.width * 0.24f).coerceIn(10.dp.toPx(), 24.dp.toPx()), center = Offset(size.width / 2f, thumbY))
                        }
                    }
                    drawRoundRect(
                        color = if (selected) VeloColors.Cyan else if (abs(value) > 0.02f) accent else VeloColors.BorderStrong,
                        style = Stroke(width = if (selected) 2.2.dp.toPx() else 1.8.dp.toPx()),
                        cornerRadius = corner
                    )
                }
                Row(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 6.dp, start = 10.dp, end = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(widget.label, style = MaterialTheme.typography.bodySmall, color = VeloColors.TextSecondary, fontWeight = FontWeight.Bold)
                    Text(if (pct > 0 && bidir) "+%$pct" else "%$pct", style = MaterialTheme.typography.labelLarge, color = accent, fontWeight = FontWeight.Bold)
                }
            }
        }

        CustomWidgetType.TOUCH_ZONE -> {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(18.dp))
                    .background(VeloColors.Surface)
                    .then(
                        if (!editMode) {
                            Modifier.pointerInput(widget.id, widget.zoneMode, widget.sensitivity, widget.deadzone) {
                                awaitEachGesture {
                                    var anchorX = 0f
                                    var anchorY = 0f
                                    var anchored = false
                                    while (true) {
                                        val ev = awaitPointerEvent()
                                        val ptr = ev.changes.firstOrNull { it.pressed }
                                        if (ptr == null) {
                                            onOutputChange(WidgetOutput())
                                            break
                                        }
                                        ptr.consume()
                                        if (!anchored) {
                                            anchored = true
                                            anchorX = ptr.position.x
                                            anchorY = ptr.position.y
                                            onHaptic()
                                        }
                                        val (nx, ny) = CustomControllerMath.mapTouchZone(
                                            posX = ptr.position.x,
                                            posY = ptr.position.y,
                                            width = size.width.toFloat(),
                                            height = size.height.toFloat(),
                                            anchorX = anchorX,
                                            anchorY = anchorY,
                                            mode = curWidget.zoneMode,
                                            deadzone = curWidget.deadzone,
                                            sensitivity = curWidget.sensitivity
                                        )
                                        onOutputChange(WidgetOutput(x = nx, y = if (curWidget.binding.is2DStick) ny else 0f))
                                    }
                                }
                            }
                        } else {
                            Modifier
                        }
                    )
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val cx = size.width / 2f
                    val cy = size.height / 2f
                    drawLine(Color(0x28FFFFFF), Offset(cx, 12.dp.toPx()), Offset(cx, size.height - 12.dp.toPx()), 1.dp.toPx())
                    if (widget.binding.is2DStick) {
                        drawLine(Color(0x28FFFFFF), Offset(12.dp.toPx(), cy), Offset(size.width - 12.dp.toPx(), cy), 1.dp.toPx())
                    }
                    val dotX = cx + output.x * (size.width * 0.42f)
                    val dotY = cy - (if (widget.binding.is2DStick) output.y else 0f) * (size.height * 0.42f)
                    drawCircle(accent.copy(alpha = 0.28f), radius = 24.dp.toPx(), center = Offset(dotX, dotY))
                    drawCircle(accent, radius = 9.dp.toPx(), center = Offset(dotX, dotY))
                    drawRoundRect(
                        color = if (selected) VeloColors.Cyan else if (abs(output.x) > 0.02f || abs(output.y) > 0.02f) accent else VeloColors.BorderStrong,
                        style = Stroke(width = if (selected) 2.2.dp.toPx() else 1.8.dp.toPx()),
                        cornerRadius = CornerRadius(18.dp.toPx())
                    )
                }
                Text(
                    text = "${widget.label} (${(output.x * 100f).roundToInt()}%)",
                    style = MaterialTheme.typography.bodySmall,
                    color = VeloColors.TextSecondary,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 8.dp)
                )
            }
        }

        CustomWidgetType.PEDAL -> {
            val pMode = PedalMode.fromWire(widget.pedalMode)
            val cleanSteps = remember(widget.pedalSteps) { SteeringMath.sanitizePedalSteps(widget.pedalSteps) }
            val pct = (output.unit * 100f).roundToInt()
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(18.dp))
                    .background(VeloColors.Surface)
                    .then(
                        if (!editMode) {
                            Modifier.pointerInput(widget.id, pMode, cleanSteps) {
                                awaitEachGesture {
                                    var firedInitial = false
                                    var lastStepped = -1f
                                    while (true) {
                                        val ev = awaitPointerEvent()
                                        val ptr = ev.changes.firstOrNull { it.pressed }
                                        if (ptr == null) {
                                            onOutputChange(WidgetOutput())
                                            break
                                        }
                                        ptr.consume()
                                        if (!firedInitial) {
                                            firedInitial = true
                                            onHaptic()
                                        }
                                        val v = SteeringMath.mapPedalTouch(ptr.position.y, size.height.toFloat(), pMode, cleanSteps)
                                        if (pMode == PedalMode.STEPPED_3) {
                                            if (lastStepped >= 0f && v != lastStepped) onHaptic()
                                            lastStepped = v
                                        }
                                        onOutputChange(WidgetOutput(unit = v))
                                    }
                                }
                            }
                        } else {
                            Modifier
                        }
                    )
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val fillH = size.height * output.unit.coerceIn(0f, 1f)
                    if (fillH > 1f) {
                        if (pMode == PedalMode.ANALOG_DOWN || pMode == PedalMode.DIGITAL) {
                            drawRect(
                                brush = Brush.verticalGradient(listOf(accent.copy(alpha = 0.28f), accent.copy(alpha = 0.78f))),
                                topLeft = Offset(0f, 0f),
                                size = Size(size.width, fillH)
                            )
                        } else {
                            drawRect(
                                brush = Brush.verticalGradient(listOf(accent.copy(alpha = 0.78f), accent.copy(alpha = 0.28f))),
                                topLeft = Offset(0f, size.height - fillH),
                                size = Size(size.width, fillH)
                            )
                        }
                    }
                    if (pMode == PedalMode.STEPPED_3) {
                        val n = cleanSteps.size
                        for (i in 1 until n) {
                            val y = size.height * i / n.toFloat()
                            drawLine(Color(0x45FFFFFF), Offset(8.dp.toPx(), y), Offset(size.width - 8.dp.toPx(), y), 1.3.dp.toPx())
                        }
                    }
                    drawRoundRect(
                        color = if (selected) VeloColors.Cyan else if (output.unit > 0f) accent else VeloColors.BorderStrong,
                        style = Stroke(width = if (selected) 2.2.dp.toPx() else 1.8.dp.toPx()),
                        cornerRadius = CornerRadius(18.dp.toPx())
                    )
                }
                if (pMode == PedalMode.STEPPED_3) {
                    Column(modifier = Modifier.fillMaxSize()) {
                        cleanSteps.reversed().forEach { bandPct ->
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth()
                                    .padding(horizontal = 8.dp),
                                contentAlignment = Alignment.CenterEnd
                            ) {
                                Text(
                                    text = "%$bandPct",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = if (pct == bandPct) Color.White else VeloColors.TextSecondary.copy(alpha = 0.65f)
                                )
                            }
                        }
                    }
                }
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(widget.label, style = MaterialTheme.typography.labelLarge, color = accent, fontWeight = FontWeight.Bold)
                        Text("%$pct", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    }
                    Text(
                        text = if (pMode == PedalMode.STEPPED_3) cleanSteps.joinToString("/") else pMode.shortLabel,
                        fontSize = 10.sp,
                        color = VeloColors.TextSecondary
                    )
                }
            }
        }

        CustomWidgetType.THUMBSTICK -> {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        if (!editMode) {
                            Modifier.pointerInput(widget.id) {
                                awaitEachGesture {
                                    while (true) {
                                        val ev = awaitPointerEvent()
                                        val ptr = ev.changes.firstOrNull { it.pressed }
                                        if (ptr == null) {
                                            onOutputChange(WidgetOutput())
                                            break
                                        }
                                        ptr.consume()
                                        val maxR = (minOf(size.width, size.height) / 2f) * 0.72f
                                        val (nx, ny) = CustomControllerMath.mapThumbstick(
                                            dx = ptr.position.x - size.width / 2f,
                                            dy = ptr.position.y - size.height / 2f,
                                            maxRadius = maxR
                                        )
                                        onOutputChange(WidgetOutput(x = nx, y = ny))
                                    }
                                }
                            }
                        } else {
                            Modifier
                        }
                    ),
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val radius = size.minDimension / 2f - 4.dp.toPx()
                    val center = Offset(size.width / 2f, size.height / 2f)
                    drawCircle(VeloColors.Surface, radius = radius, center = center)
                    drawCircle(
                        color = if (selected) VeloColors.Cyan else VeloColors.BorderStrong,
                        radius = radius,
                        center = center,
                        style = Stroke(width = if (selected) 2.2.dp.toPx() else 1.8.dp.toPx())
                    )
                    val travel = radius * 0.62f
                    val knob = Offset(center.x + output.x * travel, center.y - output.y * travel)
                    drawCircle(accent.copy(alpha = 0.25f), radius = radius * 0.42f, center = knob)
                    drawCircle(accent, radius = radius * 0.34f, center = knob)
                }
                Text(widget.label, style = MaterialTheme.typography.labelLarge, color = VeloColors.TextSecondary)
            }
        }

        CustomWidgetType.DPAD -> {
            val mask = output.buttonMask
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = VeloColors.Surface,
                border = BorderStroke(if (selected) 2.2.dp else 1.4.dp, if (selected) VeloColors.Cyan else VeloColors.BorderStrong),
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        if (!editMode) {
                            Modifier.pointerInput(widget.id) {
                                awaitEachGesture {
                                    var prevMask = 0
                                    while (true) {
                                        val ev = awaitPointerEvent()
                                        val ptr = ev.changes.firstOrNull { it.pressed }
                                        if (ptr == null) {
                                            onOutputChange(WidgetOutput())
                                            break
                                        }
                                        ptr.consume()
                                        val m = CustomControllerMath.mapDpadTouch(
                                            ptr.position.x,
                                            ptr.position.y,
                                            size.width.toFloat(),
                                            size.height.toFloat()
                                        )
                                        if (m != prevMask && m != 0) onHaptic()
                                        prevMask = m
                                        onOutputChange(WidgetOutput(buttonMask = m))
                                    }
                                }
                            }
                        } else {
                            Modifier
                        }
                    )
            ) {
                Box(modifier = Modifier.fillMaxSize().padding(8.dp)) {
                    Text(
                        "▲",
                        color = if ((mask and XInputButtons.DPAD_UP) != 0) accent else VeloColors.TextSecondary,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.align(Alignment.TopCenter)
                    )
                    Text(
                        "▼",
                        color = if ((mask and XInputButtons.DPAD_DOWN) != 0) accent else VeloColors.TextSecondary,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.align(Alignment.BottomCenter)
                    )
                    Text(
                        "◀",
                        color = if ((mask and XInputButtons.DPAD_LEFT) != 0) accent else VeloColors.TextSecondary,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.align(Alignment.CenterStart)
                    )
                    Text(
                        "▶",
                        color = if ((mask and XInputButtons.DPAD_RIGHT) != 0) accent else VeloColors.TextSecondary,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.align(Alignment.CenterEnd)
                    )
                    Text(
                        widget.label,
                        style = MaterialTheme.typography.bodySmall,
                        color = VeloColors.TextSecondary,
                        modifier = Modifier.align(Alignment.Center)
                    )
                }
            }
        }
    }
}
