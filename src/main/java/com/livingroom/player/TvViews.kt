package com.livingroom.player

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import kotlin.math.roundToInt

internal const val MINT = 0xffa0f3d1.toInt()
internal const val MUTED = 0xffaaaaaa.toInt()
internal const val PANEL = 0xff151515.toInt()

internal fun Context.dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

internal fun Activity.immersive() {
    val decor = window.decorView
    decor.post {
        decor.windowInsetsController?.apply {
            systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsets.Type.systemBars())
        }
    }
}

internal fun Context.column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
internal fun Context.row() = LinearLayout(this).apply {
    orientation = LinearLayout.HORIZONTAL
    gravity = Gravity.CENTER_VERTICAL
}

internal fun Context.label(value: String, size: Int, color: Int = Color.WHITE, bold: Boolean = false) =
    TextView(this).apply {
        text = value
        textSize = size.toFloat()
        setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

internal fun Context.border(fill: Int, edge: Int, radius: Int = 10) = GradientDrawable().apply {
    setColor(fill)
    setStroke(dp(1), edge)
    cornerRadius = dp(radius).toFloat()
}

internal fun Context.focusBackground(active: Boolean = false, fill: Int = PANEL) = StateListDrawable().apply {
    addState(intArrayOf(android.R.attr.state_focused), border(0xff1e2522.toInt(), MINT))
    addState(intArrayOf(android.R.attr.state_pressed), border(0xff1e2522.toInt(), MINT))
    addState(intArrayOf(), border(fill, if (active) MINT else 0xff363636.toInt()))
}

internal fun Context.action(value: String, active: Boolean = false, click: () -> Unit): TextView =
    label(value, 16, if (active) MINT else Color.WHITE, active).apply {
        gravity = Gravity.CENTER
        minHeight = dp(46)
        setPadding(dp(13), dp(5), dp(13), dp(5))
        background = focusBackground(active)
        isFocusable = true
        isClickable = true
        setOnClickListener { click() }
    }

internal fun LinearLayout.space(size: Int) {
    val length = context.dp(size)
    addView(View(context), if (orientation == LinearLayout.HORIZONTAL) length else 1,
        if (orientation == LinearLayout.HORIZONTAL) 1 else length)
}

internal fun Context.actionColor() = ColorStateList.valueOf(MINT)

internal fun Context.playbackTimeline() = SeekBar(this).apply {
    id = View.generateViewId()
    background = null
    defaultFocusHighlightEnabled = false
    thumb = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_focused, android.R.attr.state_window_focused), timelineThumb(true))
        addState(intArrayOf(), timelineThumb(false))
    }
    setPadding(dp(12), paddingTop, dp(12), paddingBottom)
}

private fun Context.timelineThumb(focused: Boolean): LayerDrawable {
    val haloSize = dp(30)
    val halo = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setSize(haloSize, haloSize)
        if (focused) {
            gradientType = GradientDrawable.RADIAL_GRADIENT
            gradientRadius = haloSize / 2f
            colors = intArrayOf(0xa0a0f3d1.toInt(), 0x00a0f3d1)
        } else setColor(Color.TRANSPARENT)
    }
    val diameter = dp(if (focused) 14 else 10)
    val dot = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setSize(diameter, diameter)
        setColor(MINT)
    }
    return LayerDrawable(arrayOf(halo, dot)).apply { setLayerGravity(1, Gravity.CENTER) }
}
