package app.quickanswer

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Small helpers to build screens in code. */
class Ui(val c: Context) {
    fun dp(v: Int) = (v * c.resources.displayMetrics.density + 0.5f).toInt()
    fun color(id: Int) = c.getColor(id)

    fun box(fill: Int, radius: Int = 16, line: Int? = null) = GradientDrawable().apply { setColor(color(fill)); cornerRadius = dp(radius).toFloat(); line?.let { setStroke(dp(1), color(it)) } }
    private fun touch(fill: Int, radius: Int, line: Int? = null) = RippleDrawable(ColorStateList.valueOf(color(R.color.brand) and 0x33FFFFFF), box(fill, radius, line), box(R.color.card, radius))

    fun column(pad: Int = 0) = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(pad), dp(pad), dp(pad), dp(pad)) }
    fun row() = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    fun scroll(child: View) = ScrollView(c).apply { isFillViewport = true; clipToPadding = false; addView(child) }

    fun text(s: CharSequence, size: Float = 16f, tone: Int = R.color.ink, bold: Boolean = false) = TextView(c).apply {
        text = s; textSize = size; setTextColor(color(tone)); setLineSpacing(0f, 1.2f); if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    fun button(s: String, main: Boolean = false, click: () -> Unit) = text(s, 16f, if (main) R.color.on_brand else R.color.brand, true).apply {
        gravity = Gravity.CENTER; minHeight = dp(52); setPadding(dp(18), dp(10), dp(18), dp(10)); isClickable = true; isFocusable = true
        background = if (main) touch(R.color.brand, 14) else touch(R.color.card, 14, R.color.line); setOnClickListener { click() }
        accessibilityDelegate = object : View.AccessibilityDelegate() { override fun onInitializeAccessibilityNodeInfo(v: View, i: android.view.accessibility.AccessibilityNodeInfo) { super.onInitializeAccessibilityNodeInfo(v, i); i.className = "android.widget.Button" } }
    }

    fun link(s: String, click: () -> Unit) = text(s, 16f, R.color.brand, true).apply { minHeight = dp(48); gravity = Gravity.CENTER_VERTICAL; setPadding(dp(4), 0, dp(12), 0); setOnClickListener { click() } }

    fun card(click: (() -> Unit)? = null) = column(16).apply { background = if (click != null) touch(R.color.card, 16, R.color.line) else box(R.color.card, 16, R.color.line); click?.let { f -> setOnClickListener { f() } } }

    fun field(hint: String, value: String = "", lines: Int = 1, type: Int = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES) = EditText(c).apply {
        this.hint = hint; textSize = 16f; setTextColor(color(R.color.ink)); setHintTextColor(color(R.color.soft)); background = box(R.color.card, 12, R.color.line); setPadding(dp(14), dp(12), dp(14), dp(12)); minHeight = dp(52)
        inputType = if (lines > 1) type or InputType.TYPE_TEXT_FLAG_MULTI_LINE else type
        if (lines > 1) { minLines = lines; maxLines = lines + 6; gravity = Gravity.TOP; setOnTouchListener { v, e -> v.parent.requestDisallowInterceptTouchEvent(v.hasFocus()); if (e.actionMasked == android.view.MotionEvent.ACTION_UP) { v.parent.requestDisallowInterceptTouchEvent(false) }; false } }
        setText(value)
    }
}

/** Adds a child with a gap above it. */
fun LinearLayout.put(v: View, top: Int = 0, width: Int = ViewGroup.LayoutParams.MATCH_PARENT, height: Int = ViewGroup.LayoutParams.WRAP_CONTENT, weight: Float = 0f): View {
    val d = resources.displayMetrics.density
    addView(v, LinearLayout.LayoutParams(width, height, weight).apply { if (orientation == LinearLayout.VERTICAL) topMargin = (top * d).toInt() else marginStart = (top * d).toInt() })
    return v
}
