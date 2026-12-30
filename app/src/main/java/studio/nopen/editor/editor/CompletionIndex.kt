package studio.nopen.editor.editor


internal class SourceSymbols(text: String, path: String) {
    private data class Scope(val from: Int, var until: Int, val template: String?)
    private data class Declaration(val item: CompletionItem, val scope: Scope?, val base: String?)

    private val scopes = mutableListOf<Scope>()
    private val declarations = mutableListOf<Declaration>()

    init {
        val open = ArrayDeque<Scope>()
        var start = 0
        var pendingType: String? = null
        for (token in NopenSyntax.tokenize(text)) {
            if (token.kind == NopenSyntax.Kind.COMMENT) {
                start = token.end
                continue
            }
            if (token.kind != NopenSyntax.Kind.DELIMITER) continue
            val delimiter = text[token.start]
            if (delimiter !in ":.{}") continue
            val header = text.substring(start, token.start).trim()
            val declaration = declarationPattern.matchEntire(header)
                ?: declarationPattern.matchEntire(header.substringAfterLast('\n').trim())
            val type = declaration?.groupValues?.get(1)?.trim()
            val name = declaration?.groupValues?.get(2)?.trim()?.removeSurrounding("|")?.trim()
            if (!name.isNullOrEmpty() && type != null) {
                declarations.add(Declaration(CompletionItem(name, name, type, path), open.lastOrNull(), type))
                pendingType = type
            }
            when (delimiter) {
                '{' -> {
                    val owner = pendingType?.takeUnless { it == "Fiil" || it == "Nesne" }
                    val body = Scope(token.end, text.length, owner)
                    open.addLast(body)
                    scopes.add(body)
                }
                '}' -> open.removeLastOrNull()?.until = token.start
            }
            if (delimiter != ':') pendingType = null
            start = token.end
        }
    }

    fun contextAt(cursor: Int): List<String> =
        listOfNotNull(scopes.lastOrNull { it.template != null && inside(it, cursor) }?.template)

    fun symbolsAt(cursor: Int): List<CompletionItem> =
        declarations.filter { it.scope == null || inside(it.scope, cursor) }.asReversed().map { it.item }

    fun verbNames(): Set<String> = declarations.asSequence().filter { it.base == "Fiil" }
        .map { it.item.insertText }.toSet()

    fun externalSymbols(): List<CompletionItem> = declarations.filter { it.scope == null }.map { it.item }

    fun bases(): Map<String, String> = declarations.mapNotNull {
        it.base?.takeUnless { type -> type == "Fiil" || type == "Nesne" }?.let { type -> it.item.insertText to type }
    }.toMap()

    private fun inside(scope: Scope, cursor: Int) = cursor in scope.from..scope.until

    companion object {
        private val name = "[\\p{L}][\\p{L}\\p{M}\\p{N}]*"
        private val words = "$name(?:[ \\t]+$name)*"
        private val declarationPattern = Regex("($words)\\s+oluştur\\s+(\\|$words\\||$words)")
    }
}

internal class CompletionIndex(
    private val sdk: List<CompletionItem>,
    private val libraries: List<CompletionItem>,
    private val bases: Map<String, String> = emptyMap(),
) {
    private val staticItems = CodeCompletion.index(sdk + libraries)
    private val sources = linkedMapOf<String, SourceSymbols>()

    fun replaceSource(path: String, symbols: SourceSymbols?) {
        if (symbols == null) sources.remove(path) else sources[path] = symbols
    }

    fun suggest(path: String, text: String, cursor: Int, limit: Int = 10): List<CompletionItem> {
        val local = sources[path]
        val inherited = sources.values.flatMap { it.bases().entries }.associate { it.toPair() } + bases
        val context = buildList {
            for (owner in local?.contextAt(cursor).orEmpty()) {
                var type: String? = owner
                while (type != null && type !in this) {
                    add(type)
                    type = inherited[type]
                }
            }
        }
        val symbols = local?.symbolsAt(cursor).orEmpty() +
            sources.filterKeys { it != path }.values.flatMap { it.externalSymbols() }
        return CodeCompletion.suggestIndexed(text, cursor, staticItems, limit, context, symbols)
    }
}
