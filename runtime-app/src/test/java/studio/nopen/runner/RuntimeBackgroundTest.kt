package studio.nopen.runner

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
import studio.nopen.editor.runtime.NopenRuntimeBridge
import studio.nopen.editor.runtime.NopenRuntimeBridge.Phase

@RunWith(RobolectricTestRunner::class)
class RuntimeBackgroundTest {
    @Before fun setUp() { BackgroundRuntimeHost.resetForTest() }
    @After fun tearDown() { BackgroundRuntimeHost.resetForTest() }

    @Test fun runtimeActivityKeepsActiveProgramAliveOnBackgroundSwitch() {
        val app = RuntimeEnvironment.getApplication()
        var closed = false
        var capturedListener: NopenRuntimeBridge.Listener? = null
        val bridge = object : NopenRuntimeBridge {
            override val backendName = "Test Runtime"
            override fun start(
                request: NopenRuntimeBridge.Request,
                listener: NopenRuntimeBridge.Listener,
            ): NopenRuntimeBridge.Session {
                capturedListener = listener
                listener.onPhase(Phase.RUNNING)
                return object : NopenRuntimeBridge.Session {
                    override fun submitInput(text: String) = Unit
                    override fun setSurface(surface: Surface?, width: Int, height: Int) = Unit
                    override fun close() { closed = true }
                }
            }
        }

        // Start a session in BackgroundRuntimeHost (simulating an active .app run in Nopen Runtime)
        BackgroundRuntimeHost.start(app, bridge, NopenRuntimeBridge.Request("demo", "bot.app", ""), uiObserver = null)
        shadowOf(app.mainLooper).idle()
        assertTrue(BackgroundRuntimeHost.isActive)

        // Launch RuntimeActivity (re-attaches to running background session), then switch away (pause -> stop)
        val controller = Robolectric.buildActivity(RuntimeActivity::class.java).setup()
        try {
            shadowOf(app.mainLooper).idle()
            controller.pause().stop()
            shadowOf(app.mainLooper).idle()

            assertFalse("RuntimeActivity.onStop() must NOT stop the running .app session", closed)
            assertTrue("Session must remain active while RuntimeActivity is in background", BackgroundRuntimeHost.isActive)

            capturedListener!!.onOutput(ConsoleLine("RUNTIME_BG_ALIVE"))
            shadowOf(app.mainLooper).idle()

            controller.restart().start().resume()
            shadowOf(app.mainLooper).idle()
            assertFalse("Session must still be running on resume", closed)
        } finally {
            controller.destroy()
        }
    }
}
