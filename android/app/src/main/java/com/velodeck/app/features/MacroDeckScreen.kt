package com.velodeck.app.features

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Calculate
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.ScreenshotMonitor
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.ViewCarousel
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import com.velodeck.app.core.ConnectionClient
import com.velodeck.app.ui.components.VeloActionToast
import com.velodeck.app.ui.components.VeloBackdrop
import com.velodeck.app.ui.components.VeloGlassCard
import com.velodeck.app.ui.components.VeloScreenHeader
import com.velodeck.app.ui.components.VeloSectionLabel
import com.velodeck.app.ui.theme.VeloColors
import kotlinx.coroutines.delay

private data class DeckAction(
    val title: String,
    val icon: ImageVector,
    val accent: Color,
    val onTrigger: () -> Unit
)

@Composable
fun MacroDeckScreen(
    client: ConnectionClient,
    onBack: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    var toastState by remember { mutableStateOf<Pair<String, Color>?>(null) }
    val shutdownTimer by client.shutdownTimer.collectAsStateWithLifecycle()
    var remainingSec by remember { mutableIntStateOf(0) }
    var customHoursText by remember { mutableStateOf("") }
    var customMinutesText by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        client.requestShutdownStatus()
    }

    LaunchedEffect(shutdownTimer) {
        remainingSec = shutdownTimer.currentRemainingSeconds()
        while (shutdownTimer.active && remainingSec > 0) {
            delay(1000L)
            remainingSec = shutdownTimer.currentRemainingSeconds()
        }
    }

    LaunchedEffect(toastState) {
        if (toastState != null) {
            delay(1600)
            toastState = null
        }
    }

    LaunchedEffect(Unit) {
        client.remoteClipboard.collect { txt ->
            if (txt.isNotEmpty()) {
                clipboard.setText(AnnotatedString(txt))
                toastState = "PC clipboard copied to phone" to VeloColors.Cyan
            } else {
                toastState = "PC clipboard is empty" to VeloColors.Amber
            }
        }
    }

    LaunchedEffect(Unit) {
        client.actionFeedback.collect { msg ->
            toastState = msg to VeloColors.Emerald
        }
    }

    val mediaActions = listOf(
        DeckAction("Vol -", Icons.AutoMirrored.Rounded.VolumeDown, VeloColors.Cyan) { client.sendKeyCombo("vol_down") },
        DeckAction("Mute", Icons.AutoMirrored.Rounded.VolumeOff, VeloColors.Amber) { client.sendKeyCombo("vol_mute") },
        DeckAction("Vol +", Icons.AutoMirrored.Rounded.VolumeUp, VeloColors.Cyan) { client.sendKeyCombo("vol_up") },
        DeckAction("Previous", Icons.Rounded.FastRewind, VeloColors.Emerald) { client.sendKeyCombo("media_prev") },
        DeckAction("Play/Pause", Icons.Rounded.PlayArrow, VeloColors.Emerald) { client.sendKeyCombo("media_play") },
        DeckAction("Next", Icons.Rounded.FastForward, VeloColors.Emerald) { client.sendKeyCombo("media_next") }
    )

    val systemActions = listOf(
        DeckAction("Mic", Icons.Rounded.MicOff, VeloColors.Crimson) { client.sendKeyCombo("mic_mute") },
        DeckAction("Screenshot", Icons.Rounded.ScreenshotMonitor, VeloColors.Cyan) { client.sendKeyCombo("screenshot") },
        DeckAction("Task Mgr.", Icons.Rounded.Memory, VeloColors.Amber) { client.sendKeyCombo("task_manager") },
        DeckAction("Desktop", Icons.Rounded.DesktopWindows, VeloColors.Cobalt) { client.sendKeyCombo("win_d") },
        DeckAction("Windows", Icons.Rounded.ViewCarousel, VeloColors.Violet) { client.sendKeyCombo("win_tab") },
        DeckAction("Lock PC", Icons.Rounded.Lock, VeloColors.Crimson) { client.sendSystemAction("lock_pc") }
    )

    val appActions = listOf(
        DeckAction("Steam", Icons.Rounded.SportsEsports, VeloColors.Cyan) { client.sendSystemAction("open_steam") },
        DeckAction("Browser", Icons.Rounded.Public, VeloColors.Emerald) { client.sendSystemAction("open_browser") },
        DeckAction("Explorer", Icons.Rounded.FolderOpen, VeloColors.Amber) { client.sendSystemAction("open_explorer") },
        DeckAction("Calculator", Icons.Rounded.Calculate, VeloColors.Cobalt) { client.sendSystemAction("open_calc") },
        DeckAction("Notepad", Icons.Rounded.EditNote, VeloColors.Violet) { client.sendSystemAction("open_notepad") },
        DeckAction("Settings", Icons.Rounded.Settings, VeloColors.TextSecondary) { client.sendSystemAction("open_settings") }
    )

    fun fire(action: DeckAction) {
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        action.onTrigger()
        toastState = "${action.title} sent" to action.accent
    }

    VeloBackdrop(accent = VeloColors.Violet) {
        Box(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical))
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                VeloScreenHeader(
                    title = "Macro Deck",
                    subtitle = "PC media, system and app shortcuts",
                    onBack = onBack
                )

                DeckSection("Media & Sound", mediaActions, ::fire)
                DeckSection("System & Streaming", systemActions, ::fire)
                DeckSection("Quick Apps", appActions, ::fire)

                VeloSectionLabel("Clipboard & Timer (Optional)")
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    VeloGlassCard(
                        onClick = {
                            val clip = clipboard.getText()?.text.orEmpty()
                            if (clip.isNotBlank()) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                client.sendClipboardText(clip)
                            } else {
                                toastState = "Phone clipboard is empty" to VeloColors.Amber
                            }
                        },
                        accent = VeloColors.Cyan,
                        cornerRadius = 16.dp,
                        modifier = Modifier
                            .weight(1f)
                            .height(64.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)
                        ) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = null, tint = VeloColors.Cyan, modifier = Modifier.size(18.dp))
                            Text("Send Clipboard to PC", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                    VeloGlassCard(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            client.requestClipboardText()
                        },
                        accent = VeloColors.Emerald,
                        cornerRadius = 16.dp,
                        modifier = Modifier
                            .weight(1f)
                            .height(64.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)
                        ) {
                            Icon(Icons.Rounded.ContentPaste, contentDescription = null, tint = VeloColors.Emerald, modifier = Modifier.size(18.dp))
                            Text("Get PC Clipboard", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }

                VeloGlassCard(cornerRadius = 16.dp) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(Icons.Rounded.Schedule, contentDescription = null, tint = VeloColors.Amber, modifier = Modifier.size(16.dp))
                                Text("PC Shutdown Timer", style = MaterialTheme.typography.labelLarge, color = VeloColors.TextSecondary)
                            }
                            if (remainingSec > 0) {
                                Text(
                                    text = formatShutdownCountdown(remainingSec),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = VeloColors.Amber
                                )
                            }
                        }

                        if (remainingSec > 0) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = VeloColors.AmberMuted,
                                border = BorderStroke(1.dp, VeloColors.Amber.copy(alpha = 0.65f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "Shutdown scheduled",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = VeloColors.Amber
                                        )
                                        Text(
                                            text = "${formatShutdownCountdown(remainingSec)} remaining",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = VeloColors.TextPrimary
                                        )
                                    }
                                    Surface(
                                        onClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            client.sendShutdownTimer(0)
                                        },
                                        shape = RoundedCornerShape(10.dp),
                                        color = VeloColors.Elevated,
                                        border = BorderStroke(1.dp, VeloColors.Crimson.copy(alpha = 0.6f)),
                                        modifier = Modifier.height(44.dp)
                                    ) {
                                        Box(
                                            contentAlignment = Alignment.Center,
                                            modifier = Modifier.padding(horizontal = 14.dp)
                                        ) {
                                            Text(
                                                text = "Cancel",
                                                style = MaterialTheme.typography.labelLarge,
                                                color = VeloColors.Crimson
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        val presets = listOf(
                            listOf(5 to "5m", 15 to "15m", 30 to "30m"),
                            listOf(60 to "1h", 120 to "2h", 240 to "4h")
                        )
                        presets.forEach { rowPresets ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                rowPresets.forEach { (mins, label) ->
                                    Surface(
                                        onClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            client.sendShutdownTimer(mins)
                                        },
                                        shape = RoundedCornerShape(10.dp),
                                        color = VeloColors.Elevated,
                                        border = BorderStroke(1.dp, VeloColors.BorderStrong),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(44.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Text(
                                                text = label,
                                                style = MaterialTheme.typography.labelLarge,
                                                color = VeloColors.TextPrimary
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
                                value = customHoursText,
                                onValueChange = { next ->
                                    customHoursText = next.filter { it.isDigit() }.take(3)
                                },
                                label = { Text("Hours") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = VeloColors.Amber,
                                    unfocusedBorderColor = VeloColors.BorderStrong,
                                    focusedLabelColor = VeloColors.Amber
                                ),
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = customMinutesText,
                                onValueChange = { next ->
                                    customMinutesText = next.filter { it.isDigit() }.take(4)
                                },
                                label = { Text("Minutes") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = VeloColors.Amber,
                                    unfocusedBorderColor = VeloColors.BorderStrong,
                                    focusedLabelColor = VeloColors.Amber
                                ),
                                modifier = Modifier.weight(1f)
                            )
                            Surface(
                                onClick = {
                                    val hrs = customHoursText.toIntOrNull() ?: 0
                                    val mins = customMinutesText.toIntOrNull() ?: 0
                                    val total = hrs * 60 + mins
                                    if (total in 1..10080) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        client.sendShutdownTimer(total)
                                        customHoursText = ""
                                        customMinutesText = ""
                                    } else {
                                        toastState = "Enter 1 to 10080 minutes (max 7 days)" to VeloColors.Amber
                                    }
                                },
                                shape = RoundedCornerShape(12.dp),
                                color = VeloColors.AmberMuted,
                                border = BorderStroke(1.dp, VeloColors.Amber),
                                modifier = Modifier.height(54.dp)
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier.padding(horizontal = 14.dp)
                                ) {
                                    Text(
                                        text = "Set",
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold,
                                        color = VeloColors.Amber
                                    )
                                }
                            }
                        }

                        if (remainingSec <= 0) {
                            Surface(
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    client.sendShutdownTimer(0)
                                },
                                shape = RoundedCornerShape(10.dp),
                                color = VeloColors.Elevated,
                                border = BorderStroke(1.dp, VeloColors.Crimson.copy(alpha = 0.45f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(44.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(
                                        text = "Cancel Scheduled Shutdown",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = VeloColors.Crimson
                                    )
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(24.dp))
            }

            VeloActionToast(
                message = toastState?.first,
                accent = toastState?.second ?: VeloColors.Cyan,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .safeDrawingPadding()
                    .padding(bottom = 14.dp)
            )
        }
    }
}

private fun formatShutdownCountdown(totalSeconds: Int): String {
    val s = totalSeconds.coerceAtLeast(0)
    val hrs = s / 3600
    val mins = (s % 3600) / 60
    val secs = s % 60
    return String.format(java.util.Locale.US, "%02d:%02d:%02d", hrs, mins, secs)
}

@Composable
private fun DeckSection(
    title: String,
    items: List<DeckAction>,
    onPress: (DeckAction) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        VeloSectionLabel(title)
        items.chunked(3).forEach { rowItems ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                rowItems.forEach { item ->
                    VeloGlassCard(
                        onClick = { onPress(item) },
                        accent = item.accent,
                        cornerRadius = 18.dp,
                        modifier = Modifier
                            .weight(1f)
                            .height(92.dp)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterVertically)
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = item.accent.copy(alpha = 0.16f),
                                border = BorderStroke(1.dp, item.accent.copy(alpha = 0.36f)),
                                modifier = Modifier.size(38.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = item.icon,
                                        contentDescription = null,
                                        tint = item.accent,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                            Text(
                                text = item.title,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold,
                                color = VeloColors.TextPrimary,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }
    }
}
