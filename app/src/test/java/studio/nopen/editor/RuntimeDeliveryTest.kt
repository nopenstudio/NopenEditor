package studio.nopen.editor

import android.content.Intent
import android.net.Uri
import androidx.core.content.IntentCompat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import studio.nopen.editor.project.ArchiveDelivery
import studio.nopen.editor.runtime.RuntimeLink

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RuntimeDeliveryTest {
    // Keep one Android context: AndroidX caches its FileProvider root per authority.
    @Test fun appLibrariesAndWorkersUseTemporaryReadOnlyContentGrants() {
        val context = RuntimeEnvironment.getApplication()
        val delivery = ArchiveDelivery(context)
        val intent = delivery.forRuntime("test.app", byteArrayOf(1), listOf(byteArrayOf(2), byteArrayOf(3)))
        val libraries = IntentCompat.getParcelableArrayListExtra(intent, RuntimeLink.LIBRARIES, Uri::class.java).orEmpty()
        assertEquals(RuntimeLink.RUNTIME_PACKAGE, intent.getPackage())
        assertEquals(RuntimeLink.MIME_TYPE, intent.type)
        assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, intent.flags)
        val clip = checkNotNull(intent.clipData)
        assertEquals(3, clip.itemCount)
        assertEquals(listOf(intent.data) + libraries, (0..2).map { clip.getItemAt(it).uri })
        assertTrue(libraries.all { it.scheme == "content" })
        assertEquals(listOf<Byte>(1, 2, 3), (0..2).map {
            context.contentResolver.openInputStream(clip.getItemAt(it).uri)!!.use { input -> input.readBytes().single() }
        })
        val workerIntent = delivery.forRuntime("main.app", byteArrayOf(1), emptyList(), mapOf("hesapla.app" to byteArrayOf(8)))
        assertEquals(listOf("hesapla.app"), workerIntent.getStringArrayListExtra(RuntimeLink.WORKER_NAMES))
        val workers = IntentCompat.getParcelableArrayListExtra(workerIntent, RuntimeLink.WORKERS, Uri::class.java)!!
        assertEquals(2, workerIntent.clipData!!.itemCount)
        assertEquals(workers.single(), workerIntent.clipData!!.getItemAt(1).uri)
        assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, workerIntent.flags)
        assertEquals(8, context.contentResolver.openInputStream(workers.single())!!.use { it.read() })
        assertThrows(IllegalArgumentException::class.java) {
            delivery.forRuntime("main.app", byteArrayOf(1), emptyList(), mapOf("../evil.app" to byteArrayOf(8)))
        }
    }
}
