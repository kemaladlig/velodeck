package com.velodeck.app.features

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.zxing.BinaryBitmap
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.velodeck.app.BuildConfig
import com.velodeck.app.core.AppUpdateInfo
import com.velodeck.app.core.ConnectionClient
import com.velodeck.app.core.ConnectionStatus
import com.velodeck.app.core.DeckMode
import com.velodeck.app.core.Protocol
import com.velodeck.app.core.SavedHost
import com.velodeck.app.ui.components.VeloBackdrop
import com.velodeck.app.ui.components.VeloBrandBadge
import com.velodeck.app.ui.components.VeloGlassCard
import com.velodeck.app.ui.components.VeloSectionLabel
import com.velodeck.app.ui.theme.VeloColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors

@Composable
fun ConnectScreen(
    client: ConnectionClient,
    status: ConnectionStatus
) {
    val savedHosts by client.savedHostsFlow.collectAsStateWithLifecycle()
    val autoConnectHostId by client.autoConnectHostId.collectAsStateWithLifecycle()
    val autoLaunchMode by client.autoLaunchMode.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var selectedTab by remember { mutableIntStateOf(0) }
    var qrScannerActive by remember { mutableStateOf(false) }
    var host by remember { mutableStateOf(client.savedWifiHost()) }
    var port by remember { mutableStateOf(client.savedPort().toString()) }
    var pin by remember { mutableStateOf("") }
    var updateInfo by remember { mutableStateOf<AppUpdateInfo?>(null) }
    var checkingUpdate by remember { mutableStateOf(false) }
    val isConnecting = status is ConnectionStatus.Connecting

    // Attempt auto-connect at most once per cold launch when enabled for a saved PC
    LaunchedEffect(Unit) {
        val target = client.shouldAttemptAutoConnect()
        if (target != null) {
            client.markAutoConnectAttempted()
            client.connect(
                host = target.host,
                port = target.port,
                pin = target.pin,
                transport = target.transport,
                deviceKey = target.deviceKey
            )
        }
    }

    VeloBackdrop(accent = VeloColors.Cyan) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical))
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                VeloBrandBadge(size = 48.dp)
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "VeloDeck",
                        style = MaterialTheme.typography.headlineLarge
                    )
                    Text(
                        text = "Local PC Control Hub",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }

            if (isConnecting) {
                VeloGlassCard(accent = VeloColors.Cyan, cornerRadius = 14.dp) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = VeloColors.Cyan)
                            Text("Connecting to PC...", style = MaterialTheme.typography.bodyMedium)
                        }
                        TextButton(onClick = { client.cancelConnect() }) {
                            Text("Cancel", color = VeloColors.Amber, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            } else if (status is ConnectionStatus.Error) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = VeloColors.CrimsonMuted,
                    border = BorderStroke(1.dp, VeloColors.Crimson.copy(alpha = 0.7f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = status.message,
                        modifier = Modifier.padding(14.dp),
                        color = VeloColors.TextPrimary,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }

            if (savedHosts.isNotEmpty()) {
                VeloSectionLabel("Saved PCs")
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    savedHosts.forEach { saved ->
                        SavedHostCard(
                            saved = saved,
                            isConnecting = isConnecting,
                            autoConnect = autoConnectHostId == saved.id,
                            onConnect = {
                                qrScannerActive = false
                                client.connect(
                                    host = saved.host,
                                    port = saved.port,
                                    pin = saved.pin,
                                    transport = saved.transport,
                                    deviceKey = saved.deviceKey
                                )
                            },
                            onToggleAutoConnect = { enabled ->
                                client.setAutoConnect(saved.id, enabled)
                            },
                            onRemove = {
                                client.removeSavedHost(saved.id)
                            }
                        )
                    }

                    if (autoConnectHostId.isNotBlank() && savedHosts.any { it.id == autoConnectHostId }) {
                        AutoLaunchModeCard(
                            selected = autoLaunchMode,
                            onSelect = { client.setAutoLaunchMode(it) }
                        )
                    }
                }
            }

            // Sleek Obsidian Pill Switcher
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = VeloColors.SurfaceTop,
                border = BorderStroke(1.dp, VeloColors.BorderStrong),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    val tabs = listOf(
                        "Scan QR" to Icons.Rounded.QrCodeScanner,
                        "USB" to Icons.Rounded.Usb,
                        "Wi-Fi" to Icons.Rounded.Wifi
                    )
                    tabs.forEachIndexed { idx, (label, icon) ->
                        val active = selectedTab == idx
                        Surface(
                            onClick = {
                                selectedTab = idx
                                if (idx != 0) qrScannerActive = false
                            },
                            shape = RoundedCornerShape(11.dp),
                            color = if (active) VeloColors.CyanMuted else Color.Transparent,
                            border = if (active) BorderStroke(1.dp, VeloColors.Cyan.copy(alpha = 0.55f)) else null,
                            modifier = Modifier
                                .weight(1f)
                                .height(44.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxSize(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)
                            ) {
                                Icon(
                                    imageVector = icon,
                                    contentDescription = null,
                                    tint = if (active) VeloColors.Cyan else VeloColors.TextSecondary,
                                    modifier = Modifier.size(17.dp)
                                )
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (active) VeloColors.Cyan else VeloColors.TextSecondary,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }

            when (selectedTab) {
                0 -> QrScannerCard(
                    scannerActive = qrScannerActive,
                    onScannerActiveChange = { qrScannerActive = it },
                    onQrDetected = { raw ->
                        val parsed = Protocol.parseQrPayload(raw)
                        if (parsed != null) {
                            qrScannerActive = false
                            host = parsed.host
                            port = parsed.port.toString()
                            pin = parsed.pin
                            client.connect(parsed.host, parsed.port, parsed.pin, transport = "wifi")
                        }
                    }
                )

                1 -> VeloGlassCard(cornerRadius = 18.dp) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("USB Cable Bridge", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Surface(
                                shape = CircleShape,
                                color = VeloColors.EmeraldMuted,
                                border = BorderStroke(1.dp, VeloColors.Emerald.copy(alpha = 0.4f))
                            ) {
                                Text(
                                    text = "~2–5 ms",
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = VeloColors.Emerald,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            UsbStepRow("1", "Connect the phone to the PC via USB (USB debugging on).")
                            UsbStepRow("2", "Press 'Connect USB (ADB)' in the VeloDeck panel on the PC.")
                            UsbStepRow("3", "Enter the 6-digit session PIN shown on the PC.")
                        }
                        PinField(pin = pin, onPinChange = { pin = it })
                        Button(
                            onClick = { client.connect("127.0.0.1", 8765, pin, transport = "usb") },
                            enabled = pin.length >= 4 && !isConnecting,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = VeloColors.Cyan,
                                contentColor = VeloColors.Canvas
                            )
                        ) {
                            Text("Connect USB (One Tap)", fontWeight = FontWeight.Bold)
                        }
                    }
                }

                2 -> VeloGlassCard(cornerRadius = 18.dp) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text("Manual Wi-Fi Connection", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedTextField(
                                value = host,
                                onValueChange = { host = it },
                                label = { Text("PC IP Address") },
                                placeholder = { Text("192.168.1.100") },
                                singleLine = true,
                                modifier = Modifier.weight(2f),
                                colors = fieldColors()
                            )
                            OutlinedTextField(
                                value = port,
                                onValueChange = { port = it.filter(Char::isDigit).take(5) },
                                label = { Text("Port") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.weight(1f),
                                colors = fieldColors()
                            )
                        }
                        PinField(pin = pin, onPinChange = { pin = it })
                        Button(
                            onClick = {
                                client.connect(
                                    host = host,
                                    port = port.toIntOrNull() ?: 8765,
                                    pin = pin,
                                    transport = "wifi"
                                )
                            },
                            enabled = host.isNotBlank() && pin.length >= 4 && !isConnecting,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = VeloColors.Cyan,
                                contentColor = VeloColors.Canvas
                            )
                        ) {
                            Text("Connect via Wi-Fi", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "v${BuildConfig.VERSION_NAME}",
                    style = MaterialTheme.typography.bodySmall,
                    color = VeloColors.TextSecondary
                )
                TextButton(
                    enabled = !checkingUpdate,
                    onClick = {
                        checkingUpdate = true
                        scope.launch {
                            updateInfo = withContext(Dispatchers.IO) {
                                client.checkGithubUpdate(BuildConfig.VERSION_NAME)
                            }
                            checkingUpdate = false
                        }
                    }
                ) {
                    Text(
                        text = if (checkingUpdate) "Checking..." else "Check for Updates",
                        color = VeloColors.Cyan,
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }

            val upd = updateInfo
            if (upd != null) {
                VeloGlassCard(
                    accent = if (upd.updateAvailable) VeloColors.Emerald else VeloColors.Cyan,
                    cornerRadius = 14.dp
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = when {
                                !upd.ok -> "Could not check for updates (${upd.error})"
                                upd.updateAvailable -> "New version available: v${upd.latestVersion}"
                                else -> "App is up to date (v${upd.currentVersion})"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = VeloColors.TextPrimary,
                            modifier = Modifier.weight(1f)
                        )
                        if (upd.updateAvailable) {
                            TextButton(onClick = {
                                val target = upd.apkUrl.ifBlank { upd.releaseUrl }
                                runCatching {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(target)))
                                }
                            }) {
                                Text("Download", color = VeloColors.Emerald, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun SavedHostCard(
    saved: SavedHost,
    isConnecting: Boolean,
    autoConnect: Boolean,
    onConnect: () -> Unit,
    onToggleAutoConnect: (Boolean) -> Unit,
    onRemove: () -> Unit
) {
    VeloGlassCard(
        onClick = onConnect,
        enabled = !isConnecting,
        accent = if (autoConnect) VeloColors.Emerald else VeloColors.Cyan,
        cornerRadius = 18.dp
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 14.dp, end = 8.dp, top = 12.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = VeloColors.CyanMuted,
                    border = BorderStroke(1.dp, VeloColors.Cyan.copy(alpha = 0.42f)),
                    modifier = Modifier.size(40.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.Computer,
                            contentDescription = null,
                            tint = VeloColors.Cyan,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = saved.pcName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val trustSuffix = if (saved.deviceKey.isNotBlank()) " • Trusted" else ""
                    Text(
                        text = "${saved.host}:${saved.port} • ${saved.transport.uppercase()}$trustSuffix",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (saved.deviceKey.isNotBlank()) VeloColors.Emerald else VeloColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Surface(
                    shape = CircleShape,
                    color = VeloColors.Cyan
                ) {
                    Text(
                        text = "Connect",
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        style = MaterialTheme.typography.labelLarge,
                        color = VeloColors.Canvas,
                        fontWeight = FontWeight.Bold
                    )
                }
                IconButton(
                    onClick = onRemove,
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = "Remove saved PC",
                        tint = VeloColors.TextSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            HorizontalDivider(color = VeloColors.Border)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Auto-connect on launch",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (autoConnect) VeloColors.Emerald else VeloColors.TextSecondary
                )
                Switch(
                    checked = autoConnect,
                    onCheckedChange = onToggleAutoConnect
                )
            }
        }
    }
}

@Composable
private fun AutoLaunchModeCard(
    selected: DeckMode,
    onSelect: (DeckMode) -> Unit
) {
    val options = listOf(
        DeckMode.HOME to "Home",
        DeckMode.RACE to "Wheel",
        DeckMode.GAMEPAD to "Gamepad",
        DeckMode.CUSTOM_PAD to "Custom Controller",
        DeckMode.TOUCHPAD to "Touchpad"
    )
    VeloGlassCard(cornerRadius = 14.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "Open last mode after auto-connect",
                style = MaterialTheme.typography.labelLarge,
                color = VeloColors.TextSecondary
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                options.forEach { (mode, label) ->
                    val active = selected == mode
                    Surface(
                        onClick = { onSelect(mode) },
                        shape = RoundedCornerShape(10.dp),
                        color = if (active) VeloColors.CyanMuted else VeloColors.Elevated,
                        border = BorderStroke(1.dp, if (active) VeloColors.Cyan else VeloColors.BorderStrong),
                        modifier = Modifier.height(36.dp)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.padding(horizontal = 12.dp)
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (active) VeloColors.Cyan else VeloColors.TextSecondary
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun UsbStepRow(step: String, text: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Surface(
            shape = CircleShape,
            color = VeloColors.CyanMuted,
            border = BorderStroke(1.dp, VeloColors.Cyan.copy(alpha = 0.45f)),
            modifier = Modifier.size(22.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    text = step,
                    style = MaterialTheme.typography.labelMedium,
                    color = VeloColors.Cyan
                )
            }
        }
        Text(text = text, style = MaterialTheme.typography.bodySmall, color = VeloColors.TextPrimary)
    }
}

@Composable
private fun PinField(pin: String, onPinChange: (String) -> Unit) {
    OutlinedTextField(
        value = pin,
        onValueChange = { onPinChange(it.filter(Char::isDigit).take(6)) },
        label = { Text("6-digit PIN") },
        placeholder = { Text("••••••") },
        singleLine = true,
        textStyle = MaterialTheme.typography.titleLarge.copy(
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            fontSize = 20.sp,
            letterSpacing = 4.sp,
            textAlign = TextAlign.Center
        ),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = Modifier.fillMaxWidth(),
        colors = fieldColors()
    )
}

@Composable
private fun fieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = VeloColors.Cyan,
    unfocusedBorderColor = VeloColors.BorderStrong,
    focusedLabelColor = VeloColors.Cyan,
    unfocusedLabelColor = VeloColors.TextSecondary,
    cursorColor = VeloColors.Cyan,
    focusedTextColor = VeloColors.TextPrimary,
    unfocusedTextColor = VeloColors.TextPrimary
)

@Composable
private fun QrScannerCard(
    scannerActive: Boolean,
    onScannerActiveChange: (Boolean) -> Unit,
    onQrDetected: (String) -> Unit
) {
    val context = LocalContext.current
    var permissionDeniedNote by remember { mutableStateOf(false) }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            permissionDeniedNote = false
            onScannerActiveChange(true)
        } else {
            permissionDeniedNote = true
            onScannerActiveChange(false)
        }
    }

    val requestOpenCamera = {
        val hasPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        if (hasPerm) {
            permissionDeniedNote = false
            onScannerActiveChange(true)
        } else {
            permLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    if (!scannerActive) {
        VeloGlassCard(
            onClick = requestOpenCamera,
            accent = VeloColors.Cyan,
            cornerRadius = 18.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = VeloColors.CyanMuted,
                    border = BorderStroke(1.dp, VeloColors.Cyan.copy(alpha = 0.45f)),
                    modifier = Modifier.size(64.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.QrCodeScanner,
                            contentDescription = null,
                            tint = VeloColors.Cyan,
                            modifier = Modifier.size(32.dp)
                        )
                    }
                }
                Text(
                    text = "Tap to Scan QR",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "The camera opens only when you tap; you can also connect to a saved PC above with one tap.",
                    style = MaterialTheme.typography.bodySmall,
                    color = VeloColors.TextSecondary,
                    textAlign = TextAlign.Center
                )
                if (permissionDeniedNote) {
                    Text(
                        text = "Camera permission was not granted. You can still use the USB or Wi-Fi tab.",
                        style = MaterialTheme.typography.bodySmall,
                        color = VeloColors.Amber,
                        textAlign = TextAlign.Center
                    )
                }
                Button(
                    onClick = requestOpenCamera,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = VeloColors.Cyan,
                        contentColor = VeloColors.Canvas
                    ),
                    modifier = Modifier.height(46.dp)
                ) {
                    Text("Open Camera & Scan", fontWeight = FontWeight.Bold)
                }
            }
        }
    } else {
        VeloGlassCard(cornerRadius = 18.dp) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .padding(12.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(VeloColors.CanvasDeep)
            ) {
                QrCameraPreview(onQrDetected = onQrDetected)
                QrReticleOverlay(modifier = Modifier.fillMaxSize())
                Surface(
                    onClick = { onScannerActiveChange(false) },
                    shape = CircleShape,
                    color = VeloColors.Glass,
                    border = BorderStroke(1.dp, VeloColors.BorderStrong),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(10.dp)
                        .height(38.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Close Camera",
                            tint = VeloColors.TextPrimary,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "Close",
                            style = MaterialTheme.typography.labelLarge,
                            color = VeloColors.TextPrimary
                        )
                    }
                }
                Surface(
                    shape = CircleShape,
                    color = VeloColors.Glass,
                    border = BorderStroke(1.dp, VeloColors.BorderStrong),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 12.dp)
                ) {
                    Text(
                        text = "Align the QR code on the PC screen with the frame",
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = VeloColors.TextPrimary
                    )
                }
            }
        }
    }
}

@Composable
private fun QrCameraPreview(onQrDetected: (String) -> Unit) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val executor = remember { Executors.newSingleThreadExecutor() }
    val reader = remember { MultiFormatReader() }
    var alreadyDecoded by remember { mutableStateOf(false) }
    var boundProvider by remember { mutableStateOf<ProcessCameraProvider?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { boundProvider?.unbindAll() }
            executor.shutdown()
        }
    }

    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { ctx ->
            val previewView = PreviewView(ctx)
            val future = ProcessCameraProvider.getInstance(ctx)
            future.addListener({
                val provider = runCatching { future.get() }.getOrNull() ?: return@addListener
                boundProvider = provider
                val preview = Preview.Builder().build().also {
                    it.surfaceProvider = previewView.surfaceProvider
                }
                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                analysis.setAnalyzer(executor) { image: ImageProxy ->
                    try {
                        if (!alreadyDecoded) {
                            val plane = image.planes[0]
                            val buffer = plane.buffer
                            val bytes = ByteArray(buffer.remaining())
                            buffer.get(bytes)
                            val source = PlanarYUVLuminanceSource(
                                bytes,
                                plane.rowStride,
                                image.height,
                                0,
                                0,
                                image.width,
                                image.height,
                                false
                            )
                            val bitmap = BinaryBitmap(HybridBinarizer(source))
                            val result = runCatching { reader.decodeWithState(bitmap) }.getOrNull()
                            reader.reset()
                            if (result != null && Protocol.parseQrPayload(result.text) != null) {
                                alreadyDecoded = true
                                ContextCompat.getMainExecutor(ctx).execute {
                                    onQrDetected(result.text)
                                }
                            }
                        }
                    } finally {
                        image.close()
                    }
                }
                runCatching {
                    provider.unbindAll()
                    provider.bindToLifecycle(
                        lifecycleOwner,
                        CameraSelector.DEFAULT_BACK_CAMERA,
                        preview,
                        analysis
                    )
                }
            }, ContextCompat.getMainExecutor(ctx))
            previewView
        }
    )
}

@Composable
private fun QrReticleOverlay(modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "qr_scan")
    val beamPos by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1900, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "qr_beam"
    )

    Canvas(modifier = modifier) {
        val len = size.minDimension * 0.14f
        val pad = size.minDimension * 0.16f
        val stroke = 4.dp.toPx()
        val color = VeloColors.Cyan

        val scanY = pad + (size.height - pad * 2f) * beamPos
        drawLine(
            brush = Brush.horizontalGradient(
                colors = listOf(Color.Transparent, color.copy(alpha = 0.72f), Color.Transparent),
                startX = pad + 8f,
                endX = size.width - pad - 8f
            ),
            start = Offset(pad + 8f, scanY),
            end = Offset(size.width - pad - 8f, scanY),
            strokeWidth = 2.dp.toPx()
        )

        drawLine(color, Offset(pad, pad), Offset(pad + len, pad), stroke, StrokeCap.Round)
        drawLine(color, Offset(pad, pad), Offset(pad, pad + len), stroke, StrokeCap.Round)
        drawLine(color, Offset(size.width - pad, pad), Offset(size.width - pad - len, pad), stroke, StrokeCap.Round)
        drawLine(color, Offset(size.width - pad, pad), Offset(size.width - pad, pad + len), stroke, StrokeCap.Round)
        drawLine(color, Offset(pad, size.height - pad), Offset(pad + len, size.height - pad), stroke, StrokeCap.Round)
        drawLine(color, Offset(pad, size.height - pad), Offset(pad, size.height - pad - len), stroke, StrokeCap.Round)
        drawLine(color, Offset(size.width - pad, size.height - pad), Offset(size.width - pad - len, size.height - pad), stroke, StrokeCap.Round)
        drawLine(color, Offset(size.width - pad, size.height - pad), Offset(size.width - pad, size.height - pad - len), stroke, StrokeCap.Round)
    }
}
