package com.velodeck.app

import com.velodeck.app.core.PhoneFileProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PhoneFileProviderTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun sanitizePhoneFilenameStripsTraversalAndIllegalChars() {
        assertEquals("secret_.txt", PhoneFileProvider.sanitizePhoneFilename("../../evil/secret?.txt"))
        assertEquals("dosya.bin", PhoneFileProvider.sanitizePhoneFilename(".."))
        assertEquals("photo_1.jpg", PhoneFileProvider.sanitizePhoneFilename("Download\\photo:1.jpg"))
    }

    @Test
    fun listDirectorySortsDirsFirstAndBuildsRoots() {
        val root = tempFolder.newFolder("storage")
        File(root, "Download").mkdirs()
        File(root, "DCIM").mkdirs()
        File(root, "zebra.txt").writeText("z")
        File(root, "Alpha.jpg").writeText("a")
        File(root, "Notes").mkdirs()

        val listing = PhoneFileProvider.listDirectory(root, null)
        assertEquals(root.canonicalPath, listing.path)
        assertEquals("", listing.parent)
        assertTrue(listing.roots.any { it.label == "İndirilenler" })
        assertTrue(listing.roots.any { it.label == "Kamera (DCIM)" })

        // First 3 items are directories sorted alphabetically, then files sorted alphabetically
        assertTrue(listing.entries[0].isDir)
        assertTrue(listing.entries[1].isDir)
        assertTrue(listing.entries[2].isDir)
        assertEquals("DCIM", listing.entries[0].name)
        assertEquals("Download", listing.entries[1].name)
        assertEquals("Notes", listing.entries[2].name)
        assertFalse(listing.entries[3].isDir)
        assertEquals("Alpha.jpg", listing.entries[3].name)
        assertEquals("zebra.txt", listing.entries[4].name)
    }

    @Test(expected = SecurityException::class)
    fun resolveSafeTargetBlocksTraversalOutsideRoot() {
        val root = tempFolder.newFolder("phone_root")
        val outside = tempFolder.newFile("secret.txt")
        PhoneFileProvider.resolveSafeTarget(root, outside.absolutePath)
    }

    @Test
    fun resolveUniqueDestAvoidsOverwritingExistingFiles() {
        val dir = tempFolder.newFolder("dl")
        val first = PhoneFileProvider.resolveUniqueDest(dir, "report.pdf")
        assertEquals("report.pdf", first.name)
        first.writeText("1")

        val second = PhoneFileProvider.resolveUniqueDest(dir, "report.pdf")
        assertEquals("report_1.pdf", second.name)
    }
}
