package dev.shellcase.host.ui

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/** Shared view builders for the tab content and the task console. */
abstract class Widgets(protected val activity: Activity) {
    protected val resources get() = activity.resources
    protected val ink = Color.rgb(236, 243, 244)
    protected val muted = Color.rgb(172, 188, 193)
    protected val mint = Color.rgb(113, 230, 192)
    protected val night = Color.rgb(12, 18, 22)
    protected val panel = Color.rgb(25, 34, 40)
    protected val accent = Color.rgb(27, 55, 51)
    protected val stroke = Color.rgb(47, 62, 70)

    protected fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    protected fun shape(color: Int, radius: Int, line: Int = 0) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
        if (line != 0) setStroke(dp(1), line)
    }
    protected fun column() = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    protected fun row() = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }

    protected fun <T : View> LinearLayout.add(view: T, top: Int = 0, weight: Float = 0f): T {
        val width = if (orientation == LinearLayout.VERTICAL) -1 else if (weight > 0) 0 else -2
        addView(view, LinearLayout.LayoutParams(width, -2, weight).apply { topMargin = dp(top) })
        return view
    }

    protected fun label(value: String, size: Int = 15, color: Int = ink, bold: Boolean = false) =
        TextView(activity).apply {
            text = value
            textSize = size.toFloat()
            setTextColor(color)
            if (bold) typeface = Typeface.DEFAULT_BOLD
            setLineSpacing(dp(2).toFloat(), 1f)
        }

    protected fun LinearLayout.note(value: String) = add(label(value, 14, muted), 7)
    protected fun LinearLayout.action(title: String, enabled: Boolean = true, primary: Boolean = false,
                                    onClick: () -> Unit): Button =
        add(Button(activity).apply {
            isAllCaps = false
            text = title
            textSize = 15f
            minHeight = dp(48)
            setPadding(dp(12), dp(9), dp(12), dp(9))
            setTextColor(if (primary) night else mint)
            background = shape(if (primary) mint else accent, 12)
            isEnabled = enabled
            alpha = if (enabled) 1f else 0.48f
            setOnClickListener { onClick() }
        }, 12)

    protected fun LinearLayout.card(title: String, tag: String = "", content: LinearLayout.() -> Unit) {
        val box = add(column(), 14)
        box.setPadding(dp(18), dp(17), dp(18), dp(18))
        box.background = shape(panel, 19, stroke)
        val heading = box.add(row())
        heading.add(label(title, 19, ink, true), weight = 1f)
        if (tag.isNotEmpty()) heading.add(label(tag, 13, mint, true))
        box.content()
    }
}
