package studio.nopen.editor.editor

internal fun keywordInsertion(text: CharSequence, start: Int, end: Int, word: String): String {
    val before = if (start > 0) Character.codePointBefore(text, start) else -1
    val prefix = if (before == '.'.code || before == '_'.code || Character.isLetterOrDigit(before)) " " else ""
    val after = text.getOrNull(end)
    val suffix = if (after == null || (!after.isWhitespace() && after !in ".,:;)}]")) " " else ""
    return prefix + word + suffix
}
