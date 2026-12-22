package studio.nopen.editor.runtime

import android.graphics.Paint
import android.view.Surface
import studio.nopen.editor.editor.NopenSyntax
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import studio.nopen.editor.runtime.NopenRuntimeBridge.Control
import studio.nopen.editor.runtime.NopenRuntimeBridge.Phase

internal class LocalNopenRuntime : NopenRuntimeBridge {
    override val backendName = "Yerel NopenScript alt kümesi"

    private sealed interface Instruction {
        data class Emit(val text: String) : Instruction
        data object ReadInput : Instruction
    }
    override fun start(
        request: NopenRuntimeBridge.Request,
        listener: NopenRuntimeBridge.Listener,
    ): NopenRuntimeBridge.Session = Execution(request, listener)

    private class Execution(private val request: NopenRuntimeBridge.Request, private val listener: NopenRuntimeBridge.Listener) :
        NopenRuntimeBridge.Session {
        private val worker = Executors.newSingleThreadExecutor()
        private val eventLock = Any()
        private var instructions = emptyList<Instruction>().iterator()
        private var complete = false
        private var waiting = false
        @Volatile private var closed = false
        @Volatile private var paused = false
        private var viewport: Surface? = null
        private var wireframe = false
        private var markerX = .5f
        private var markerY = .5f
        private var interacted = false
        private val buttons = mutableSetOf<Control>()

        init {
            worker.execute(::prepare)
        }

        override fun submitInput(text: String) {
            enqueue {
                if (waiting && !paused) {
                    waiting = false
                    emit { onInputRequested(false) }
                    emit { onOutput(ConsoleLine("› $text", ConsoleLine.Kind.INPUT)) }
                    execute()
                }
            }
        }

        override fun setPaused(paused: Boolean) {
            this.paused = paused
            enqueue {
                when {
                    this.paused -> {
                        if (waiting) emit { onInputRequested(false) }
                        emit { onPhase(Phase.PAUSED) }
                    }
                    waiting -> {
                        emit { onPhase(Phase.WAITING_FOR_INPUT) }
                        emit { onInputRequested(true) }
                    }
                    else -> execute()
                }
            }
        }

        private fun enqueue(action: () -> Unit) {
            if (closed) return
            try {
                worker.execute { if (!closed && !complete) action() }
            } catch (_: RejectedExecutionException) {
                // Completion or cancellation won the race with this event.
            }
        }

        override fun setSurface(surface: Surface?, width: Int, height: Int) {
            viewport = surface
            drawViewport()
        }

        override fun setWireframe(enabled: Boolean) {
            wireframe = enabled
            drawViewport()
        }

        override fun setControl(control: Control, pressed: Boolean) {
            if (pressed) {
                buttons.add(control)
                interacted = true
                when (control) {
                    Control.UP -> markerY = (markerY - .07f).coerceAtLeast(.18f)
                    Control.DOWN -> markerY = (markerY + .07f).coerceAtMost(.72f)
                    Control.LEFT -> markerX = (markerX - .07f).coerceAtLeast(.1f)
                    Control.RIGHT -> markerX = (markerX + .07f).coerceAtMost(.9f)
                    Control.A, Control.B -> Unit
                }
            } else {
                buttons.remove(control)
            }
            drawViewport()
        }

        private fun drawViewport() {
            val surface = viewport ?: return
            if (closed || !surface.isValid) return
            // The stub draws on demand. A native bridge can supply its own frame loop.
            val canvas = try {
                surface.lockCanvas(null)
            } catch (_: IllegalArgumentException) {
                return
            } catch (_: Surface.OutOfResourcesException) {
                return
            }
            try {
                canvas.drawColor(0xFF0B0B0D.toInt())
                val width = canvas.width.toFloat()
                val height = canvas.height.toFloat()
                val paint = Paint(Paint.ANTI_ALIAS_FLAG)
                if (wireframe) {
                    paint.color = 0xFF26262E.toInt()
                    paint.strokeWidth = 1f
                    val horizon = height * .33f
                    for (step in 0..12) {
                        val x = width * step / 12
                        canvas.drawLine(width / 2 + (x - width / 2) * .2f, horizon, x, height, paint)
                    }
                    for (step in 0..9) {
                        val depth = step / 9f
                        val y = horizon + (height - horizon) * depth * depth
                        val span = width * (.2f + .8f * depth) / 2
                        canvas.drawLine(width / 2 - span, y, width / 2 + span, y, paint)
                    }
                }
                if (interacted) {
                    paint.color = when {
                        Control.A in buttons -> 0xFFE51926.toInt()
                        Control.B in buttons -> 0xFF2FD17A.toInt()
                        else -> 0xFFF2F2F5.toInt()
                    }
                    canvas.drawCircle(width * markerX, height * markerY, (width * .015f).coerceAtLeast(4f), paint)
                }
            } finally {
                try {
                    surface.unlockCanvasAndPost(canvas)
                } catch (_: IllegalArgumentException) {
                    viewport = null
                }
            }
        }

        private fun prepare() {
            emit { onPhase(Phase.CHECKING_SOURCE) }
            val prepared = mutableListOf<Instruction>()
            for ((index, line) in request.source.removePrefix("\uFEFF").lineSequence().withIndex()) {
                if (closed) return
                val comment = NopenSyntax.tokenize(line).firstOrNull { it.kind == NopenSyntax.Kind.COMMENT }
                val text = line.substring(0, comment?.start ?: line.length).trim()
                if (text.isEmpty()) continue
                val print = printInstruction.matchEntire(text)
                when {
                    print != null -> prepared.add(Instruction.Emit(unescape(print.groupValues[1])))
                    text.removeSuffix(".").removeSuffix("()") in setOf("satıroku", "satir_oku") -> prepared.add(Instruction.ReadInput)
                    else -> {
                        val message = if (text.startsWith('"') && text.endsWith("tut.")) {
                            "Metin ifadesi veya kaçış dizisi geçersiz."
                        } else {
                            "Bu ifade yerel alt kümede desteklenmiyor. Desteklenenler: metin tut. ve satıroku."
                        }
                        emit { onOutput(ConsoleLine(message, ConsoleLine.Kind.ERROR, index + 1, request.relativePath)) }
                        finish(Phase.VALIDATION_ERROR)
                        return
                    }
                }
            }
            instructions = prepared.iterator()
            execute()
        }

        private fun execute() {
            if (paused || closed) return
            emit { onPhase(Phase.RUNNING) }
            while (!closed && !paused && instructions.hasNext()) {
                when (val instruction = instructions.next()) {
                    is Instruction.Emit -> emit { onOutput(ConsoleLine(instruction.text)) }
                    Instruction.ReadInput -> {
                        waiting = true
                        emit { onPhase(Phase.WAITING_FOR_INPUT) }
                        emit { onInputRequested(true) }
                        return
                    }
                }
            }
            if (!instructions.hasNext()) finish(Phase.COMPLETED)
        }

        private fun finish(phase: Phase) {
            synchronized(eventLock) {
                if (!closed) {
                    complete = true
                    listener.onPhase(phase)
                }
            }
            worker.shutdown()
        }

        private inline fun emit(callback: NopenRuntimeBridge.Listener.() -> Unit) {
            synchronized(eventLock) { if (!closed) listener.callback() }
        }

        override fun close() {
            synchronized(eventLock) {
                if (closed) return
                closed = true
                if (!complete) listener.onPhase(Phase.CANCELLED)
            }
            viewport = null
            worker.shutdownNow()
        }
    }

    private companion object {
        const val quotedText = """"((?:\\["'\\nrt]|[^"\\])*+)""""
        val printInstruction = Regex("""${quotedText}(?:yı|yi|yu|yü|ı|i|u|ü)?\s+tut\.""")
        val escape = Regex("""\\(["'\\nrt])""")

        fun unescape(text: String) = escape.replace(text) {
            when (it.groupValues[1]) {
                "n" -> "\n"
                "r" -> "\r"
                "t" -> "\t"
                else -> it.groupValues[1]
            }
        }
    }
}
