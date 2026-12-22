package studio.nopen.editor.editor

internal data class Selection(val start: Int = 0, val end: Int = start)
internal data class TextEdit(val start: Int, val removed: String, val inserted: String, val before: Selection, val after: Selection)

internal class EditHistory {
    private val undo = ArrayDeque<TextEdit>()
    private val redo = ArrayDeque<TextEdit>()
    private var size = 0
    val canUndo get() = undo.isNotEmpty()
    val canRedo get() = redo.isNotEmpty()

    fun add(edit: TextEdit) {
        if (edit.removed == edit.inserted) return
        redo.forEach { size -= weight(it) }
        redo.clear()
        undo.addLast(edit)
        size += weight(edit)
        while (undo.size > 200 || size > 1024 * 1024) size -= weight(undo.removeFirst())
    }

    fun takeUndo(): TextEdit? = undo.removeLastOrNull()?.also { redo.addLast(it) }
    fun takeRedo(): TextEdit? = redo.removeLastOrNull()?.also { undo.addLast(it) }

    private fun weight(edit: TextEdit) = edit.removed.length + edit.inserted.length
}
