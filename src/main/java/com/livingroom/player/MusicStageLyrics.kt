package com.livingroom.player

import android.content.Context
import android.graphics.Color
import android.text.TextUtils
import android.view.Gravity
import android.view.ViewGroup
import android.widget.TextView

internal class MusicStageLyrics(context: Context) : ViewGroup(context) {
    private var mainSize = 54f
    private val current = context.label("", 54, bold = true).apply {
        maxLines = 3
        ellipsize = TextUtils.TruncateAt.END
        gravity = Gravity.CENTER
        setShadowLayer(context.dp(12).toFloat(), 0f, context.dp(2).toFloat(), Color.BLACK)
        setLineSpacing(context.dp(5).toFloat(), 1f)
    }
    private val next = context.label("", 28).apply {
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
        gravity = Gravity.CENTER
        alpha = .58f
        setShadowLayer(context.dp(7).toFloat(), 0f, context.dp(1).toFloat(), Color.BLACK)
    }

    init {
        addView(current)
        addView(next)
        descendantFocusability = FOCUS_BLOCK_DESCENDANTS
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun show(line: String?, following: String?, scene: MusicScene, animate: Boolean) {
        if (current.text.toString() != line.orEmpty()) {
            current.text = line.orEmpty()
            current.visibility = if (line.isNullOrBlank()) INVISIBLE else VISIBLE
            animateLine(scene, animate)
        }
        if (next.text.toString() != following.orEmpty()) {
            next.text = following.orEmpty()
            next.visibility = if (following.isNullOrBlank()) INVISIBLE else VISIBLE
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = MeasureSpec.getSize(heightMeasureSpec)
        val currentSize = if (width < context.dp(840)) 38f else 54f
        if (mainSize != currentSize) {
            mainSize = currentSize
            current.textSize = currentSize
        }
        val heightLimit = MeasureSpec.makeMeasureSpec((height * .30f).toInt(), MeasureSpec.AT_MOST)
        current.measure(MeasureSpec.makeMeasureSpec((width * .84f).toInt(), MeasureSpec.EXACTLY), heightLimit)
        next.measure(MeasureSpec.makeMeasureSpec((width * .58f).toInt(), MeasureSpec.EXACTLY), heightLimit)
        setMeasuredDimension(width, height)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val center = height / 2
        place(current, width / 2, center - current.measuredHeight / 2)
        val nextTop = maxOf((height * .624f).toInt() - next.measuredHeight / 2, current.bottom + context.dp(23))
        place(next, (width * .638f).toInt(), minOf(nextTop, (height * .84f).toInt() - next.measuredHeight))
    }

    private fun place(view: TextView, centerX: Int, top: Int) {
        val left = centerX - view.measuredWidth / 2
        view.layout(left, top, left + view.measuredWidth, top + view.measuredHeight)
    }

    private fun animateLine(scene: MusicScene, enabled: Boolean) {
        current.animate().cancel()
        current.alpha = 1f
        current.translationX = 0f
        current.translationY = 0f
        current.scaleX = 1f
        current.scaleY = 1f
        if (!enabled) return
        current.alpha = if (scene.lyricMotion == LyricMotion.FADE) .25f else .47f
        when (scene.lyricMotion) {
            LyricMotion.SLIDE -> current.translationX = -context.dp(17).toFloat()
            LyricMotion.ZOOM -> {
                current.scaleX = .92f
                current.scaleY = .92f
            }
            LyricMotion.LIFT -> current.translationY = context.dp(14).toFloat()
            LyricMotion.FADE -> Unit
        }
        current.animate().alpha(1f).translationX(0f).translationY(0f).scaleX(1f).scaleY(1f)
            .setDuration(if (scene.lyricMotion == LyricMotion.FADE) 420 else 285).start()
    }
}
