package studio.nopen.runner

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import androidx.core.net.toUri
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import studio.nopen.editor.runtime.RuntimeLink
import java.io.File
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PackageDiscoveryTest {
    @Test fun scanFindsAppsAndLoadsOnlyMatchingGeneratedLibraries() {
        val context = RuntimeEnvironment.getApplication()
        val app = byteArrayOf(1)
        val source = mapOf("game" to app, "worker" to byteArrayOf(9), "index" to "c".repeat(64).toByteArray(), "current" to byteArrayOf(2), "other" to byteArrayOf(3), "manual" to byteArrayOf(4))
        val folders = mapOf(
            "root" to listOf(Triple("build", "build", true), Triple("libs", "libs", true)),
            "build" to listOf(Triple("game", "game.app", false), Triple("worker", "hesapla.app", false), Triple("groups", "game.app.libraries", true)),
            "groups" to listOf(Triple("v2", RuntimeLink.digest(app), true), Triple("v1", "0".repeat(64), true)),
            "v2" to listOf(Triple("index", "current.txt", false), Triple("newer", "c".repeat(64), true),
                Triple("older", "d".repeat(64), true)),
            "newer" to listOf(Triple("current", "current.nbl", false)),
            "older" to listOf(Triple("other", "other.nbl", false)),
            "v1" to listOf(Triple("other", "other.nbl", false)),
            "libs" to listOf(Triple("manual", "manual.nbl", false)),
        )
        val provider = object : ContentProvider() {
            override fun onCreate() = true
            override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
                selectionArgs: Array<out String>?, sortOrder: String?): MatrixCursor =
                MatrixCursor(checkNotNull(projection)).apply {
                    folders[DocumentsContract.getDocumentId(uri)].orEmpty().forEach { (id, name, directory) ->
                        addRow(arrayOf(id, name, if (directory) DocumentsContract.Document.MIME_TYPE_DIR else "application/octet-stream"))
                    }
                }

            override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
                val bytes = source.getValue(DocumentsContract.getDocumentId(uri))
                val file = File.createTempFile("nopen-test-", ".bin", context.cacheDir)
                file.writeBytes(bytes)
                return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).also { file.delete() }
            }

            override fun getType(uri: Uri) = "application/octet-stream"
            override fun insert(uri: Uri, values: ContentValues?) = null
            override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
            override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
        }
        provider.attachInfo(context, ProviderInfo().apply { authority = "nopen.documents" })
        ShadowContentResolver.registerProviderInternal("nopen.documents", provider)
        val packages = Packages(context.contentResolver)
        val entry = packages.scan(DocumentsContract.buildTreeDocumentUri("nopen.documents", "root")).single { it.name == "game.app" }
        assertEquals("game.app", entry.name)
        val loaded = packages.read(entry)
        assertArrayEquals(app, loaded.app)
        assertArrayEquals(byteArrayOf(9), loaded.workers.getValue("hesapla.app"))
        assertEquals(setOf<Byte>(2, 4), loaded.libraries.map { it.single() }.toSet())
        assertThrows(IOException::class.java) { packages.fromUri("file:///data/game.app".toUri()) }
    }
}
