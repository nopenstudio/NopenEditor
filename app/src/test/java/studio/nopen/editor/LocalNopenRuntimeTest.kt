package studio.nopen.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import studio.nopen.editor.runtime.ConsoleLine
import studio.nopen.editor.runtime.LocalNopenRuntime
import studio.nopen.editor.runtime.NopenRuntimeBridge
import studio.nopen.editor.runtime.NopenRuntimeBridge.Phase
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class LocalNopenRuntimeTest {
    @Test fun validatesThenPrintsAndContinuesAfterInput() {
        val events = Events()
        val request = request("""
            // Test
            "Merhaba #"yı tut.
            satir_oku.
            "Devam" tut.
        """.trimIndent())
        LocalNopenRuntime().start(request, events).use { session ->
            events.expect(Phase.CHECKING_SOURCE, Phase.RUNNING, ConsoleLine("Merhaba #"), Phase.WAITING_FOR_INPUT, true)
            session.submitInput("Nopen")
            events.expect(false, ConsoleLine("› Nopen", ConsoleLine.Kind.INPUT), Phase.RUNNING, ConsoleLine("Devam"), Phase.COMPLETED)
            session.submitInput("geç")
            assertNull(events.poll())
        }
    }

    @Test fun unsupportedLinePreventsPartialExecution() {
        val events = Events()
        LocalNopenRuntime().start(request("\"Önce\" tut.\noluştur X."), events).use {
            events.expect(Phase.CHECKING_SOURCE)
            val error = events.next() as ConsoleLine
            assertEquals(ConsoleLine.Kind.ERROR, error.kind)
            assertEquals(2, error.sourceLine)
            assertEquals("src/main.ns", error.sourcePath)
            events.expect(Phase.VALIDATION_ERROR)
            assertNull(events.poll())
        }
    }

    @Test fun invalidEscapeIsADiagnostic() {
        val events = Events()
        LocalNopenRuntime().start(request("\"\\q\" tut."), events).use {
            events.expect(Phase.CHECKING_SOURCE)
            assertEquals(1, (events.next() as ConsoleLine).sourceLine)
            events.expect(Phase.VALIDATION_ERROR)
        }
    }

    @Test fun cancellationWhileWaitingPreventsResumption() {
        val events = Events()
        LocalNopenRuntime().start(request("satir_oku.\n\"Bitti\" tut."), events).use { session ->
            events.expect(Phase.CHECKING_SOURCE, Phase.RUNNING, Phase.WAITING_FOR_INPUT, true)
            session.close()
            session.submitInput("iptalden sonra")
            events.expect(Phase.CANCELLED)
            assertNull(events.poll())
        }
    }

    @Test fun pausedInputCannotAdvanceUntilResumed() {
        val events = Events()
        LocalNopenRuntime().start(request("satir_oku."), events).use { session ->
            events.expect(Phase.CHECKING_SOURCE, Phase.RUNNING, Phase.WAITING_FOR_INPUT, true)
            session.setPaused(true)
            events.expect(false, Phase.PAUSED)
            session.submitInput("bekle")
            assertNull(events.poll())
            session.setPaused(false)
            events.expect(Phase.WAITING_FOR_INPUT, true)
            session.submitInput("devam")
            events.expect(false, ConsoleLine("› devam", ConsoleLine.Kind.INPUT), Phase.RUNNING, Phase.COMPLETED)
        }
    }

    private fun request(source: String) = NopenRuntimeBridge.Request("test", "src/main.ns", source)

    private class Events : NopenRuntimeBridge.Listener {
        private val events = LinkedBlockingQueue<Any>()
        override fun onOutput(line: ConsoleLine) { events.add(line) }
        override fun onInputRequested(waiting: Boolean) { events.add(waiting) }
        override fun onPhase(phase: Phase) { events.add(phase) }
        fun next(): Any? = events.poll(2, TimeUnit.SECONDS)
        fun poll(): Any? = events.poll(100, TimeUnit.MILLISECONDS)
        fun expect(vararg sequence: Any) { sequence.forEach { assertEquals(it, next()) } }
    }
}
