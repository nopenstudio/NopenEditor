package studio.nopen.editor

import org.junit.Assert.assertEquals
import org.junit.Test
import studio.nopen.editor.editor.NopenSyntax
import studio.nopen.editor.editor.NopenSyntax.Kind

class NopenSyntaxTest {
    @Test fun highlightsKeywordsBooleansTypesAndApostropheSuffixes() {
        val source = "oluştur fiil Fiil ile >> ise tekrarla tut sil satıroku sayıyazdır yazıyaçevir Doğru Yanlış Tam Sayı Ondalıklı Sayı Byte Karakter Yazı Komut Liste Nesne A'daki B'a C'ı D'in"
        val expected = listOf(
            Kind.KEYWORD to listOf("oluştur", "fiil", "Fiil", "ile", ">>", "ise", "tekrarla", "tut", "sil", "satıroku", "sayıyazdır", "yazıyaçevir"),
            Kind.BOOLEAN to listOf("Doğru", "Yanlış"),
            Kind.TYPE to listOf("Tam Sayı", "Ondalıklı Sayı", "Byte", "Karakter", "Yazı", "Komut", "Liste", "Nesne"),
            Kind.SUFFIX to listOf("'daki", "'a", "'ı", "'in"),
        ).flatMap { (kind, words) -> words.map { kind to it } }
        assertEquals(expected, tokens(source))
    }

    @Test fun treatsCommentsAndStringsAsWholeTokens() {
        val source = "oluştur \"Doğru # // \\\"metin\\\"\" # Yanlış 'daki\n// tut\nise \"yarım\ntut"
        assertEquals(listOf(
            Kind.KEYWORD to "oluştur",
            Kind.STRING to "\"Doğru # // \\\"metin\\\"\"",
            Kind.COMMENT to "# Yanlış 'daki",
            Kind.COMMENT to "// tut",
            Kind.KEYWORD to "ise",
            Kind.STRING to "\"yarım",
            Kind.KEYWORD to "tut",
        ), tokens(source))
    }

    @Test fun respectsIdentifierBoundariesAndTurkishSpelling() {
        assertEquals(emptyList<Pair<Kind, String>>(), tokens("özetoluştur oluşturucu Doğruluk doğru Yanlışlık yok etme A'dakiler XTam Sayı"))
        assertEquals(listOf(Kind.SUFFIX to "’daki"), tokens("Ekran’daki"))
    }

    private fun tokens(source: String) = NopenSyntax.tokenize(source).map {
        it.kind to source.substring(it.start, it.end)
    }
}
