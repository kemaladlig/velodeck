package com.velodeck.app.core

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.core.content.ContextCompat
import java.io.File

data class PhoneFileEntry(
    val name: String,
    val path: String,
    val isDir: Boolean,
    val size: Long,
    val mtime: Long
)

data class PhoneFileRoot(
    val label: String,
    val path: String
)

data class PhoneDirListing(
    val path: String,
    val parent: String,
    val roots: List<PhoneFileRoot>,
    val entries: List<PhoneFileEntry>
)

object PhoneFileProvider {
    private val invalidCharsRegex = Regex("""[<>:"/\\|?*\u0000-\u001F]""")

    fun sanitizePhoneFilename(rawName: String): String {
        val base = rawName.replace('\\', '/').substringAfterLast('/').trim()
        val cleaned = invalidCharsRegex.replace(base, "_").trim('.', ' ')
        if (cleaned.isBlank() || cleaned == "." || cleaned == "..") {
            return "dosya.bin"
        }
        return cleaned.take(180)
    }

    fun resolveSafeTarget(rootDir: File, rawPath: String?): File {
        val rootCanon = rootDir.canonicalFile
        val rootPrefix = if (rootCanon.path.endsWith(File.separator)) {
            rootCanon.path
        } else {
            rootCanon.path + File.separator
        }
        val candidate = if (rawPath.isNullOrBlank()) rootCanon else File(rawPath)
        val canon = candidate.canonicalFile
        if (canon != rootCanon && !canon.path.startsWith(rootPrefix)) {
            throw SecurityException("İzin verilen depolama kökü dışına çıkılamaz.")
        }
        return canon
    }

    fun resolveUniqueDest(dir: File, fileName: String): File {
        val clean = sanitizePhoneFilename(fileName)
        val candidate = File(dir, clean)
        if (!candidate.exists()) return candidate
        val dot = clean.lastIndexOf('.')
        val stem = if (dot > 0) clean.substring(0, dot) else clean
        val ext = if (dot > 0) clean.substring(dot) else ""
        for (idx in 1..999) {
            val alt = File(dir, "${stem}_$idx$ext")
            if (!alt.exists()) return alt
        }
        return File(dir, "${stem}_${System.currentTimeMillis()}$ext")
    }

    fun buildRoots(rootDir: File): List<PhoneFileRoot> {
        val rootCanon = rootDir.canonicalFile
        val roots = mutableListOf(PhoneFileRoot("Dahili Depolama", rootCanon.path))
        val candidates = listOf(
            "Download" to "İndirilenler",
            "DCIM" to "Kamera (DCIM)",
            "Pictures" to "Resimler",
            "Documents" to "Belgeler",
            "Music" to "Müzik",
            "Movies" to "Videolar"
        )
        for ((sub, label) in candidates) {
            val f = File(rootCanon, sub)
            if (f.isDirectory) {
                roots.add(PhoneFileRoot(label, f.canonicalPath))
            }
        }
        return roots
    }

    fun listDirectory(rootDir: File, rawPath: String?): PhoneDirListing {
        val rootCanon = rootDir.canonicalFile
        val target = resolveSafeTarget(rootCanon, rawPath)
        require(target.exists() && target.isDirectory) { "Klasör bulunamadı: ${target.path}" }

        val rawFiles = target.listFiles() ?: throw SecurityException("Klasör okunamadı: ${target.path}")
        val entries = rawFiles
            .asSequence()
            .filter { runCatching { it.exists() }.getOrDefault(false) }
            .map { f ->
                val isDir = f.isDirectory
                PhoneFileEntry(
                    name = f.name,
                    path = f.path,
                    isDir = isDir,
                    size = if (isDir) 0L else f.length(),
                    mtime = f.lastModified() / 1000L
                )
            }
            .sortedWith(compareBy<PhoneFileEntry> { !it.isDir }.thenBy { it.name.lowercase() })
            .take(500)
            .toList()

        val parent = if (target != rootCanon) target.parentFile?.canonicalPath ?: "" else ""
        return PhoneDirListing(
            path = target.path,
            parent = parent,
            roots = buildRoots(rootCanon),
            entries = entries
        )
    }

    fun externalStorageRoot(): File = Environment.getExternalStorageDirectory()

    fun hasStoragePermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            val read = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) ==
                PackageManager.PERMISSION_GRANTED
            val write = ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
                PackageManager.PERMISSION_GRANTED
            read && write
        }
    }

    fun createStoragePermissionIntent(context: Context): Intent {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Intent(
                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }
}
