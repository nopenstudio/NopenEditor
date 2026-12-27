package studio.nopen.editor.runtime

import java.util.ArrayDeque

data class ConsoleLine(
    val text: String,
    val kind: Kind = Kind.OUTPUT,
    val sourceLine: Int? = null,
    val sourcePath: String? = null,
    val inline: Boolean = false,
) {
    enum class Kind { OUTPUT, INPUT, STATUS, ERROR }
}

class ConsoleBuffer(private val capacity: Int = 1_000) {
    init {
        require(capacity > 0)
    }

    private val lines = ArrayDeque<ConsoleLine>()
    private var openInlineLine = false

    fun append(line: ConsoleLine) {
        if (line.kind != ConsoleLine.Kind.OUTPUT) {
            openInlineLine = false
            for (text in line.text.lineSequence()) {
                push(line.copy(text = text, inline = false))
            }
            return
        }

        val parts = line.text.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        for ((idx, part) in parts.withIndex()) {
            val isFirst = idx == 0
            val isLast = idx == parts.lastIndex
            if (isFirst && openInlineLine && lines.isNotEmpty() && lines.peekLast()?.kind == ConsoleLine.Kind.OUTPUT) {
                val prev = lines.removeLast()
                lines.addLast(prev.copy(text = prev.text + part, inline = isLast && line.inline))
            } else if (!isLast || part.isNotEmpty() || !line.inline || !openInlineLine) {
                if (isLast && part.isEmpty() && parts.size > 1 && line.inline) {
                    // Explicit trailing `\n` inside `bas`: close the line cleanly without adding a blank placeholder.
                    openInlineLine = false
                    return
                }
                push(line.copy(text = part, inline = isLast && line.inline))
            }
        }
        openInlineLine = line.inline
    }

    private fun push(line: ConsoleLine) {
        if (lines.size == capacity) lines.removeFirst()
        lines.addLast(line)
    }

    fun clear() {
        lines.clear()
        openInlineLine = false
    }

    fun snapshot(): List<ConsoleLine> = lines.toList()
}
