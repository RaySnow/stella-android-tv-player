package com.livingroom.player

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView

@SuppressLint("ViewConstructor")
internal class MusicNowPlayingPane(
    context: Context,
    coverSize: Int,
    openQueue: () -> Unit,
    toggle: () -> Unit,
    previous: () -> Unit,
    next: () -> Unit
) : LinearLayout(context) {
    private val status = context.label("", 13, MINT)
    private val cover = ImageView(context).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val coverParent = FrameLayout(context).apply {
        background = GradientDrawable().apply {
            setColor(0xff152820.toInt())
            cornerRadius = context.dp(12).toFloat()
        }
        outlineProvider = ViewOutlineProvider.BACKGROUND
        clipToOutline = true
        addView(context.label("♪", 65, MINT).apply {
            gravity = Gravity.CENTER
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0xff30493d.toInt(), 0xff15231d.toInt()))
        }, FrameLayout.LayoutParams(-1, -1))
        addView(cover, FrameLayout.LayoutParams(-1, -1))
    }
    private val title = context.label("", 24, bold = true).apply {
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
    }
    private val artist = context.label("", 15, 0xffb4c7bd.toInt()).singleLine()
    private val lyric = context.label("", 16, MINT).singleLine()
    private val progress = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
        max = 1000
        progressTintList = context.actionColor()
        progressBackgroundTintList = ColorStateList.valueOf(0xff53675d.toInt())
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val time = context.label("", 13, 0xffb4c7bd.toInt())
    val previousButton = MusicIconButton(context, R.drawable.music_previous, "上一首", click = previous)
    val playButton = MusicIconButton(context, R.drawable.playback_triangle, "播放", click = toggle)
    val nextButton = MusicIconButton(context, R.drawable.music_next, "下一首", click = next)
    val queueButton = MusicIconButton(context, R.drawable.music_queue, "播放列表", click = openQueue)
    val buttons = listOf(previousButton, playButton, nextButton, queueButton)
    var trackId: String? = null
        private set

    init {
        orientation = VERTICAL
        addView(coverParent, LayoutParams(-1, coverSize))
        space(15)
        addView(status, -1, -2)
        space(5)
        addView(title, -1, -2)
        space(4)
        addView(artist, -1, -2)
        space(8)
        addView(progress, -1, context.dp(5))
        space(5)
        addView(time, -1, -2)
        space(8)
        addView(lyric, -1, -2)
        space(10)
        addView(context.row().apply {
            buttons.forEachIndexed { index, button ->
                if (index > 0) space(6)
                addView(button, LayoutParams(0, -2, 1f))
            }
        }, -1, -2)
    }

    fun render(state: MusicPlaybackSession.State, live: Boolean): Boolean {
        val changed = trackId != state.track.id
        if (changed) {
            trackId = state.track.id
            setArtwork(null)
            title.text = state.track.name
            artist.text = state.track.artist.ifBlank { state.track.album }
            artist.visibility = if (artist.text.isEmpty()) GONE else VISIBLE
        }
        status.update(if (state.playing) "正在播放" else if (live) "已暂停" else "上次播放")
        playButton.setAction(if (state.playing) R.drawable.music_pause else R.drawable.playback_triangle,
            if (state.playing) "暂停" else "播放")
        time.update("${formatTime(state.time)} / ${formatTime(state.duration)}")
        progress.progress = if (state.duration > 0) (state.time.coerceIn(0, state.duration) * progress.max / state.duration).toInt() else 0
        lyric.update(state.lyric.orEmpty())
        lyric.visibility = if (state.lyric.isNullOrEmpty()) GONE else VISIBLE
        return changed
    }

    fun setArtwork(bitmap: Bitmap?) { cover.setImageBitmap(bitmap) }

    private fun TextView.update(value: String) { if (text != value) text = value }

    private fun TextView.singleLine() = apply {
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }
}
