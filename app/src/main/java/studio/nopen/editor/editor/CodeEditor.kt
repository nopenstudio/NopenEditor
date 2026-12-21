package studio.nopen.editor.editor

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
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
import studio.nopen.editor.ui.Palette
import studio.nopen.editor.ui.dp
import kotlin.math.min

@SuppressLint("ViewConstructor") // This view is constructed in code with event callbacks.
internal class CodeEditor(context: Context, private val onEdit: (String) -> Unit) : LinearLayout(context) {
    private val textField = EditText(context)
    private val gutter = LineNumbers(context, textField)
    private val highlight = Runnable { highlightNow() }
    private var loading = false
    var writable = true
        private set

    init {
        gravity = Gravity.TOP
        setBackgroundColor(Palette.editor)
        addView(gutter, LayoutParams(context.dp(44), LayoutParams.MATCH_PARENT))
        addView(textField, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        textField.apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            typeface = Typeface.MONOSPACE
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(Palette.text)
            setHintTextColor(Palette.muted)
            setBackgroundColor(Palette.editor)
            setPadding(context.dp(8), context.dp(14), context.dp(16), context.dp(18))
            gravity = Gravity.TOP or Gravity.START
            setHorizontallyScrolling(true)
            setLineSpacing(context.dp(4).toFloat(), 1f)
            imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_ACTION_NONE
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            contentDescription = "NopenScript kodu"
            textDirection = View.TEXT_DIRECTION_LTR

            setOnScrollChangeListener { _, _, _, _, _ -> gutter.invalidate() }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable) {
                    gutter.invalidate()
                    if (!loading) {
                        onEdit(s.toString())
                        removeCallbacks(highlight)
                        postDelayed(highlight, 100L)
                    }
                }
            })
        }
    }

    private val configuredKeyListener = textField.keyListener

    val cursor: Int get() = textField.selectionStart.coerceAtLeast(0)

    fun show(text: String, selection: Int, writable: Boolean) {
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
        textField.setSelection(selection.coerceIn(0, text.length))
        loading = false
        highlightNow()
    }

    fun insert(text: String) {
        if (!writable) return
        textField.requestFocus()
        val start = min(cursor, textField.selectionEnd.coerceAtLeast(0))
        val end = maxOf(cursor, textField.selectionEnd.coerceAtLeast(0))
        textField.text.replace(start, end, text)
        textField.setSelection(start + text.length)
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
        for (token in NopenSyntax.tokenize(text)) {
            val color = when (token.kind) {
                NopenSyntax.Kind.KEYWORD -> Palette.lilac
                NopenSyntax.Kind.BOOLEAN -> Palette.orange
                NopenSyntax.Kind.TYPE -> Palette.blue
                NopenSyntax.Kind.COMMENT -> Palette.number
                NopenSyntax.Kind.STRING -> Palette.mint
                NopenSyntax.Kind.SUFFIX -> Palette.pink
            }
            text.setSpan(SyntaxColor(color), token.start, token.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    private class SyntaxColor(color: Int) : ForegroundColorSpan(color)

    private class LineNumbers(context: Context, private val textField: EditText) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = textField.textSize
            typeface = Typeface.MONOSPACE
            textAlign = Paint.Align.RIGHT
            color = Palette.number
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
            paint.color = Palette.number
        }
    }
}
