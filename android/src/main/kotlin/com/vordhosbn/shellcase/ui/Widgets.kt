package com.vordhosbn.shellcase.ui

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.*
import com.vordhosbn.shellcase.R
import kotlin.math.roundToInt

/** Shared native controls. Color is always paired with a label or a distinct glyph. */
abstract class Widgets(protected val activity: Activity) {
    protected val resources get() = activity.resources
    protected val ink = 0xfff6f5f6.toInt()
    protected val muted = 0xffaaa9ae.toInt()
    protected val panel = 0xff0d0d0e.toInt()
    protected val stroke = 0xff303033.toInt()
    protected val accent = 0xffff4249.toInt()
    protected val red = 0xffda202e.toInt()

    protected fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()
    protected fun shape(color: Int, radius: Int, line: Int = 0) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
        if (line != 0) setStroke(dp(1), line)
    }

    protected fun column() = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    protected fun row() = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }

    protected fun <T : View> LinearLayout.add(
        view: T, top: Int = 0, weight: Float = 0f, start: Int = 0,
        width: Int = if (orientation == LinearLayout.VERTICAL) MATCH_PARENT else if (weight > 0) 0 else WRAP_CONTENT
    ): T {
        addView(view, LinearLayout.LayoutParams(width, WRAP_CONTENT, weight).apply {
            topMargin = dp(top)
            marginStart = dp(start)
        })
        return view
    }

    protected fun label(value: String, size: Int = 16, color: Int = ink, bold: Boolean = false) =
        TextView(activity).apply {
            text = value
            textSize = size.toFloat()
            setTextColor(color)
            includeFontPadding = false
            if (bold) {
                typeface = Typeface.DEFAULT_BOLD
                letterSpacing = -0.02f
            }
        }

    protected fun icon(id: Int, size: Int, tint: Int = ink) = ImageView(activity).apply {
        setImageResource(id)
        if (id != R.drawable.ic_claude && id != R.drawable.ic_antigravity) setColorFilter(tint)
        scaleType = ImageView.ScaleType.FIT_CENTER
        minimumWidth = dp(size)
        minimumHeight = dp(size)
        adjustViewBounds = true
        maxWidth = dp(size)
        maxHeight = dp(size)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    protected fun View.control(name: String, enabled: Boolean = true, radius: Int = 10, click: () -> Unit) {
        contentDescription = name
        isFocusable = true
        if (this is LinearLayout) {
            for (i in 0 until childCount) getChildAt(i).importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
        accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = Button::class.java.name
            }
        }
        foreground = RippleDrawable(ColorStateList.valueOf(0x36ffffff), null, shape(ink, radius))
        setOnClickListener { click() }
        isEnabled = enabled
        if (!enabled) alpha = 0.48f
    }

    protected fun iconButton(id: Int, name: String, primary: Boolean = false, enabled: Boolean = true, click: () -> Unit) =
        FrameLayout(activity).apply {
            minimumHeight = dp(48)
            minimumWidth = dp(48)
            if (primary) background = shape(red, 32)
            addView(icon(id, 24), FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER))
            control(name, enabled, 32, click)
            tooltipText = name
        }

    protected fun LinearLayout.button(
        title: String, glyph: Int = 0, enabled: Boolean = true, primary: Boolean = true,
        compact: Boolean = false, description: String = title, click: () -> Unit
    ) = add(row(), top = 18, width = if (compact) WRAP_CONTENT else MATCH_PARENT).apply {
        gravity = Gravity.CENTER
        minimumHeight = dp(48)
        setPadding(dp(16), dp(10), dp(16), dp(10))
        background = if (primary && enabled) shape(red, 11) else shape(0xff19191b.toInt(), 11, stroke)
        if (glyph != 0) add(icon(glyph, 19))
        add(label(title, 15).apply { typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL) },
            start = if (glyph != 0) 10 else 0)
        control(description, enabled, click = click)
    }

    protected fun LinearLayout.divider() {
        addView(View(activity).apply { setBackgroundColor(stroke) }, MATCH_PARENT, maxOf(1, dp(1) / 2))
    }

    protected fun LinearLayout.section(title: String) {
        add(label(title, 12, muted), 26).apply {
            letterSpacing = 0.16f
            setPadding(dp(5), 0, 0, dp(11))
        }
        divider()
    }

    protected fun LinearLayout.note(text: String, top: Int = 12) =
        add(label(text, 14, muted), top).apply { setLineSpacing(dp(3).toFloat(), 1f) }

    protected fun LinearLayout.item(
        glyph: Int, title: String, detail: String? = null, end: Int = 0, enabled: Boolean = true,
        description: String? = null, click: (() -> Unit)? = null
    ) {
        val line = add(row())
        line.apply {
            minimumHeight = dp(if (detail == null) 57 else 66)
            setPadding(dp(6), dp(10), dp(6), dp(10))
            add(icon(glyph, 24))
            val text = add(column(), weight = 1f, start = 16)
            text.add(label(title, 17))
            if (detail != null) text.add(label(detail, 13, muted), 4)
            if (end != 0) add(icon(end, if (end == R.drawable.ic_arrow) 18 else 21, ink), start = 12)
            val name = description ?: listOfNotNull(title, detail).joinToString(", ")
            if (click != null) control(name, enabled, click = click)
            else if (description != null) {
                contentDescription = description
                text.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            }
        }
        divider()
    }

    protected fun LinearLayout.value(glyph: Int, title: String, value: String) {
        add(row()).apply {
            minimumHeight = dp(55)
            setPadding(dp(6), dp(9), dp(6), dp(9))
            add(icon(glyph, 24))
            add(label(title, 16), start = 16)
            add(label(value, 13, muted), start = 10, weight = 1f).apply {
                typeface = Typeface.MONOSPACE
                gravity = Gravity.END
            }
        }
        divider()
    }

    protected fun copy(name: String, value: String) {
        activity.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(name, value))
        if (Build.VERSION.SDK_INT < 33) message("Copied $name")
    }

    protected fun message(text: String) = Toast.makeText(activity, text, Toast.LENGTH_SHORT).show()
}
