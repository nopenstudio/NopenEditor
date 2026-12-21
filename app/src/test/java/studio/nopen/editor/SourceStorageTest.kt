package studio.nopen.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import studio.nopen.editor.project.Draft
import studio.nopen.editor.project.DraftStore
import studio.nopen.editor.project.LocalNode
import studio.nopen.editor.project.MAX_SOURCE_BYTES
import studio.nopen.editor.project.SourceConflict
import studio.nopen.editor.project.Workspace
import studio.nopen.editor.project.atomicWrite
import studio.nopen.editor.project.sourceText
import java.io.File
import java.io.IOException
import java.nio.file.Files

class SourceStorageTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun preservesOriginalOnFailedReplacementAndCompetingWrites() {
        val folder = temporary.newFolder()
        val file = File(folder, "a.ns").apply { writeText("özgün") }
        val node = LocalNode(folder).child("a.ns")!!
        assertThrows(IOException::class.java) {
            atomicWrite(file, "kayıt".toByteArray()) { throw IOException("Simüle edilen yazma hatası") }
        }
        assertEquals("özgün", file.readText())
        node.writeText("ilk değişiklik", "özgün")
        assertThrows(SourceConflict::class.java) { node.writeText("ikinci değişiklik", "özgün") }
        assertEquals("ilk değişiklik", file.readText())
    }

    @Test fun badUtf8AndOversizeFilesStayIntact() {
        val folder = temporary.newFolder()
        val invalid = File(folder, "bozuk.ns").apply { writeBytes(byteArrayOf(0xc3.toByte(), 0x28)) }
        val large = File(folder, "buyuk.ns").apply { writeBytes(ByteArray(MAX_SOURCE_BYTES + 1)) }
        val root = LocalNode(folder)
        assertThrows(IOException::class.java) { root.child(invalid.name)!!.readText() }
        assertThrows(IOException::class.java) { root.child(large.name)!!.readText() }
        assertEquals(listOf(0xc3.toByte(), 0x28.toByte()), invalid.readBytes().toList())
        assertEquals((MAX_SOURCE_BYTES + 1).toLong(), large.length())
    }

    @Test fun namesAndSymlinksCannotLeaveWorkspaceOrReplaceExistingFile() {
        val folder = temporary.newFolder()
        val outside = temporary.newFile("dış.ns").apply { writeText("değişmez") }
        Files.createSymbolicLink(File(folder, "bağ.ns").toPath(), outside.toPath())
        val root = LocalNode(folder)
        assertThrows(IllegalArgumentException::class.java) { root.child("..") }
        assertThrows(IllegalArgumentException::class.java) { root.createFile("../dış.ns") }
        assertThrows(IOException::class.java) { root.child("bağ.ns") }
        assertFalse(root.children().any { it.name == "bağ.ns" })
        root.createFile("var.ns").writeText("önceki", "")
        assertThrows(IOException::class.java) { root.createFile("var.ns") }
        assertEquals("önceki", root.child("var.ns")!!.readText())
        assertEquals("değişmez", outside.readText())
    }

    @Test fun durableDraftSurvivesRestartAndLeavesConflictingSourceUntouched() {
        val folder = temporary.newFolder()
        val root = LocalNode(folder)
        val source = root.createFile("main.ns")
        source.writeText("\uFEFFbir\r\nikİ", "")
        val drafts = DraftStore(temporary.newFolder())
        fun workspace() = Workspace("local:test", drafts, "test").apply { availableRoot = root }
        val edit = workspace().open("main.ns")
        edit.text = "bir\nikİ\nüç"
        edit.checkpoint()
        assertEquals("\uFEFFbir\r\nikİ", source.readText())
        val restored = workspace().open("main.ns")
        assertEquals(edit.text, restored.text)
        source.writeText("dış değişiklik", "\uFEFFbir\r\nikİ")
        assertThrows(SourceConflict::class.java) { restored.saveLocal() }
        assertEquals("dış değişiklik", source.readText())
        assertEquals(Draft("local:test", "main.ns", "\uFEFFbir\r\nikİ", edit.text), drafts.read("local:test", "main.ns"))
    }

    @Test fun longSourceCanRecoverAnEditNearTheEnd() {
        val root = LocalNode(temporary.newFolder())
        val drafts = DraftStore(temporary.newFolder())
        val lines = "// dize ".repeat(15) + "\n"
        val old = lines.repeat(4000)
        root.createFile("main.ns").writeText(old, "")
        fun workspace() = Workspace("local:uzun", drafts, "uzun").apply { availableRoot = root }
        val file = workspace().open("main.ns")
        file.text = old + "\"Son satır\" tut."
        file.checkpoint()
        workspace().open("main.ns").saveLocal()
        assertEquals(file.text, root.child("main.ns")!!.readText())
    }

    @Test fun keepsMixedEndingsOutsideEditedRegion() {
        assertEquals("\uFEFFbir\r\nikİ\nYENİ\rdört", sourceText("\uFEFFbir\r\nikİ\nüç\rdört", "bir\nikİ\nYENİ\ndört"))
    }

    @Test fun opensCommittedDraftCleanlyIfInterruptedBeforeDraftCleanup() {
        val folder = temporary.newFolder()
        val root = LocalNode(folder)
        val drafts = DraftStore(temporary.newFolder())
        val file = root.createFile("main.ns")
        file.writeText("eski", "")
        drafts.write(Draft("local:test", "main.ns", "eski", "yeni"))
        file.writeText("yeni", "eski")
        val reopened = Workspace("local:test", drafts, "test").apply { availableRoot = root }.open("main.ns")
        assertEquals("yeni", reopened.text)
        assertFalse(reopened.dirty)
        assertEquals(null, drafts.read("local:test", "main.ns"))
    }
}
