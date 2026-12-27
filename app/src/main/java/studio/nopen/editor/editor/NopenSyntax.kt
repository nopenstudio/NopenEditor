package studio.nopen.editor.editor

import studio.nopen.editor.compiler.canonicalName

internal object NopenSyntax {
    enum class Kind {
        KEYWORD,
        STRING,
        CALL_TARGET,
        NUMBER,
        OPERATOR,
        VARIABLE,
        COMMENT,
    }

    data class Token(val start: Int, val end: Int, val kind: Kind)

    private val keywords = setOf(
        "ise", "değil", "tekrarla", "fiil", "Fiil", "oluştur", "tut", "sil", "bu",
    )

    private val constants = setOf("Doğru", "Yanlış")

    private val locativeSuffixes = setOf("ndaki", "ndeki", "daki", "deki", "taki", "teki")

    // Ordered longest-first for deterministic single-pass matching.
    private val apostropheSuffixes = listOf(
        "ndaki", "ndeki", "daki", "deki", "taki", "teki",
        "ndan", "nden", "dan", "den", "tan", "ten",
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
        val extraWordSet = if (extraSymbols.isEmpty()) emptySet() else buildSet {
            for (sym in extraSymbols) {
                add(sym)
                sym.split(' ', '\t').filter { it.isNotEmpty() }.forEach { add(it) }
            }
        }

        var i = 0
        var expectCallTarget = false
        var afterLocative = false
        var prevWasFiil = false
        var prevWasOlustur = false
        var inVerbHeader = false
        var inDeclHeader = false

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
                continue
            }

            // Vertical bar delimiter for |Fiil Adı| or |Değişken|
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
                add(Token(start, i, Kind.OPERATOR))
                if (ch == '.' || ch == ',' || ch == '{' || ch == '}' || ch == ')' || ch == ']' || ch == ':' || ch == '=' || ch == ';') {
                    expectCallTarget = false
                    afterLocative = false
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
                continue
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

            // Identifiers, keywords, multi-word "Temel Al", constants, call targets
            if (isIdentStart(ch)) {
                val start = i
                i++
                while (i < len && isIdentPart(text[i])) i++
                val word = text.subSequence(start, i).toString()

                // Two-word directive: "Temel Al"
                if (word.equals("temel", ignoreCase = true) && !inVerbHeader && !inDeclHeader) {
                    val alEnd = matchFollowingAl(text, i)
                    if (alEnd > i) {
                        add(Token(start, alEnd, Kind.KEYWORD))
                        i = alEnd
                        expectCallTarget = false
                        afterLocative = false
                        prevWasFiil = false
                        prevWasOlustur = false
                        continue
                    }
                }

                // Look ahead for attached Turkish apostrophe suffix (e.g. HTTP'deki, Topluyo'yu)
                val suffixEnd = if (i < len && (text[i] == '\'' || text[i] == '’')) matchApostropheSuffix(text, i) else -1
                val hasSuffix = suffixEnd > i
                val suffixBody = if (hasSuffix) text.subSequence(i + 1, suffixEnd).toString() else ""
                val hasLocativeSuffix = hasSuffix && suffixBody in locativeSuffixes

                val kind = when {
                    inVerbHeader -> Kind.CALL_TARGET
                    inDeclHeader -> Kind.VARIABLE
                    word == "ile" -> Kind.OPERATOR
                    word in keywords || (aliases.isNotEmpty() && canonicalName(word) in aliases) -> Kind.KEYWORD
                    word in constants -> Kind.NUMBER
                    hasLocativeSuffix -> Kind.VARIABLE
                    expectCallTarget || afterLocative -> Kind.CALL_TARGET
                    !hasSuffix && extraWordSet.isNotEmpty() && word in extraWordSet -> Kind.CALL_TARGET
                    else -> Kind.VARIABLE
                }

                add(Token(start, i, kind))

                when {
                    word == "ile" -> {
                        expectCallTarget = true
                        afterLocative = false
                        prevWasFiil = false
                        prevWasOlustur = false
                    }
                    word == "fiil" || word == "Fiil" -> {
                        prevWasFiil = true
                        prevWasOlustur = false
                        expectCallTarget = false
                        afterLocative = false
                    }
                    word == "oluştur" -> {
                        prevWasOlustur = true
                        expectCallTarget = false
                        afterLocative = false
                    }
                    kind == Kind.KEYWORD -> {
                        expectCallTarget = false
                        afterLocative = false
                        prevWasFiil = false
                        prevWasOlustur = false
                    }
                    kind == Kind.NUMBER -> {
                        expectCallTarget = false
                        afterLocative = false
                        prevWasFiil = false
                        prevWasOlustur = false
                    }
                    else -> {
                        prevWasFiil = false
                        prevWasOlustur = false
                    }
                }

                // Emit attached apostrophe suffix as OPERATOR and arm afterLocative for 'daki/'deki/'taki/'teki
                if (hasSuffix) {
                    add(Token(i, suffixEnd, Kind.OPERATOR))
                    if (hasLocativeSuffix) {
                        afterLocative = true
                    } else {
                        afterLocative = false
                    }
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

    private fun matchFollowingAl(text: CharSequence, afterTemel: Int): Int {
        val len = text.length
        var j = afterTemel
        while (j < len && (text[j] == ' ' || text[j] == '\t')) j++
        if (j == afterTemel || j + 2 > len) return -1
        val c0 = text[j]
        val c1 = text[j + 1]
        if ((c0 == 'A' || c0 == 'a') && (c1 == 'L' || c1 == 'l')) {
            val end = j + 2
            if (end == len || (!isIdentPart(text[end]) && text[end] != '\'' && text[end] != '’')) {
                return end
            }
        }
        return -1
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
