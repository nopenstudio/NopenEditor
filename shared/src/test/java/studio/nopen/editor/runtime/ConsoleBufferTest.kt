package studio.nopen.editor.runtime

import org.junit.Assert.assertEquals
import org.junit.Test

class ConsoleBufferTest {
    @Test fun inlineBasAppendsWithoutAutoNewlineAndExplicitNewlineBreaksLine() {
        val buf = ConsoleBuffer()
        buf.append(ConsoleLine("Merhaba ", inline = true))
        buf.append(ConsoleLine("Dünya", inline = true))
        assertEquals(listOf("Merhaba Dünya"), buf.snapshot().map { it.text })

        buf.append(ConsoleLine("!", inline = false))
        buf.append(ConsoleLine("Yeni satır", inline = true))
        assertEquals(listOf("Merhaba Dünya!", "Yeni satır"), buf.snapshot().map { it.text })

        buf.append(ConsoleLine("\nSon satır", inline = true))
        assertEquals(listOf("Merhaba Dünya!", "Yeni satır", "Son satır"), buf.snapshot().map { it.text })
    }

    @Test fun standardYazdirAlwaysStartsOnNewLine() {
        val buf = ConsoleBuffer()
        buf.append(ConsoleLine("Birinci"))
        buf.append(ConsoleLine("İkinci"))
        assertEquals(listOf("Birinci", "İkinci"), buf.snapshot().map { it.text })
    }
}
