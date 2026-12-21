package studio.nopen.editor.compiler

import java.text.Normalizer
import java.util.Locale

internal fun canonicalName(text: String): String =
    Normalizer.normalize(Normalizer.normalize(text, Normalizer.Form.NFC).lowercase(Locale.forLanguageTag("tr")), Normalizer.Form.NFC)

internal object OperatorTable {
    val operators = listOf("oluştur", "fiil", "sil", "ise", "tekrarla", "tut", "değil", "Doğru", "Yanlış")
    const val DUPLICATE = "İki aynı operatör adı bulunamaz"
    private val canonical = operators.associateBy(::canonicalName)

    data class Row(val line: Int, val operator: String, val binding: String, val error: String?)
    data class Model(val lines: List<String>, val rows: List<Row>) {
        val aliases: Map<String, String> get() = rows.filter { it.error == null }.associate {
            canonicalName(it.binding) to canonical.getValue(canonicalName(it.operator))
        }
    }

    fun parse(text: String): Model {
        val lines = text.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        val entries = lines.mapIndexedNotNull { index, line ->
            val content = line.trim()
            if (content.isEmpty() || content.startsWith('#')) return@mapIndexedNotNull null
            val fields = content.split(Regex("\\s+"), limit = 2)
            Row(index + 1, fields[0], fields.getOrElse(1) { "" }, null)
        }
        val counts = entries.filter { valid(it.binding) }.groupingBy { canonicalName(it.binding) }.eachCount()
        return Model(lines, entries.map {
            val binding = canonicalName(it.binding)
            val error = when {
                !valid(it.operator) || !valid(it.binding) -> "Operatör ve bağlayıcı tek kelime olmalı. Boşluk ve kesme işareti kullanılamaz."
                canonicalName(it.operator) !in canonical -> "Kanonik operatör desteklenmiyor."
                binding in canonical || counts.getValue(binding) > 1 || binding in reserved -> DUPLICATE
                else -> null
            }
            it.copy(error = error)
        })
    }

    private fun valid(text: String) = text.isNotEmpty() &&
        text.none { it.isWhitespace() || it.isISOControl() || it == '\'' || it == '’' || it == '#' } &&
        identifier.matches(text)

    private val identifier = Regex("[\\p{L}_][\\p{L}\\p{M}\\p{N}_]*")
    private val reserved = setOf("ile", "bu", "yazdır", "sayıyazdır", "yazıyaçevir", "satıroku").map(::canonicalName).toSet()
}
