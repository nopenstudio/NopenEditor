package studio.nopen.editor

import android.view.MotionEvent
import android.view.Surface
import android.view.View
import android.view.ViewGroup
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import studio.nopen.editor.runtime.NopenRuntimeBridge
import studio.nopen.editor.runtime.NopenRuntimeBridge.Control
import studio.nopen.editor.ui.GameViewport

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w640dp-h360dp-land")
class GameViewportTest {
    @Test fun releasesOnUpCancelAndWhenSurfaceIsHidden() {
        val inputs = mutableListOf<Pair<Control, Boolean>>()
        val game = GameViewport(RuntimeEnvironment.getApplication())
        game.reset(true)
        game.attach(object : NopenRuntimeBridge.Session {
            override fun setControl(control: Control, pressed: Boolean) { inputs.add(control to pressed) }
            override fun submitInput(text: String) = Unit
            override fun setSurface(surface: Surface?, width: Int, height: Int) = Unit
            override fun close() = Unit
        })
        fun find(view: View, caption: String): View? = when {
           view.contentDescription == caption -> view
           view is ViewGroup -> (0 until view.childCount).firstNotNullOfOrNull { find(view.getChildAt(it), caption) }
           else -> null
        }
        val a = requireNotNull(find(game, "A"))
        val up = requireNotNull(find(game, "Yukarı"))
        a.layout(0, 0, 48, 48)
        up.layout(0, 0, 48, 48)
        fun touch(view: View, action: Int) {
            val event = MotionEvent.obtain(100, 100, action, 10f, 10f, 0)
            try { view.dispatchTouchEvent(event) } finally { event.recycle() }
        }
        touch(a, MotionEvent.ACTION_DOWN)
        touch(a, MotionEvent.ACTION_UP)
        touch(up, MotionEvent.ACTION_DOWN)
        touch(up, MotionEvent.ACTION_CANCEL)
        touch(a, MotionEvent.ACTION_DOWN)
        game.setSceneVisible(false)
        assertEquals(listOf(Control.A to true, Control.A to false, Control.UP to true,
            Control.UP to false, Control.A to true, Control.A to false), inputs)
    }
}
