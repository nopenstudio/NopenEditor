package studio.nopen.editor.runtime

import android.graphics.Paint
import android.view.Surface
import studio.nopen.editor.editor.NopenSyntax
import java.util.concurrent.Executors

internal class LocalNopenRuntime : NopenRuntimeBridge {
    override fun start(
        request: NopenRuntimeBridge.Request,
        listener: NopenRuntimeBridge.Listener,
    ): NopenRuntimeBridge.Session = Execution(request.source, listener)

    private class Execution(source: String, private val listener: NopenRuntimeBridge.Listener) :
        NopenRuntimeBridge.Session {
        private val worker = Executors.newSingleThreadExecutor()
        private val lines = source.removePrefix("\uFEFF").lineSequence().iterator()
        private var lineNumber = 0
        private var waiting = false
        @Volatile private var closed = false
        private var viewport: Surface? = null
        private var wireframe = false
        private var markerX = .5f
        private var markerY = .5f
        private var interacted = false
        private val buttons = mutableSetOf<NopenRuntimeBridge.Control>()

        init {
            worker.execute(::readUntilInput)
        }

        override fun submitInput(text: String) {
            if (closed) return
            worker.execute {
                if (waiting && !closed) {
                    waiting = false
                    listener.onInputRequested(false)
                    listener.onOutput(ConsoleLine("› $text", ConsoleLine.Kind.INPUT))
                    readUntilInput()
                }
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

        override fun setControl(control: NopenRuntimeBridge.Control, pressed: Boolean) {
            if (pressed) {
                buttons.add(control)
                interacted = true
                when (control) {
                    NopenRuntimeBridge.Control.UP -> markerY = (markerY - .07f).coerceAtLeast(.18f)
                    NopenRuntimeBridge.Control.DOWN -> markerY = (markerY + .07f).coerceAtMost(.72f)
                    NopenRuntimeBridge.Control.LEFT -> markerX = (markerX - .07f).coerceAtLeast(.1f)
                    NopenRuntimeBridge.Control.RIGHT -> markerX = (markerX + .07f).coerceAtMost(.9f)
                    NopenRuntimeBridge.Control.A, NopenRuntimeBridge.Control.B -> Unit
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
                        NopenRuntimeBridge.Control.A in buttons -> 0xFFE51926.toInt()
                        NopenRuntimeBridge.Control.B in buttons -> 0xFF2FD17A.toInt()
                        else -> 0xFFF2F2F5.toInt()
                    }
                    canvas.drawCircle(width * markerX, height * markerY, (width * .015f).coerceAtLeast(4f), paint)
                }
            } finally {
                surface.unlockCanvasAndPost(canvas)
            }
        }

        private fun readUntilInput() {
            listener.onStatus("Çalışıyor", 0)
            while (!closed && lines.hasNext()) {
                lineNumber++
                val line = lines.next()
                val comment = NopenSyntax.tokenize(line).firstOrNull { it.kind == NopenSyntax.Kind.COMMENT }
                val instruction = line.substring(0, comment?.start ?: line.length).trim()
                val print = printInstruction.matchEntire(instruction)
                when {
                    instruction.isEmpty() -> Unit
                    print != null -> listener.onOutput(ConsoleLine(unescape(print.groupValues[1])))
                    instruction.removeSuffix(".").removeSuffix("()") == "satir_oku" -> {
                        waiting = true
                        listener.onStatus("Girdi bekleniyor", 0)
                        listener.onInputRequested(true)
                        return
                    }
                    else -> {
                        listener.onOutput(ConsoleLine(
                            "Yerleşik çalıştırıcı yalnızca metin tut ve satir_oku komutlarını destekler.",
                            ConsoleLine.Kind.ERROR, lineNumber,
                        ))
                        listener.onStatus("Hata", 0)
                        return
                    }
                }
            }
            if (!closed) listener.onStatus("Tamamlandı", 0)
        }

        override fun close() {
            closed = true
            worker.shutdownNow()
        }
    }

    private companion object {
        const val quotedText = """"((?:\\.|[^"\\])*)""""
        val printInstruction = Regex("""${quotedText}(?:yı|yi|yu|yü)\s+tut\.""")
        val escape = Regex("""\\(["\\nrt])""")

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
