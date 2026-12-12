package com.velodeck.app.features

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.InsertDriveFile
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.velodeck.app.core.ConnectionClient
import com.velodeck.app.core.FileEntry
import com.velodeck.app.core.FileRoot
import com.velodeck.app.core.PhoneFileProvider
import com.velodeck.app.ui.components.VeloBackdrop
import com.velodeck.app.ui.components.VeloGlassCard
import com.velodeck.app.ui.components.VeloScreenHeader
import com.velodeck.app.ui.theme.VeloColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

@Composable
fun FileTransferScreen(
    client: ConnectionClient,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var roots by remember { mutableStateOf<List<FileRoot>>(emptyList()) }
    var currentPath by remember { mutableStateOf("") }
    var parentPath by remember { mutableStateOf("") }
    var entries by remember { mutableStateOf<List<FileEntry>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var statusText by remember { mutableStateOf<String?>(null) }
    var transferLabel by remember { mutableStateOf<String?>(null) }
    var transferProgress by remember { mutableFloatStateOf(0f) }

    fun loadDir(path: String?) {
        scope.launch {
            loading = true
            statusText = null
            runCatching {
                withContext(Dispatchers.IO) { client.listPcFiles(path) }
            }.onSuccess { listing ->
                currentPath = listing.path
                parentPath = listing.parent
                entries = listing.entries
            }.onFailure { err ->
                statusText = err.localizedMessage ?: "Could not read folder."
            }
            loading = false
        }
    }

    LaunchedEffect(Unit) {
        runCatching {
            withContext(Dispatchers.IO) { client.fetchFileRoots() }
        }.onSuccess { roots = it }
        loadDir(null)
    }

    val uploadPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris: List<Uri> ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            for (uri in uris) {
                val (name, size) = queryUriMeta(context, uri)
                transferLabel = "Sending: $name"
                transferProgress = 0f
                runCatching {
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openInputStream(uri)?.use { stream ->
                            client.uploadFileToPc(
                                dirPath = currentPath.ifBlank { null },
                                fileName = name,
                                contentLength = size,
                                inputStream = stream
                            ) { sent, total ->
                                if (total > 0) transferProgress = (sent.toFloat() / total).coerceIn(0f, 1f)
                            }
                        } ?: error("Could not open file")
                    }
                }.onSuccess {
                    statusText = "Sent to PC: $name"
                }.onFailure { err ->
                    statusText = "Upload error: ${err.localizedMessage}"
                }
            }
            transferLabel = null
            loadDir(currentPath.ifBlank { null })
        }
    }

    fun downloadEntry(entry: FileEntry) {
        scope.launch {
            transferLabel = "Downloading: ${entry.name}"
            transferProgress = 0f
            runCatching {
                withContext(Dispatchers.IO) {
                    saveFileToDownloads(context, entry.name) { outStream ->
                        client.downloadPcFile(entry.path, outStream) { got, total ->
                            if (total > 0) transferProgress = (got.toFloat() / total).coerceIn(0f, 1f)
                        }
                    }
                }
            }.onSuccess {
                statusText = "Downloaded (Downloads/VeloDeck): ${entry.name}"
            }.onFailure { err ->
                statusText = "Download error: ${err.localizedMessage}"
            }
            transferLabel = null
        }
    }

    VeloBackdrop(accent = VeloColors.Cobalt) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            VeloScreenHeader(
                title = "PC File Explorer",
                subtitle = currentPath.ifBlank { "Loading..." },
                onBack = onBack,
                trailing = {
                    Button(
                        onClick = { uploadPicker.launch(arrayOf("*/*")) },
                        modifier = Modifier.height(44.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = VeloColors.Cyan, contentColor = VeloColors.Canvas)
                    ) {
                        Icon(Icons.Rounded.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                        Text(" Send", fontWeight = FontWeight.Bold)
                    }
                }
            )

            StorageAccessBanner(
                onlyWhenMissing = true,
                onGranted = { client.clearPhoneFsPermissionRequest() }
            )

            // Quick root chips + Parent dir
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (parentPath.isNotBlank()) {
                    Surface(
                        onClick = { loadDir(parentPath) },
                        shape = RoundedCornerShape(10.dp),
                        color = VeloColors.Elevated,
                        border = BorderStroke(1.dp, VeloColors.BorderStrong)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(Icons.Rounded.ArrowUpward, contentDescription = null, modifier = Modifier.size(15.dp), tint = VeloColors.Cyan)
                            Text("Up", style = MaterialTheme.typography.bodySmall, color = VeloColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
                roots.forEach { root ->
                    val active = currentPath.equals(root.path, ignoreCase = true)
                    Surface(
                        onClick = { loadDir(root.path) },
                        shape = RoundedCornerShape(10.dp),
                        color = if (active) VeloColors.CyanMuted else VeloColors.SurfaceTop,
                        border = BorderStroke(1.dp, if (active) VeloColors.Cyan else VeloColors.Border)
                    ) {
                        Text(
                            text = root.label,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (active) VeloColors.Cyan else VeloColors.TextPrimary
                        )
                    }
                }
            }

            if (transferLabel != null) {
                VeloGlassCard(accent = VeloColors.Cyan, cornerRadius = 14.dp) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = transferLabel!!,
                                style = MaterialTheme.typography.bodySmall,
                                color = VeloColors.Cyan,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = "${(transferProgress * 100).toInt()}%",
                                style = MaterialTheme.typography.labelLarge,
                                color = VeloColors.Cyan
                            )
                        }
                        LinearProgressIndicator(
                            progress = { transferProgress },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp),
                            color = VeloColors.Cyan,
                            trackColor = VeloColors.Elevated
                        )
                    }
                }
            }

            if (statusText != null) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = VeloColors.SurfaceTop,
                    border = BorderStroke(1.dp, VeloColors.Emerald.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = statusText!!,
                        modifier = Modifier.padding(12.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = VeloColors.Emerald
                    )
                }
            }

            if (loading) {
                Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = VeloColors.Cyan)
                }
            } else if (entries.isEmpty()) {
                VeloGlassCard(
                    cornerRadius = 18.dp,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.FolderOpen,
                            contentDescription = null,
                            tint = VeloColors.TextSecondary,
                            modifier = Modifier.size(36.dp)
                        )
                        Text("This folder is empty", style = MaterialTheme.typography.bodyMedium, color = VeloColors.TextSecondary)
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(entries, key = { it.path }) { entry ->
                        val (entryIcon, entryAccent) = fileIconAndAccent(entry)
                        VeloGlassCard(
                            onClick = { if (entry.isDir) loadDir(entry.path) else downloadEntry(entry) },
                            cornerRadius = 16.dp
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(11.dp),
                                    color = entryAccent.copy(alpha = 0.16f),
                                    border = BorderStroke(1.dp, entryAccent.copy(alpha = 0.35f)),
                                    modifier = Modifier.size(40.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = entryIcon,
                                            contentDescription = null,
                                            tint = entryAccent,
                                            modifier = Modifier.size(21.dp)
                                        )
                                    }
                                }
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = entry.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = if (entry.isDir) "Folder" else formatFileSize(entry.size),
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                                if (!entry.isDir) {
                                    Surface(
                                        onClick = {
                                            scope.launch {
                                                runCatching {
                                                    withContext(Dispatchers.IO) { client.openPcFile(entry.path) }
                                                }.onSuccess { statusText = "Opened on PC: ${entry.name}" }
                                            }
                                        },
                                        shape = RoundedCornerShape(10.dp),
                                        color = VeloColors.Elevated,
                                        border = BorderStroke(1.dp, VeloColors.Border),
                                        modifier = Modifier.size(44.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                Icons.AutoMirrored.Rounded.OpenInNew,
                                                contentDescription = "Open on PC",
                                                tint = VeloColors.TextPrimary,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                    Surface(
                                        onClick = { downloadEntry(entry) },
                                        shape = RoundedCornerShape(10.dp),
                                        color = VeloColors.EmeraldMuted,
                                        border = BorderStroke(1.dp, VeloColors.Emerald.copy(alpha = 0.4f)),
                                        modifier = Modifier.size(44.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                Icons.Rounded.Download,
                                                contentDescription = "Download",
                                                tint = VeloColors.Emerald,
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun fileIconAndAccent(entry: FileEntry): Pair<ImageVector, Color> {
    if (entry.isDir) return Icons.Rounded.Folder to VeloColors.Amber
    val ext = entry.name.substringAfterLast('.', "").lowercase()
    return when (ext) {
        "jpg", "jpeg", "png", "webp", "gif" -> Icons.Rounded.Image to VeloColors.Violet
        "mp4", "mkv", "mov", "avi", "webm" -> Icons.Rounded.Movie to VeloColors.Crimson
        "mp3", "wav", "flac", "aac", "ogg" -> Icons.Rounded.MusicNote to VeloColors.Emerald
        else -> Icons.AutoMirrored.Rounded.InsertDriveFile to VeloColors.Cyan
    }
}

private fun formatFileSize(bytes: Long): String = when {
    bytes >= 1024L * 1024L * 1024L -> String.format("%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
    bytes >= 1024L * 1024L -> String.format("%.1f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> String.format("%.0f KB", bytes / 1024.0)
    else -> "$bytes B"
}

private fun queryUriMeta(context: Context, uri: Uri): Pair<String, Long> {
    var name = "file.bin"
    var size = -1L
    context.contentResolver.query(uri, null, null, null, null)?.use { c ->
        if (c.moveToFirst()) {
            val nameIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            val sizeIdx = c.getColumnIndex(OpenableColumns.SIZE)
            if (nameIdx >= 0) name = c.getString(nameIdx) ?: name
            if (sizeIdx >= 0 && !c.isNull(sizeIdx)) size = c.getLong(sizeIdx)
        }
    }
    return name to size
}

private fun saveFileToDownloads(
    context: Context,
    fileName: String,
    writer: (java.io.OutputStream) -> Unit
) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, fileName)
            put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/VeloDeck")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: error("Could not open Downloads folder")
        context.contentResolver.openOutputStream(uri)?.use(writer)
        values.clear()
        values.put(MediaStore.Downloads.IS_PENDING, 0)
        context.contentResolver.update(uri, values, null, null)
    } else {
        @Suppress("DEPRECATION")
        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "VeloDeck")
        dir.mkdirs()
        FileOutputStream(File(dir, fileName)).use(writer)
    }
}

@Composable
fun StorageAccessBanner(
    onlyWhenMissing: Boolean = true,
    onGranted: () -> Unit = {}
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var hasPerm by remember { mutableStateOf(PhoneFileProvider.hasStoragePermission(context)) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val now = PhoneFileProvider.hasStoragePermission(context)
                hasPerm = now
                if (now) onGranted()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val legacyLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        val now = PhoneFileProvider.hasStoragePermission(context)
        hasPerm = now
        if (now) onGranted()
    }

    if (hasPerm && onlyWhenMissing) return

    VeloGlassCard(accent = VeloColors.Amber, cornerRadius = 16.dp) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.Security,
                contentDescription = null,
                tint = VeloColors.Amber,
                modifier = Modifier.size(22.dp)
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "PC to Phone Files",
                    style = MaterialTheme.typography.labelLarge,
                    color = VeloColors.Amber
                )
                Text(
                    text = "Grant one-time storage access so the PC can see your phone folders.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
            Button(
                onClick = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        runCatching { context.startActivity(PhoneFileProvider.createStoragePermissionIntent(context)) }
                    } else {
                        legacyLauncher.launch(
                            arrayOf(
                                Manifest.permission.READ_EXTERNAL_STORAGE,
                                Manifest.permission.WRITE_EXTERNAL_STORAGE
                            )
                        )
                    }
                },
                modifier = Modifier.height(40.dp),
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = VeloColors.Amber,
                    contentColor = VeloColors.Canvas
                )
            ) {
                Text("Allow", fontWeight = FontWeight.Bold)
            }
        }
    }
}
