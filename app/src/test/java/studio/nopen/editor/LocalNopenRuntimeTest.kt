package studio.nopen.editor

import org.junit.Assert.assertEquals
import org.junit.Test
import studio.nopen.editor.runtime.ConsoleLine
import studio.nopen.editor.runtime.LocalNopenRuntime
import studio.nopen.editor.runtime.NopenRuntimeBridge
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class LocalNopenRuntimeTest {
    @Test fun printsWaitsForInputAndReportsActualSourceLine() {
        val events = LinkedBlockingQueue<Any>()
        val listener = object : NopenRuntimeBridge.Listener {
            override fun onOutput(line: ConsoleLine) { events.add(line) }
            override fun onInputRequested(waiting: Boolean) { events.add(waiting) }
            override fun onStatus(status: String, framesPerSecond: Int?) = Unit
        }
        val request = NopenRuntimeBridge.Request("test", "src/main.ns", """
            // Test
            "Merhaba #"yı tut.
            satir_oku.
            desteklenmeyen
        """.trimIndent())
        LocalNopenRuntime().start(request, listener).use { session ->
            assertEquals(ConsoleLine("Merhaba #"), events.poll(2, TimeUnit.SECONDS))
            assertEquals(true, events.poll(2, TimeUnit.SECONDS))
            session.submitInput("Nopen")
            assertEquals(false, events.poll(2, TimeUnit.SECONDS))
            assertEquals(ConsoleLine("› Nopen", ConsoleLine.Kind.INPUT), events.poll(2, TimeUnit.SECONDS))
            val error = events.poll(2, TimeUnit.SECONDS) as ConsoleLine
            assertEquals(ConsoleLine.Kind.ERROR, error.kind)
            assertEquals(4, error.sourceLine)
        }
    }
}
