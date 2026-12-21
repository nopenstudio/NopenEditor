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
    val background = 0xFF10171C.toInt()
    val editor = 0xFF0C1318.toInt()
    val panel = 0xFF141D23.toInt()
    val raised = 0xFF202D35.toInt()
    val border = 0xFF293842.toInt()
    val text = 0xFFE0EBEF.toInt()
    val muted = 0xFFA3B4BE.toInt()
    val number = 0xFF718590.toInt()
    val mint = 0xFF96F2CE.toInt()
    val darkMint = 0xFF133A33.toInt()
    val coral = 0xFFFFA39E.toInt()
    val blue = 0xFF9BC6FF.toInt()
    val orange = 0xFFFFCA91.toInt()
    val pink = 0xFFF5AFE3.toInt()
    val lilac = 0xFFCDC0FF.toInt()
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
    this.background = RippleDrawable(
        ColorStateList.valueOf(0x2996F2CE),
        rounded(background, 7),
        rounded(Color.WHITE, 7),
    )
    isFocusable = true
    setOnClickListener { onClick() }
}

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
