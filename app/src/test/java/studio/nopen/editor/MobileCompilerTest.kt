package studio.nopen.editor

import org.junit.Assert.*
import org.junit.Test
import studio.nopen.editor.compiler.AppSourceMap
import studio.nopen.editor.compiler.CompileProblem
import studio.nopen.editor.compiler.MobileCompiler
import studio.nopen.editor.compiler.OperatorTable
import java.nio.ByteBuffer
import java.nio.ByteOrder

class MobileCompilerTest {
    @Test fun writesCanonicalAbi11WithDeterministicOutputAndSourceLocations() {
        val source = "# Başlık\n\"Çevrimdışı\" tut.\n"
        val bytes = MobileCompiler.compile("src/main.ns", source)
        assertArrayEquals(bytes, MobileCompiler.compile("src/main.ns", source))
        val header = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(0x5050414e, header.int)
        assertEquals(1, header.short.toInt())
        assertEquals(1, header.short.toInt())
        assertEquals(48, header.int)
        assertEquals(13, header.int)
        assertEquals(bytes.size.toLong(), header.long)
        assertEquals(AppSourceMap.Location("src/main.ns", 2), AppSourceMap.lookup(bytes, 0))
        assertNull(AppSourceMap.lookup(byteArrayOf(3), 0))
    }

    @Test fun supportsAliasesWithoutRewritingStringsOrComments() {
        val table = OperatorTable.parse("tut emit\noluştur create\noluştur yap")
        assertTrue(MobileCompiler.compile("main.ns", "create |X|: 7. X'in değeri emit. \"emit\" tut.", table).isNotEmpty())
        val error = assertThrows(CompileProblem::class.java) {
            MobileCompiler.compile("main.ns", "1 tut.\nTanımsız.")
        }
        assertEquals(2, error.line)
    }
}
