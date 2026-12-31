package studio.nopen.editor.runtime

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class AndroidScriptHostTest {
    @Test fun permissionAndPackageScopedNotificationIdentity() {
        val app: Application = RuntimeEnvironment.getApplication()
        val manager = app.getSystemService(NotificationManager::class.java)
        val denied = AndroidScriptHost(app, "denied", false)
        val first = AndroidScriptHost(app, "first", true)
        val second = AndroidScriptHost(app, "second", true)

        assertFalse(first.post("Başlık", "İleti", "Mesajlar", "1", false, false))
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        assertFalse(denied.post("Başlık", "İleti", "Mesajlar", "1", false, false))

        assertTrue(first.post("Başlık", "Bir", "Mesajlar", "1", false, false))
        assertTrue(first.post("Başlık", "İki", "Mesajlar", "1", false, false))
        assertTrue(second.post("Başlık", "Üç", "Mesajlar", "1", false, false))
        assertEquals(2, manager.activeNotifications.size)
        assertFalse(denied.clear(""))
        assertTrue(first.clear(""))
        assertEquals(1, manager.activeNotifications.size)
    }
}
