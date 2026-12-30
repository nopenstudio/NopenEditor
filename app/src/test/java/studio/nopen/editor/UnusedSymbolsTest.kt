package studio.nopen.editor

import org.junit.Assert.*
import org.junit.Test
import studio.nopen.editor.editor.UnusedSymbols

class UnusedSymbolsTest {
    @Test fun mastarReferencesCountAsUsesAndExactVerbNamesWin() {
        val source = """
            Fiil oluştur ye: { 1 tut. }
            Fiil oluştur yemek: { 2 tut. }
            Fiil oluştur yeniden bağlan: { 3 tut. }
            Fiil oluştur yaz: { 4 tut. }
            yemek.
            İlk: yeniden bağlanmak.
            İkinci: yaz'mak.
            İlk tut.
            İkinci tut.
        """.trimIndent()
        assertEquals(listOf("ye"), UnusedSymbols.find(source).map { source.substring(it) })
    }

    @Test fun declarationsDimUntilReferenced() {
        val source = """
            Sayaç: 1.
            Açık Değer: 2.
            Fiil oluştur boşta kal: { 1 tut. }
            Fiil oluştur oku: { Açık Değer tut. }
            >> oku.
            "Sayaç boşta kal" tut. // Sayaç için gerçek başvuru sayılmaz.
        """.trimIndent()
        assertEquals(listOf("Sayaç", "boşta kal"), dimmed(source))
        assertTrue(dimmed(source + "\nSayaç tut.\n>> boşta kal.").isEmpty())
    }

    @Test fun templateHooksAndLibraryExportsRetainTheirColor() {
        val source = """
            Bot oluştur Yankı: {
                Fiil oluştur hazır: { }
                Komut oluştur Durum: {
                    Fiil oluştur çalış: { }
                    Fiil oluştur boşta kal: { }
                }
            }
        """.trimIndent()
        assertTrue(dimmed(source).contains("boşta kal"))
        assertFalse(dimmed(source).any { it == "hazır" || it == "çalış" })
        assertTrue(UnusedSymbols.find("Fiil oluştur dışa açık: { }", librarySource = true).isEmpty())
    }

    @Test fun unfinishedActiveLineNeverDimsWhileOtherResultsStayVisible() {
        val source = "Bir: 1.\nİki: 2"
        val unfinished = UnusedSymbols.unfinishedLine(source, source.length)
        assertTrue(UnusedSymbols.canDim(0..2, unfinished))
        assertFalse(UnusedSymbols.canDim(8..10, unfinished))
        assertTrue(UnusedSymbols.canDim(8..10, UnusedSymbols.unfinishedLine("$source.", source.length + 1)))
    }

    @Test fun nearerDeclarationShadowsOnlyWithinItsOwnBlock() {
        val source = """
            Değer: 2.
            Fiil oluştur oku: {
                Tam oluştur Değer: 1.
                Değer tut.
            }
            >> oku.
        """.trimIndent()
        assertEquals(listOf(0..4), UnusedSymbols.find(source))
    }

    private fun dimmed(source: String) = UnusedSymbols.find(source).map(source::substring)
}
