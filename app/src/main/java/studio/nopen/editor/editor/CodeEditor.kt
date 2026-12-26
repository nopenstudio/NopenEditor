package studio.nopen.editor.editor

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Build
import android.text.Editable
import android.text.InputType
import android.text.Spanned
import android.text.TextWatcher
import android.text.method.ArrowKeyMovementMethod
import android.text.style.ForegroundColorSpan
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
    private var loading = false
    private var replaying = false
    private var removed = ""
    private var before = Selection()
    private var edit: TextEdit? = null
    var writable = true
        private set

    init {
        gravity = Gravity.TOP
        setBackgroundColor(Palette.background)
        addView(gutter, LayoutParams(context.dp(44), LayoutParams.MATCH_PARENT))
        addView(textField, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        textField.apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            typeface = Typeface.MONOSPACE
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(Palette.text)
            setHintTextColor(Palette.muted)
            setBackgroundColor(Palette.background)
            setPadding(context.dp(8), context.dp(14), context.dp(16), context.dp(18))
            gravity = Gravity.TOP or Gravity.START
            setHorizontallyScrolling(true)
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
            addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> scheduleHighlight() }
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
        textField.removeCallbacks(highlight)
        this.writable = writable
        loading = true
        textField.keyListener = null
        textField.setTextIsSelectable(!writable)
        textField.keyListener = if (writable) configuredKeyListener else null
        textField.movementMethod = ArrowKeyMovementMethod.getInstance()
        textField.isFocusableInTouchMode = true
        textField.isClickable = true
        textField.isLongClickable = true
        textField.isCursorVisible = writable
        textField.setText(text)
        textField.setHorizontallyScrolling(true)
        applySelection(selection)
        loading = false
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

    fun setExtraSymbols(symbols: Set<String>) {
        if (this.extraSymbols != symbols) {
            this.extraSymbols = symbols
            scheduleHighlight()
        }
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
        val layout = textField.layout ?: return
        val top = textField.scrollY - textField.totalPaddingTop
        val first = (layout.getLineForVertical(top) - 3).coerceAtLeast(0)
        val last = (layout.getLineForVertical(top + textField.height) + 3).coerceAtMost(layout.lineCount - 1)
        val from = layout.getLineStart(first).coerceIn(0, text.length)
        val until = minOf(layout.getLineEnd(last), text.length, from + 64 * 1024)
        if (until <= from) return
        for (token in NopenSyntax.tokenize(text.subSequence(from, until), aliases, extraSymbols)) {
            val color = when (token.kind) {
                NopenSyntax.Kind.KEYWORD -> Palette.errorText
                NopenSyntax.Kind.BOOLEAN -> Palette.syntaxBoolean
                NopenSyntax.Kind.TYPE -> Palette.syntaxType
                NopenSyntax.Kind.COMMENT -> Palette.muted
                NopenSyntax.Kind.STRING -> Palette.syntaxString
                NopenSyntax.Kind.SUFFIX -> Palette.syntaxSuffix
                NopenSyntax.Kind.SDK -> Palette.syntaxType
            }
            text.setSpan(SyntaxColor(color), from + token.start, from + token.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    private class SyntaxColor(color: Int) : ForegroundColorSpan(color)

    private class IndentedEditText(context: Context) : EditText(context) {
        private val guidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Palette.border
            strokeWidth = context.dp(1).toFloat()
        }

        override fun onDraw(canvas: Canvas) {
            val codeLayout = layout
            val source = text
            if (codeLayout != null && source != null) {
                val first = codeLayout.getLineForVertical(scrollY - totalPaddingTop)
                val last = codeLayout.getLineForVertical(scrollY + height - totalPaddingTop)
                val origin = compoundPaddingLeft.toFloat()
                canvas.withClip(scrollX + compoundPaddingLeft, scrollY + totalPaddingTop,
                    scrollX + width - compoundPaddingRight, scrollY + height - totalPaddingBottom) {
                    for (line in first..last) {
                        val start = codeLayout.getLineStart(line)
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
                            // Draw at the start of the indentation step, including tabs of platform width.
                            val guideIndex = if (source[index] == '\t') index else index - 3
                            val x = origin + codeLayout.getPrimaryHorizontal(guideIndex)
                            canvas.drawLine(x, top, x, bottom, guidePaint)
                        }
                    }
                }
            }
            super.onDraw(canvas)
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
            paint.textSize = textField.textSize
            val top = textField.totalPaddingTop - textField.scrollY
            val first = layout.getLineForVertical(-top)
            val last = layout.getLineForVertical(height - top)
            for (line in first..last) {
                canvas.drawText((line + 1).toString(), (width - context.dp(9)).toFloat(),
                    (top + layout.getLineBaseline(line)).toFloat(), paint)
            }
            paint.color = Palette.border
            canvas.drawLine(width - 1f, 0f, width - 1f, height.toFloat(), paint)
            paint.color = Palette.muted
        }
    }
}
