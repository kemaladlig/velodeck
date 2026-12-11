package com.velodeck.app.features

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.automirrored.rounded.KeyboardReturn
import androidx.compose.material.icons.rounded.Close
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
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.velodeck.app.core.ConnectionClient
import com.velodeck.app.core.MonitorInfo
import com.velodeck.app.core.TouchpadConfig
import com.velodeck.app.ui.theme.VeloColors

@Composable
fun PcKeyboardBar(
    client: ConnectionClient,
    modifier: Modifier = Modifier,
    onClose: (() -> Unit)? = null
) {
    val haptic = LocalHapticFeedback.current
    var liveText by remember { mutableStateOf("") }
    val heldMods = remember { mutableStateMapOf<String, Boolean>() }
    val focusRequester = remember { FocusRequester() }

    fun releaseModifiers() {
        listOf("ctrl", "alt", "shift", "win").forEach { key ->
            if (heldMods[key] == true) {
                heldMods[key] = false
                client.sendKeyAction(key, "up")
            }
        }
    }

    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }

    DisposableEffect(Unit) {
        onDispose { releaseModifiers() }
    }

    Surface(
        shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp),
        color = VeloColors.Canvas.copy(alpha = 0.96f),
        border = BorderStroke(1.dp, VeloColors.BorderStrong),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Sticky modifier row + optional close button
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                listOf("ctrl" to "Ctrl", "alt" to "Alt", "shift" to "Shift", "win" to "Win").forEach { (id, label) ->
                    val held = heldMods[id] == true
                    Surface(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            val next = !held
                            heldMods[id] = next
                            client.sendKeyAction(id, if (next) "down" else "up")
                        },
                        modifier = Modifier
                            .weight(1f)
                            .height(38.dp),
                        shape = RoundedCornerShape(9.dp),
                        color = if (held) VeloColors.CyanMuted else VeloColors.Surface,
                        border = BorderStroke(1.dp, if (held) VeloColors.Cyan else VeloColors.Border)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelLarge,
                                color = if (held) VeloColors.Cyan else VeloColors.TextPrimary
                            )
                        }
                    }
                }
                if (onClose != null) {
                    IconButton(onClick = onClose, modifier = Modifier.size(38.dp)) {
                        Icon(
                            Icons.Rounded.Close,
                            contentDescription = "Klavyeyi Kapat",
                            tint = VeloColors.TextSecondary
                        )
                    }
                }
            }

            // Live-typing row (concise placeholder + auto-focus + empty backspace forwarding)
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
                        if (added.isNotEmpty()) {
                            client.sendKeyText(added)
                        }
                        liveText = if (next.length > 48) next.takeLast(12) else next
                    },
                    placeholder = { Text("Yaz...", maxLines = 1) },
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
                        .onPreviewKeyEvent { keyEvent ->
                            if (keyEvent.type == KeyEventType.KeyDown &&
                                keyEvent.key == Key.Backspace &&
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
                    Icon(Icons.AutoMirrored.Rounded.Backspace, contentDescription = "Sil", tint = VeloColors.TextSecondary)
                }
                IconButton(onClick = {
                    client.sendKeyAction("enter", "tap")
                    liveText = ""
                    releaseModifiers()
                }) {
                    Icon(Icons.AutoMirrored.Rounded.KeyboardReturn, contentDescription = "Enter", tint = VeloColors.Cyan)
                }
            }

            // Scrollable PC special keys + arrow keys + shortcuts
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                KeyActionChip("Esc") { client.sendKeyAction("escape", "tap"); releaseModifiers() }
                KeyActionChip("Tab") { client.sendKeyAction("tab", "tap"); releaseModifiers() }
                KeyActionChip("Del") { client.sendKeyAction("delete", "tap"); releaseModifiers() }
                KeyActionChip("←") { client.sendKeyAction("left", "tap"); releaseModifiers() }
                KeyActionChip("↑") { client.sendKeyAction("up", "tap"); releaseModifiers() }
                KeyActionChip("↓") { client.sendKeyAction("down", "tap"); releaseModifiers() }
                KeyActionChip("→") { client.sendKeyAction("right", "tap"); releaseModifiers() }
                KeyActionChip("Kopyala") { client.sendKeyCombo("copy") }
                KeyActionChip("Yapıştır") { client.sendKeyCombo("paste") }
                KeyActionChip("Geri Al") { client.sendKeyCombo("undo") }
                KeyActionChip("Tümünü Seç") { client.sendKeyCombo("select_all") }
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
            Text("İmleç ve Touchpad Ayarları", style = MaterialTheme.typography.titleLarge)

            Column {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Fare Hızı", style = MaterialTheme.typography.bodyMedium)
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
                    Text("Hassas İvme (Precision)", style = MaterialTheme.typography.bodyMedium)
                    Text("Yavaş kaydırınca milimetrik nişan, hızlı kaydırınca ekranı geçer.", style = MaterialTheme.typography.bodySmall)
                }
                Switch(
                    checked = config.acceleration,
                    onCheckedChange = { onConfigChange(config.copy(acceleration = it)) }
                )
            }

            Column {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Kaydırma Hızı (Scroll)", style = MaterialTheme.typography.bodyMedium)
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
                    Text("Doğal Kaydırma (Ters Scroll)", style = MaterialTheme.typography.bodyMedium)
                    Text("Sayfayı parmağının gittiği yöne doğru kaydırır.", style = MaterialTheme.typography.bodySmall)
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
                        Text("PC İmleç Haritası", style = MaterialTheme.typography.bodyMedium)
                        Text("Gerçek fare imlecinin ekrandaki yerini canlı gösterir.", style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(
                        checked = config.showRemoteCursor,
                        onCheckedChange = { onConfigChange(config.copy(showRemoteCursor = it)) }
                    )
                }

                if (config.showRemoteCursor && monitors.size > 1) {
                    Text("İmleç Monitörü", style = MaterialTheme.typography.labelLarge, color = VeloColors.TextSecondary)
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
                "İpucu: Çift dokun + sürükle = pencere/dosya taşıma • 2 parmak dokun = sağ tık • 3 parmak aşağı/yukarı = Masaüstü / Görevler.",
                style = MaterialTheme.typography.bodySmall
            )
            Spacer(Modifier.height(14.dp))
        }
    }
}
