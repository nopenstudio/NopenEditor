package studio.nopen.editor

import android.content.Intent
import android.view.Surface
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import studio.nopen.editor.runtime.BackgroundRuntimeHost
import studio.nopen.editor.runtime.ConsoleLine
import studio.nopen.editor.runtime.NopenBackgroundService
import studio.nopen.editor.runtime.NopenRuntimeBridge
import studio.nopen.editor.runtime.NopenRuntimeBridge.Phase
import studio.nopen.editor.ui.RunScreen

@RunWith(RobolectricTestRunner::class)
class BackgroundExecutionTest {
    @Before fun setUp() { BackgroundRuntimeHost.resetForTest() }
    @After fun tearDown() { BackgroundRuntimeHost.resetForTest() }

    @Test fun sessionSurvivesMainActivityOnStopBuffersOutputAndStopsFromNotification() {
        val app = RuntimeEnvironment.getApplication()
        val fakeBridge = FakeLongRunningBridge()

        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            val activity = controller.get()
            val runScreen = RunScreen(activity, fakeBridge, {}, { _, _ -> })
            runScreen.start(NopenRuntimeBridge.Request("bot-proj", "src/bot.ns", "bot", allowBackground = true), showController = false)
            shadowOf(activity.mainLooper).idle()

            assertTrue("Session must be active after start", BackgroundRuntimeHost.isActive)
            assertFalse("Session must not be closed", fakeBridge.lastSession!!.closed)
            val startedService = shadowOf(app).nextStartedService
            assertNotNull("NopenBackgroundService must be started", startedService)
            assertEquals(NopenBackgroundService::class.java.name, startedService.component?.className)
            assertEquals(NopenBackgroundService.ACTION_START, startedService.action)

            // Simulate user switching to another app (Activity goes through onPause -> onStop)
            controller.pause().stop()
            shadowOf(activity.mainLooper).idle()

            assertTrue("Session MUST stay alive in background (onStop)", BackgroundRuntimeHost.isActive)
            assertFalse("Session MUST NOT be closed on onStop", fakeBridge.lastSession!!.closed)

            // Emit output WHILE in background and even while UI is detached (config change / recreate)
            runScreen.detachUi()
            fakeBridge.lastListener!!.onOutput(ConsoleLine("ARKA_PLAN_MESAJ_1"))
            fakeBridge.lastListener!!.onOutput(ConsoleLine("ARKA_PLAN_MESAJ_2"))
            shadowOf(activity.mainLooper).idle()

            // Return to foreground / re-attach UI
            controller.restart().start().resume()
            val reattachedScreen = RunScreen(activity, fakeBridge, {}, { _, _ -> })
            assertTrue("Re-attaching to active background session must succeed", reattachedScreen.reattachIfRunning())
            shadowOf(activity.mainLooper).idle()
            val lines = reattachedScreen.consoleSnapshot().map { it.text }
            assertTrue("Background output must be preserved: $lines", "ARKA_PLAN_MESAJ_1" in lines)
            assertTrue("Background output must be preserved: $lines", "ARKA_PLAN_MESAJ_2" in lines)

            // Simulate user tapping '■ Durdur' in the Android notification
            val serviceController = Robolectric.buildService(
                NopenBackgroundService::class.java,
                Intent(app, NopenBackgroundService::class.java).setAction(NopenBackgroundService.ACTION_STOP),
            )
            serviceController.create().startCommand(0, 1)
            shadowOf(activity.mainLooper).idle()

            assertTrue("Notification stop action must close the active session", fakeBridge.lastSession!!.closed)
            assertFalse("BackgroundRuntimeHost must become inactive after notification stop", BackgroundRuntimeHost.isActive)
        } finally {
            controller.destroy()
        }
    }

    @Test fun completingInBackgroundStopsForegroundServiceCleanly() {
        val app = RuntimeEnvironment.getApplication()
        val fakeBridge = FakeLongRunningBridge()
        val runScreen = RunScreen(app, fakeBridge, {}, { _, _ -> })
        runScreen.start(NopenRuntimeBridge.Request("job-proj", "src/job.ns", "job", allowBackground = true), showController = false)
        shadowOf(app.mainLooper).idle()
        assertTrue(BackgroundRuntimeHost.isActive)

        runScreen.detachUi()
        fakeBridge.lastListener!!.onOutput(ConsoleLine("BITTI_CIKTI"))
        fakeBridge.lastListener!!.onPhase(Phase.COMPLETED)
        shadowOf(app.mainLooper).idle()

        assertFalse("Host must be inactive after natural completion", BackgroundRuntimeHost.isActive)
        val stoppedService = shadowOf(app).nextStoppedService
        assertNotNull("NopenBackgroundService must be stopped upon completion", stoppedService)
        assertEquals(NopenBackgroundService::class.java.name, stoppedService.component?.className)
    }

    @Test fun foregroundServiceStaysOffWithoutBackgroundConsent() {
        val app = RuntimeEnvironment.getApplication()
        val bridge = FakeLongRunningBridge()
        val runScreen = RunScreen(app, bridge, {}, { _, _ -> })
        runScreen.start(NopenRuntimeBridge.Request("local", "src/main.ns", ""), showController = false)
        shadowOf(app.mainLooper).idle()

        assertTrue(BackgroundRuntimeHost.isActive)
        assertNull(shadowOf(app).nextStartedService)
    }

    private class FakeLongRunningBridge : NopenRuntimeBridge {
        override val backendName: String = "Test Background Runtime"
        var lastSession: FakeSession? = null
        var lastListener: NopenRuntimeBridge.Listener? = null

        override fun start(
            request: NopenRuntimeBridge.Request,
            listener: NopenRuntimeBridge.Listener,
        ): NopenRuntimeBridge.Session {
            lastListener = listener
            val session = FakeSession()
            lastSession = session
            listener.onPhase(Phase.RUNNING)
            return session
        }
    }

    private class FakeSession : NopenRuntimeBridge.Session {
        @Volatile var closed = false
        override fun submitInput(text: String) = Unit
        override fun setSurface(surface: Surface?, width: Int, height: Int) = Unit
        override fun close() { closed = true }
    }
}
