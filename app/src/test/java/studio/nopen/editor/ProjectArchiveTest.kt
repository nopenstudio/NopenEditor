package studio.nopen.editor

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import studio.nopen.editor.project.LocalNode
import studio.nopen.editor.project.ProjectArchive
import studio.nopen.editor.project.ProjectManifest
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ProjectArchiveTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun roundTripsTreeIncludingEmptyFoldersAndBinaryAssets() {
        val source = temporary.newFolder()
        val root = LocalNode(source)
        root.createFile("nopen.project.json").writeText(ProjectManifest("Test").toJson(), "")
        root.createFile("nopen.nst").writeText("# örnek\ntut emit\n", "")
        root.createDirectory("libs")
        root.createDirectory("src").createFile("main.ns").writeText("1 tut.", "")
        root.createDirectory("build").createFile("Test.app").writeBinary(byteArrayOf(0, -1, 8, 6), ByteArray(0))
        val zipped = ByteArrayOutputStream()
        ProjectArchive.write(root, zipped, mapOf("src/main.ns" to "2 tut."))
        val output = temporary.newFolder()
        assertEquals(output, ProjectArchive.extract(zipped.toByteArray().inputStream(), output))
        assertTrue(File(output, "libs").isDirectory)
        assertEquals("2 tut.", File(output, "src/main.ns").readText())
        assertEquals("# örnek\ntut emit\n", File(output, "nopen.nst").readText())
        assertArrayEquals(byteArrayOf(0, -1, 8, 6), File(output, "build/Test.app").readBytes())
        assertEquals("1 tut.", File(source, "src/main.ns").readText())
    }

    @Test fun refusesZipSlipAbsoluteAndBackslashPaths() {
        val staging = temporary.newFolder()
        val outside = File(staging.parentFile, "outside")
        for (path in listOf("../outside", "/outside", "C:/outside", "src/../../outside", "src\\..\\outside")) {
            val output = ByteArrayOutputStream()
            ZipOutputStream(output).use {
                it.putNextEntry(ZipEntry(path))
                it.write(byteArrayOf(42))
                it.closeEntry()
            }
            assertThrows(IOException::class.java) { ProjectArchive.extract(output.toByteArray().inputStream(), staging) }
            assertFalse(outside.exists())
            assertTrue(staging.list().orEmpty().isEmpty())
        }
    }
}
