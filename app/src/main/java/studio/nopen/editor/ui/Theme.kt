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

internal object Palette {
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
    val syntaxString = 0xFF8CCED4.toInt()
    val syntaxType = 0xFF90B7E0.toInt()
    val syntaxBoolean = 0xFFEAC38A.toInt()
    val syntaxSuffix = 0xFFC6A4E0.toInt()
}

internal fun Context.indicator(selected: Boolean) = View(this).apply {
    setBackgroundColor(if (selected) Palette.accent else Color.TRANSPARENT)
}

internal fun Context.dp(value: Float) = (value * resources.displayMetrics.density).roundToInt()
internal fun Context.dp(value: Int) = dp(value.toFloat())

internal fun Context.column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
internal fun Context.row() = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
internal fun Context.rule() = View(this).apply { setBackgroundColor(Palette.border) }

internal fun Context.label(text: CharSequence = "", size: Float = 14f, color: Int = Palette.text) =
    TextView(this).apply {
        this.text = text
        textSize = size
        setTextColor(color)
        gravity = Gravity.CENTER_VERTICAL
    }

internal fun Context.action(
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

internal fun Context.ripple(color: Int, radius: Int, outline: Int? = null) = RippleDrawable(
    ColorStateList.valueOf(0x29F2F2F5),
    rounded(color, radius, outline),
    rounded(Color.WHITE, radius),
)

internal fun Context.rounded(color: Int, radius: Int, outline: Int? = null) = GradientDrawable().apply {
    setColor(color)
    cornerRadius = dp(radius).toFloat()
    if (outline != null) setStroke(dp(1), outline)
}

internal fun Context.horizontal(child: View) = HorizontalScrollView(this).apply {
    isHorizontalScrollBarEnabled = false
    addView(child)
}

internal class ActionTextView(context: Context) : TextView(context) {
    override fun getAccessibilityClassName(): CharSequence = android.widget.Button::class.java.name

    override fun performClick() = super.performClick()
}
