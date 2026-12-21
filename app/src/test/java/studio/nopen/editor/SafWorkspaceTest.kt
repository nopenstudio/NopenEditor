package studio.nopen.editor

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.content.pm.ProviderInfo
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract.Document
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import studio.nopen.editor.project.WorkspaceStore
import java.io.File
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SafWorkspaceTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun draftAndCopyPreserveProviderOriginalAfterPermissionLoss() {
        val application = RuntimeEnvironment.getApplication()
        val original = temporary.newFile().apply { writeText("eski") }
        val exported = temporary.newFile()
        val provider = FixtureProvider(mapOf("main" to original, "copy" to exported, "broken" to temporary.newFile()))
        provider.attachInfo(application, ProviderInfo().apply { authority = "nopen.test"; this.exported = true })
        ShadowContentResolver.registerProviderInternal("nopen.test", provider)
        val tree = Uri.parse("content://nopen.test/tree/root")
        val copy = Uri.parse("content://nopen.test/document/copy")
        val originalUri = Uri.parse("content://nopen.test/document/main")
        val store = WorkspaceStore(application)
        val workspace = store.openTree(tree)
        assertTrue(workspace.root.writable)
        val file = workspace.open("main.ns")
        file.text = "üzerine yazılmayacak"
        file.saveLocal()
        assertEquals("eski", original.readText())
        assertThrows(IOException::class.java) { store.export(originalUri, file) }
        store.persist(listOf(workspace), workspace)

        application.contentResolver.releasePersistableUriPermission(tree,
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        val restarted = WorkspaceStore(application)
        val recent = restarted.restore().single()
        assertNull(recent.availableRoot)
        assertEquals("Klasör izni kayboldu. Aynı klasörü yeniden seçin.", recent.accessError)
        assertTrue("main.ns" in recent.draftPaths)
        val recovered = recent.open("main.ns")
        assertEquals(file.text, recovered.text)
        assertThrows(IOException::class.java) {
            restarted.export(Uri.parse("content://nopen.test/document/broken"), recovered)
        }
        assertEquals(file.text, restarted.restore().single().open("main.ns").text)
        restarted.export(copy, recovered)
        assertEquals(file.text, exported.readText())
        assertEquals("eski", original.readText())
        assertThrows(IOException::class.java) { restarted.export(copy, recovered) }
    }

    private class FixtureProvider(private val files: Map<String, File>) : ContentProvider() {
        override fun onCreate() = true
        override fun getType(uri: Uri) = "application/octet-stream"
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
            selectionArgs: Array<out String>?, sortOrder: String?): MatrixCursor {
            val columns = requireNotNull(projection)
            val cursor = MatrixCursor(columns)
            val id = if (uri.pathSegments.last() == "children") "main" else uri.lastPathSegment!!
            cursor.addRow(columns.map { column ->
                when (column) {
                    Document.COLUMN_DOCUMENT_ID -> id
                    Document.COLUMN_DISPLAY_NAME -> if (id == "root") "SAF Testi" else "main.ns"
                    Document.COLUMN_MIME_TYPE -> if (id == "root") Document.MIME_TYPE_DIR else "application/octet-stream"
                    Document.COLUMN_FLAGS -> if (id == "root") Document.FLAG_DIR_SUPPORTS_CREATE else Document.FLAG_SUPPORTS_WRITE
                    Document.COLUMN_LAST_MODIFIED -> 42L
                    else -> null
                }
            })
            return cursor
        }

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor =
            ParcelFileDescriptor.open(files.getValue(uri.lastPathSegment!!),
                if (mode == "r" || uri.lastPathSegment == "broken") ParcelFileDescriptor.MODE_READ_ONLY
                else ParcelFileDescriptor.MODE_WRITE_ONLY)

        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
    }
}
