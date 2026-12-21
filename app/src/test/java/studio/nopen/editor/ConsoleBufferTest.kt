package studio.nopen.editor

import org.junit.Assert.assertEquals
import org.junit.Test
import studio.nopen.editor.runtime.ConsoleBuffer
import studio.nopen.editor.runtime.ConsoleLine

class ConsoleBufferTest {
    @Test fun keepsMostRecentThousandLinesInOrder() {
        val buffer = ConsoleBuffer()
        repeat(1_005) { buffer.append(ConsoleLine("Satır $it")) }

        val lines = buffer.snapshot()
        assertEquals((5 until 1_005).map { "Satır $it" }, lines.map { it.text })
    }

    @Test fun countsPhysicalLinesAndPreservesErrorTargets() {
        val buffer = ConsoleBuffer(3)
        buffer.append(ConsoleLine("önce"))
        buffer.append(ConsoleLine("bir\r\niki\nüç", ConsoleLine.Kind.ERROR, 27))

        assertEquals(listOf("bir", "iki", "üç").map { ConsoleLine(it, ConsoleLine.Kind.ERROR, 27) },
            buffer.snapshot())
        buffer.clear()
        assertEquals(emptyList<ConsoleLine>(), buffer.snapshot())
    }
}
