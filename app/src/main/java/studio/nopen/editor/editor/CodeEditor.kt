package studio.nopen.editor.editor

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.text.Editable
import android.text.InputType
import android.text.Spanned
import android.text.TextWatcher
import android.text.method.ArrowKeyMovementMethod
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.text.style.UnderlineSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import androidx.core.graphics.withClip
import studio.nopen.editor.R
import studio.nopen.editor.ui.Palette
import studio.nopen.editor.ui.dp
import kotlin.math.min

@SuppressLint("ViewConstructor") // This view is constructed in code with event callbacks.
internal class CodeEditor(context: Context, private val onEdit: (String, TextEdit?) -> Unit) : LinearLayout(context) {
    private val textField = IndentedEditText(context)
    private val gutter = LineNumbers(context, textField)
    private val highlight = Runnable { highlightNow() }
    var onCursorChanged: (() -> Unit)? = null
    private var errorLine: Int? = null
    private var hasUnusedMarkers = false
    private var loading = false
    private var replaying = false
    private var removed = ""
    private var before = Selection()
    private var edit: TextEdit? = null
    var writable = true
        private set

    init {
        gravity = Gravity.TOP
        setBackgroundColor(NopenSyntax.backgroundColor)
        addView(gutter, LayoutParams(context.dp(44), LayoutParams.MATCH_PARENT))
        addView(textField, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        textField.onSelectionMoved = {
            gutter.invalidate()
            if (!loading && !replaying) {
                onCursorChanged?.invoke()
                if (hasUnusedMarkers) scheduleHighlight()
            }
        }
        textField.apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            typeface = Typeface.MONOSPACE
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(NopenSyntax.textColor)
            setHintTextColor(Palette.muted)
            setBackgroundColor(NopenSyntax.backgroundColor)
            setPadding(context.dp(8), context.dp(14), context.dp(16), context.dp(18))
            gravity = Gravity.TOP or Gravity.START
            setHorizontallyScrolling(false)
            setLineSpacing(context.dp(4).toFloat(), 1f)
            imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_ACTION_NONE
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            contentDescription = "NopenScript kodu"
            textDirection = View.TEXT_DIRECTION_LTR
            if (Build.VERSION.SDK_INT >= 29) setTextCursorDrawable(R.drawable.ic_editor_cursor)

            setOnScrollChangeListener { _, _, _, _, _ ->
                gutter.invalidate()
                scheduleHighlight()
            }
            addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                gutter.invalidate()
                scheduleHighlight()
            }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {
                    if (!loading && !replaying) {
                        removed = s?.subSequence(start, start + count)?.toString().orEmpty()
                        before = selection
                    }
                }

                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    if (!loading && !replaying && s != null) {
                        edit = TextEdit(start, removed, s.subSequence(start, start + count).toString(),
                            this@CodeEditor.before, Selection(start + count))
                    }
                }

                override fun afterTextChanged(s: Editable) {
                    gutter.invalidate()
                    if (!loading) {
                        val change = if (replaying) null else edit
                        edit = null
                        onEdit(s.toString(), change)
                        scheduleHighlight()
                    }
                }
            })
        }
    }

    private val configuredKeyListener = textField.keyListener

    val cursor: Int get() = textField.selectionStart.coerceAtLeast(0)

    val selection get() = Selection(cursor, textField.selectionEnd.coerceAtLeast(0))

    fun show(text: String, selection: Selection, writable: Boolean) {
        if (text == textField.text.toString() && selection == this.selection && writable == this.writable) return
        textField.removeCallbacks(highlight)
        this.writable = writable
        loading = true
        errorLine = null
        hasUnusedMarkers = false
        textField.keyListener = null
        textField.setTextIsSelectable(!writable)
        textField.keyListener = if (writable) configuredKeyListener else null
        textField.movementMethod = ArrowKeyMovementMethod.getInstance()
        textField.isFocusableInTouchMode = true
        textField.isClickable = true
        textField.isLongClickable = true
        textField.isCursorVisible = writable
        textField.setText(text)
        textField.setHorizontallyScrolling(false)
        applySelection(selection)
        loading = false
        gutter.invalidate()
        scheduleHighlight()
    }

    fun applyEdit(edit: TextEdit, undo: Boolean) {
        replaying = true
        try {
            val removed = if (undo) edit.inserted else edit.removed
            val inserted = if (undo) edit.removed else edit.inserted
            textField.text.replace(edit.start, edit.start + removed.length, inserted)
            applySelection(if (undo) edit.before else edit.after)
        } finally {
            replaying = false
        }
    }

    private fun applySelection(selection: Selection) {
        val length = textField.length()
        textField.setSelection(selection.start.coerceIn(0, length), selection.end.coerceIn(0, length))
    }

    private fun scheduleHighlight() {
        textField.removeCallbacks(highlight)
        textField.postDelayed(highlight, 75L)
    }

    private var aliases = emptySet<String>()
    private var extraSymbols = emptySet<String>()

    fun setAliases(aliases: Set<String>) {
        if (this.aliases != aliases) {
            this.aliases = aliases
            scheduleHighlight()
        }
    }

    private var localVerbs = emptySet<String>()

    fun setLocalVerbs(verbs: Set<String>) {
        if (localVerbs != verbs) {
            localVerbs = verbs
            scheduleHighlight()
        }
    }

    fun setExtraSymbols(symbols: Set<String>) {
        if (this.extraSymbols != symbols) {
            this.extraSymbols = symbols
            scheduleHighlight()
        }
    }

    fun showDiagnostic(line: Int?) {
        if (errorLine == line) return
        errorLine = line
        highlightNow()
    }

    fun showUnusedSymbols(ranges: List<IntRange>) {
        val text = textField.text
        text.getSpans(0, text.length, UnusedMarker::class.java).forEach(text::removeSpan)
        for (range in ranges) {
            text.setSpan(UnusedMarker(), range.first, range.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        hasUnusedMarkers = ranges.isNotEmpty()
        highlightNow()
    }

    private fun diagnosticRange(text: CharSequence): IntRange? {
        val line = errorLine ?: return null
        var start = 0
        repeat(line.coerceAtLeast(1) - 1) {
            val next = text.indexOf('\n', start)
            if (next == -1) return null
            start = next + 1
        }
        val end = text.indexOf('\n', start).let { if (it == -1) text.length else it }
        return start until end
    }

    fun currentPrefix(): CodeCompletion.PrefixMatch = CodeCompletion.extractPrefix(textField.text, cursor)

    fun applyCompletion(item: CompletionItem) {
        if (!writable) return
        val match = currentPrefix()
        val end = maxOf(cursor, textField.selectionEnd.coerceAtLeast(0))
        textField.requestFocus()
        textField.text.replace(match.start, end, item.insertText)
        textField.setSelection(match.start + item.insertText.length)
    }

    fun insertKeyword(word: String) {
        if (!writable) return
        val start = minOf(cursor, textField.selectionEnd.coerceAtLeast(0))
        val end = maxOf(cursor, textField.selectionEnd.coerceAtLeast(0))
        insert(keywordInsertion(textField.text, start, end, word))
    }

    fun insert(text: String, cursorOffset: Int = text.length) {
        if (!writable) return
        textField.requestFocus()
        val start = min(cursor, textField.selectionEnd.coerceAtLeast(0))
        val end = maxOf(cursor, textField.selectionEnd.coerceAtLeast(0))
        textField.text.replace(start, end, text)
        textField.setSelection(start + cursorOffset)
    }

    fun jumpToLine(number: Int) {
        val text = textField.text
        var offset = 0
        for (line in 1 until number) {
            val next = text.indexOf('\n', offset)
            if (next < 0) break
            offset = next + 1
        }
        textField.requestFocus()
        textField.setSelection(offset)
        textField.post { textField.bringPointIntoView(offset) }
    }

    override fun onDetachedFromWindow() {
        textField.removeCallbacks(highlight)
        super.onDetachedFromWindow()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        highlightNow()
    }

    private fun highlightNow() {
        val text = textField.text ?: return
        text.getSpans(0, text.length, SyntaxColor::class.java).forEach(text::removeSpan)
        text.getSpans(0, text.length, SyntaxItalic::class.java).forEach(text::removeSpan)
        text.getSpans(0, text.length, DiagnosticColor::class.java).forEach(text::removeSpan)
        text.getSpans(0, text.length, DiagnosticUnderline::class.java).forEach(text::removeSpan)
        val diagnostic = diagnosticRange(text)
        if (diagnostic != null && !diagnostic.isEmpty()) {
            text.setSpan(DiagnosticColor(), diagnostic.first, diagnostic.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            text.setSpan(DiagnosticUnderline(), diagnostic.first, diagnostic.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        val layout = textField.layout ?: return
        val top = textField.scrollY - textField.totalPaddingTop
        val first = (layout.getLineForVertical(top) - 3).coerceAtLeast(0)
        val last = (layout.getLineForVertical(top + textField.height) + 3).coerceAtMost(layout.lineCount - 1)
        var from = layout.getLineStart(first).coerceIn(0, text.length)
        // Align highlight slice start to a logical line boundary so wrapped lines tokenize deterministically.
        while (from > 0 && text[from - 1] != '\n') from--
        val until = minOf(layout.getLineEnd(last), text.length, from + 64 * 1024)
        if (until <= from) return
        val unfinished = if (hasUnusedMarkers) UnusedSymbols.unfinishedLine(text.toString(), cursor) else null
        val dimmed = if (hasUnusedMarkers) text.getSpans(from, until, UnusedMarker::class.java)
            .map { text.getSpanStart(it) until text.getSpanEnd(it) }
            .filter { UnusedSymbols.canDim(it, unfinished) } else emptyList()
        for (token in NopenSyntax.tokenize(text.subSequence(from, until), aliases, extraSymbols + localVerbs)) {
            val start = from + token.start
            val end = from + token.end
            if (diagnostic != null && start in diagnostic) continue
            val color = if (dimmed.any { start in it } && token.kind != NopenSyntax.Kind.DELIMITER) {
                NopenSyntax.unusedColor
            } else NopenSyntax.colorFor(token.kind) ?: continue
            text.setSpan(SyntaxColor(color), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (token.kind == NopenSyntax.Kind.COMMENT) {
                text.setSpan(SyntaxItalic(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
    }

    private class UnusedMarker
    private class DiagnosticColor : ForegroundColorSpan(NopenSyntax.errorColor)
    private class DiagnosticUnderline : UnderlineSpan()

    private class SyntaxColor(color: Int) : ForegroundColorSpan(color)
    private class SyntaxItalic : StyleSpan(Typeface.ITALIC)

    private class IndentedEditText(context: Context) : EditText(context) {
        var onSelectionMoved: (() -> Unit)? = null

        private val activeLinePaint = Paint().apply {
            color = Palette.editorActiveLine
            style = Paint.Style.FILL
        }
        private val braceFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Palette.editorBraceFill
            style = Paint.Style.FILL
        }
        private val braceBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Palette.editorBraceBorder
            style = Paint.Style.STROKE
            strokeWidth = context.dp(1).toFloat()
        }
        private val braceRect = RectF()
        private val braceRadius = context.dp(3).toFloat()
        private val guidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Palette.border
            strokeWidth = context.dp(1).toFloat()
        }

        override fun onSelectionChanged(selStart: Int, selEnd: Int) {
            super.onSelectionChanged(selStart, selEnd)
            invalidate()
            onSelectionMoved?.invoke()
        }

        override fun onDraw(canvas: Canvas) {
            val codeLayout = layout
            val source = text
            if (codeLayout != null && source != null) {
                val first = codeLayout.getLineForVertical(scrollY - totalPaddingTop)
                val last = codeLayout.getLineForVertical(scrollY + height - totalPaddingTop)
                val origin = compoundPaddingLeft.toFloat()

                // 1. Subtle active logical-line highlight behind cursor
                val cursorPos = selectionStart.coerceIn(0, source.length)
                if (selectionStart >= 0 && selectionStart == selectionEnd) {
                    val activeVisualLine = codeLayout.getLineForOffset(cursorPos)
                    var blockStartLine = activeVisualLine
                    while (blockStartLine > 0) {
                        val ls = codeLayout.getLineStart(blockStartLine)
                        if (ls > 0 && source[ls - 1] == '\n') break
                        blockStartLine--
                    }
                    var blockEndLine = activeVisualLine
                    while (blockEndLine + 1 < codeLayout.lineCount) {
                        val nextStart = codeLayout.getLineStart(blockEndLine + 1)
                        if (nextStart > 0 && source[nextStart - 1] == '\n') break
                        blockEndLine++
                    }
                    val activeTop = (totalPaddingTop + codeLayout.getLineTop(blockStartLine)).toFloat()
                    val activeBottom = (totalPaddingTop + codeLayout.getLineBottom(blockEndLine)).toFloat()
                    canvas.drawRect(
                        scrollX.toFloat(),
                        activeTop,
                        (scrollX + width).toFloat(),
                        activeBottom,
                        activeLinePaint,
                    )
                }

                canvas.withClip(
                    scrollX + compoundPaddingLeft,
                    scrollY + totalPaddingTop,
                    scrollX + width - compoundPaddingRight,
                    scrollY + height - totalPaddingBottom,
                ) {
                    // 2. Indentation guides on logical line starts
                    for (line in first..last) {
                        val start = codeLayout.getLineStart(line)
                        if (line > 0 && start > 0 && source[start - 1] != '\n') continue
                        val end = codeLayout.getLineEnd(line).coerceAtMost(source.length)
                        val top = (totalPaddingTop + codeLayout.getLineTop(line)).toFloat()
                        val bottom = (totalPaddingTop + codeLayout.getLineBottom(line)).toFloat()
                        var spaces = 0
                        for (index in start until end) {
                            when (source[index]) {
                                ' ' -> if (++spaces % 4 != 0) continue
                                '\t' -> spaces = 0
                                else -> break
                            }
                            val guideIndex = if (source[index] == '\t') index else index - 3
                            val x = origin + codeLayout.getPrimaryHorizontal(guideIndex)
                            canvas.drawLine(x, top, x, bottom, guidePaint)
                        }
                    }

                    // 3. Matching { } block brace highlight
                    if (selectionStart >= 0 && selectionStart == selectionEnd) {
                        val match = NopenSyntax.findMatchingBrace(source, cursorPos)
                        if (match != null) {
                            val glyphWidth = paint.measureText("{")
                            drawBraceBox(canvas, codeLayout, origin, glyphWidth, match.first)
                            drawBraceBox(canvas, codeLayout, origin, glyphWidth, match.second)
                        }
                    }
                }
            }
            super.onDraw(canvas)
        }

        private fun drawBraceBox(
            canvas: Canvas,
            codeLayout: android.text.Layout,
            origin: Float,
            glyphWidth: Float,
            offset: Int,
        ) {
            val line = codeLayout.getLineForOffset(offset)
            val x = origin + codeLayout.getPrimaryHorizontal(offset)
            val top = (totalPaddingTop + codeLayout.getLineTop(line)).toFloat()
            val bottom = (totalPaddingTop + codeLayout.getLineBottom(line)).toFloat()
            braceRect.set(x - 1f, top + 1f, x + glyphWidth + 1f, bottom - 1f)
            canvas.drawRoundRect(braceRect, braceRadius, braceRadius, braceFillPaint)
            canvas.drawRoundRect(braceRect, braceRadius, braceRadius, braceBorderPaint)
        }
    }

    private class LineNumbers(context: Context, private val textField: EditText) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = textField.textSize
            typeface = Typeface.MONOSPACE
            textAlign = Paint.Align.RIGHT
            color = Palette.muted
        }

        init {
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val layout = textField.layout ?: return
            val source = textField.text ?: return
            paint.textSize = textField.textSize
            val top = textField.totalPaddingTop - textField.scrollY
            val first = layout.getLineForVertical(-top).coerceIn(0, (layout.lineCount - 1).coerceAtLeast(0))
            val last = layout.getLineForVertical(height - top).coerceIn(0, (layout.lineCount - 1).coerceAtLeast(0))

            // Count logical lines preceding the first visible visual line so wrapped lines align 1:1 with logical numbers.
            val firstStart = layout.getLineStart(first).coerceIn(0, source.length)
            var logicalLine = 1
            for (k in 0 until firstStart) {
                if (source[k] == '\n') logicalLine++
            }
            val cursorPos = textField.selectionStart.coerceIn(0, source.length)
            var activeLogicalLine = 1
            for (k in 0 until cursorPos) {
                if (source[k] == '\n') activeLogicalLine++
            }

            val rightX = (width - context.dp(9)).toFloat()
            for (line in first..last) {
                val lineStart = layout.getLineStart(line).coerceIn(0, source.length)
                val isLogicalStart = line == 0 || (lineStart > 0 && source[lineStart - 1] == '\n')
                if (isLogicalStart) {
                    paint.color = if (logicalLine == activeLogicalLine) Palette.syntaxVariable else Palette.muted
                    canvas.drawText(
                        logicalLine.toString(),
                        rightX,
                        (top + layout.getLineBaseline(line)).toFloat(),
                        paint,
                    )
                    logicalLine++
                }
            }
            paint.color = Palette.border
            canvas.drawLine(width - 1f, 0f, width - 1f, height.toFloat(), paint)
            paint.color = Palette.muted
        }
    }
}
