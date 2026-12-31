package studio.nopen.editor.runtime

import android.view.Surface

/** A backend receives a source snapshot and owns execution until [Session.close]. */
interface NopenRuntimeBridge {
    enum class Control { UP, DOWN, LEFT, RIGHT, A, B }
    enum class Phase { CHECKING_SOURCE, COMPILING, RUNNING, WAITING_FOR_INPUT, PAUSED, COMPLETED, VALIDATION_ERROR, EXECUTION_ERROR, CANCELLED }

    data class Request(
        val projectId: String,
        val relativePath: String,
        val source: String,
        val isDraft: Boolean = false,
        val bytecode: ByteArray? = null,
        val libraries: List<ByteArray> = emptyList(),
        val allowConsole: Boolean = false,
        val allowNetwork: Boolean = false,
        val netAllowRules: List<NetAllowRule> = emptyList(),
        val netCaPem: ByteArray? = null,
        val allowBackground: Boolean = false,
        val allowNotifications: Boolean = false,
    )

    val backendName: String
    val engineConnected: Boolean get() = false

    interface Listener {
        /** Callbacks can arrive on a backend thread. Source line and column, when available, are one-based. */
        fun onOutput(line: ConsoleLine)
        fun onInputRequested(waiting: Boolean)
        fun onPhase(phase: Phase)
        fun onClear() = Unit
        fun onMeasuredFps(framesPerSecond: Int?) = Unit
    }

    interface Session : AutoCloseable {
        fun submitInput(text: String)
        fun setPaused(paused: Boolean) = Unit
        /** A null surface detaches the renderer synchronously. The caller owns the surface. */
        fun setSurface(surface: Surface?, width: Int, height: Int)
        fun setWireframe(enabled: Boolean) = Unit
        fun setControl(control: Control, pressed: Boolean) = Unit
        override fun close()
    }

    fun start(request: Request, listener: Listener): Session
}
