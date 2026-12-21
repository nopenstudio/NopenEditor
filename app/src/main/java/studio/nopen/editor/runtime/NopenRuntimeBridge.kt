package studio.nopen.editor.runtime

import android.view.Surface

/** An execution owns its input and rendering surface until [Session.close] is called. */
interface NopenRuntimeBridge {
    enum class Control { UP, DOWN, LEFT, RIGHT, A, B }

    data class Request(val projectId: String, val relativePath: String, val source: String)

    interface Listener {
        /** Can be called from a runtime thread. Source line numbers are one-based. */
        fun onOutput(line: ConsoleLine)
        fun onInputRequested(waiting: Boolean)
        fun onStatus(status: String, framesPerSecond: Int? = null)
    }

    interface Session : AutoCloseable {
        fun submitInput(text: String)

        /** A null surface detaches the renderer. The caller still owns the surface. */
        fun setSurface(surface: Surface?, width: Int, height: Int)

        /** Optional viewport controls, called from the same thread as [setSurface]. */
        fun setWireframe(enabled: Boolean) = Unit
        fun setControl(control: Control, pressed: Boolean) = Unit
    }

    fun start(request: Request, listener: Listener): Session
}
