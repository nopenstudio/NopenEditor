package studio.nopen.editor.runtime

import java.util.ArrayDeque

data class ConsoleLine(val text: String, val kind: Kind = Kind.OUTPUT, val sourceLine: Int? = null, val sourcePath: String? = null) {
    enum class Kind { OUTPUT, INPUT, STATUS, ERROR }
}

internal class ConsoleBuffer(private val capacity: Int = 1_000) {
    init {
        require(capacity > 0)
    }

    private val lines = ArrayDeque<ConsoleLine>()

    fun append(line: ConsoleLine) {
        for (text in line.text.lineSequence()) {
            if (lines.size == capacity) lines.removeFirst()
            lines.addLast(line.copy(text = text))
        }
    }

    fun clear() = lines.clear()
    fun snapshot(): List<ConsoleLine> = lines.toList()
}
