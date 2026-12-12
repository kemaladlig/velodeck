package com.velodeck.app.features

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.automirrored.rounded.KeyboardReturn
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.velodeck.app.core.ConnectionClient
import com.velodeck.app.core.MonitorInfo
import com.velodeck.app.core.TouchpadConfig
import com.velodeck.app.ui.theme.VeloColors
import java.util.Locale

@Composable
fun PcKeyboardBar(
    client: ConnectionClient,
    modifier: Modifier = Modifier,
    visible: Boolean = true,
    onClose: (() -> Unit)? = null
) {
    val haptic = LocalHapticFeedback.current
    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val heldMods = remember { mutableStateMapOf<String, Boolean>() }
    var keyboardScale by rememberSaveable { mutableFloatStateOf(0.9f) }
    var dragX by rememberSaveable { mutableIntStateOf(0) }
    var dragY by rememberSaveable { mutableIntStateOf(0) }
    var panelSize by remember { mutableStateOf(IntSize.Zero) }
    var shifted by remember { mutableStateOf(false) }
    var symbols by remember { mutableStateOf(false) }
    var showMore by remember { mutableStateOf(false) }
    var useMiniKeyboard by rememberSaveable { mutableStateOf(client.useMiniRemoteKeyboard()) }
    var liveText by rememberSaveable { mutableStateOf("") }

    fun releaseModifiers() {
        listOf("ctrl", "alt", "shift", "win").forEach { key ->
            if (heldMods[key] == true) {
                heldMods[key] = false
                client.sendKeyAction(key, "up")
            }
        }
    }

    DisposableEffect(visible) {
        if (!visible) releaseModifiers()
        onDispose { releaseModifiers() }
    }

    LaunchedEffect(visible, useMiniKeyboard) {
        if (visible && !useMiniKeyboard) {
            withFrameNanos { }
            focusRequester.requestFocus()
            keyboardController?.show()
        } else {
            keyboardController?.hide()
            focusManager.clearFocus()
        }
    }

    if (visible) {
        BoxWithConstraints(
            modifier = modifier
                .fillMaxSize()
                .then(if (useMiniKeyboard) Modifier else Modifier.imePadding())
        ) {
            val panelWidth = maxWidth * if (useMiniKeyboard) 0.96f else 0.99f
            val parentWidthPx = constraints.maxWidth
            val parentHeightPx = constraints.maxHeight
            Box(Modifier.fillMaxSize()) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = VeloColors.Canvas.copy(alpha = 0.96f),
                    border = BorderStroke(1.dp, VeloColors.BorderStrong),
                    modifier = Modifier
                        .width(panelWidth)
                        .align(Alignment.BottomCenter)
                        .offset {
                            val maxX = ((parentWidthPx - panelSize.width) / 2).coerceAtLeast(0)
                            val maxY = (parentHeightPx - panelSize.height).coerceAtLeast(0)
                            IntOffset(dragX.coerceIn(-maxX, maxX), -dragY.coerceIn(0, maxY))
                        }
                        .onGloballyPositioned { panelSize = it.size }
                ) {
                    Column(
                        modifier = Modifier.padding(
                            horizontal = (10 * keyboardScale).dp,
                            vertical = (8 * keyboardScale).dp
                        ),
                        verticalArrangement = Arrangement.spacedBy((5 * keyboardScale).dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Drag",
                                style = MaterialTheme.typography.labelLarge,
                                color = VeloColors.Cyan,
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(8.dp))
                                    .pointerInput(Unit) {
                                        detectDragGestures { change, amount ->
                                            change.consume()
                                            dragX += amount.x.toInt()
                                            dragY -= amount.y.toInt()
                                        }
                                    }
                            )
                            KeyboardModeButton(
                                label = "Mini",
                                selected = useMiniKeyboard,
                                onClick = {
                                    useMiniKeyboard = true
                                    client.setMiniRemoteKeyboard(true)
                                }
                            )
                            KeyboardModeButton(
                                label = "Android",
                                selected = !useMiniKeyboard,
                                onClick = {
                                    useMiniKeyboard = false
                                    client.setMiniRemoteKeyboard(false)
                                }
                            )
                            if (useMiniKeyboard) {
                                IconButton(
                                    onClick = { keyboardScale = (keyboardScale - 0.05f).coerceAtLeast(0.65f) },
                                    modifier = Modifier.size(34.dp)
                                ) {
                                    Icon(Icons.Rounded.Remove, contentDescription = "Shrink keyboard", tint = VeloColors.TextPrimary)
                                }
                                Text(
                                    text = "${(keyboardScale * 100).toInt()}%",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = VeloColors.TextSecondary
                                )
                                IconButton(
                                    onClick = { keyboardScale = (keyboardScale + 0.05f).coerceAtMost(1.1f) },
                                    modifier = Modifier.size(34.dp)
                                ) {
                                    Icon(Icons.Rounded.Add, contentDescription = "Enlarge keyboard", tint = VeloColors.TextPrimary)
                                }
                            }
                            IconButton(
                                onClick = { showMore = !showMore },
                                modifier = Modifier.size(34.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.MoreHoriz,
                                    contentDescription = if (showMore) "Hide extra keys" else "More keys",
                                    tint = VeloColors.TextPrimary
                                )
                            }
                            if (onClose != null) {
                                IconButton(onClick = onClose, modifier = Modifier.size(34.dp)) {
                                    Icon(Icons.Rounded.Close, contentDescription = "Hide keyboard", tint = VeloColors.TextSecondary)
                                }
                            }
                        }

                        if (useMiniKeyboard) {
                            if (symbols) {
                                KeyboardCharacterRow("1234567890", keyboardScale) { sendKeyboardCharacter(client, it, false) }
                                KeyboardCharacterRow("@#$%&-+()", keyboardScale) { sendKeyboardCharacter(client, it, false) }
                                KeyboardCharacterRow("ğüşiöç", keyboardScale, shifted) {
                                    sendKeyboardCharacter(client, it, shifted)
                                    shifted = false
                                }
                            } else {
                                KeyboardCharacterRow("qwertyuıopğü", keyboardScale, shifted) {
                                    sendKeyboardCharacter(client, it, shifted)
                                    shifted = false
                                }
                                KeyboardCharacterRow("asdfghjklşi", keyboardScale, shifted) {
                                    sendKeyboardCharacter(client, it, shifted)
                                    shifted = false
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                                    KeyboardKey("⇧", Modifier.weight(1.4f).height((42 * keyboardScale).dp), shifted, "Shift") {
                                        shifted = !shifted
                                    }
                                    "zxcvbnmöç".forEach { character ->
                                        KeyboardKey(
                                            if (shifted) character.toString().uppercase(TURKISH_LOCALE) else character.toString(),
                                            Modifier.weight(1f).height((42 * keyboardScale).dp)
                                        ) {
                                            sendKeyboardCharacter(client, character, shifted)
                                            shifted = false
                                        }
                                    }
                                    KeyboardKey(
                                        "⌫",
                                        Modifier.weight(1.4f).height((42 * keyboardScale).dp),
                                        accessibilityLabel = "Backspace"
                                    ) {
                                        client.sendKeyAction("backspace", "tap")
                                    }
                                }
                            }

                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                                KeyboardKey(if (symbols) "ABC" else "?123", Modifier.weight(1.3f).height((42 * keyboardScale).dp)) {
                                    symbols = !symbols
                                }
                                KeyboardKey(",", Modifier.weight(0.8f).height((42 * keyboardScale).dp)) {
                                    client.sendKeyText(",")
                                }
                                KeyboardKey("Space", Modifier.weight(4f).height((42 * keyboardScale).dp)) {
                                    client.sendKeyText(" ")
                                    shifted = false
                                }
                                KeyboardKey(".", Modifier.weight(0.8f).height((42 * keyboardScale).dp)) {
                                    client.sendKeyText(".")
                                }
                                KeyboardKey(
                                    "↵",
                                    Modifier.weight(1f).height((42 * keyboardScale).dp),
                                    accessibilityLabel = "Enter"
                                ) {
                                    client.sendKeyAction("enter", "tap")
                                    releaseModifiers()
                                }
                            }
                        } else {
                            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                listOf("ctrl" to "Ctrl", "alt" to "Alt", "shift" to "Shift", "win" to "Win").forEach { (id, label) ->
                                    val held = heldMods[id] == true
                                    Surface(
                                        onClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            val next = !held
                                            heldMods[id] = next
                                            client.sendKeyAction(id, if (next) "down" else "up")
                                        },
                                        modifier = Modifier.weight(1f).height(36.dp),
                                        shape = RoundedCornerShape(8.dp),
                                        color = if (held) VeloColors.CyanMuted else VeloColors.Surface,
                                        border = BorderStroke(1.dp, if (held) VeloColors.Cyan else VeloColors.Border)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Text(label, style = MaterialTheme.typography.labelMedium, color = if (held) VeloColors.Cyan else VeloColors.TextPrimary)
                                        }
                                    }
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                OutlinedTextField(
                                    value = liveText,
                                    onValueChange = { next ->
                                        val common = liveText.commonPrefixWith(next).length
                                        val deleted = liveText.length - common
                                        val added = next.substring(common)
                                        repeat(deleted) { client.sendKeyAction("backspace", "tap") }
                                        if (added.isNotEmpty()) client.sendKeyText(added)
                                        liveText = if (next.length > 48) next.takeLast(12) else next
                                    },
                                    placeholder = { Text("Type on PC...", maxLines = 1) },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                    keyboardActions = KeyboardActions(onDone = {
                                        client.sendKeyAction("enter", "tap")
                                        liveText = ""
                                        releaseModifiers()
                                    }),
                                    modifier = Modifier
                                        .weight(1f)
                                        .focusRequester(focusRequester)
                                        .onPreviewKeyEvent { event ->
                                            if (
                                                event.type == KeyEventType.KeyDown &&
                                                event.key == Key.Backspace &&
                                                liveText.isEmpty()
                                            ) {
                                                client.sendKeyAction("backspace", "tap")
                                                true
                                            } else {
                                                false
                                            }
                                        },
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedBorderColor = VeloColors.Cyan,
                                        unfocusedBorderColor = VeloColors.BorderStrong,
                                        focusedTextColor = VeloColors.TextPrimary,
                                        unfocusedTextColor = VeloColors.TextPrimary
                                    )
                                )
                                IconButton(onClick = {
                                    client.sendKeyAction("backspace", "tap")
                                    if (liveText.isNotEmpty()) liveText = liveText.dropLast(1)
                                }) {
                                    Icon(Icons.AutoMirrored.Rounded.Backspace, contentDescription = "Delete", tint = VeloColors.TextSecondary)
                                }
                                IconButton(onClick = {
                                    client.sendKeyAction("enter", "tap")
                                    liveText = ""
                                    releaseModifiers()
                                }) {
                                    Icon(Icons.AutoMirrored.Rounded.KeyboardReturn, contentDescription = "Enter", tint = VeloColors.Cyan)
                                }
                            }
                        }

                        if (showMore) {
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                KeyActionChip("Esc") { client.sendKeyAction("escape", "tap"); releaseModifiers() }
                                KeyActionChip("Tab") { client.sendKeyAction("tab", "tap"); releaseModifiers() }
                                KeyActionChip("Del") { client.sendKeyAction("delete", "tap"); releaseModifiers() }
                                KeyActionChip("←") { client.sendKeyAction("left", "tap"); releaseModifiers() }
                                KeyActionChip("↑") { client.sendKeyAction("up", "tap"); releaseModifiers() }
                                KeyActionChip("↓") { client.sendKeyAction("down", "tap"); releaseModifiers() }
                                KeyActionChip("→") { client.sendKeyAction("right", "tap"); releaseModifiers() }
                                KeyActionChip("Copy") { client.sendKeyCombo("copy") }
                                KeyActionChip("Paste") { client.sendKeyCombo("paste") }
                                KeyActionChip("Undo") { client.sendKeyCombo("undo") }
                                KeyActionChip("Select All") { client.sendKeyCombo("select_all") }
                                KeyActionChip("Alt+Tab") { client.sendKeyCombo("alt_tab") }
                                KeyActionChip("Win+Tab") { client.sendKeyCombo("win_tab") }
                                KeyActionChip("Win+D") { client.sendKeyCombo("win_d") }
                                KeyActionChip("F5") { client.sendKeyAction("f5", "tap") }
                                KeyActionChip("F11") { client.sendKeyAction("f11", "tap") }
                                KeyActionChip("Alt+F4") { client.sendKeyCombo("alt_f4") }
                            }
                        }
                    }
                }
            }
        }
    }
}

private val TURKISH_LOCALE: Locale = Locale.forLanguageTag("tr-TR")

internal fun keyboardCharacterText(character: Char, uppercase: Boolean): String =
    if (uppercase) character.toString().uppercase(TURKISH_LOCALE) else character.toString()

private fun sendKeyboardCharacter(
    client: ConnectionClient,
    character: Char,
    uppercase: Boolean
) {
    client.sendKeyText(keyboardCharacterText(character, uppercase))
}

@Composable
private fun KeyboardModeButton(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(8.dp),
        color = if (selected) VeloColors.CyanMuted else VeloColors.Surface,
        border = BorderStroke(1.dp, if (selected) VeloColors.Cyan else VeloColors.Border),
        modifier = Modifier.height(32.dp)
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 8.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = if (selected) VeloColors.Cyan else VeloColors.TextPrimary
            )
        }
    }
}

@Composable
private fun KeyboardCharacterRow(
    characters: String,
    scale: Float,
    uppercase: Boolean = false,
    onCharacter: (Char) -> Unit
) {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        characters.forEach { character ->
            KeyboardKey(
                if (uppercase) character.toString().uppercase(TURKISH_LOCALE) else character.toString(),
                Modifier.weight(1f).height((42 * scale).dp)
            ) {
                onCharacter(character)
            }
        }
    }
}

@Composable
private fun KeyboardKey(
    label: String,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    accessibilityLabel: String? = null,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        modifier = if (accessibilityLabel == null) modifier else modifier.semantics {
            contentDescription = accessibilityLabel
        },
        shape = RoundedCornerShape(8.dp),
        color = if (active) VeloColors.CyanMuted else VeloColors.Surface,
        border = BorderStroke(1.dp, if (active) VeloColors.Cyan else VeloColors.Border)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                textAlign = TextAlign.Center,
                fontWeight = FontWeight.SemiBold,
                color = if (active) VeloColors.Cyan else VeloColors.TextPrimary
            )
        }
    }
}

@Composable
private fun KeyActionChip(label: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = Modifier.height(38.dp),
        shape = RoundedCornerShape(9.dp),
        color = VeloColors.Surface,
        border = BorderStroke(1.dp, VeloColors.Border)
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 12.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.SemiBold,
                color = VeloColors.TextPrimary
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TouchpadSettingsSheet(
    config: TouchpadConfig,
    monitors: List<MonitorInfo> = emptyList(),
    showCursorMap: Boolean = false,
    onConfigChange: (TouchpadConfig) -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = VeloColors.Surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text("Cursor & Touchpad Settings", style = MaterialTheme.typography.titleLarge)

            Column {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Pointer Speed", style = MaterialTheme.typography.bodyMedium)
                    Text(String.format("%.1f×", config.mouseSens), style = MaterialTheme.typography.labelLarge, color = VeloColors.Cyan)
                }
                Slider(
                    value = config.mouseSens,
                    onValueChange = { onConfigChange(config.copy(mouseSens = it)) },
                    valueRange = 0.4f..3.0f,
                    colors = SliderDefaults.colors(thumbColor = VeloColors.Cyan, activeTrackColor = VeloColors.Cyan)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Precision Acceleration", style = MaterialTheme.typography.bodyMedium)
                    Text("Slow drags aim precisely; fast flicks cross the screen.", style = MaterialTheme.typography.bodySmall)
                }
                Switch(
                    checked = config.acceleration,
                    onCheckedChange = { onConfigChange(config.copy(acceleration = it)) }
                )
            }

            Column {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Scroll Speed", style = MaterialTheme.typography.bodyMedium)
                    Text(String.format("%.1f×", config.scrollSens), style = MaterialTheme.typography.labelLarge, color = VeloColors.Cyan)
                }
                Slider(
                    value = config.scrollSens,
                    onValueChange = { onConfigChange(config.copy(scrollSens = it)) },
                    valueRange = 0.3f..3.0f,
                    colors = SliderDefaults.colors(thumbColor = VeloColors.Cyan, activeTrackColor = VeloColors.Cyan)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Natural Scrolling (Inverted)", style = MaterialTheme.typography.bodyMedium)
                    Text("Scrolls the page in the direction your finger moves.", style = MaterialTheme.typography.bodySmall)
                }
                Switch(
                    checked = config.naturalScroll,
                    onCheckedChange = { onConfigChange(config.copy(naturalScroll = it)) }
                )
            }

            if (showCursorMap) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("PC Cursor Map", style = MaterialTheme.typography.bodyMedium)
                        Text("Shows where the real mouse cursor is on screen.", style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(
                        checked = config.showRemoteCursor,
                        onCheckedChange = { onConfigChange(config.copy(showRemoteCursor = it)) }
                    )
                }

                if (config.showRemoteCursor && monitors.size > 1) {
                    Text("Cursor Monitor", style = MaterialTheme.typography.labelLarge, color = VeloColors.TextSecondary)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        monitors.forEach { mon ->
                            val active = config.cursorMonitor == mon.index
                            Surface(
                                onClick = { onConfigChange(config.copy(cursorMonitor = mon.index)) },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(42.dp),
                                shape = RoundedCornerShape(10.dp),
                                color = if (active) VeloColors.CyanMuted else VeloColors.Elevated,
                                border = BorderStroke(1.dp, if (active) VeloColors.Cyan else VeloColors.BorderStrong)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(
                                        text = "M${mon.index} · ${mon.width}×${mon.height}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (active) VeloColors.Cyan else VeloColors.TextPrimary
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Text(
                "Tip: double tap + drag = move window/file • 2-finger tap = right click • 3 fingers down/up = Desktop / Tasks.",
                style = MaterialTheme.typography.bodySmall
            )
            Spacer(Modifier.height(14.dp))
        }
    }
}
