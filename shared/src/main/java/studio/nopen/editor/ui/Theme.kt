package studio.nopen.editor.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.roundToInt

object Palette {
    val background = 0xFF0B0B0D.toInt()
    val panel = 0xFF15151A.toInt()
    val raised = 0xFF1C1C23.toInt()
    val border = 0xFF26262E.toInt()
    val text = 0xFFF2F2F5.toInt()
    val muted = 0xFF8E8E98.toInt()
    val accent = 0xFFE51926.toInt()
    val success = 0xFF2FD17A.toInt()
    val errorSurface = 0xFF2A0E12.toInt()
    val errorBorder = 0xFFA61B26.toInt()
    val errorText = 0xFFFF858C.toInt()
    val syntaxKeyword = 0xFFF87171.toInt()
    val syntaxString = 0xFF86EFAC.toInt()
    val syntaxCallTarget = 0xFF7DD3FC.toInt()
    val syntaxNumber = 0xFFC4B5FD.toInt()
    val syntaxOperator = 0xFFCBD5E1.toInt()
    val syntaxVariable = 0xFFE6E8EC.toInt()
    val syntaxComment = 0xFF71717A.toInt()
    val editorActiveLine = 0xFF14141A.toInt()
    val editorBraceFill = 0x337DD3FC.toInt()
    val editorBraceBorder = 0x997DD3FC.toInt()
}

fun Context.indicator(selected: Boolean) = View(this).apply {
    setBackgroundColor(if (selected) Palette.accent else Color.TRANSPARENT)
}

fun Context.dp(value: Float) = (value * resources.displayMetrics.density).roundToInt()
fun Context.dp(value: Int) = dp(value.toFloat())

fun Context.column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
fun Context.row() = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
fun Context.rule() = View(this).apply { setBackgroundColor(Palette.border) }

fun Context.label(text: CharSequence = "", size: Float = 14f, color: Int = Palette.text) =
    TextView(this).apply {
        this.text = text
        textSize = size
        setTextColor(color)
        gravity = Gravity.CENTER_VERTICAL
    }

fun Context.action(
    label: CharSequence,
    color: Int = Palette.text,
    background: Int = Color.TRANSPARENT,
    size: Float = 13f,
    horizontalPadding: Int = 12,
    radius: Int = 8,
    outline: Int? = null,
    onClick: () -> Unit,
) = ActionTextView(this).apply {
    text = label
    textSize = size
    setTextColor(color)
    gravity = Gravity.CENTER
    minimumHeight = dp(48)
    setPadding(dp(horizontalPadding), 0, dp(horizontalPadding), 0)
    setSingleLine()
    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    this.background = ripple(background, radius, outline)
    isFocusable = true
    setOnClickListener { onClick() }
}

fun Context.ripple(color: Int, radius: Int, outline: Int? = null) = RippleDrawable(
    ColorStateList.valueOf(0x29F2F2F5),
    rounded(color, radius, outline),
    rounded(Color.WHITE, radius),
)

fun Context.rounded(color: Int, radius: Int, outline: Int? = null) = GradientDrawable().apply {
    setColor(color)
    cornerRadius = dp(radius).toFloat()
    if (outline != null) setStroke(dp(1), outline)
}

fun Context.horizontal(child: View) = HorizontalScrollView(this).apply {
    isHorizontalScrollBarEnabled = false
    addView(child)
}

class ActionTextView(context: Context) : TextView(context) {
    override fun getAccessibilityClassName(): CharSequence = android.widget.Button::class.java.name

    override fun performClick() = super.performClick()
}
