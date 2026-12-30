package studio.nopen.editor.editor

internal class QuietDiagnostics {
    sealed interface State {
        data object Idle : State
        data class Waiting(val line: Int) : State
        data class Scheduled(val line: Int, val dueAt: Long, val full: Boolean = false) : State
    }

    var state: State = State.Idle
        private set
    var delaySeconds = DEFAULT_DELAY_SECONDS
        set(value) { field = value.coerceIn(0, MAX_DELAY_SECONDS) }
    private var awaitingIndex = false
    val pending get() = state is State.Scheduled

    fun awaitIndex() {
        awaitingIndex = true
    }

    fun indexed(text: String, caret: Int, now: Long) {
        if (!awaitingIndex) return
        awaitingIndex = false
        state = State.Scheduled(lineAt(text, caret).number, now, full = true)
    }

    fun edited(text: String, start: Int, end: Int, now: Long) {
        awaitingIndex = false
        val line = lineAt(text, if (end > start) end - 1 else start)
        state = when {
            line.incomplete -> State.Waiting(line.number)
            line.period != null && line.period in start until end -> State.Scheduled(line.number, now)
            line.hasCode -> State.Scheduled(line.number, now + delaySeconds * 1_000L)
            else -> State.Idle
        }
    }

    fun takeDue(now: Long): Boolean {
        val scheduled = state as? State.Scheduled ?: return false
        if (now < scheduled.dueAt) return false
        clear()
        return true
    }

    fun clear() {
        awaitingIndex = false
        state = State.Idle
    }

    data class Line(val number: Int, val hasCode: Boolean, val incomplete: Boolean, val period: Int?)

    companion object {
        const val DEFAULT_DELAY_SECONDS = 5
        const val MAX_DELAY_SECONDS = 10

        fun lineAt(text: String, offset: Int): Line {
            val cursor = offset.coerceIn(0, text.length)
            val start = text.lastIndexOf('\n', cursor - 1) + 1
            val end = text.indexOf('\n', cursor).let { if (it == -1) text.length else it }
            val content = text.substring(start, end)
            val tokens = NopenSyntax.tokenize(content)
            val comment = tokens.firstOrNull { it.kind == NopenSyntax.Kind.COMMENT }
            val code = tokens.takeWhile { it.kind != NopenSyntax.Kind.COMMENT }
            val hasCode = content.take(comment?.start ?: content.length).isNotBlank()
            val line = text.take(start).count { it == '\n' } + 1
            fun isDelimiter(token: NopenSyntax.Token, char: Char) =
                token.kind == NopenSyntax.Kind.DELIMITER && content[token.start] == char
            val last = code.lastOrNull { !isDelimiter(it, '}') }
            val period = last?.takeIf { isDelimiter(it, '.') }?.let { start + it.start }
            val incomplete = if (last == null) hasCode && code.isEmpty() else period == null && !isDelimiter(last, '{')
            return Line(line, hasCode, incomplete, period)
        }
    }
}
