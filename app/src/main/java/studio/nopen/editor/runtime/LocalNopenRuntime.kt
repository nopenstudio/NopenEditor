package studio.nopen.editor.runtime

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
            if (surface == null || !surface.isValid) return
            // Surface callbacks arrive on the UI thread. Draw a single placeholder frame.
            val canvas = try {
                surface.lockCanvas(null)
            } catch (_: IllegalArgumentException) {
                return
            } catch (_: Surface.OutOfResourcesException) {
                return
            }
            try {
                canvas.drawColor(0xFF0A1014.toInt())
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
