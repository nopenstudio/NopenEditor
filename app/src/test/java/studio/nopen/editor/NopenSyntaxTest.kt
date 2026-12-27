package studio.nopen.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import studio.nopen.editor.editor.NopenSyntax
import studio.nopen.editor.editor.NopenSyntax.Kind

class NopenSyntaxTest {
    @Test fun highlightsAllSixSemanticRolesAndComments() {
        val source = """
            // Topluyo bot
            Topluyo'yu Temel Al.
            Bot: "TOKEN" >> Başlat.
            Süre: 5000.
            Aktif: Doğru.
            Bot, "Aktifim!" >> Yanıtla.
            (Bot >> Aktif Mi) = 1 ise tekrarla.
        """.trimIndent()

        val tokens = NopenSyntax.tokenize(source)
        // Strict non-overlapping, sorted order guarantee
        for (i in 1 until tokens.size) {
            assertTrue("Overlapping tokens at $i", tokens[i].start >= tokens[i - 1].end)
        }

        val pairs = tokens.map { it.kind to source.substring(it.start, it.end) }
        assertTrue(Kind.COMMENT to "// Topluyo bot" in pairs)
        assertTrue(Kind.VARIABLE to "Topluyo" in pairs)
        assertTrue(Kind.OPERATOR to "'yu" in pairs)
        assertTrue(Kind.KEYWORD to "Temel Al" in pairs)
        assertTrue(Kind.STRING to "\"TOKEN\"" in pairs)
        assertTrue(Kind.OPERATOR to ">>" in pairs)
        assertTrue(Kind.CALL_TARGET to "Başlat" in pairs)
        assertTrue(Kind.NUMBER to "5000" in pairs)
        assertTrue(Kind.NUMBER to "Doğru" in pairs)
        assertTrue(Kind.CALL_TARGET to "Yanıtla" in pairs)
        assertTrue(Kind.CALL_TARGET to "Aktif" in pairs)
        assertTrue(Kind.CALL_TARGET to "Mi" in pairs)
        assertTrue(Kind.KEYWORD to "ise" in pairs)
        assertTrue(Kind.KEYWORD to "tekrarla" in pairs)
    }

    @Test fun highlightsQualifiedLocativeAndIleCallTargets() {
        val source = "İstek: Oturum, \"GET\", Adres >> HTTP'deki İstek Oluştur.\nSonuç: 30, 12 ile Topla tut."
        val pairs = tokens(source)
        assertTrue(Kind.VARIABLE to "HTTP" in pairs)
        assertTrue(Kind.OPERATOR to "'deki" in pairs)
        assertTrue(Kind.CALL_TARGET to "İstek" in pairs)
        assertTrue(Kind.CALL_TARGET to "Oluştur" in pairs)
        assertTrue(Kind.OPERATOR to "ile" in pairs)
        assertTrue(Kind.CALL_TARGET to "Topla" in pairs)
        assertTrue(Kind.KEYWORD to "tut" in pairs)
    }

    @Test fun treatsCommentsAndStringsAsWholeTokens() {
        val source = "oluştur \"Doğru # // \\\"metin\\\"\" # Yanlış 'daki\n// tut\nise \"yarım\ntut"
        assertEquals(
            listOf(
                Kind.KEYWORD to "oluştur",
                Kind.STRING to "\"Doğru # // \\\"metin\\\"\"",
                Kind.COMMENT to "# Yanlış 'daki",
                Kind.COMMENT to "// tut",
                Kind.KEYWORD to "ise",
                Kind.STRING to "\"yarım",
                Kind.KEYWORD to "tut",
            ),
            tokens(source),
        )
    }

    @Test fun respectsTurkishBoundariesAndCurlyApostropheSuffixes() {
        val pairs = tokens("özetoluştur Doğruluk Ekran’daki Gönder")
        assertEquals(
            listOf(
                Kind.VARIABLE to "özetoluştur",
                Kind.VARIABLE to "Doğruluk",
                Kind.VARIABLE to "Ekran",
                Kind.OPERATOR to "’daki",
                Kind.CALL_TARGET to "Gönder",
            ),
            pairs,
        )
    }

    @Test fun matchesNestedBlockBracesAndIgnoresStringsAndComments() {
        val source = "Ad = \"{\" ise { // }\n    Bot, \"}\" >> Yanıtla.\n}"
        val openIdx = source.indexOf("ise {") + 4
        val closeIdx = source.lastIndexOf('}')
        assertEquals(openIdx to closeIdx, NopenSyntax.findMatchingBrace(source, openIdx))
        assertEquals(openIdx to closeIdx, NopenSyntax.findMatchingBrace(source, openIdx + 1))
        assertEquals(openIdx to closeIdx, NopenSyntax.findMatchingBrace(source, closeIdx))
        assertEquals(openIdx to closeIdx, NopenSyntax.findMatchingBrace(source, closeIdx + 1))
        // Brace inside string must not match
        val insideStringIdx = source.indexOf("\"{") + 1
        assertNull(NopenSyntax.findMatchingBrace(source, insideStringIdx))
    }

    private fun tokens(source: String) = NopenSyntax.tokenize(source).map {
        it.kind to source.substring(it.start, it.end)
    }
}
