package studio.nopen.editor

import android.content.Intent
import android.net.Uri
import androidx.core.content.IntentCompat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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
    @Test fun appAndAllLibrariesUseTemporaryReadOnlyContentGrants() {
        val context = RuntimeEnvironment.getApplication()
        val intent = ArchiveDelivery(context).forRuntime("test.app", byteArrayOf(1), listOf(byteArrayOf(2), byteArrayOf(3)))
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
    }
}
