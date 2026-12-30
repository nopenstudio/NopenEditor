package studio.nopen.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import studio.nopen.editor.editor.CodeCompletion
import studio.nopen.editor.editor.CompletionIndex
import studio.nopen.editor.editor.CompletionItem
import studio.nopen.editor.editor.QuietDiagnostics
import studio.nopen.editor.editor.SourceSymbols
import studio.nopen.editor.ui.DrawerMotion

class EditorInteractionTest {
    @Test fun handleReleaseUsesFastFlingAndSlowThresholdInBothDirections() {
        assertFalse(DrawerMotion.targetExpanded(false, .16f, 1200f))
        assertTrue(DrawerMotion.targetExpanded(false, .18f, 1200f))
        assertFalse(DrawerMotion.targetExpanded(false, .27f, 50f))
        assertTrue(DrawerMotion.targetExpanded(false, .29f, 50f))
        assertTrue(DrawerMotion.targetExpanded(true, .84f, -1200f))
        assertFalse(DrawerMotion.targetExpanded(true, .82f, -1200f))
        assertTrue(DrawerMotion.targetExpanded(true, .73f, -50f))
        assertFalse(DrawerMotion.targetExpanded(true, .71f, -50f))
        assertFalse(DrawerMotion.targetExpanded(false, .45f, -1200f))
        assertTrue(DrawerMotion.targetExpanded(true, .55f, 1200f))
    }

    @Test fun unfinishedLineWaitsAndTerminatingDotFiresOnce() {
        val validator = QuietDiagnostics()
        val unfinished = "Başlık: \"ilk.\""
        validator.edited(unfinished, 0, unfinished.length, 0)
        assertEquals(QuietDiagnostics.State.Waiting(1), validator.state)
        assertFalse(validator.takeDue(20_000))
        val complete = "$unfinished. // açıklama"
        validator.edited(complete, unfinished.length, unfinished.length + 1, 20_000)
        assertTrue(validator.takeDue(20_000))
        assertFalse(validator.takeDue(20_001))
        assertTrue(QuietDiagnostics.lineAt("Değer: 1.25", 10).incomplete)
        assertTrue(QuietDiagnostics.lineAt("Harf: '.'", 8).incomplete)
    }

    @Test fun editOfCompletedLineResetsFiveSecondCountdownAndManualRunCancelsIt() {
        val validator = QuietDiagnostics()
        validator.edited("\nDeğer: 1.", 8, 9, 500)
        assertEquals(QuietDiagnostics.State.Scheduled(2, 5_500), validator.state)
        validator.edited("\nDeğer: 2.", 8, 9, 4_999)
        assertEquals(QuietDiagnostics.State.Scheduled(2, 9_999), validator.state)
        assertFalse(validator.takeDue(9_998))
        assertTrue(validator.takeDue(9_999))
        assertFalse(validator.takeDue(10_000))
        validator.edited("Değer: 3.", 7, 8, 25_000)
        assertTrue(validator.pending)
        validator.clear() // The manual build starts immediately after cancellation.
        assertFalse(validator.pending)
        assertFalse(validator.takeDue(35_000))
    }

    @Test fun openingAndPackageReindexScheduleOneImmediateFullScan() {
        val validator = QuietDiagnostics()
        val unfinished = "Değer: 1"
        for (now in listOf(20L, 200L)) {
            validator.awaitIndex()
            assertFalse(validator.takeDue(now))
            validator.indexed(unfinished, unfinished.length, now)
            assertEquals(QuietDiagnostics.State.Scheduled(1, now, full = true), validator.state)
            assertTrue(validator.takeDue(now))
            validator.indexed(unfinished, unfinished.length, now)
            assertFalse(validator.takeDue(now))
        }
        validator.awaitIndex()
        validator.clear()
        validator.indexed(unfinished, unfinished.length, 500)
        assertFalse(validator.takeDue(500))
    }

    @Test fun configurableDelayCoversImmediateToTenSecondsAndKeepsThePeriodGuard() {
        val validator = QuietDiagnostics()
        assertEquals(5, validator.delaySeconds)
        for (delay in listOf(0, 3, 10)) {
            validator.delaySeconds = delay
            validator.edited("Değer: 1.", 7, 8, 10_000)
            val due = 10_000L + delay * 1_000
            assertFalse(validator.takeDue(due - 1))
            assertTrue(validator.takeDue(due))
            assertFalse(validator.takeDue(due + 1))
        }
        validator.delaySeconds = 0
        validator.edited("Değer: 1", 7, 8, 30_000)
        assertEquals(QuietDiagnostics.State.Waiting(1), validator.state)
        assertFalse(validator.takeDue(30_000))
    }

    @Test fun bracesBlankAndCommentLinesDoNotWaitForPeriod() {
        for (source in listOf("Bot oluştur Yankı: {", " { // açılış", "}", " // örnek.", "# açıklama", "  ")) {
            val validator = QuietDiagnostics()
            validator.edited(source, 0, source.length, 0)
            assertFalse(source, validator.state is QuietDiagnostics.State.Waiting)
            assertFalse(validator.takeDue(0))
        }
    }

    @Test fun nearestTemplateFiltersCompletionsAndOtherScopesStaySeparate() {
        val library = listOf(
            CompletionItem("Bot.anahtar", "anahtar", "", "topluyo", "Bot"),
            CompletionItem("Komut.yanıtla", "yanıtla", "", "topluyo", "Komut"),
            CompletionItem("Pencere.renk", "renk", "", "arayüz", "Pencere"),
            CompletionItem("Kart.metin", "metin", "", "arayüz", "Kart"),
        )
        val text = """
            Bot oluştur Yankı: {
                a
                Komut oluştur Durum: {
                    y
                }
            }
            Pencere oluştur Ekran: {
                r
                Kart oluştur Gövde: {
                    m
                }
            }
        """.trimIndent()
        val index = CompletionIndex(emptyList(), library)
        index.replaceSource("ana.ns", SourceSymbols(text, "ana.ns"))
        for ((prefix, label) in listOf("    a" to "Bot.anahtar", "        y" to "Komut.yanıtla",
            "    r" to "Pencere.renk", "        m" to "Kart.metin")) {
            val caret = text.indexOf(prefix) + prefix.length
            assertEquals(label, index.suggest("ana.ns", text, caret).first().label)
        }
        val childCaret = text.indexOf("        y")
        assertFalse(index.suggest("ana.ns", text, childCaret).any { it.owner == "Bot" || it.owner == "Pencere" })
        assertTrue(index.suggest("ana.ns", "anahtar", 7).none { it.owner == "Bot" })
    }

    @Test fun completionReplacesTheWholeMultiwordCallPrefix() {
        val text = "30 >> kalp at"
        assertEquals(CodeCompletion.PrefixMatch(6, "kalp at"), CodeCompletion.extractPrefix(text, text.length))
        val item = CompletionItem("Bot.kalp atışı", "kalp atışı", "", "topluyo", "Bot")
        assertEquals(listOf(item), CodeCompletion.suggest(text, text.length, emptyList(),
            listOf(item), context = listOf("Bot")))
    }

    @Test fun projectIndexReplacesEditedDeclarationsAndRemovesDeletedFiles() {
        val index = CompletionIndex(emptyList(), emptyList())
        index.replaceSource("kitap.ns", SourceSymbols("Nesne oluştur Sayaç.\nFiil oluştur say: { 1 tut. }", "kitap.ns"))
        assertTrue(index.suggest("ana.ns", "Sa", 2).any { it.label == "Sayaç" })
        assertTrue(index.suggest("ana.ns", "sa", 2).any { it.label == "say" })
        index.replaceSource("kitap.ns", SourceSymbols("Nesne oluştur Renk.", "kitap.ns"))
        assertTrue(index.suggest("ana.ns", "sa", 2).isEmpty())
        assertTrue(index.suggest("ana.ns", "Ren", 3).any { it.label == "Renk" })
        index.replaceSource("kitap.ns", null)
        assertTrue(index.suggest("ana.ns", "Ren", 3).isEmpty())
    }
}
