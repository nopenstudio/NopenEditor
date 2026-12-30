package studio.nopen.editor.editor

import studio.nopen.editor.compiler.canonicalName

internal object UnusedSymbols {
    private const val WORD = "[\\p{L}][\\p{L}\\p{M}\\p{N}]*"
    private const val WORDS = "$WORD(?:[ \\t]+$WORD)*"
    private val declaration = Regex("($WORDS)\\s+oluştur\\s+(\\|$WORDS\\||$WORDS)")
    private val binding = Regex("\\p{Lu}[\\p{L}\\p{M}\\p{N}]*(?:[ \\t]+$WORD)*")
    private val words = Regex(WORD)
    private val hooks = setOf(
        "hazır", "mesaj", "kopma", "hata", "çalış", "tıkla", "değiş", "değişti",
        "başla", "kapat", "tetikle", "odaklan", "odak kaybet", "güncelle",
    ).mapTo(hashSetOf(), ::canonicalName)

    private data class Symbol(val name: List<String>, val scope: Int, val range: IntRange, val isVerb: Boolean)

    fun find(text: String, librarySource: Boolean = false, aliases: Set<String> = emptySet()): List<IntRange> {
        val tokens = NopenSyntax.tokenize(text, aliases)
        val scopes = IntArray(tokens.size)
        val parents = mutableListOf(-1)
        val symbols = linkedMapOf<Pair<Int, List<String>>, Symbol>()
        val writes = mutableListOf<IntRange>()
        var scope = 0
        var start = 0
        for ((index, token) in tokens.withIndex()) {
            scopes[index] = scope
            if (token.kind == NopenSyntax.Kind.COMMENT) {
                start = token.end
                continue
            }
            if (token.kind != NopenSyntax.Kind.DELIMITER) continue
            val separator = text[token.start]
            if (separator !in ":.{}") continue
            if (separator != '}') {
                val lineStart = maxOf(start, text.lastIndexOf('\n', token.start - 1) + 1)
                val full = text.substring(start, token.start)
                val headerStart = if (declaration.matches(full.trim())) start else lineStart
                val header = text.substring(headerStart, token.start)
                val value = header.trim()
                val explicit = declaration.matchEntire(value)
                val target = explicit?.groups?.get(2)?.value ?: value.takeIf {
                    separator == ':' && binding.matches(it)
                }
                if (target != null) {
                    val raw = target.removeSurrounding("|")
                    val from = headerStart + (header.length - header.trimStart().length) +
                        (explicit?.groups?.get(2)?.range?.first ?: 0) + if (target.startsWith('|')) 1 else 0
                    val range = from until from + raw.length
                    writes.add(range)
                    val name = words.findAll(raw).map { canonicalName(it.value) }.toList()
                    val isVerb = explicit?.groupValues?.get(1) == "Fiil"
                    val callback = scope != 0 && isVerb &&
                        name.joinToString(" ") in hooks
                    if (!callback && !(librarySource && scope == 0)) {
                        val existing = if (explicit == null) {
                            generateSequence(scope) { parents[it].takeIf { parent -> parent >= 0 } }
                                .firstOrNull { (it to name) in symbols }
                        } else null
                        if (existing == null) symbols.putIfAbsent(scope to name, Symbol(name, scope, range, isVerb))
                    }
                }
            }
            if (separator == '{') {
                parents.add(scope)
                scope = parents.lastIndex
            } else if (separator == '}' && scope != 0) {
                scope = parents[scope]
            }
            start = token.end
        }
        val byFirst = symbols.values.groupBy { it.name.first() }
        val used = hashSetOf<Symbol>()
        var write = 0
        for ((index, token) in tokens.withIndex()) {
            while (write < writes.size && writes[write].last < token.start) write++
            if (write < writes.size && token.start in writes[write]) continue
            val first = text.substring(token.start, token.end)
            val firstBase = NopenSyntax.mastarBase(first)
            if (!words.matches(first) && firstBase == null) continue
            val prior = tokens.getOrNull(index - 1)?.let { text.substring(it.start, it.end) }.orEmpty()
            val qualified = prior.startsWith("'") || prior.startsWith("’")
            val ancestry = generateSequence(scopes[index]) { parents[it].takeIf { parent -> parent >= 0 } }.toList()
            fun candidates(prefix: String, mastar: Boolean) = byFirst[canonicalName(prefix)].orEmpty().filter { candidate ->
                (qualified || candidate.scope in ancestry) && (!mastar || candidate.isVerb) &&
                    candidate.name.indices.all { wordIndex ->
                        val word = tokens.getOrNull(index + wordIndex) ?: return@all false
                        if (wordIndex > 0 && !text.substring(tokens[index + wordIndex - 1].end, word.start)
                                .all { it == ' ' || it == '\t' }) return@all false
                        val raw = text.substring(word.start, word.end)
                        val name = if (mastar && wordIndex == candidate.name.lastIndex) {
                            NopenSyntax.mastarBase(raw) ?: return@all false
                        } else raw
                        canonicalName(name) == candidate.name[wordIndex]
                    }
            }
            val exact = candidates(first, mastar = false)
            val references = candidates(first, mastar = true) +
                firstBase?.let { candidates(it, mastar = true) }.orEmpty()
            val longest = (exact + references).maxOfOrNull { it.name.size } ?: continue
            val matches = exact.filter { it.name.size == longest }.ifEmpty {
                references.filter { it.name.size == longest }
            }
            if (qualified) {
                // A qualified receiver can reach fields and methods outside the lexical block.
                used.addAll(matches)
            } else {
                ancestry.firstNotNullOfOrNull { owner -> matches.firstOrNull { it.scope == owner } }?.let(used::add)
            }
        }
        return symbols.values.filterNot { it in used }.map { it.range }
    }

    fun unfinishedLine(text: String, caret: Int): IntRange? {
        if (!QuietDiagnostics.lineAt(text, caret).incomplete) return null
        val cursor = caret.coerceIn(0, text.length)
        val start = text.lastIndexOf('\n', cursor - 1) + 1
        val end = text.indexOf('\n', cursor).let { if (it < 0) text.length else it }
        return start until end
    }

    fun canDim(range: IntRange, unfinishedLine: IntRange?): Boolean =
        unfinishedLine == null || range.last < unfinishedLine.first || range.first > unfinishedLine.last
}
