package com.livingroom.player

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView

@SuppressLint("ViewConstructor")
internal class MusicKaraokePanel(context: Context, change: (Int?) -> Unit) : LinearLayout(context) {
    private val original = context.action("原曲") { change(null) }
    private val instrumental = context.action("仅伴奏") { change(0) }
    private val amount = context.label("人声音量", 17)
    private val separationHint = context.label(context.getString(R.string.karaoke_separation_hint), 13, 0xffb4c7bd.toInt()).apply {
        maxLines = 1
        gravity = Gravity.CENTER_VERTICAL
        setAutoSizeTextTypeUniformWithConfiguration(9, 13, 1, TypedValue.COMPLEX_UNIT_SP)
    }
    private val message = context.label("", 15, 0xffb4c7bd.toInt())
    private val slider = SeekBar(context).apply {
        max = 100
        progress = 100
        contentDescription = "人声音量"
        progressTintList = context.actionColor()
        thumbTintList = context.actionColor()
        background = context.focusBackground()
        setPadding(context.dp(16), 0, context.dp(16), 0)
        setOnKeyListener { _, key, event ->
            if (key != KeyEvent.KEYCODE_DPAD_LEFT && key != KeyEvent.KEYCODE_DPAD_RIGHT) return@setOnKeyListener false
            if (event.action == KeyEvent.ACTION_DOWN) {
                change((progress + if (key == KeyEvent.KEYCODE_DPAD_LEFT) -5 else 5).coerceIn(0, max))
            }
            true
        }
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
                if (fromUser) change(value)
            }
            override fun onStartTrackingTouch(bar: SeekBar) = Unit
            override fun onStopTrackingTouch(bar: SeekBar) = Unit
        })
    }

    init {
        orientation = VERTICAL
        addView(context.label("唱歌模式", 26, bold = true))
        space(16)
        for (option in listOf(original, instrumental)) {
            option.gravity = Gravity.CENTER_VERTICAL
            option.setPadding(context.dp(15), 0, context.dp(12), 0)
            addView(option, -1, context.dp(50))
            space(6)
        }
        space(10)
        addView(amount)
        space(6)
        addView(slider, -1, context.dp(48))
        space(14)
        addView(separationHint, -1, context.dp(24))
        addView(message)
        val options = listOf(original, instrumental, slider)
        options.forEach { it.id = View.generateViewId(); it.isFocusableInTouchMode = true }
        options.forEachIndexed { index, view ->
            view.nextFocusUpId = (options.getOrNull(index - 1) ?: view).id
            view.nextFocusDownId = (options.getOrNull(index + 1) ?: view).id
            view.nextFocusLeftId = view.id
            view.nextFocusRightId = view.id
        }
    }

    fun render(level: Int?, status: String, needsSeparation: Boolean) {
        original.mark(level == null)
        instrumental.mark(level == 0)
        slider.progress = level ?: 100
        amount.text = context.getString(R.string.karaoke_vocal_level, slider.progress)
        separationHint.visibility = if (needsSeparation) VISIBLE else GONE
        message.text = status
        message.visibility = if (status.isEmpty()) GONE else VISIBLE
    }

    fun focus(level: Int?) {
        when (level) {
            null -> original
            0 -> instrumental
            else -> slider
        }.requestFocus()
    }

    private fun TextView.mark(selected: Boolean) {
        isSelected = selected
        setTextColor(if (selected) MINT else Color.WHITE)
        background = context.focusBackground(selected)
    }
}
