package com.rimon.smartfamily

import com.rimon.smartfamily.share.FileStore
import com.rimon.smartfamily.ui.screens.fileProblem
import com.rimon.smartfamily.sync.SupabaseException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class FileStoreTest {
    private fun zip(vararg names: String): File = File.createTempFile("tmp", ".zip").apply { deleteOnExit(); ZipOutputStream(outputStream()).use { z -> names.forEach { z.putNextEntry(ZipEntry(it)); z.write(1); z.closeEntry() } } }

    @Test fun anAppIsFoundByWhatIsInside() {
        assertTrue(FileStore.isApk(zip("AndroidManifest.xml", "classes.dex"))); assertFalse(FileStore.isApk(zip("a.txt")))
        assertTrue("an app inside a zip", FileStore.holdsApp(zip("games/x.apk"))); assertFalse(FileStore.holdsApp(zip("a.txt")))
        assertFalse(FileStore.holdsApp(File.createTempFile("tmp", ".jpg").apply { writeText("hello") })); assertFalse(FileStore.holdsApp(File.createTempFile("tmp", ".jpg")))
        assertTrue(FileStore.looksLikeApp("Game.APK", "application/octet-stream")); assertFalse(FileStore.looksLikeApp("a.pdf", "application/pdf"))
    }

    @Test fun everyFailureHasItsReason() {
        assertEquals(R.string.fl_gone, fileProblem(SupabaseException(404, "x"))); assertEquals(R.string.fl_offline, fileProblem(java.net.UnknownHostException("x")))
        assertEquals(R.string.fl_no_room, fileProblem(java.io.IOException("write failed: ENOSPC (No space left on device)"))); assertEquals(R.string.fl_failed, fileProblem(IllegalStateException("x")))
    }

    @Test fun aCutDownloadLeavesNothing() {
        val d = File.createTempFile("dir", "").apply { delete(); mkdirs() }; val f = File(d, "a.bin")
        FileStore.writeWhole(f, ByteArray(10)); assertEquals(listOf("a.bin"), d.list()!!.toList()); assertEquals(10, f.length())
    }
}
