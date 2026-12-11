package com.velodeck.app.features

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Monitor
import androidx.compose.material.icons.rounded.MonitorHeart
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.velodeck.app.core.ConnectionClient
import com.velodeck.app.core.ConnectionStatus
import com.velodeck.app.core.DeckMode
import com.velodeck.app.core.PhoneFileProvider
import com.velodeck.app.ui.components.VeloActionToast
import com.velodeck.app.ui.components.VeloBackdrop
import com.velodeck.app.ui.components.VeloBrandBadge
import com.velodeck.app.ui.components.VeloGlassCard
import com.velodeck.app.ui.components.VeloSectionLabel
import com.velodeck.app.ui.components.VeloStatusPill
import com.velodeck.app.ui.theme.VeloColors
import kotlinx.coroutines.delay

@Composable
fun HomeScreen(
    client: ConnectionClient,
    status: ConnectionStatus,
    onOpenMode: (DeckMode) -> Unit
) {
    val pingMs by client.pingMs.collectAsStateWithLifecycle()
    val phoneFsPermRequested by client.phoneFsPermissionRequested.collectAsStateWithLifecycle()
    val resumeMode by client.lastMode.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val connected = status as? ConnectionStatus.Connected
    val haptic = LocalHapticFeedback.current
    var showDisconnectConfirm by remember { mutableStateOf(false) }
    var toastMsg by remember { mutableStateOf<String?>(null) }
    val homeScroll = rememberSaveable(saver = ScrollState.Saver) { ScrollState(0) }

    LaunchedEffect(toastMsg) {
        if (toastMsg != null) {
            delay(1400)
            toastMsg = null
        }
    }

    VeloBackdrop(accent = VeloColors.Cyan) {
        Box(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical))
                    .verticalScroll(homeScroll)
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        VeloBrandBadge(size = 40.dp)
                        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            Text(
                                text = "VeloDeck",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = connected?.pcName ?: "PC Bağlı",
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        VeloStatusPill(
                            text = "${connected?.transport?.uppercase() ?: "LAN"} • $pingMs ms",
                            dotColor = VeloColors.Emerald,
                            pulsing = true
                        )
                        Surface(
                            onClick = { showDisconnectConfirm = true },
                            shape = RoundedCornerShape(12.dp),
                            color = VeloColors.CrimsonMuted,
                            border = BorderStroke(1.dp, VeloColors.Crimson.copy(alpha = 0.45f)),
                            modifier = Modifier.size(40.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.PowerSettingsNew,
                                    contentDescription = "Bağlantıyı Kes",
                                    tint = VeloColors.Crimson,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }

                // Hero Featured Module
                if (phoneFsPermRequested && !PhoneFileProvider.hasStoragePermission(context)) {
                    StorageAccessBanner(
                        onlyWhenMissing = true,
                        onGranted = { client.clearPhoneFsPermissionRequest() }
                    )
                }

                val resume = resumeMode
                if (resume != null) {
                    Surface(
                        onClick = { onOpenMode(resume) },
                        shape = RoundedCornerShape(14.dp),
                        color = VeloColors.CyanMuted,
                        border = BorderStroke(1.dp, VeloColors.Cyan.copy(alpha = 0.45f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PlayArrow,
                                contentDescription = null,
                                tint = VeloColors.Cyan,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = "Devam Et",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = VeloColors.Cyan
                            )
                            Text(
                                text = homeModeLabel(resume),
                                style = MaterialTheme.typography.bodySmall,
                                color = VeloColors.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Icon(
                                imageVector = Icons.Rounded.ChevronRight,
                                contentDescription = null,
                                tint = VeloColors.Cyan,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }

                VeloGlassCard(
                    onClick = { onOpenMode(DeckMode.SCREEN) },
                    accent = VeloColors.Cyan,
                    cornerRadius = 22.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(102.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 18.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = VeloColors.CyanMuted,
                            border = BorderStroke(1.dp, VeloColors.Cyan.copy(alpha = 0.45f)),
                            modifier = Modifier.size(50.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.Monitor,
                                    contentDescription = null,
                                    tint = VeloColors.Cyan,
                                    modifier = Modifier.size(26.dp)
                                )
                            }
                        }
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(
                                text = "Uzak Ekran",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "PC ekranını gör • Dokunmatik & Fare kontrolü",
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Icon(
                            imageVector = Icons.Rounded.ChevronRight,
                            contentDescription = null,
                            tint = VeloColors.Cyan,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }

                VeloSectionLabel("Oyun & Sürüş")

                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        ModuleCard(
                            title = "Direksiyon",
                            subtitle = "Jiroskop + Pedal",
                            icon = Icons.Rounded.DirectionsCar,
                            accent = VeloColors.Cyan,
                            modifier = Modifier
                                .weight(1f)
                                .height(118.dp),
                            onClick = { onOpenMode(DeckMode.RACE) }
                        )
                        ModuleCard(
                            title = "Xbox Gamepad",
                            subtitle = "Xbox 360 Düzeni",
                            icon = Icons.Rounded.SportsEsports,
                            accent = VeloColors.Emerald,
                            modifier = Modifier
                                .weight(1f)
                                .height(118.dp),
                            onClick = { onOpenMode(DeckMode.GAMEPAD) }
                        )
                    }
                    WideModuleCard(
                        title = "Özel Kontrolcü",
                        subtitle = "Kendi tuş, kaydırak & pedal düzenin • Presetler",
                        badge = "STÜDYO",
                        icon = Icons.Rounded.Tune,
                        accent = VeloColors.Violet,
                        onClick = { onOpenMode(DeckMode.CUSTOM_PAD) }
                    )
                }

                VeloSectionLabel("PC & Medya Kontrolü")

                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        ModuleCard(
                            title = "Ses Karıştırıcısı",
                            subtitle = "Uygulama Sesleri",
                            icon = Icons.Rounded.GraphicEq,
                            accent = VeloColors.Violet,
                            modifier = Modifier
                                .weight(1f)
                                .height(118.dp),
                            onClick = { onOpenMode(DeckMode.MIXER) }
                        )
                        ModuleCard(
                            title = "Touchpad",
                            subtitle = "Fare & Hareketler",
                            icon = Icons.Rounded.TouchApp,
                            accent = VeloColors.Amber,
                            modifier = Modifier
                                .weight(1f)
                                .height(118.dp),
                            onClick = { onOpenMode(DeckMode.TOUCHPAD) }
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        ModuleCard(
                            title = "Makro Deck",
                            subtitle = "18 Hızlı Kısayol",
                            icon = Icons.Rounded.Bolt,
                            accent = VeloColors.Cyan,
                            modifier = Modifier
                                .weight(1f)
                                .height(118.dp),
                            onClick = { onOpenMode(DeckMode.MACROS) }
                        )
                        ModuleCard(
                            title = "Sanal Kamera",
                            subtitle = "1080p 60 FPS",
                            icon = Icons.Rounded.Videocam,
                            accent = VeloColors.Crimson,
                            modifier = Modifier
                                .weight(1f)
                                .height(118.dp),
                            onClick = { onOpenMode(DeckMode.CAMERA) }
                        )
                    }
                }

                VeloSectionLabel("Araçlar & Sistem")

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    ModuleCard(
                        title = "Dosyalar",
                        subtitle = "Sınırsız Aktarım",
                        icon = Icons.Rounded.FolderOpen,
                        accent = VeloColors.Cobalt,
                        modifier = Modifier
                            .weight(1f)
                            .height(118.dp),
                        onClick = { onOpenMode(DeckMode.FILES) }
                    )
                    ModuleCard(
                        title = "Sistem Monitörü",
                        subtitle = "CPU • RAM • GPU",
                        icon = Icons.Rounded.MonitorHeart,
                        accent = VeloColors.Emerald,
                        modifier = Modifier
                            .weight(1f)
                            .height(118.dp),
                        onClick = { onOpenMode(DeckMode.MONITOR) }
                    )
                }

                VeloSectionLabel("Hızlı PC Kontrolü")

                VeloGlassCard(cornerRadius = 18.dp) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        QuickDockButton("Ses -", Icons.AutoMirrored.Rounded.VolumeDown, VeloColors.Cyan, Modifier.weight(1f)) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            client.sendKeyCombo("vol_down")
                            toastMsg = "Ses azaltıldı"
                        }
                        QuickDockButton("Sessiz", Icons.AutoMirrored.Rounded.VolumeOff, VeloColors.Amber, Modifier.weight(1f)) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            client.sendKeyCombo("vol_mute")
                            toastMsg = "Sessiz değiştirildi"
                        }
                        QuickDockButton("Ses +", Icons.AutoMirrored.Rounded.VolumeUp, VeloColors.Cyan, Modifier.weight(1f)) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            client.sendKeyCombo("vol_up")
                            toastMsg = "Ses artırıldı"
                        }
                        QuickDockButton("Oynat", Icons.Rounded.PlayArrow, VeloColors.Emerald, Modifier.weight(1f)) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            client.sendKeyCombo("media_play")
                            toastMsg = "Medya oynat/duraklat"
                        }
                        QuickDockButton("Kilitle", Icons.Rounded.Lock, VeloColors.Crimson, Modifier.weight(1f)) {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            client.sendSystemAction("lock_pc")
                            toastMsg = "PC kilitleniyor"
                        }
                    }
                }
            }

            VeloActionToast(
                message = toastMsg,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))
                    .padding(bottom = 14.dp)
            )
        }
    }

    if (showDisconnectConfirm) {
        AlertDialog(
            onDismissRequest = { showDisconnectConfirm = false },
            containerColor = VeloColors.SurfaceTop,
            titleContentColor = VeloColors.TextPrimary,
            textContentColor = VeloColors.TextSecondary,
            title = { Text("Bağlantıyı kes?", fontWeight = FontWeight.Bold) },
            text = { Text("${connected?.pcName ?: "PC"} ile aktif oturum kapatılacak.") },
            confirmButton = {
                TextButton(onClick = {
                    showDisconnectConfirm = false
                    client.disconnect()
                }) {
                    Text("Bağlantıyı Kes", color = VeloColors.Crimson, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDisconnectConfirm = false }) {
                    Text("Vazgeç", color = VeloColors.TextPrimary)
                }
            }
        )
    }
}

@Composable
private fun WideModuleCard(
    title: String,
    subtitle: String,
    badge: String,
    icon: ImageVector,
    accent: Color,
    onClick: () -> Unit
) {
    VeloGlassCard(
        onClick = onClick,
        accent = accent,
        cornerRadius = 18.dp,
        modifier = Modifier
            .fillMaxWidth()
            .height(78.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = accent.copy(alpha = 0.16f),
                border = BorderStroke(1.dp, accent.copy(alpha = 0.36f)),
                modifier = Modifier.size(42.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(22.dp))
                }
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = VeloColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = accent.copy(alpha = 0.16f),
                        border = BorderStroke(1.dp, accent.copy(alpha = 0.45f))
                    ) {
                        Text(
                            text = badge,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = accent,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                        )
                    }
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = VeloColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(22.dp)
            )
        }
    }
}

@Composable
private fun ModuleCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    accent: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    VeloGlassCard(
        onClick = onClick,
        accent = accent,
        cornerRadius = 20.dp,
        modifier = modifier
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Surface(
                shape = RoundedCornerShape(13.dp),
                color = accent.copy(alpha = 0.16f),
                border = BorderStroke(1.dp, accent.copy(alpha = 0.36f)),
                modifier = Modifier.size(44.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

private fun homeModeLabel(mode: DeckMode): String = when (mode) {
    DeckMode.RACE -> "Direksiyon"
    DeckMode.GAMEPAD -> "Xbox Gamepad"
    DeckMode.CUSTOM_PAD -> "Özel Kontrolcü"
    DeckMode.TOUCHPAD -> "Touchpad"
    DeckMode.SCREEN -> "Uzak Ekran"
    DeckMode.CAMERA -> "Sanal Kamera"
    DeckMode.FILES -> "Dosyalar"
    DeckMode.MACROS -> "Makro Deck"
    DeckMode.MONITOR -> "Sistem Monitörü"
    DeckMode.MIXER -> "Ses Karıştırıcısı"
    DeckMode.HOME -> "Ana Sayfa"
}

@Composable
private fun QuickDockButton(
    label: String,
    icon: ImageVector,
    accent: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = VeloColors.Elevated,
        border = BorderStroke(1.dp, VeloColors.Border),
        modifier = modifier.height(54.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically)
        ) {
            Icon(icon, contentDescription = label, tint = accent, modifier = Modifier.size(18.dp))
            Text(label, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, maxLines = 1)
        }
    }
}
