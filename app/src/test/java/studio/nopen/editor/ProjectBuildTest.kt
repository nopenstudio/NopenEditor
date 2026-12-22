package studio.nopen.editor

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import studio.nopen.editor.compiler.CanonicalOutput
import studio.nopen.editor.project.artifactLibraries
import studio.nopen.editor.project.ProjectCompileError
import studio.nopen.editor.project.ProjectManifest
import studio.nopen.editor.project.WorkspaceStore
import studio.nopen.editor.project.buildInputs
import studio.nopen.editor.project.buildProject
import studio.nopen.editor.project.readBinary

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ProjectBuildTest {
    @Test fun buildsFromManifestAndTableAndRetainsPreviousArtifactOnError() {
        val workspace = WorkspaceStore(RuntimeEnvironment.getApplication()).createProject("Yapım")
        assertEquals("nopen.nst", workspace.manifest()?.table)
        assertEquals("", workspace.resolve("nopen.nst")!!.readText())
        workspace.open("nopen.nst").apply {
            text = "# korunur\ntut emit\n"
            saveLocal()
        }
        workspace.open("src/main.ns").apply {
            text = "7 emit."
            saveLocal()
        }
        val result = buildProject(buildInputs(workspace))
        assertEquals("build/Yapım.app", result.path)
        assertArrayEquals(result.bytes, workspace.resolve(result.path)!!.readBinary())
        workspace.open("nopen.nst").apply { text = "tut emit\nise emit"; checkpoint() }
        val failure = assertThrows(ProjectCompileError::class.java) { buildProject(buildInputs(workspace)) }
        assertEquals("nopen.nst", failure.path)
        assertArrayEquals(result.bytes, workspace.resolve(result.path)!!.readBinary())
    }

    @Test fun rebuildingSameAppSelectsNewLibraryGeneration() {
        val workspace = WorkspaceStore(RuntimeEnvironment.getApplication()).createProject("Kitaplık")
        val input = buildInputs(workspace)
        val app = buildProject(input)
        buildProject(input) { CanonicalOutput(app.bytes, mapOf("hesap.nbl" to byteArrayOf(1))) }
        assertArrayEquals(byteArrayOf(1), workspace.artifactLibraries(app.path, app.bytes).single())
        buildProject(input) { CanonicalOutput(app.bytes, mapOf("hesap.nbl" to byteArrayOf(2))) }
        assertArrayEquals(byteArrayOf(2), workspace.artifactLibraries(app.path, app.bytes).single())
    }

    @Test fun renamesAndDeletesWithinProjectWithoutChangingOtherFiles() {
        val workspace = WorkspaceStore(RuntimeEnvironment.getApplication()).createProject("Gezgin")
        val root = workspace.root
        val folder = root.createDirectory("test")
        folder.createFile("not.txt").writeText("not", "")
        val renamed = folder.rename("yeniden")
        assertNull(root.child("test"))
        assertEquals("not", workspace.resolve("yeniden/not.txt")!!.readText())
        assertThrows(IllegalArgumentException::class.java) { renamed.rename("../kaçış") }
        renamed.delete()
        assertNull(root.child("yeniden"))
        assertNotNull(root.child(ProjectManifest.FILE_NAME))
    }
}
