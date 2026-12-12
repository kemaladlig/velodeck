package com.velodeck.app.features

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.rounded.VideocamOff
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.velodeck.app.core.ConnectionClient
import com.velodeck.app.core.PcMediaInventory
import com.velodeck.app.core.Protocol
import com.velodeck.app.ui.components.VeloActionToast
import com.velodeck.app.ui.components.VeloBackdrop
import com.velodeck.app.ui.components.VeloGlassCard
import com.velodeck.app.ui.components.VeloScreenHeader
import com.velodeck.app.ui.components.VeloSectionLabel
import com.velodeck.app.ui.theme.VeloColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.sqrt

private data class PcCamPreset(val label: String, val width: Int, val height: Int, val fps: Int)

private val pcCamPresets = listOf(
    PcCamPreset("480p", 854, 480, 24),
    PcCamPreset("720p", 1280, 720, 24),
    PcCamPreset("1080p", 1920, 1080, 20)
)

@Composable
fun PcMediaScreen(
    client: ConnectionClient,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var inventory by remember { mutableStateOf(PcMediaInventory()) }
    var loadingInventory by remember { mutableStateOf(true) }
    var inventoryError by remember { mutableStateOf<String?>(null) }

    var selectedCamIdx by remember { mutableIntStateOf(0) }
    var selectedPresetIdx by remember { mutableIntStateOf(0) }
    var camActive by remember { mutableStateOf(false) }
    var camStatusText by remember { mutableStateOf("Idle") }
    var latestBitmap by remember { mutableStateOf<ImageBitmap?>(null) }
    val latestJpegRef = remember { AtomicReference<ByteArray?>(null) }
    val videoDecodeChannel = remember { Channel<ByteArray>(capacity = Channel.CONFLATED) }

    var selectedMicIdx by remember { mutableIntStateOf(0) }
    var pcMicActive by remember { mutableStateOf(false) }
    var pcMicMuted by remember { mutableStateOf(false) }
    var pcMicGain by remember { mutableFloatStateOf(1.0f) }
    var pcMicLevel by remember { mutableFloatStateOf(0f) }
    var pcMicStatusText by remember { mutableStateOf("Idle") }
    val pcAudioPlayChannel = remember {
        Channel<ByteArray>(capacity = 12, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    }
    var pcAudioTrackRef by remember { mutableStateOf<AudioTrack?>(null) }

    var phoneMicActive by remember { mutableStateOf(false) }
    var phoneMicLevel by remember { mutableFloatStateOf(0f) }
    var phoneMicStatusText by remember { mutableStateOf("Idle") }
    var phoneMicJob by remember { mutableStateOf<Job?>(null) }

    var toastMessage by remember { mutableStateOf<String?>(null) }

    fun refreshInventory() {
        scope.launch {
            loadingInventory = true
            inventoryError = null
            client.fetchPcMediaDevices()
                .onSuccess { inv ->
                    inventory = inv
                    if (inv.cameras.isNotEmpty() && inv.cameras.none { it.index == selectedCamIdx }) {
                        selectedCamIdx = inv.cameras.first().index
                    }
                    if (inv.mics.isNotEmpty() && inv.mics.none { it.index == selectedMicIdx }) {
                        selectedMicIdx = inv.mics.first().index
                    }
                }
                .onFailure { err ->
                    inventoryError = err.localizedMessage ?: "Failed to query PC devices"
                }
            loadingInventory = false
        }
    }

    fun stopPcCamera() {
        client.stopPcCameraStream()
        camActive = false
        camStatusText = "Idle"
    }

    fun startPcCamera() {
        val preset = pcCamPresets[selectedPresetIdx]
        camActive = true
        camStatusText = "Connecting..."
        client.startPcCameraStream(
            cameraIndex = selectedCamIdx,
            width = preset.width,
            height = preset.height,
            fps = preset.fps,
            quality = 72,
            onFrame = { bytes ->
                videoDecodeChannel.trySend(bytes)
            },
            onClosed = { code, reason ->
                scope.launch(Dispatchers.Main) {
                    camActive = false
                    camStatusText = when {
                        code == 4403 -> "Disabled on PC (enable opt-in first)"
                        reason.isNotBlank() -> reason
                        else -> "Stopped"
                    }
                    if (code == 4403) refreshInventory()
                }
            }
        )
    }

    fun stopPcMic() {
        client.stopPcAudioStream()
        pcMicActive = false
        pcMicLevel = 0f
        pcMicStatusText = "Idle"
        runCatching {
            pcAudioTrackRef?.pause()
            pcAudioTrackRef?.flush()
            pcAudioTrackRef?.release()
        }
        pcAudioTrackRef = null
    }

    fun startPcMic() {
        stopPcMic()
        pcMicActive = true
        pcMicStatusText = "Connecting..."
        val sampleRate = 24000
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(sampleRate / 5 * 2)
        val track = AudioTrack(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build(),
            AudioFormat.Builder()
                .setSampleRate(sampleRate)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .build(),
            minBuf,
            AudioTrack.MODE_STREAM,
            AudioManager.AUDIO_SESSION_ID_GENERATE
        )
        track.play()
        pcAudioTrackRef = track
        client.startPcAudioStream(
            micIndex = selectedMicIdx,
            sampleRate = sampleRate,
            onPacket = { raw ->
                pcAudioPlayChannel.trySend(raw)
            },
            onClosed = { code, reason ->
                scope.launch(Dispatchers.Main) {
                    stopPcMic()
                    pcMicStatusText = when {
                        code == 4403 -> "Disabled on PC (enable opt-in first)"
                        reason.isNotBlank() -> reason
                        else -> "Stopped"
                    }
                    if (code == 4403) refreshInventory()
                }
            }
        )
    }

    fun stopPhoneMic() {
        phoneMicJob?.cancel()
        phoneMicJob = null
        client.stopPhoneMicStream()
        phoneMicActive = false
        phoneMicLevel = 0f
        phoneMicStatusText = "Idle"
    }

    fun launchPhoneMicCapture() {
        stopPhoneMic()
        phoneMicActive = true
        phoneMicStatusText = "Streaming 24 kHz PCM..."
        client.startPhoneMicStream(
            onClosed = { code, reason ->
                scope.launch(Dispatchers.Main) {
                    stopPhoneMic()
                    phoneMicStatusText = when {
                        code == 4403 -> "Disabled on PC (enable opt-in first)"
                        reason.isNotBlank() -> reason
                        else -> "Stopped"
                    }
                    if (code == 4403) refreshInventory()
                }
            }
        )
        phoneMicJob = scope.launch(Dispatchers.IO) {
            val sampleRate = 24000
            val minBuf = AudioRecord.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(1920)
            val recorder = try {
                AudioRecord(
                    MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf * 2
                )
            } catch (_: SecurityException) {
                withContext(Dispatchers.Main) {
                    stopPhoneMic()
                    phoneMicStatusText = "Microphone permission denied"
                }
                return@launch
            }
            if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                recorder.release()
                withContext(Dispatchers.Main) {
                    stopPhoneMic()
                    phoneMicStatusText = "AudioRecord unavailable"
                }
                return@launch
            }
            val chunkSize = 960 // 20 ms at 24 kHz PCM16 mono
            val buf = ByteArray(chunkSize)
            try {
                recorder.startRecording()
                var lastLevelUi = 0L
                while (isActive) {
                    val read = recorder.read(buf, 0, buf.size)
                    if (read > 0) {
                        client.sendPhoneMicPcm(buf, read)
                        val now = System.currentTimeMillis()
                        if (now - lastLevelUi >= 60L) {
                            lastLevelUi = now
                            val level = computePcm16Rms(buf, read)
                            withContext(Dispatchers.Main) {
                                phoneMicLevel = level
                            }
                        }
                    } else if (read < 0) {
                        break
                    }
                }
            } finally {
                runCatching { recorder.stop() }
                recorder.release()
            }
        }
    }

    val micPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            launchPhoneMicCapture()
        } else {
            toastMessage = "Microphone permission is needed to stream phone mic to PC"
        }
    }

    fun startPhoneMicWithPermission() {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            launchPhoneMicCapture()
        } else {
            micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    LaunchedEffect(Unit) {
        refreshInventory()
    }

    LaunchedEffect(toastMessage) {
        if (toastMessage != null) {
            delay(2200)
            toastMessage = null
        }
    }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.Default) {
            for (raw in videoDecodeChannel) {
                val frame = Protocol.parsePcCameraFrame(raw) ?: continue
                val jpeg = raw.copyOfRange(frame.jpegOffset, frame.jpegOffset + frame.jpegLength)
                latestJpegRef.set(jpeg)
                val bmp = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size) ?: continue
                val imageBmp = bmp.asImageBitmap()
                withContext(Dispatchers.Main) {
                    latestBitmap = imageBmp
                    if (camActive) camStatusText = "Live"
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            for (raw in pcAudioPlayChannel) {
                val packet = Protocol.parsePcAudioPacket(raw) ?: continue
                val track = pcAudioTrackRef ?: continue
                val muted = pcMicMuted
                val gain = pcMicGain
                val pcm = if (muted) {
                    ByteArray(packet.pcmLength)
                } else if (kotlin.math.abs(gain - 1.0f) < 0.02f) {
                    raw.copyOfRange(packet.pcmOffset, packet.pcmOffset + packet.pcmLength)
                } else {
                    scalePcm16(raw, packet.pcmOffset, packet.pcmLength, gain)
                }
                runCatching {
                    track.write(pcm, 0, pcm.size)
                }
                withContext(Dispatchers.Main) {
                    pcMicLevel = packet.level
                    if (pcMicActive) {
                        pcMicStatusText = if (muted) "Live (Muted)" else "Live (${packet.sampleRateHz / 1000} kHz)"
                    }
                }
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            videoDecodeChannel.close()
            pcAudioPlayChannel.close()
            stopPcCamera()
            stopPcMic()
            stopPhoneMic()
        }
    }

    VeloBackdrop(accent = VeloColors.Cyan) {
        Box(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical))
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                VeloScreenHeader(
                    title = "PC Camera & Mic",
                    subtitle = "View laptop media or route phone mic to PC",
                    onBack = onBack,
                    trailing = {
                        Surface(
                            onClick = { refreshInventory() },
                            shape = RoundedCornerShape(12.dp),
                            color = VeloColors.Surface,
                            border = BorderStroke(1.dp, VeloColors.BorderStrong),
                            modifier = Modifier.size(44.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription = "Refresh PC devices",
                                    tint = VeloColors.Cyan,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                )

                if (!loadingInventory && !inventory.allowed) {
                    VeloGlassCard(accent = VeloColors.Amber, cornerRadius = 18.dp) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.WarningAmber,
                                contentDescription = null,
                                tint = VeloColors.Amber,
                                modifier = Modifier.size(24.dp)
                            )
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = "PC Camera & Mic Access Disabled",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = VeloColors.Amber,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "Enable \"Allow phone to access PC camera & microphone\" in the VeloDeck PC window (Camera & Audio tab), then tap Refresh.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = VeloColors.TextSecondary
                                )
                            }
                        }
                    }
                }

                inventoryError?.let { err ->
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = VeloColors.Crimson
                    )
                }

                // 1. PC Webcam Viewer
                VeloSectionLabel("PC Webcam")
                VeloGlassCard(accent = if (camActive) VeloColors.Cyan else null, cornerRadius = 18.dp) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(16f / 9f)
                                .clip(RoundedCornerShape(12.dp))
                                .background(VeloColors.CanvasDeep),
                            contentAlignment = Alignment.Center
                        ) {
                            val bmp = latestBitmap
                            if (bmp != null) {
                                Image(
                                    bitmap = bmp,
                                    contentDescription = "PC webcam feed",
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                Text(
                                    text = if (camActive) "Waiting for webcam frames..." else "Camera preview stopped",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = VeloColors.TextSecondary
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Status: $camStatusText",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (camActive) VeloColors.Cyan else VeloColors.TextSecondary,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(Modifier.size(8.dp))
                            OutlinedButton(
                                onClick = {
                                    val jpg = latestJpegRef.get()
                                    if (jpg == null) {
                                        toastMessage = "No frame captured yet"
                                    } else {
                                        scope.launch(Dispatchers.IO) {
                                            val saved = saveJpegSnapshot(context, jpg)
                                            withContext(Dispatchers.Main) {
                                                toastMessage = if (saved) "Snapshot saved to Pictures/VeloDeck" else "Failed to save snapshot"
                                            }
                                        }
                                    }
                                },
                                enabled = latestBitmap != null,
                                modifier = Modifier.heightIn(min = 44.dp)
                            ) {
                                Icon(Icons.Rounded.CameraAlt, contentDescription = null, modifier = Modifier.size(17.dp))
                                Spacer(Modifier.size(6.dp))
                                Text("Snapshot")
                            }
                        }

                        if (inventory.cameras.isNotEmpty()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                inventory.cameras.forEach { cam ->
                                    SelectChip(
                                        label = cam.name,
                                        selected = cam.index == selectedCamIdx,
                                        onClick = {
                                            selectedCamIdx = cam.index
                                            if (camActive) {
                                                val p = pcCamPresets[selectedPresetIdx]
                                                client.updatePcCameraConfig(cam.index, p.width, p.height, p.fps, 72)
                                            }
                                        }
                                    )
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            pcCamPresets.forEachIndexed { idx, preset ->
                                SelectChip(
                                    label = preset.label,
                                    selected = idx == selectedPresetIdx,
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        selectedPresetIdx = idx
                                        if (camActive) {
                                            client.updatePcCameraConfig(selectedCamIdx, preset.width, preset.height, preset.fps, 72)
                                        }
                                    }
                                )
                            }
                        }

                        Button(
                            onClick = { if (camActive) stopPcCamera() else startPcCamera() },
                            enabled = inventory.allowed || camActive,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (camActive) VeloColors.Crimson else VeloColors.Cyan,
                                contentColor = VeloColors.Canvas
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 46.dp)
                        ) {
                            Icon(
                                imageVector = if (camActive) Icons.Rounded.VideocamOff else Icons.Rounded.Videocam,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.size(8.dp))
                            Text(if (camActive) "Stop PC Camera" else "Watch PC Camera")
                        }
                    }
                }

                // 2. PC Microphone Listener
                VeloSectionLabel("PC Microphone")
                VeloGlassCard(accent = if (pcMicActive) VeloColors.Emerald else null, cornerRadius = 18.dp) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "PC Mic: $pcMicStatusText",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (pcMicActive) VeloColors.Emerald else VeloColors.TextSecondary,
                                modifier = Modifier.weight(1f)
                            )
                            Surface(
                                onClick = { pcMicMuted = !pcMicMuted },
                                shape = RoundedCornerShape(10.dp),
                                color = if (pcMicMuted) VeloColors.Amber.copy(alpha = 0.16f) else VeloColors.Surface,
                                border = BorderStroke(1.dp, if (pcMicMuted) VeloColors.Amber else VeloColors.BorderStrong),
                                modifier = Modifier.heightIn(min = 44.dp)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = if (pcMicMuted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                                        contentDescription = if (pcMicMuted) "Unmute" else "Mute",
                                        tint = if (pcMicMuted) VeloColors.Amber else VeloColors.TextPrimary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = if (pcMicMuted) "Muted" else "Audio On",
                                        style = MaterialTheme.typography.labelMedium
                                    )
                                }
                            }
                        }

                        LinearProgressIndicator(
                            progress = { pcMicLevel.coerceIn(0f, 1f) },
                            color = VeloColors.Emerald,
                            trackColor = VeloColors.CanvasDeep,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                                .clip(RoundedCornerShape(999.dp))
                        )

                        Column {
                            Text(
                                text = "Gain: ${String.format(Locale.US, "%.1fx", pcMicGain)}",
                                style = MaterialTheme.typography.labelMedium,
                                color = VeloColors.TextSecondary
                            )
                            Slider(
                                value = pcMicGain,
                                onValueChange = { pcMicGain = it },
                                valueRange = 0.5f..2.0f,
                                colors = SliderDefaults.colors(
                                    thumbColor = VeloColors.Emerald,
                                    activeTrackColor = VeloColors.Emerald
                                )
                            )
                        }

                        if (inventory.mics.isNotEmpty()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                inventory.mics.forEach { mic ->
                                    SelectChip(
                                        label = mic.name,
                                        selected = mic.index == selectedMicIdx,
                                        onClick = {
                                            selectedMicIdx = mic.index
                                            if (pcMicActive) startPcMic()
                                        }
                                    )
                                }
                            }
                        }

                        Button(
                            onClick = { if (pcMicActive) stopPcMic() else startPcMic() },
                            enabled = inventory.allowed || pcMicActive,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (pcMicActive) VeloColors.Crimson else VeloColors.Emerald,
                                contentColor = VeloColors.Canvas
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 46.dp)
                        ) {
                            Icon(
                                imageVector = if (pcMicActive) Icons.Rounded.MicOff else Icons.Rounded.Mic,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.size(8.dp))
                            Text(if (pcMicActive) "Stop Listening" else "Listen to PC Mic")
                        }
                    }
                }

                // 3. Phone Mic -> PC
                VeloSectionLabel("Phone Mic -> PC")
                VeloGlassCard(accent = if (phoneMicActive) VeloColors.Cyan else null, cornerRadius = 18.dp) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = "Stream this phone's microphone to the output device selected on your PC (use VB-Cable to route it as a PC mic).",
                            style = MaterialTheme.typography.bodySmall,
                            color = VeloColors.TextSecondary
                        )
                        Text(
                            text = "Status: $phoneMicStatusText",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (phoneMicActive) VeloColors.Cyan else VeloColors.TextSecondary
                        )
                        LinearProgressIndicator(
                            progress = { phoneMicLevel.coerceIn(0f, 1f) },
                            color = VeloColors.Cyan,
                            trackColor = VeloColors.CanvasDeep,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                                .clip(RoundedCornerShape(999.dp))
                        )
                        Button(
                            onClick = { if (phoneMicActive) stopPhoneMic() else startPhoneMicWithPermission() },
                            enabled = inventory.allowed || phoneMicActive,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (phoneMicActive) VeloColors.Crimson else VeloColors.Cyan,
                                contentColor = VeloColors.Canvas
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 46.dp)
                        ) {
                            Icon(
                                imageVector = if (phoneMicActive) Icons.Rounded.MicOff else Icons.Rounded.Mic,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.size(8.dp))
                            Text(if (phoneMicActive) "Stop Phone Mic" else "Stream Phone Mic to PC")
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))
            }

            if (toastMessage != null) {
                VeloActionToast(
                    message = toastMessage.orEmpty(),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 24.dp)
                )
            }
        }
    }
}

@Composable
private fun SelectChip(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = if (selected) VeloColors.Cyan.copy(alpha = 0.16f) else VeloColors.Surface,
        border = BorderStroke(1.dp, if (selected) VeloColors.Cyan else VeloColors.BorderStrong),
        modifier = modifier.heightIn(min = 44.dp)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = if (selected) VeloColors.Cyan else VeloColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

private fun scalePcm16(src: ByteArray, offset: Int, length: Int, gain: Float): ByteArray {
    val evenLen = length and 0x7FFFFFFE
    val out = ByteArray(evenLen)
    var i = 0
    while (i < evenLen) {
        val lo = src[offset + i].toInt() and 0xFF
        val hi = src[offset + i + 1].toInt()
        val sample = (hi shl 8) or lo
        val scaled = (sample * gain).toInt().coerceIn(-32768, 32767)
        out[i] = (scaled and 0xFF).toByte()
        out[i + 1] = ((scaled shr 8) and 0xFF).toByte()
        i += 2
    }
    return out
}

private fun computePcm16Rms(buf: ByteArray, length: Int): Float {
    val samples = length / 2
    if (samples <= 0) return 0f
    var sumSq = 0.0
    var i = 0
    while (i + 1 < length) {
        val lo = buf[i].toInt() and 0xFF
        val hi = buf[i + 1].toInt()
        val s = ((hi shl 8) or lo).toFloat() / 32768f
        sumSq += s * s
        i += 2
    }
    return (sqrt(sumSq / samples) * 2.5).toFloat().coerceIn(0f, 1f)
}

private fun saveJpegSnapshot(context: Context, jpegBytes: ByteArray): Boolean {
    val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
    val filename = "VeloDeck_$stamp.jpg"
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, filename)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/VeloDeck")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
        try {
            resolver.openOutputStream(uri)?.use { it.write(jpegBytes) } ?: return false
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            true
        } catch (_: Throwable) {
            resolver.delete(uri, null, null)
            false
        }
    } else {
        @Suppress("DEPRECATION")
        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "VeloDeck")
        dir.mkdirs()
        val file = File(dir, filename)
        runCatching {
            FileOutputStream(file).use { it.write(jpegBytes) }
            true
        }.getOrDefault(false)
    }
}
