package com.velodeck.app.features

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.velodeck.app.core.AudioSessionInfo
import com.velodeck.app.core.ConnectionClient
import com.velodeck.app.ui.components.VeloBackdrop
import com.velodeck.app.ui.components.VeloGlassCard
import com.velodeck.app.ui.components.VeloScreenHeader
import com.velodeck.app.ui.components.VeloSectionLabel
import com.velodeck.app.ui.theme.VeloColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.math.roundToInt

@Composable
fun VolumeMixerScreen(
    client: ConnectionClient,
    onBack: () -> Unit
) {
    val mixerState by client.audioMixer.collectAsStateWithLifecycle()
    val haptic = LocalHapticFeedback.current
    var activeDragKey by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        while (isActive) {
            if (activeDragKey == null) {
                client.requestAudioMixer()
            }
            delay(2500)
        }
    }

    VeloBackdrop(accent = VeloColors.Violet) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical))
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            VeloScreenHeader(
                title = "Volume Mixer",
                subtitle = "Per-app Windows audio",
                onBack = onBack,
                trailing = {
                    Surface(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            client.requestAudioMixer()
                        },
                        shape = RoundedCornerShape(12.dp),
                        color = VeloColors.Elevated,
                        border = BorderStroke(1.dp, VeloColors.BorderStrong),
                        modifier = Modifier.size(44.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "Refresh",
                                tint = VeloColors.Cyan,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            )

            val state = mixerState
            if (state == null) {
                VeloGlassCard(cornerRadius = 18.dp) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = VeloColors.Cyan)
                        Text("Loading PC audio sessions...", style = MaterialTheme.typography.bodyMedium, color = VeloColors.TextPrimary)
                    }
                }
            } else if (!state.available) {
                VeloGlassCard(accent = VeloColors.Amber, cornerRadius = 18.dp) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text("Volume mixer unavailable", style = MaterialTheme.typography.titleMedium, color = VeloColors.Amber)
                        Text(
                            "Default Windows audio output was not found or sessions are inaccessible.",
                            style = MaterialTheme.typography.bodySmall,
                            color = VeloColors.TextSecondary
                        )
                    }
                }
            } else {
                // Master Volume Card
                MixerChannelCard(
                    channelId = "master",
                    title = "Master Volume (PC)",
                    subtitle = "Windows master output",
                    volume = state.masterVolume,
                    muted = state.masterMuted,
                    active = true,
                    accent = VeloColors.Cyan,
                    isDragging = activeDragKey == "master",
                    onDragStateChange = { dragging ->
                        activeDragKey = if (dragging) "master" else null
                    },
                    onVolumeSend = { vol -> client.setMasterAudio(volume = vol) },
                    onToggleMute = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        client.setMasterAudio(muted = !state.masterMuted)
                    }
                )

                // Quick Media Transport Strip
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    MediaTransportPill("Previous", Icons.Rounded.FastRewind, Modifier.weight(1f)) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        client.sendKeyCombo("media_prev")
                    }
                    MediaTransportPill("Play/Pause", Icons.Rounded.PlayArrow, Modifier.weight(1.2f), accent = VeloColors.Emerald) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        client.sendKeyCombo("media_play")
                    }
                    MediaTransportPill("Next", Icons.Rounded.FastForward, Modifier.weight(1f)) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        client.sendKeyCombo("media_next")
                    }
                }

                VeloSectionLabel("Applications (${state.sessions.size})")

                if (state.sessions.isEmpty()) {
                    VeloGlassCard(cornerRadius = 18.dp) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(Icons.Rounded.GraphicEq, contentDescription = null, tint = VeloColors.TextSecondary, modifier = Modifier.size(28.dp))
                            Text("No active audio sessions", style = MaterialTheme.typography.titleMedium, color = VeloColors.TextPrimary)
                            Text(
                                "Apps appear here while they play audio.",
                                style = MaterialTheme.typography.bodySmall,
                                color = VeloColors.TextSecondary
                            )
                        }
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        state.sessions.forEach { session: AudioSessionInfo ->
                            val accent = when {
                                session.isSystem -> VeloColors.Amber
                                session.active -> VeloColors.Emerald
                                else -> VeloColors.Violet
                            }
                            MixerChannelCard(
                                channelId = session.id,
                                title = session.name,
                                subtitle = if (session.active) "Playing" else session.exe,
                                volume = session.volume,
                                muted = session.muted,
                                active = session.active,
                                accent = accent,
                                isDragging = activeDragKey == session.id,
                                onDragStateChange = { dragging ->
                                    activeDragKey = if (dragging) session.id else null
                                },
                                onVolumeSend = { vol -> client.setAppAudio(session.id, volume = vol) },
                                onToggleMute = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    client.setAppAudio(session.id, muted = !session.muted)
                                }
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(20.dp))
        }
    }
}

@Composable
private fun MixerChannelCard(
    channelId: String,
    title: String,
    subtitle: String,
    volume: Float,
    muted: Boolean,
    active: Boolean,
    accent: Color,
    isDragging: Boolean,
    onDragStateChange: (Boolean) -> Unit,
    onVolumeSend: (Float) -> Unit,
    onToggleMute: () -> Unit
) {
    var localVol by remember(channelId) { mutableFloatStateOf(volume) }
    var lastSendMs by remember(channelId) { mutableLongStateOf(0L) }

    LaunchedEffect(volume, isDragging) {
        if (!isDragging) {
            localVol = volume
        }
    }

    val displayPct = (localVol * 100f).roundToInt()

    VeloGlassCard(accent = if (muted) VeloColors.Crimson else accent, cornerRadius = 18.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(11.dp),
                    color = accent.copy(alpha = 0.16f),
                    border = BorderStroke(1.dp, accent.copy(alpha = 0.40f)),
                    modifier = Modifier.size(38.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = title.take(1).uppercase(),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = accent
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (active) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(VeloColors.Emerald)
                            )
                        }
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = VeloColors.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = VeloColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = if (muted) "MUTED" else "%$displayPct",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = if (muted) VeloColors.Crimson else accent
                )
                Surface(
                    onClick = onToggleMute,
                    shape = RoundedCornerShape(12.dp),
                    color = if (muted) VeloColors.CrimsonMuted else VeloColors.Elevated,
                    border = BorderStroke(1.dp, if (muted) VeloColors.Crimson else VeloColors.BorderStrong),
                    modifier = Modifier.size(44.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (muted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                            contentDescription = if (muted) "Unmute" else "Mute",
                            tint = if (muted) VeloColors.Crimson else accent,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            Slider(
                value = localVol,
                onValueChange = { next ->
                    onDragStateChange(true)
                    localVol = next
                    val now = System.currentTimeMillis()
                    if (now - lastSendMs >= 50L) {
                        lastSendMs = now
                        onVolumeSend(next)
                    }
                },
                onValueChangeFinished = {
                    onVolumeSend(localVol)
                    onDragStateChange(false)
                },
                valueRange = 0f..1f,
                colors = SliderDefaults.colors(
                    thumbColor = if (muted) VeloColors.TextSecondary else accent,
                    activeTrackColor = if (muted) VeloColors.TextSecondary else accent,
                    inactiveTrackColor = VeloColors.Elevated
                )
            )
        }
    }
}

@Composable
private fun MediaTransportPill(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    modifier: Modifier = Modifier,
    accent: Color = VeloColors.Cyan,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = VeloColors.SurfaceTop,
        border = BorderStroke(1.dp, VeloColors.BorderStrong),
        modifier = modifier.height(48.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(18.dp))
            Text(label, style = MaterialTheme.typography.labelLarge, color = VeloColors.TextPrimary, maxLines = 1)
        }
    }
}
