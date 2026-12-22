package studio.nopen.editor

import org.junit.Assert.*
import org.junit.Test
import studio.nopen.editor.compiler.OperatorTable
import studio.nopen.editor.editor.NopenSyntax

class OperatorTableTest {
    @Test fun preservesTriviaAndAllowsMultipleBindings() {
        val text = "# Başlık\n\noluştur create\noluştur yap\nDoğru true\n"
        val result = OperatorTable.parse(text)
        assertEquals(text, result.lines.joinToString("\n"))
        assertTrue(result.rows.none { it.error != null })
        assertEquals(mapOf("create" to "oluştur", "yap" to "oluştur", "true" to "Doğru"), result.aliases)
        val code = "create yap oluştur \"create\" # yap"
        assertEquals(listOf(NopenSyntax.Kind.KEYWORD, NopenSyntax.Kind.KEYWORD, NopenSyntax.Kind.KEYWORD,
            NopenSyntax.Kind.STRING, NopenSyntax.Kind.COMMENT), NopenSyntax.tokenize(code, result.aliases.keys).map { it.kind })
    }

    @Test fun rejectsDuplicateAndCanonicalBindings() {
        val model = OperatorTable.parse("oluştur Create\nfiil create\nise Doğru")
        assertEquals(List(3) { "İki aynı operatör adı bulunamaz" }, model.rows.map { it.error })
        assertTrue(model.aliases.isEmpty())
    }

    @Test fun rejectsWhitespaceAndBothApostrophes() {
        val model = OperatorTable.parse("tut iki kelime\noluştur ya'p\nfiil ya’p\nsi'l remove\nise")
        assertEquals(5, model.rows.count { it.error != null })
    }
}
