package studio.nopen.editor

import org.junit.Assert.assertEquals
import org.junit.Test
import studio.nopen.editor.editor.keywordInsertion
import studio.nopen.editor.ui.turkishRelativeTime

class EditorV02RulesTest {
    @Test fun displaysTurkishRelativeTime() {
        val minute = 60_000L
        val now = 3_000 * minute
        assertEquals("az önce", turkishRelativeTime(now - 59_999, now))
        assertEquals("7 dk önce", turkishRelativeTime(now - 7 * minute, now))
        assertEquals("2 sa önce", turkishRelativeTime(now - 131 * minute, now))
        assertEquals("2 gün önce", turkishRelativeTime(now - 2_999 * minute, now))
        assertEquals("az önce", turkishRelativeTime(now + 1000, now))
    }

    @Test fun insertsOnlyNeededKeywordWhitespace() {
        assertEquals(" oluştur ", keywordInsertion("tut.", 4, 4, "oluştur"))
        assertEquals(" sil ", keywordInsertion("hedef", 5, 5, "sil"))
        assertEquals("ise", keywordInsertion("  sonra", 1, 1, "ise"))
        assertEquals("tut", keywordInsertion("eski.", 0, 4, "tut"))
        assertEquals("tekrarla ", keywordInsertion("", 0, 0, "tekrarla"))
        assertEquals(" >> ", keywordInsertion("30, 12", 6, 6, ">>"))
        assertEquals(" ile ", keywordInsertion("30, 12topla", 6, 6, "ile"))
        assertEquals("kat ", keywordInsertion("", 0, 0, "kat"))
        assertEquals("Fiil ", keywordInsertion("", 0, 0, "Fiil"))
    }
}
