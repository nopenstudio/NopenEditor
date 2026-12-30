package studio.nopen.editor.editor

import studio.nopen.editor.compiler.canonicalName

internal object NopenSyntax {
    enum class Kind {
        KEYWORD,
        STRING,
        CHARACTER,
        CALL_TARGET,
        NUMBER,
        OPERATOR,
        VARIABLE,
        OBJECT,
        TYPE,
        DELIMITER,
        COMMENT,
    }

    val textColor = 0xFFD4D4D8.toInt()
    val backgroundColor = 0xFF0B0B0D.toInt()
    val unusedColor = 0xFF68707D.toInt()
    val errorColor = 0xFFFB7185.toInt()

    fun colorFor(kind: Kind): Int? = when (kind) {
        Kind.KEYWORD -> 0xFFF472B6.toInt()
        Kind.OPERATOR -> 0xFFE4E4E7.toInt()
        Kind.OBJECT -> 0xFF7DD3FC.toInt()
        Kind.CALL_TARGET -> 0xFF5EEAD4.toInt()
        Kind.TYPE -> 0xFFC084FC.toInt()
        Kind.STRING -> 0xFFFB923C.toInt()
        Kind.CHARACTER -> 0xFF86EFAC.toInt()
        Kind.NUMBER -> 0xFFC4B5FD.toInt()
        Kind.COMMENT -> 0xFF9E9EA6.toInt()
        Kind.DELIMITER, Kind.VARIABLE -> null
    }

    data class Token(val start: Int, val end: Int, val kind: Kind)

    private val keywords = setOf(
        "kat", "ise", "değil", "tekrarla", "fiil", "Fiil", "oluştur", "tut", "sil", "bu",
    )

    private val builtinVerbs = setOf(
        "bas", "yaz", "satıroku", "sayıyazdır", "yazıyaçevir",
    )

    private val dataTypes = setOf("Tam", "Sayı", "Ondalıklı", "Yazı", "Liste", "Byte", "Karakter", "Komut", "Boş")

    private val constants = setOf("Doğru", "Yanlış")

    private val locativeSuffixes = setOf("ndaki", "ndeki", "daki", "deki", "taki", "teki")

    // Ordered longest-first for deterministic single-pass matching.
    private val apostropheSuffixes = listOf(
        "ndaki", "ndeki", "daki", "deki", "taki", "teki",
        "ndan", "nden", "mak", "mek", "dan", "den", "tan", "ten",
        "nın", "nin", "nun", "nün",
        "ın", "in", "un", "ün",
        "ya", "ye", "yı", "yi", "yu", "yü",
        "nı", "ni", "nu", "nü",
        "a", "e", "ı", "i", "u", "ü",
    )

    /**
     * Single-pass deterministic token scanner producing strictly non-overlapping, sorted
     * tokens across 6 semantic roles + comments.
     */
    fun tokenize(
        text: CharSequence,
        aliases: Set<String> = emptySet(),
        extraSymbols: Set<String> = emptySet(),
    ): List<Token> = buildList {
        val len = text.length
        val extraLowerVerbs = if (extraSymbols.isEmpty()) emptySet() else buildSet {
            for (sym in extraSymbols) {
                val trimmed = sym.trim()
                if (trimmed.isNotEmpty() && trimmed[0].isLowerCase()) {
                    add(trimmed)
                    trimmed.split(' ', '\t').filter { it.isNotEmpty() && it[0].isLowerCase() }.forEach { add(it) }
                }
            }
        }

        var i = 0
        var expectCallTarget = false
        var afterLocative = false
        var prevWasFiil = false
        var prevWasOlustur = false
        var inVerbHeader = false
        var inDeclHeader = false
        var inBareVerbName = false

        while (i < len) {
            val ch = text[i]

            // Whitespace (newline resets per-statement call-target expectations)
            if (ch == ' ' || ch == '\t' || ch == '\r' || ch == '\n') {
                if (ch == '\r' || ch == '\n') {
                    expectCallTarget = false
                    afterLocative = false
                    prevWasFiil = false
                    prevWasOlustur = false
                    inVerbHeader = false
                    inDeclHeader = false
                    inBareVerbName = false
                }
                i++
                continue
            }

            // Line comments: // ... or # ...
            if (ch == '#' || (ch == '/' && i + 1 < len && text[i + 1] == '/')) {
                val start = i
                i += if (ch == '#') 1 else 2
                while (i < len && text[i] != '\r' && text[i] != '\n') i++
                add(Token(start, i, Kind.COMMENT))
                expectCallTarget = false
                afterLocative = false
                inBareVerbName = false
                continue
            }

            // String literals: "..." with backslash escapes (capped at newline)
            if (ch == '"') {
                val start = i++
                while (i < len && text[i] != '\r' && text[i] != '\n') {
                    val c = text[i]
                    if (c == '\\') {
                        i++
                        if (i < len && text[i] != '\r' && text[i] != '\n') i++
                    } else if (c == '"') {
                        i++
                        break
                    } else {
                        i++
                    }
                }
                add(Token(start, i, Kind.STRING))
                expectCallTarget = false
                afterLocative = false
                prevWasFiil = false
                prevWasOlustur = false
                inBareVerbName = false
                continue
            }

            // Pipe operator: >>
            if (ch == '>' && i + 1 < len && text[i + 1] == '>') {
                add(Token(i, i + 2, Kind.OPERATOR))
                i += 2
                expectCallTarget = true
                afterLocative = false
                prevWasFiil = false
                prevWasOlustur = false
                inBareVerbName = false
                continue
            }

            // Vertical bar delimiter for optional |fiil adı| or |Değişken|
            if (ch == '|') {
                add(Token(i, i + 1, Kind.OPERATOR))
                i++
                if (inVerbHeader || inDeclHeader) {
                    inVerbHeader = false
                    inDeclHeader = false
                } else if (prevWasOlustur) {
                    if (prevWasFiil) inVerbHeader = true else inDeclHeader = true
                }
                prevWasFiil = false
                prevWasOlustur = false
                inBareVerbName = false
                expectCallTarget = false
                afterLocative = false
                continue
            }

            // Punctuation & single/two-char operators
            if (isOperatorChar(ch)) {
                val start = i++
                if ((ch == '!' || ch == '<' || ch == '>' || ch == '=') && i < len && text[i] == '=') {
                    i++
                }
                add(Token(start, i, if (ch in "{}[]().:,") Kind.DELIMITER else Kind.OPERATOR))
                if (ch == '.' || ch == ',' || ch == '{' || ch == '}' || ch == ')' || ch == ']' || ch == ':' || ch == '=' || ch == ';') {
                    expectCallTarget = false
                    afterLocative = false
                    inBareVerbName = false
                }
                prevWasFiil = false
                prevWasOlustur = false
                continue
            }

            // Numeric literals (integers, decimals, hex)
            if (ch in '0'..'9') {
                val start = i++
                if (ch == '0' && i < len && (text[i] == 'x' || text[i] == 'X')) {
                    i++
                    while (i < len && isHexDigit(text[i])) i++
                } else {
                    while (i < len && text[i] in '0'..'9') i++
                    if (i + 1 < len && text[i] == '.' && text[i + 1] in '0'..'9') {
                        i++
                        while (i < len && text[i] in '0'..'9') i++
                    }
                }
                add(Token(start, i, Kind.NUMBER))
                expectCallTarget = false
                afterLocative = false
                prevWasFiil = false
                prevWasOlustur = false
                inBareVerbName = false
                continue
            }

            if (ch == '\'' && i + 2 < len) {
                val end = if (text[i + 1] == '\\') i + 3 else i + 2
                if (end < len && text[end] == '\'') {
                    add(Token(i, end + 1, Kind.CHARACTER))
                    i = end + 1
                    continue
                }
            }

            // Apostrophe suffix directly after an identifier (handled below, fallback here if standalone)
            if (ch == '\'' || ch == '’') {
                val suffixEnd = matchApostropheSuffix(text, i)
                if (suffixEnd > i) {
                    val suffixBody = text.subSequence(i + 1, suffixEnd).toString()
                    add(Token(i, suffixEnd, Kind.OPERATOR))
                    if (suffixBody in locativeSuffixes) afterLocative = true
                    i = suffixEnd
                    continue
                }
                i++
                continue
            }

            // Identifiers, keywords, constants, templates/objects (Capitalized), and verbs (lowercase)
            if (isIdentStart(ch)) {
                val start = i
                i++
                while (i < len && isIdentPart(text[i])) i++
                val word = text.subSequence(start, i).toString()

                // Look ahead for attached Turkish apostrophe suffix (e.g. HTTP'deki, Bot'un, bu'daki)
                val suffixEnd = when (text.getOrNull(i)) {
                    '\'', '’' -> matchApostropheSuffix(text, i)
                    '-' -> (i + 4).takeIf { end ->
                        end <= len && text.subSequence(i + 1, end).toString() in mastarSuffixes &&
                            (end == len || !isIdentPart(text[end]))
                    } ?: -1
                    else -> -1
                }
                val hasSuffix = suffixEnd > i
                val suffixBody = if (hasSuffix) text.subSequence(i + 1, suffixEnd).toString() else ""
                val hasLocativeSuffix = hasSuffix && suffixBody in locativeSuffixes
                val startsLower = word[0].isLowerCase()
                val knownVerb = word in builtinVerbs || word in extraLowerVerbs
                val explicitMastar = startsLower && suffixBody in mastarSuffixes &&
                    mastarBase(word + suffixBody) == word
                val implicitMastar = !hasSuffix && startsLower && !knownVerb &&
                    mastarBase(word)?.let { it in builtinVerbs || it in extraLowerVerbs } == true
                val colorAsMastar = explicitMastar || implicitMastar

                val isBareVerbDecl = inBareVerbName || (prevWasFiil && prevWasOlustur && startsLower)

                val kind = when {
                    inVerbHeader || isBareVerbDecl -> Kind.CALL_TARGET
                    inDeclHeader -> Kind.OBJECT
                    word == "ile" -> Kind.KEYWORD
                    word in keywords || (aliases.isNotEmpty() && canonicalName(word) in aliases) -> Kind.KEYWORD
                    word in constants -> Kind.NUMBER
                    hasLocativeSuffix -> if (ch.isUpperCase()) Kind.OBJECT else Kind.VARIABLE
                    !hasSuffix && word in dataTypes && !followedByDeclaration(text, i) -> Kind.TYPE
                    ch.isUpperCase() -> Kind.OBJECT
                    colorAsMastar || (!hasSuffix && knownVerb) -> Kind.CALL_TARGET
                    expectCallTarget || afterLocative -> if (startsLower) Kind.CALL_TARGET else Kind.VARIABLE
                    else -> Kind.VARIABLE
                }

                add(Token(start, if (explicitMastar) suffixEnd else i, kind))

                when {
                    isBareVerbDecl -> {
                        inBareVerbName = true
                        prevWasFiil = false
                        prevWasOlustur = false
                        expectCallTarget = false
                        afterLocative = false
                    }
                    word == "ile" -> {
                        expectCallTarget = true
                        afterLocative = false
                        prevWasFiil = false
                        prevWasOlustur = false
                        inBareVerbName = false
                    }
                    word == "fiil" || word == "Fiil" -> {
                        prevWasFiil = true
                        prevWasOlustur = false
                        expectCallTarget = false
                        afterLocative = false
                        inBareVerbName = false
                    }
                    word == "oluştur" -> {
                        prevWasOlustur = true
                        expectCallTarget = false
                        afterLocative = false
                        inBareVerbName = false
                    }
                    kind == Kind.KEYWORD -> {
                        expectCallTarget = false
                        afterLocative = false
                        prevWasFiil = false
                        prevWasOlustur = false
                        inBareVerbName = false
                    }
                    kind == Kind.NUMBER -> {
                        expectCallTarget = false
                        afterLocative = false
                        prevWasFiil = false
                        prevWasOlustur = false
                        inBareVerbName = false
                    }
                    else -> {
                        prevWasFiil = false
                        prevWasOlustur = false
                    }
                }

                // Keep valid mastar suffixes inside the verb token; locatives remain separate.
                if (hasSuffix) {
                    if (!explicitMastar) add(Token(i, suffixEnd, Kind.OPERATOR))
                    afterLocative = hasLocativeSuffix
                    i = suffixEnd
                }
                continue
            }

            i++
        }
    }

    /**
     * Finds the matching `{` / `}` pair when [cursor] is adjacent to a brace outside strings and comments.
     * Returns `Pair(openOffset, closeOffset)` or `null` if no match exists.
     */
    fun findMatchingBrace(text: CharSequence, cursor: Int): Pair<Int, Int>? {
        val len = text.length
        if (len == 0) return null
        val safeCursor = cursor.coerceIn(0, len)
        val candidate = when {
            safeCursor > 0 && (text[safeCursor - 1] == '{' || text[safeCursor - 1] == '}') -> safeCursor - 1
            safeCursor < len && (text[safeCursor] == '{' || text[safeCursor] == '}') -> safeCursor
            else -> return null
        }

        // Single-pass scan recording all real code braces (ignoring strings and line comments)
        val stack = ArrayDeque<Int>()
        var i = 0
        while (i < len) {
            val ch = text[i]
            if (ch == '#' || (ch == '/' && i + 1 < len && text[i + 1] == '/')) {
                i += if (ch == '#') 1 else 2
                while (i < len && text[i] != '\r' && text[i] != '\n') i++
                continue
            }
            if (ch == '"') {
                i++
                while (i < len && text[i] != '\r' && text[i] != '\n') {
                    if (text[i] == '\\') {
                        i += 2
                    } else if (text[i] == '"') {
                        i++
                        break
                    } else {
                        i++
                    }
                }
                continue
            }
            if (ch == '{') {
                stack.addLast(i)
            } else if (ch == '}') {
                if (stack.isNotEmpty()) {
                    val open = stack.removeLast()
                    if (open == candidate || i == candidate) {
                        return open to i
                    }
                } else if (i == candidate) {
                    return null
                }
            }
            i++
        }
        return null
    }

    private val mastarSuffixes = setOf("mak", "mek")

    fun mastarBase(word: String): String? {
        val suffix = word.takeLast(3)
        if (word.length <= 3 || suffix !in mastarSuffixes) return null
        val base = word.dropLast(3).trimEnd('\'', '’', '-')
        val vowel = canonicalName(base).lastOrNull { it in "aıoueiöü" } ?: return null
        val expected = if (vowel in "aıou") "mak" else "mek"
        return base.takeIf { suffix == expected }
    }

    private fun matchApostropheSuffix(text: CharSequence, aposIndex: Int): Int {
        val len = text.length
        if (aposIndex >= len || (text[aposIndex] != '\'' && text[aposIndex] != '’')) return -1
        val start = aposIndex + 1
        for (suffix in apostropheSuffixes) {
            val end = start + suffix.length
            if (end <= len && regionMatchesExact(text, start, suffix)) {
                if (end == len || (!isIdentPart(text[end]) && text[end] != '\'' && text[end] != '’')) {
                    return end
                }
            }
        }
        return -1
    }

    private fun regionMatchesExact(text: CharSequence, offset: Int, target: String): Boolean {
        for (k in target.indices) {
            if (text[offset + k] != target[k]) return false
        }
        return true
    }

    private fun followedByDeclaration(text: CharSequence, offset: Int): Boolean {
        var start = offset
        while (start < text.length && (text[start] == ' ' || text[start] == '\t')) start++
        val end = start + "oluştur".length
        return end <= text.length && regionMatchesExact(text, start, "oluştur") &&
            (end == text.length || !isIdentPart(text[end]))
    }

    private fun isIdentStart(ch: Char): Boolean = ch.isLetter() || ch == '_'

    private fun isIdentPart(ch: Char): Boolean =
        ch.isLetterOrDigit() || ch == '_' || Character.getType(ch) == Character.NON_SPACING_MARK.toInt()

    private fun isHexDigit(ch: Char): Boolean =
        ch in '0'..'9' || ch in 'a'..'f' || ch in 'A'..'F'

    private fun isOperatorChar(ch: Char): Boolean = when (ch) {
        ':', '=', ',', '.', '+', '-', '*', '/', '%', '<', '>', '!', '{', '}', '(', ')', '[', ']', ';' -> true
        else -> false
    }
}
