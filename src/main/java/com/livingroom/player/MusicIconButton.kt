package com.livingroom.player

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.view.View
import android.view.View.MeasureSpec
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.PopupWindow

internal class MusicIconButton(
    context: Context,
    glyph: Int,
    label: String,
    click: () -> Unit
) : ImageButton(context) {
    private val hint = context.label("", 14).apply {
        gravity = Gravity.CENTER
        setPadding(context.dp(12), context.dp(6), context.dp(12), context.dp(6))
        background = context.border(0xe21a2922.toInt(), 0x76558772, 8)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val popup = PopupWindow(hint, WRAP_CONTENT, WRAP_CONTENT, false).apply {
        isTouchable = false
        inputMethodMode = PopupWindow.INPUT_METHOD_NOT_NEEDED
    }
    private val showHint = Runnable {
        if (isAttachedToWindow && isShown && hasFocus() && hasWindowFocus() && !popup.isShowing) {
            hint.measure(MeasureSpec.UNSPECIFIED, MeasureSpec.UNSPECIFIED)
            val offset = -height - hint.measuredHeight - context.dp(6)
            popup.showAsDropDown(this, (width - hint.measuredWidth) / 2, offset, Gravity.LEFT)
        }
    }

    init {
        id = View.generateViewId()
        isFocusable = true
        minimumWidth = context.dp(48)
        minimumHeight = context.dp(48)
        setPadding(context.dp(9), context.dp(9), context.dp(9), context.dp(9))
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), context.border(MINT, Color.WHITE, 15))
            addState(intArrayOf(), context.border(0xff284338.toInt(), 0xff547e6c.toInt(), 15))
        }
        setColorFilter(MINT)
        setAction(glyph, label)
        setOnClickListener { click() }
        setOnFocusChangeListener { _, focused ->
            setColorFilter(if (focused) 0xff101a15.toInt() else MINT)
            updateHint(focused)
        }
    }

    fun setAction(glyph: Int, label: String) {
        if (contentDescription == label) return
        setImageResource(glyph)
        contentDescription = label
        hint.text = label
        if (popup.isShowing) updateHint(hasFocus())
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        updateHint(hasWindowFocus && hasFocus())
    }

    override fun onDetachedFromWindow() {
        updateHint(false)
        super.onDetachedFromWindow()
    }

    private fun updateHint(show: Boolean) {
        removeCallbacks(showHint)
        if (popup.isShowing) popup.dismiss()
        if (show) postDelayed(showHint, 180)
    }
}
