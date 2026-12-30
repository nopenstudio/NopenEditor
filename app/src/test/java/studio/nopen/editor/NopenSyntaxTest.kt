package studio.nopen.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import studio.nopen.editor.editor.NopenSyntax
import studio.nopen.editor.editor.NopenSyntax.Kind

class NopenSyntaxTest {
    @Test fun highlightsNopenScriptV2OperatorsTemplatesAndLowercaseVerbs() {
        val source = """
            // Topluyo bot v2
            kat "topluyo".
            Bot oluştur Yankı Bot: {
                "ANAHTAR" >> anahtar.
                30 >> kalp atışı.
                Aktif: Doğru.
                Komut oluştur Durum: {
                    Fiil oluştur çalış: {
                        "Aktifim!" >> bu'daki yanıtla.
                    }
                }
                Aktif değil ise { >> durdur. }
                (>> aktif mi) = 1 ise tekrarla.
            }
        """.trimIndent()

        val tokens = NopenSyntax.tokenize(source)
        // Strict non-overlapping, sorted order guarantee
        for (i in 1 until tokens.size) {
            assertTrue("Overlapping tokens at $i", tokens[i].start >= tokens[i - 1].end)
        }

        val pairs = tokens.map { it.kind to source.substring(it.start, it.end) }
        assertTrue(Kind.COMMENT to "// Topluyo bot v2" in pairs)
        assertTrue(Kind.KEYWORD to "kat" in pairs)
        assertTrue(Kind.STRING to "\"topluyo\"" in pairs)
        assertTrue(Kind.VARIABLE to "Bot" in pairs)
        assertTrue(Kind.KEYWORD to "oluştur" in pairs)
        assertTrue(Kind.VARIABLE to "Yankı" in pairs)
        assertTrue(Kind.STRING to "\"ANAHTAR\"" in pairs)
        assertTrue(Kind.OPERATOR to ">>" in pairs)
        assertTrue(Kind.CALL_TARGET to "anahtar" in pairs)
        assertTrue(Kind.NUMBER to "30" in pairs)
        assertTrue(Kind.CALL_TARGET to "kalp" in pairs)
        assertTrue(Kind.CALL_TARGET to "atışı" in pairs)
        assertTrue(Kind.NUMBER to "Doğru" in pairs)
        assertTrue(Kind.VARIABLE to "Komut" in pairs)
        assertTrue(Kind.KEYWORD to "Fiil" in pairs)
        assertTrue(Kind.CALL_TARGET to "çalış" in pairs)
        assertTrue(Kind.OPERATOR to "'daki" in pairs)
        assertTrue(Kind.CALL_TARGET to "yanıtla" in pairs)
        assertTrue(Kind.KEYWORD to "değil" in pairs)
        assertTrue(Kind.KEYWORD to "ise" in pairs)
        assertTrue(Kind.KEYWORD to "tekrarla" in pairs)
    }

    @Test fun highlightsQualifiedLocativeAndIleCallTargets() {
        val source = "İstek: Oturum, \"GET\", Adres >> HTTP'deki istek.\nSonuç: 30, 12 ile topla tut.\n\"Merhaba\" >> bas.\n\"Dünya\" >> yaz."
        val pairs = tokens(source)
        assertTrue(Kind.VARIABLE to "HTTP" in pairs)
        assertTrue(Kind.OPERATOR to "'deki" in pairs)
        assertTrue(Kind.CALL_TARGET to "istek" in pairs)
        assertTrue(Kind.OPERATOR to "ile" in pairs)
        assertTrue(Kind.CALL_TARGET to "topla" in pairs)
        assertTrue(Kind.KEYWORD to "tut" in pairs)
        assertTrue(Kind.CALL_TARGET to "bas" in pairs)
        assertTrue(Kind.CALL_TARGET to "yaz" in pairs)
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
        val pairs = tokens("özetoluştur Doğruluk Ekran’daki gönder")
        assertEquals(
            listOf(
                Kind.VARIABLE to "özetoluştur",
                Kind.VARIABLE to "Doğruluk",
                Kind.VARIABLE to "Ekran",
                Kind.OPERATOR to "’daki",
                Kind.CALL_TARGET to "gönder",
            ),
            pairs,
        )
    }

    @Test fun matchesNestedBlockBracesAndIgnoresStringsAndComments() {
        val source = "Ad = \"{\" ise { // }\n    \"}\" >> yanıtla.\n}"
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
