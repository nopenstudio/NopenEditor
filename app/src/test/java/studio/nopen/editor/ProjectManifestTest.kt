package studio.nopen.editor

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import studio.nopen.editor.project.ProjectManifest

class ProjectManifestTest {
    @Test fun writesDefaultManifestAndRoundTripsEscapedNames() {
        val manifest = ProjectManifest("İlk \"Oyun\"")
        val json = JSONObject(manifest.toJson())

        assertEquals(1, json.getInt("schemaVersion"))
        assertEquals("İlk \"Oyun\"", json.getString("name"))
        assertEquals("0.1.0", json.getString("version"))
        assertEquals("src/main.ns", json.getString("entry"))
        assertEquals(manifest, ProjectManifest.parse(manifest.toJson()))
    }

    @Test fun acceptsNestedEntryPaths() {
        val manifest = ProjectManifest("Örnek", "src/oyun/başla.ns", "2.0.1")
        assertEquals(manifest, ProjectManifest.parse(manifest.toJson()))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsTraversalEntry() {
        ProjectManifest("Örnek", "src/../main.ns")
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsNonSourceEntry() {
        ProjectManifest("Örnek", "src/main.txt")
    }
}
