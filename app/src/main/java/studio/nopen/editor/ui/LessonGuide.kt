package studio.nopen.editor.ui

import android.app.AlertDialog
import android.content.Context
import android.graphics.Typeface
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.core.content.edit
import studio.nopen.editor.compiler.Lesson
import studio.nopen.editor.compiler.lessons

internal class LessonGuide(private val context: Context, private val openPractice: (Int, Lesson) -> Unit) {
    private val progress = context.getSharedPreferences("lessons", Context.MODE_PRIVATE)

    fun show() {
        val titles = lessons.mapIndexed { index, lesson ->
            val prefix = if (progress.getBoolean("done-$index", false)) "✓ " else ""
            "$prefix${index + 1}. ${lesson.title}"
        }.toTypedArray()
        AlertDialog.Builder(context).setTitle("NopenScript Eğitimi").setItems(titles) { _, index -> showLesson(index) }
            .setNegativeButton("Kapat", null).show()
    }

    private fun showLesson(index: Int): Unit = with(context) {
        val lesson = lessons[index]
        val content = column().apply {
            setPadding(dp(20), dp(8), dp(20), dp(14))
            addView(label(lesson.objective, 15f))
            if (lesson.table.isNotEmpty()) addView(code("nopen.nst\n" + lesson.table.trimEnd()))
            addView(code(lesson.source))
            val input = lesson.input?.let { "Girdi: $it\n" }.orEmpty()
            addView(label(input + "Beklenen çıktı:\n${lesson.expected}", 14f, Palette.success))
            addView(label("Alıştırma: ${lesson.exercise}", 14f).apply { setPadding(0, dp(12), 0, 0) })
        }
        val scroller = ScrollView(this).apply { addView(content) }
        AlertDialog.Builder(this).setTitle("${index + 1}/${lessons.size} · ${lesson.title}").setView(scroller)
            .setNegativeButton("Dersler") { _, _ -> show() }
            .setNeutralButton("Tamamladım") { _, _ ->
                progress.edit { putBoolean("done-$index", true) }
                if (index + 1 < lessons.size) showLesson(index + 1) else show()
            }.setPositiveButton("Projeyi aç") { _, _ -> openPractice(index, lesson) }.show()
        Unit
    }

    private fun code(text: String) = context.label(text, 13f).apply {
        typeface = Typeface.MONOSPACE
        setTextIsSelectable(true)
        setPadding(context.dp(10), context.dp(8), context.dp(10), context.dp(8))
        background = context.rounded(Palette.panel, 8, Palette.border)
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = context.dp(10)
            bottomMargin = context.dp(10)
        }
    }
}
