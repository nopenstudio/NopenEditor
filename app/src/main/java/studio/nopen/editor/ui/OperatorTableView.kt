package studio.nopen.editor.ui

import android.annotation.SuppressLint
import android.content.Context
import android.text.InputType
import android.text.InputFilter
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.widget.doAfterTextChanged
import studio.nopen.editor.compiler.OperatorTable

@SuppressLint("ViewConstructor") // Constructed with editor callbacks.
internal class OperatorTableView(context: Context, onRaw: () -> Unit, private val onEdit: (String) -> Unit) : LinearLayout(context) {
    private val rows = context.column()
    private val errors = mutableMapOf<Int, TextView>()
    private var document = OperatorTable.parse("")
    private var writable = false
    private val add = context.action("+ Satır Ekle", outline = Palette.border) {
        val lines = document.lines.toMutableList()
        if (lines.lastOrNull().isNullOrEmpty()) lines.add(lines.lastIndex.coerceAtLeast(0), "oluştur ")
        else lines.add("oluştur ")
        update(lines, rebuild = true)
    }

    init {
        orientation = VERTICAL
        addView(context.row().apply {
            addView(add, LayoutParams(0, context.dp(48), 1f))
            addView(context.action("Ham Metin", outline = Palette.border, onClick = onRaw),
                LayoutParams(0, context.dp(48), 1f))
        })
        addView(context.row().apply {
            setPadding(context.dp(10), 0, context.dp(52), 0)
            addView(context.label("Operatör"), LayoutParams(0, context.dp(32), 1f))
            addView(context.label("Bağlayıcı"), LayoutParams(0, context.dp(32), 1f))
        })
        addView(context.rule(), LayoutParams(-1, context.dp(1)))
        addView(ScrollView(context).apply { addView(rows) }, LayoutParams(-1, 0, 1f))
    }

    fun show(text: String, writable: Boolean) {
        this.writable = writable
        document = OperatorTable.parse(text)
        rebuild()
    }


    private fun rebuild() {
        rows.removeAllViews()
        errors.clear()
        add.isEnabled = writable && document.rows.size < 500
        if (document.rows.size > 500) {
            rows.addView(context.label("Büyük tabloyu Ham Metin görünümünde düzenleyin.", color = Palette.muted))
            return
        }
        for (row in document.rows) {
            val error = context.label(size = 12f, color = Palette.errorText)
            errors[row.line] = error
            rows.addView(context.row().apply {
                val operator = cell(row.operator, "Operatör")
                val binding = cell(row.binding, "Bağlayıcı")
                addView(operator, LayoutParams(0, context.dp(48), 1f))
                addView(binding, LayoutParams(0, context.dp(48), 1f))
                addView(context.action("×", size = 18f) {
                    update(document.lines.toMutableList().apply { removeAt(row.line - 1) }, rebuild = true)
                }.apply {
                    isEnabled = writable
                    contentDescription = "Satır ${row.line} sil"
                }, LayoutParams(context.dp(48), context.dp(48)))
                fun changed() {
                    val lines = document.lines.toMutableList()
                    lines[row.line - 1] = "${operator.text} ${binding.text}"
                    update(lines, rebuild = false)
                }
                operator.doAfterTextChanged { changed() }
                binding.doAfterTextChanged { changed() }
            })
            rows.addView(error)
        }
        showErrors()
    }

    private fun cell(value: String, description: String) = EditText(context).apply {
        setSingleLine()
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        setTextColor(Palette.text)
        setText(value)
        filters = arrayOf(InputFilter { source, start, end, dest, dstart, dend ->
            if ((start until end).any { index ->
                    source[index].isWhitespace() || source[index].isISOControl() || source[index] == '\'' || source[index] == '’' || source[index] == '#'
                }) {
                error = "Boşluk, kesme işareti veya # kullanılamaz."
                dest.subSequence(dstart, dend)
            } else null
        })
        contentDescription = description
        isEnabled = writable
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
    }

    private fun update(lines: List<String>, rebuild: Boolean) {
        val text = lines.joinToString("\n")
        document = OperatorTable.parse(text)
        onEdit(text)
        if (rebuild) rebuild() else showErrors()
    }

    private fun showErrors() {
        val validation = document.rows.associateBy { it.line }
        for ((line, view) in errors) {
            val row = validation[line]
            view.text = row?.error ?: if (row == null) "Operatör ve bağlayıcı boş bırakılamaz." else ""
            view.visibility = if (view.text.isEmpty()) GONE else VISIBLE
        }
    }
}
