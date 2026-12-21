package studio.nopen.editor.runtime

import android.view.Surface

/** An execution owns its input and rendering surface until [Session.close] is called. */
interface NopenRuntimeBridge {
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
    }

    fun start(request: Request, listener: Listener): Session
}
