package com.velodeck.app.features

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.velodeck.app.core.RemoteDesktopConfig
import com.velodeck.app.core.TouchpadConfig
import com.velodeck.app.ui.theme.VeloColors
import java.util.Locale
import kotlin.math.roundToInt

private val RESOLUTION_OPTIONS: List<Triple<String, Int, Int>> = listOf(
    Triple("480p", 854, 480),
    Triple("540p", 960, 540),
    Triple("720p", 1280, 720),
    Triple("900p", 1600, 900),
    Triple("1080p", 1920, 1080)
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RemoteDesktopSettingsSheet(
    tpConfig: TouchpadConfig,
    rdConfig: RemoteDesktopConfig,
    onTpConfigChange: (TouchpadConfig) -> Unit,
    onRdConfigChange: (RemoteDesktopConfig) -> Unit,
    onResetHud: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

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
            Text("Remote Desktop Settings", style = MaterialTheme.typography.titleLarge)

            // Default start mode
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Default Start Mode", style = MaterialTheme.typography.labelLarge, color = VeloColors.TextSecondary)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ChoiceChip(
                        label = "Control PC",
                        selected = !rdConfig.defaultViewOnly,
                        modifier = Modifier.weight(1f),
                        onClick = { onRdConfigChange(rdConfig.copy(defaultViewOnly = false)) }
                    )
                    ChoiceChip(
                        label = "View Only",
                        selected = rdConfig.defaultViewOnly,
                        modifier = Modifier.weight(1f),
                        onClick = { onRdConfigChange(rdConfig.copy(defaultViewOnly = true)) }
                    )
                }
            }

            // PC Audio
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Stream PC Audio", style = MaterialTheme.typography.bodyMedium)
                    Text("Play Windows sound on your phone while viewing PC.", style = MaterialTheme.typography.bodySmall, color = VeloColors.TextSecondary)
                }
                Switch(
                    checked = rdConfig.pcAudioEnabled,
                    onCheckedChange = { onRdConfigChange(rdConfig.copy(pcAudioEnabled = it)) }
                )
            }

            HorizontalDivider(color = VeloColors.Border)

            // Stream quality & auto default
            Text("Stream Quality (Saved as Default)", style = MaterialTheme.typography.titleSmall, color = VeloColors.Cyan, fontWeight = FontWeight.SemiBold)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Auto Quality by Default", style = MaterialTheme.typography.bodyMedium)
                    Text("Automatically lower resolution/FPS on high latency.", style = MaterialTheme.typography.bodySmall, color = VeloColors.TextSecondary)
                }
                Switch(
                    checked = rdConfig.defaultAutoQuality,
                    onCheckedChange = { onRdConfigChange(rdConfig.copy(defaultAutoQuality = it)) }
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Resolution", style = MaterialTheme.typography.labelLarge, color = VeloColors.TextSecondary)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    RESOLUTION_OPTIONS.forEach { (label, w, h) ->
                        ChoiceChip(
                            label = label,
                            selected = rdConfig.defaultWidth == w && rdConfig.defaultHeight == h,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                onRdConfigChange(
                                    rdConfig.copy(
                                        defaultWidth = w,
                                        defaultHeight = h
                                    )
                                )
                            }
                        )
                    }
                }
            }

            Column {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Target FPS", style = MaterialTheme.typography.bodyMedium)
                    Text("${rdConfig.defaultFps} FPS", style = MaterialTheme.typography.labelLarge, color = VeloColors.Cyan)
                }
                Slider(
                    value = rdConfig.defaultFps.toFloat(),
                    onValueChange = {
                        onRdConfigChange(rdConfig.copy(defaultFps = it.roundToInt().coerceIn(10, 60)))
                    },
                    valueRange = 10f..60f,
                    colors = SliderDefaults.colors(thumbColor = VeloColors.Cyan, activeTrackColor = VeloColors.Cyan)
                )
            }

            Column {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Image Quality (JPEG)", style = MaterialTheme.typography.bodyMedium)
                    Text("%${rdConfig.defaultQuality}", style = MaterialTheme.typography.labelLarge, color = VeloColors.Cyan)
                }
                Slider(
                    value = rdConfig.defaultQuality.toFloat(),
                    onValueChange = {
                        onRdConfigChange(rdConfig.copy(defaultQuality = it.roundToInt().coerceIn(40, 92)))
                    },
                    valueRange = 40f..92f,
                    colors = SliderDefaults.colors(thumbColor = VeloColors.Cyan, activeTrackColor = VeloColors.Cyan)
                )
            }

            HorizontalDivider(color = VeloColors.Border)

            // Floating HUD customization
            Text("Floating Toolbar (HUD)", style = MaterialTheme.typography.titleSmall, color = VeloColors.Cyan, fontWeight = FontWeight.SemiBold)
            Column {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Toolbar Size", style = MaterialTheme.typography.bodyMedium)
                    Text("%${(rdConfig.hudScale * 100f).roundToInt()}", style = MaterialTheme.typography.labelLarge, color = VeloColors.Cyan)
                }
                Slider(
                    value = rdConfig.hudScale,
                    onValueChange = {
                        onRdConfigChange(rdConfig.copy(hudScale = ((it * 20f).roundToInt() / 20f).coerceIn(0.65f, 1.45f)))
                    },
                    valueRange = 0.65f..1.45f,
                    colors = SliderDefaults.colors(thumbColor = VeloColors.Cyan, activeTrackColor = VeloColors.Cyan)
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Drag the handle on the toolbar to move it anywhere.", style = MaterialTheme.typography.bodySmall, color = VeloColors.TextSecondary, modifier = Modifier.weight(1f))
                TextButton(onClick = onResetHud) {
                    Text("Reset HUD", color = VeloColors.Amber, fontWeight = FontWeight.SemiBold)
                }
            }

            HorizontalDivider(color = VeloColors.Border)

            // Cursor & Touchpad settings
            Text("Pointer & Scrolling", style = MaterialTheme.typography.titleSmall, color = VeloColors.Cyan, fontWeight = FontWeight.SemiBold)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Cursor Display (Mouse Mode)", style = MaterialTheme.typography.labelLarge, color = VeloColors.TextSecondary)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(
                        "phone" to "Phone 120Hz",
                        "auto" to "Auto",
                        "pc" to "PC Native"
                    ).forEach { (modeKey, modeLabel) ->
                        ChoiceChip(
                            label = modeLabel,
                            selected = rdConfig.cursorMode == modeKey,
                            modifier = Modifier.weight(1f),
                            onClick = { onRdConfigChange(rdConfig.copy(cursorMode = modeKey)) }
                        )
                    }
                }
                Text(
                    text = when (rdConfig.cursorMode) {
                        "phone" -> "Draws a sharp 120 Hz pointer on the phone (PC frame cursor off — no double cursor)."
                        "auto" -> "Shows Windows' real cursor and draws a fallback arrow if Windows hides it."
                        else -> "Shows only Windows' native cursor composited inside the video stream."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = VeloColors.TextSecondary
                )
            }
            Column {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Pointer Speed", style = MaterialTheme.typography.bodyMedium)
                    Text(String.format(Locale.US, "%.1f×", tpConfig.mouseSens), style = MaterialTheme.typography.labelLarge, color = VeloColors.Cyan)
                }
                Slider(
                    value = tpConfig.mouseSens,
                    onValueChange = { onTpConfigChange(tpConfig.copy(mouseSens = it)) },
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
                    Text("Slow drags aim precisely; fast flicks cross the screen.", style = MaterialTheme.typography.bodySmall, color = VeloColors.TextSecondary)
                }
                Switch(
                    checked = tpConfig.acceleration,
                    onCheckedChange = { onTpConfigChange(tpConfig.copy(acceleration = it)) }
                )
            }
            Column {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Scroll Speed", style = MaterialTheme.typography.bodyMedium)
                    Text(String.format(Locale.US, "%.1f×", tpConfig.scrollSens), style = MaterialTheme.typography.labelLarge, color = VeloColors.Cyan)
                }
                Slider(
                    value = tpConfig.scrollSens,
                    onValueChange = { onTpConfigChange(tpConfig.copy(scrollSens = it)) },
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
                    Text("Scrolls the page in the direction your finger moves.", style = MaterialTheme.typography.bodySmall, color = VeloColors.TextSecondary)
                }
                Switch(
                    checked = tpConfig.naturalScroll,
                    onCheckedChange = { onTpConfigChange(tpConfig.copy(naturalScroll = it)) }
                )
            }

            Spacer(Modifier.height(14.dp))
        }
    }
}

@Composable
private fun ChoiceChip(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = if (selected) VeloColors.CyanMuted else VeloColors.Elevated,
        border = BorderStroke(1.dp, if (selected) VeloColors.Cyan else VeloColors.BorderStrong),
        modifier = modifier.height(44.dp)
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 4.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = if (selected) VeloColors.Cyan else VeloColors.TextPrimary,
                maxLines = 1
            )
        }
    }
}
