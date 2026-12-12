package com.velodeck.app.features

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Monitor
import androidx.compose.material.icons.rounded.MonitorHeart
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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

private const val HOME_FAVORITES_KEY = "home_favorite_modes"
private const val HOME_HIDDEN_MODES_KEY = "home_hidden_modes"

private data class HomeDashboardSettings(
    val favoriteModes: List<String>,
    val hiddenModes: Set<String>
)

private data class HomeModule(
    val mode: DeckMode,
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
    val accent: Color,
    val group: String
)

private val defaultFavoriteModes = listOf(
    DeckMode.SCREEN.wireName,
    DeckMode.RACE.wireName,
    DeckMode.TOUCHPAD.wireName
)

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
    var showHomeCustomization by remember { mutableStateOf(false) }
    var toastMsg by remember { mutableStateOf<String?>(null) }
    val homeScroll = rememberSaveable(saver = ScrollState.Saver) { ScrollState(0) }
    val moduleCatalog = remember { homeModuleCatalog() }
    var dashboardSettings by remember {
        mutableStateOf(loadHomeDashboardSettings(context, moduleCatalog))
    }

    fun updateDashboardSettings(next: HomeDashboardSettings) {
        dashboardSettings = next
        saveHomeDashboardSettings(context, next)
    }

    val visibleModules = moduleCatalog.filterNot {
        it.mode.wireName in dashboardSettings.hiddenModes
    }
    val favoriteModules = dashboardSettings.favoriteModes.mapNotNull { id ->
        visibleModules.firstOrNull { it.mode.wireName == id }
    }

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
                                text = connected?.pcName ?: "PC Connected",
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
                            onClick = { showHomeCustomization = true },
                            shape = RoundedCornerShape(12.dp),
                            color = VeloColors.Elevated,
                            border = BorderStroke(1.dp, VeloColors.BorderStrong),
                            modifier = Modifier.size(40.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.Tune,
                                    contentDescription = "Customize Home",
                                    tint = VeloColors.TextPrimary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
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
                                    contentDescription = "Disconnect",
                                    tint = VeloColors.Crimson,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }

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
                                text = "Resume",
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

                if (favoriteModules.isNotEmpty()) {
                    VeloSectionLabel("Quick Access")
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        favoriteModules.forEach { module ->
                            ModuleCard(
                                title = module.title,
                                subtitle = module.subtitle,
                                icon = module.icon,
                                accent = module.accent,
                                modifier = Modifier
                                    .width(156.dp)
                                    .height(118.dp),
                                onClick = { onOpenMode(module.mode) }
                            )
                        }
                    }
                }

                listOf("Games & Driving", "PC & Media Control", "Tools & System").forEach { group ->
                    val groupModules = visibleModules.filter {
                        it.group == group && it.mode.wireName !in dashboardSettings.favoriteModes
                    }
                    if (groupModules.isNotEmpty()) {
                        VeloSectionLabel(group)
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            groupModules.chunked(2).forEach { rowModules ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    rowModules.forEach { module ->
                                        ModuleCard(
                                            title = module.title,
                                            subtitle = module.subtitle,
                                            icon = module.icon,
                                            accent = module.accent,
                                            modifier = Modifier
                                                .weight(1f)
                                                .height(118.dp),
                                            onClick = { onOpenMode(module.mode) }
                                        )
                                    }
                                    if (rowModules.size == 1) {
                                        Spacer(Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    }
                }

                VeloSectionLabel("Quick PC Control")

                VeloGlassCard(cornerRadius = 18.dp) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        QuickDockButton("Vol -", Icons.AutoMirrored.Rounded.VolumeDown, VeloColors.Cyan, Modifier.weight(1f)) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            client.sendKeyCombo("vol_down")
                            toastMsg = "Volume down"
                        }
                        QuickDockButton("Mute", Icons.AutoMirrored.Rounded.VolumeOff, VeloColors.Amber, Modifier.weight(1f)) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            client.sendKeyCombo("vol_mute")
                            toastMsg = "Mute toggled"
                        }
                        QuickDockButton("Vol +", Icons.AutoMirrored.Rounded.VolumeUp, VeloColors.Cyan, Modifier.weight(1f)) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            client.sendKeyCombo("vol_up")
                            toastMsg = "Volume up"
                        }
                        QuickDockButton("Play", Icons.Rounded.PlayArrow, VeloColors.Emerald, Modifier.weight(1f)) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            client.sendKeyCombo("media_play")
                            toastMsg = "Play/pause media"
                        }
                        QuickDockButton("Lock", Icons.Rounded.Lock, VeloColors.Crimson, Modifier.weight(1f)) {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            client.sendSystemAction("lock_pc")
                            toastMsg = "Locking PC"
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

    if (showHomeCustomization) {
        HomeLayoutDialog(
            modules = moduleCatalog,
            settings = dashboardSettings,
            onSettingsChange = ::updateDashboardSettings,
            onReset = {
                updateDashboardSettings(
                    HomeDashboardSettings(
                        favoriteModes = defaultFavoriteModes,
                        hiddenModes = emptySet()
                    )
                )
            },
            onDismiss = { showHomeCustomization = false }
        )
    }

    if (showDisconnectConfirm) {
        AlertDialog(
            onDismissRequest = { showDisconnectConfirm = false },
            containerColor = VeloColors.SurfaceTop,
            titleContentColor = VeloColors.TextPrimary,
            textContentColor = VeloColors.TextSecondary,
            title = { Text("Disconnect?", fontWeight = FontWeight.Bold) },
            text = { Text("${connected?.pcName ?: "PC"} will end the active session.") },
            confirmButton = {
                TextButton(onClick = {
                    showDisconnectConfirm = false
                    client.disconnect()
                }) {
                    Text("Disconnect", color = VeloColors.Crimson, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDisconnectConfirm = false }) {
                    Text("Cancel", color = VeloColors.TextPrimary)
                }
            }
        )
    }
}

private fun homeModuleCatalog() = listOf(
    HomeModule(
        DeckMode.SCREEN,
        "Remote Screen",
        "See the PC screen • Touch & mouse control",
        Icons.Rounded.Monitor,
        VeloColors.Cyan,
        "PC & Media Control"
    ),
    HomeModule(
        DeckMode.RACE,
        "Wheel",
        "Gyro + Pedals",
        Icons.Rounded.DirectionsCar,
        VeloColors.Cyan,
        "Games & Driving"
    ),
    HomeModule(
        DeckMode.GAMEPAD,
        "Xbox Gamepad",
        "Xbox 360 Layout",
        Icons.Rounded.SportsEsports,
        VeloColors.Emerald,
        "Games & Driving"
    ),
    HomeModule(
        DeckMode.CUSTOM_PAD,
        "Custom Controller",
        "Your own buttons, sliders & pedals",
        Icons.Rounded.Tune,
        VeloColors.Violet,
        "Games & Driving"
    ),
    HomeModule(
        DeckMode.MIXER,
        "Volume Mixer",
        "Per-app audio",
        Icons.Rounded.GraphicEq,
        VeloColors.Violet,
        "PC & Media Control"
    ),
    HomeModule(
        DeckMode.TOUCHPAD,
        "Touchpad",
        "Mouse & Gestures",
        Icons.Rounded.TouchApp,
        VeloColors.Amber,
        "PC & Media Control"
    ),
    HomeModule(
        DeckMode.MACROS,
        "Macro Deck",
        "18 Quick Shortcuts",
        Icons.Rounded.Bolt,
        VeloColors.Cyan,
        "PC & Media Control"
    ),
    HomeModule(
        DeckMode.CAMERA,
        "Virtual Camera",
        "1080p 60 FPS",
        Icons.Rounded.Videocam,
        VeloColors.Crimson,
        "PC & Media Control"
    ),
    HomeModule(
        DeckMode.FILES,
        "Files",
        "Unlimited Transfer",
        Icons.Rounded.FolderOpen,
        VeloColors.Cobalt,
        "Tools & System"
    ),
    HomeModule(
        DeckMode.MONITOR,
        "System Monitor",
        "CPU • RAM • GPU",
        Icons.Rounded.MonitorHeart,
        VeloColors.Emerald,
        "Tools & System"
    )
)

private fun loadHomeDashboardSettings(
    context: Context,
    modules: List<HomeModule>
): HomeDashboardSettings {
    val preferences = context.getSharedPreferences("velodeck_prefs", Context.MODE_PRIVATE)
    val validModes = modules.map { it.mode.wireName }.toSet()
    val hiddenModes = preferences.getStringSet(HOME_HIDDEN_MODES_KEY, mutableSetOf())
        .orEmpty()
        .filter { it in validModes }
        .toSet()
    val savedFavorites = preferences.getString(
        HOME_FAVORITES_KEY,
        defaultFavoriteModes.joinToString(",")
    )
    val favoriteModes = savedFavorites.orEmpty()
        .split(",")
        .filter { it in validModes && it !in hiddenModes }
        .distinct()

    return HomeDashboardSettings(
        favoriteModes = favoriteModes,
        hiddenModes = hiddenModes
    )
}

private fun saveHomeDashboardSettings(context: Context, settings: HomeDashboardSettings) {
    context.getSharedPreferences("velodeck_prefs", Context.MODE_PRIVATE)
        .edit()
        .putString(HOME_FAVORITES_KEY, settings.favoriteModes.joinToString(","))
        .putStringSet(HOME_HIDDEN_MODES_KEY, settings.hiddenModes.toMutableSet())
        .apply()
}

@Composable
private fun HomeLayoutDialog(
    modules: List<HomeModule>,
    settings: HomeDashboardSettings,
    onSettingsChange: (HomeDashboardSettings) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit
) {
    val orderedModules = settings.favoriteModes.mapNotNull { id ->
        modules.firstOrNull { it.mode.wireName == id }
    } + modules.filterNot { it.mode.wireName in settings.favoriteModes }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = VeloColors.SurfaceTop,
        titleContentColor = VeloColors.TextPrimary,
        textContentColor = VeloColors.TextSecondary,
        title = { Text("Customize Home", fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 480.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Pin favorites to Quick Access, hide modules, and arrange your pinned shortcuts.",
                    style = MaterialTheme.typography.bodySmall,
                    color = VeloColors.TextSecondary
                )
                orderedModules.forEach { module ->
                    val modeId = module.mode.wireName
                    val isVisible = modeId !in settings.hiddenModes
                    val favoriteIndex = settings.favoriteModes.indexOf(modeId)
                    val isFavorite = favoriteIndex >= 0

                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = VeloColors.Elevated,
                        border = BorderStroke(1.dp, VeloColors.Border),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = module.title,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = VeloColors.TextPrimary
                                    )
                                    Text(
                                        text = if (isVisible) "Visible on Home" else "Hidden from Home",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = VeloColors.TextSecondary
                                    )
                                }
                                Switch(
                                    checked = isVisible,
                                    onCheckedChange = { show ->
                                        val nextHidden = if (show) {
                                            settings.hiddenModes - modeId
                                        } else {
                                            settings.hiddenModes + modeId
                                        }
                                        onSettingsChange(
                                            settings.copy(
                                                favoriteModes = if (show) {
                                                    settings.favoriteModes
                                                } else {
                                                    settings.favoriteModes.filterNot { it == modeId }
                                                },
                                                hiddenModes = nextHidden
                                            )
                                        )
                                    },
                                    modifier = Modifier.semantics {
                                        contentDescription = "Show ${module.title} on Home"
                                    }
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.End
                            ) {
                                TextButton(
                                    onClick = {
                                        val nextFavorites = if (isFavorite) {
                                            settings.favoriteModes.filterNot { it == modeId }
                                        } else {
                                            settings.favoriteModes + modeId
                                        }
                                        onSettingsChange(settings.copy(favoriteModes = nextFavorites))
                                    },
                                    enabled = isVisible
                                ) {
                                    Icon(
                                        imageVector = if (isFavorite) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                                        contentDescription = null,
                                        tint = if (isFavorite) VeloColors.Amber else VeloColors.TextSecondary
                                    )
                                    Text(if (isFavorite) "Pinned" else "Pin to Quick Access")
                                }
                                if (isFavorite) {
                                    IconButton(
                                        onClick = {
                                            val next = settings.favoriteModes.toMutableList()
                                            val moved = next.removeAt(favoriteIndex)
                                            next.add(favoriteIndex - 1, moved)
                                            onSettingsChange(settings.copy(favoriteModes = next))
                                        },
                                        enabled = favoriteIndex > 0,
                                        modifier = Modifier.semantics {
                                            contentDescription = "Move ${module.title} up"
                                        }
                                    ) {
                                        Icon(
                                            Icons.Rounded.KeyboardArrowUp,
                                            contentDescription = null
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            val next = settings.favoriteModes.toMutableList()
                                            val moved = next.removeAt(favoriteIndex)
                                            next.add(favoriteIndex + 1, moved)
                                            onSettingsChange(settings.copy(favoriteModes = next))
                                        },
                                        enabled = favoriteIndex < settings.favoriteModes.lastIndex,
                                        modifier = Modifier.semantics {
                                            contentDescription = "Move ${module.title} down"
                                        }
                                    ) {
                                        Icon(
                                            Icons.Rounded.KeyboardArrowDown,
                                            contentDescription = null
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                Text(
                    text = "Changes are saved automatically.",
                    style = MaterialTheme.typography.bodySmall,
                    color = VeloColors.TextSecondary
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Done", color = VeloColors.Cyan)
            }
        },
        dismissButton = {
            TextButton(onClick = onReset) {
                Text("Reset", color = VeloColors.TextSecondary)
            }
        }
    )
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
    DeckMode.RACE -> "Wheel"
    DeckMode.GAMEPAD -> "Xbox Gamepad"
    DeckMode.CUSTOM_PAD -> "Custom Controller"
    DeckMode.TOUCHPAD -> "Touchpad"
    DeckMode.SCREEN -> "Remote Screen"
    DeckMode.CAMERA -> "Virtual Camera"
    DeckMode.FILES -> "Files"
    DeckMode.MACROS -> "Macro Deck"
    DeckMode.MONITOR -> "System Monitor"
    DeckMode.MIXER -> "Volume Mixer"
    DeckMode.HOME -> "Home"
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
