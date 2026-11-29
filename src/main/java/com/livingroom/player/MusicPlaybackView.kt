package com.livingroom.player

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.TextView

@SuppressLint("ViewConstructor")
internal class MusicPlaybackView(
    context: Context,
    toggle: () -> Unit,
    previous: () -> Unit,
    next: () -> Unit,
    chooseLyrics: () -> Unit,
    openQueue: () -> Unit,
    private val styleChanged: (MusicScene) -> Unit,
    private val loopChanged: (MusicLoop) -> Unit,
    private val seekTo: (Long) -> Unit,
    private val seekBy: (Long) -> Unit,
    private val vocalsChanged: (Int?) -> Unit,
    private val karaokeOpened: () -> Unit
) : FrameLayout(context) {
    val timeline = context.playbackTimeline()
    private val playerArea = FrameLayout(context)
    private val main = context.column()
    private val title = context.label("", 34, bold = true).limitLines(2)
    private val artist = context.label("", 18, SECONDARY).limitLines(1)
    private val album = context.label("", 15, SECONDARY).limitLines(2)
    private val lyricsPanel = context.column()
    private val lyricsScroll = ScrollView(context).apply {
        isFocusable = false
        descendantFocusability = FOCUS_BLOCK_DESCENDANTS
        isVerticalScrollBarEnabled = false
        clipToPadding = false
        addView(lyricsPanel)
    }
    private val cover = ImageView(context).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val coverFallback = context.label("♪", 112, MINT).apply {
        gravity = Gravity.CENTER
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
            intArrayOf(0xff293e35.toInt(), 0xff111d18.toInt()))
    }
    private val elapsed = context.label("00:00", 14, MINT)
    private val duration = context.label("00:00", 14, SECONDARY)
    private val turntable = MusicSceneView(context)
    private val fullEffect = MusicSceneView(context)
    private val stageLyrics = MusicStageLyrics(context)
    private val standardBody = context.row().apply { gravity = Gravity.CENTER_VERTICAL }
    private val controlsScrim = View(context).apply {
        background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Color.TRANSPARENT, 0xb9000000.toInt(), 0xe6000000.toInt()))
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val coverFrame = FrameLayout(context)
    private var scene = MusicScene.COVER
    private var loop = MusicLoop.LIST
    private val play = MusicIconButton(context, R.drawable.playback_triangle, "播放", click = toggle).apply {
        isFocusableInTouchMode = true
        background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), context.border(MINT, Color.WHITE, 34))
            addState(intArrayOf(), context.border(0xff284338.toInt(), 0xff547e6c.toInt(), 34))
        }
    }
    private val load = MusicIconButton(context, R.drawable.music_load_lyrics, "加载歌词", click = chooseLyrics)
    private val karaoke = MusicIconButton(context, R.drawable.music_karaoke, "唱歌模式", click = ::showKaraoke)
    private val prev = MusicIconButton(context, R.drawable.music_previous, "上一首", click = previous)
    private val queueButton = MusicIconButton(context, R.drawable.music_queue, "播放列表", click = openQueue).apply {
        isFocusableInTouchMode = true
    }
    private val styleButton = MusicIconButton(context, R.drawable.music_customize, "个性化", click = ::chooseScene)
    private val loopButton = MusicIconButton(context, R.drawable.music_repeat, "循环模式 · 列表", click = ::chooseLoop)
    private var lyrics = emptyList<LyricLine>()
    private var lyricViews = emptyList<TextView>()
    private var activeLyric = -1
    private var sidePanel: View? = null
    private var sideAnchor: View? = null
    private var queueList: ListView? = null
    private var queueTitle: TextView? = null
    private var queueAdapter: QueueAdapter? = null
    private var karaokePanel: MusicKaraokePanel? = null
    private var vocalLevel: Int? = null
    private var karaokeStatus = ""
    private var needsKaraokeSeparation = false
    val queueVisible get() = queueList != null
    val karaokeVisible get() = karaokePanel != null
    val currentLyric get() = lyrics.getOrNull(activeLyric)?.text

    init {
        renderBackground()
        val screen = resources.displayMetrics
        val inset = context.dp(if (screen.widthPixels >= context.dp(760)) 48 else 20)
        val coverSize = minOf(screen.widthPixels * 33 / 100, screen.heightPixels * 53 / 100, context.dp(410))
        main.setPadding(inset, context.dp(28), inset, context.dp(20))
        val lyricsSide = context.column().apply {
            setPadding(0, context.dp(12), context.dp(24), 0)
            addView(title, -1, -2)
            space(6)
            addView(artist, -1, -2)
            space(16)
            addView(lyricsScroll, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        standardBody.addView(lyricsSide, LinearLayout.LayoutParams(0, -1, 56f))
        val artSide = context.column().apply {
            gravity = Gravity.CENTER
            addView(coverFrame.apply {
                background = context.border(0xff1a2721.toInt(), 0xff405c50.toInt(), 16)
                outlineProvider = ViewOutlineProvider.BACKGROUND
                clipToOutline = true
                addView(coverFallback, LayoutParams(-1, -1))
                addView(cover, LayoutParams(-1, -1))
            }, coverSize, coverSize)
            addView(turntable.apply {
                setScene(MusicScene.TURNTABLE)
                visibility = GONE
            },
                -1, minOf(screen.heightPixels * 69 / 100, context.dp(548)))
            space(10)
            album.gravity = Gravity.CENTER
            addView(album, coverSize, -2)
        }
        artSide.addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
            if (right - left != oldRight - oldLeft) {
                val size = minOf(coverSize, (right - left).coerceAtLeast(1))
                coverFrame.layoutParams = coverFrame.layoutParams.apply {
                    width = size
                    height = size
                }
                album.layoutParams = album.layoutParams.apply { width = size }
            }
        }
        standardBody.addView(artSide, LinearLayout.LayoutParams(0, -1, 44f))
        main.addView(standardBody, LinearLayout.LayoutParams(-1, 0, 1f))
        main.addView(timeline, -1, context.dp(34))
        main.addView(context.row().apply {
            setPadding(context.dp(12), 0, context.dp(12), 0)
            addView(elapsed)
            addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
            addView(duration)
        }, -1, -2)
        main.space(6)
        val forward = MusicIconButton(context, R.drawable.music_next, "下一首", click = next)
        val transport = context.row().apply {
            addView(prev)
            space(10)
            addView(play, context.dp(62), context.dp(62))
            space(10)
            addView(forward)
        }
        val leftControls = context.row().apply {
            addView(load)
            space(8)
            addView(karaoke)
        }
        val rightControls = context.row().apply {
            addView(loopButton)
            space(8)
            addView(styleButton)
            space(8)
            addView(queueButton)
        }
        main.addView(FrameLayout(context).apply {
            addView(leftControls, LayoutParams(-2, -2, Gravity.START or Gravity.CENTER_VERTICAL))
            addView(transport, LayoutParams(-2, -2, Gravity.CENTER))
            addView(rightControls, LayoutParams(-2, -2, Gravity.END or Gravity.CENTER_VERTICAL))
            addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                val gapStart = minOf(leftControls.right, rightControls.right) + context.dp(8)
                val gapEnd = maxOf(leftControls.left, rightControls.left) - context.dp(8)
                val width = transport.width.coerceAtLeast(1)
                val visibleWidth = (gapEnd - gapStart).coerceIn(1, width)
                val minimumCenter = gapStart + visibleWidth / 2f
                val maximumCenter = maxOf(minimumCenter, gapEnd - visibleWidth / 2f)
                val center = (transport.left + transport.right) / 2f
                val scale = visibleWidth.toFloat() / width
                transport.scaleX = scale
                transport.scaleY = scale
                transport.translationX = center.coerceIn(minimumCenter, maximumCenter) - center
            }
        }, -1, context.dp(65))
        playerArea.addView(fullEffect.apply { visibility = GONE }, LayoutParams(-1, -1))
        playerArea.addView(controlsScrim.apply { visibility = GONE }, LayoutParams(-1, context.dp(153), Gravity.BOTTOM))
        playerArea.addView(stageLyrics.apply { visibility = GONE }, LayoutParams(-1, -1))
        playerArea.addView(main, LayoutParams(-1, -1))
        addView(playerArea, LayoutParams(-1, -1))
        val buttons = listOf(load, karaoke, prev, play, forward, loopButton, styleButton, queueButton)
        connectRow(buttons)
        timeline.nextFocusUpId = timeline.id
        timeline.nextFocusDownId = play.id
        timeline.setOnKeyListener { _, code, event ->
            if (code != KeyEvent.KEYCODE_DPAD_LEFT && code != KeyEvent.KEYCODE_DPAD_RIGHT) return@setOnKeyListener false
            if (event.action == KeyEvent.ACTION_DOWN) seekBy(if (code == KeyEvent.KEYCODE_DPAD_LEFT) -10_000L else 10_000L)
            true
        }
        lyricsScroll.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (bottom - top != oldBottom - oldTop) {
                updateLyricInsets()
                centerLyric(activeLyric, smooth = false)
            }
        }
    }

    fun focusTransport() { play.requestFocus() }

    fun setScene(value: MusicScene) {
        scene = value
        val full = value.reactsToAudio
        standardBody.visibility = if (full) INVISIBLE else VISIBLE
        coverFrame.visibility = if (value == MusicScene.COVER) VISIBLE else GONE
        turntable.visibility = if (value == MusicScene.TURNTABLE) VISIBLE else GONE
        fullEffect.setScene(if (full) value else MusicScene.COVER)
        stageLyrics.visibility = if (full) VISIBLE else GONE
        controlsScrim.visibility = if (full) VISIBLE else GONE
        renderBackground()
        if (full) updateStageLyrics(animate = false)
        else {
            lyricViews.forEachIndexed { index, view -> styleLyric(view, index == activeLyric, animate = false) }
            centerLyric(activeLyric, smooth = false)
        }
    }

    fun setLoop(value: MusicLoop) {
        loop = value
        loopButton.setAction(value.icon, "循环模式 · ${value.label}")
    }

    fun setSpectrum(spectrum: MusicSpectrum?) { fullEffect.spectrum = spectrum }

    private fun renderBackground() {
        background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(
            scene.background, 0xff0c110f.toInt(), if (scene == MusicScene.COVER) 0xff14231d.toInt() else scene.background
        ))
    }

    private fun chooseScene() {
        showOptions("个性化", styleButton, MusicScene.entries, scene, MusicScene::label) { choice ->
            setScene(choice)
            styleChanged(choice)
        }
    }

    private fun chooseLoop() {
        showOptions("循环模式", loopButton, listOf(MusicLoop.RANDOM, MusicLoop.SINGLE, MusicLoop.LIST), loop,
            MusicLoop::label) { choice ->
            setLoop(choice)
            loopChanged(choice)
        }
    }

    fun renderKaraoke(level: Int?, message: String, needsSeparation: Boolean) {
        vocalLevel = level
        karaokeStatus = message
        needsKaraokeSeparation = needsSeparation
        karaokePanel?.render(level, message, needsSeparation)
    }

    private fun showKaraoke() {
        if (sidePanel != null) return
        val panel = MusicKaraokePanel(context, vocalsChanged)
        val surface = panelSurface().apply { addView(panel, -1, -2) }
        karaokePanel = panel
        panel.render(vocalLevel, karaokeStatus, needsKaraokeSeparation)
        dockPanel(surface, karaoke)
        panel.focus(vocalLevel)
        karaokeOpened()
    }

    private fun <T> showOptions(title: String, anchor: View, items: List<T>, selected: T, label: (T) -> String,
                                select: (T) -> Unit) {
        if (sidePanel != null) return
        val rowHeight = context.dp(if (items.size > 8) 44 else 50)
        val choices = LinkedHashMap<T, TextView>(items.size)
        var choice = selected
        val list = context.column().apply {
            items.forEach { item ->
                val option = context.action(label(item)) {
                    if (item != choice) {
                        choices.getValue(choice).markChoice(false)
                        choices.getValue(item).markChoice(true)
                        choice = item
                        select(item)
                    }
                }.apply {
                    id = generateViewId()
                    isFocusableInTouchMode = true
                    markChoice(item == selected)
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(context.dp(15), 0, context.dp(12), 0)
                }
                addView(option, LinearLayout.LayoutParams(-1, rowHeight).apply { bottomMargin = context.dp(6) })
                choices[item] = option
            }
        }
        val all = choices.values.toList()
        all.forEachIndexed { index, view ->
            view.nextFocusUpId = (all.getOrNull(index - 1) ?: view).id
            view.nextFocusDownId = (all.getOrNull(index + 1) ?: view).id
            view.nextFocusLeftId = view.id
            view.nextFocusRightId = view.id
        }
        val surface = panelSurface().apply {
            addView(context.label(title, 26, bold = true), -1, -2)
            space(16)
            addView(ScrollView(context).apply {
                isFocusable = false
                addView(list, -1, -2)
            }, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        dockPanel(surface, anchor)
        choices.getValue(selected).requestFocus()
    }

    private fun TextView.markChoice(selected: Boolean) {
        isSelected = selected
        setTextColor(if (selected) MINT else Color.WHITE)
        setTypeface(typeface, if (selected) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
        background = context.focusBackground(selected)
    }

    fun dismissSidePanel(): Boolean {
        val panel = sidePanel ?: return false
        sidePanel = null
        queueList = null
        queueTitle = null
        queueAdapter = null
        karaokePanel = null
        removeView(panel)
        resizePlayer(0)
        playerArea.descendantFocusability = FOCUS_BEFORE_DESCENDANTS
        playerArea.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_AUTO
        sideAnchor?.requestFocus()
        sideAnchor = null
        return true
    }

    fun bind(track: LibraryItem) {
        title.text = track.name
        artist.text = track.artist
        artist.visibility = if (track.artist.isBlank()) GONE else VISIBLE
        album.text = track.album
        album.visibility = if (track.album.isBlank()) GONE else VISIBLE
        setArtwork(null)
        setLyrics(emptyList(), "正在读取歌词…")
    }

    fun setArtwork(bitmap: Bitmap?) {
        cover.setImageBitmap(bitmap)
        coverFallback.visibility = if (bitmap == null) VISIBLE else INVISIBLE
        turntable.setArtwork(bitmap)
    }

    fun renderPlayback(playing: Boolean, ended: Boolean, current: Long, total: Long) {
        val icon = when {
            playing -> R.drawable.music_pause
            ended -> R.drawable.music_replay
            else -> R.drawable.playback_triangle
        }
        play.setAction(icon, if (playing) "暂停" else if (ended) "重播" else "播放")
        val position = formatTime(current)
        val length = formatTime(total)
        if (elapsed.text != position) elapsed.text = position
        if (duration.text != length) duration.text = length
        turntable.updateClock(current, total, playing)
        fullEffect.updateClock(current, total, playing)
        highlightLyric(current)
    }

    fun setLyrics(lines: List<LyricLine>, empty: String) {
        lyrics = lines
        activeLyric = -1
        lyricsPanel.removeAllViews()
        lyricsScroll.scrollTo(0, 0)
        lyricViews = lines.map { lyric ->
            context.label(lyric.text, 23, SECONDARY).apply {
                setPadding(context.dp(12), context.dp(5), context.dp(8), context.dp(5))
                minHeight = context.dp(54)
                gravity = Gravity.CENTER_VERTICAL
                setOnClickListener {
                    seekTo(lyric.time)
                    highlightLyric(lyric.time, force = true)
                }
                isFocusable = false
                styleLyric(this, active = false, animate = false)
                lyricsPanel.addView(this, -1, -2)
            }
        }
        if (lines.isEmpty()) {
            lyricsPanel.addView(context.label(empty, 17, SECONDARY))
        }
        updateStageLyrics(animate = false)
        updateLyricInsets()
    }

    private fun updateStageLyrics(animate: Boolean) {
        if (scene.reactsToAudio) stageLyrics.show(currentLyric, lyrics.getOrNull(activeLyric + 1)?.text, scene, animate)
    }

    private fun updateLyricInsets() {
        val inset = if (lyricViews.isEmpty()) 0 else ((lyricsScroll.height - context.dp(54)) / 2).coerceAtLeast(0)
        if (lyricsPanel.paddingTop != inset) lyricsPanel.setPadding(0, inset, 0, inset)
    }

    private fun highlightLyric(time: Long, force: Boolean = false) {
        var low = 0
        var high = lyrics.size
        while (low < high) {
            val mid = (low + high) / 2
            if (lyrics[mid].time <= time) low = mid + 1 else high = mid
        }
        val index = low - 1
        if (index == activeLyric && !force) return
        lyricViews.getOrNull(activeLyric)?.let { styleLyric(it, active = false, animate = false) }
        activeLyric = index
        if (scene.reactsToAudio) {
            updateStageLyrics(animate = !force)
            return
        }
        lyricViews.getOrNull(index)?.let { styleLyric(it, active = true, animate = !force) }
        centerLyric(index, smooth = true)
    }

    private fun styleLyric(view: TextView, active: Boolean, animate: Boolean) {
        view.animate().cancel()
        view.setTextColor(if (active) scene.accent else SECONDARY)
        val accent = active && scene == MusicScene.TURNTABLE
        view.setShadowLayer(if (accent) context.dp(7).toFloat() else 0f, 0f, 0f, scene.accent and 0x77ffffff)
        view.pivotX = context.dp(12).toFloat()
        view.pivotY = view.height / 2f
        val scale = if (accent) 1.04f else 1f
        val opacity = if (active || scene != MusicScene.TURNTABLE) 1f else .72f
        view.scaleX = scale
        view.scaleY = scale
        view.alpha = opacity
        view.translationX = 0f
        view.translationY = 0f
        if (!accent || !animate) return
        view.alpha = .58f
        view.animate().alpha(1f).setDuration(270).start()
    }

    private fun centerLyric(index: Int, smooth: Boolean) {
        val view = lyricViews.getOrNull(index) ?: return
        lyricsScroll.post {
            if (index != activeLyric || view.parent !== lyricsPanel || scene.reactsToAudio) return@post
            val y = (view.top + view.height / 2 - lyricsScroll.height / 2).coerceAtLeast(0)
            if (smooth) lyricsScroll.smoothScrollTo(0, y) else lyricsScroll.scrollTo(0, y)
        }
    }

    fun showQueue(tracks: List<LibraryItem>, currentId: String, select: (LibraryItem) -> Unit) {
        if (sidePanel != null && !queueVisible) return
        if (!queueVisible) createQueue(select)
        val list = requireNotNull(queueList)
        val adapter = requireNotNull(queueAdapter)
        queueTitle?.text = "当前播放列表（${tracks.size}）"
        adapter.replace(tracks, currentId)
        val current = tracks.indexOfFirst { it.id == currentId }.coerceAtLeast(0)
        list.requestFocus()
        list.setSelection(current)
        list.post {
            if (list === queueList && list.adapter === adapter && tracks.getOrNull(current)?.id == adapter.currentId) {
                list.setSelectionFromTop(current, (list.height / 2 - context.dp(31)).coerceAtLeast(0))
            }
        }
    }

    private fun createQueue(select: (LibraryItem) -> Unit) {
        val adapter = QueueAdapter()
        val title = context.label("", 26, bold = true).limitLines(1)
        val list = ListView(context).apply {
            id = generateViewId()
            isFocusable = true
            isFocusableInTouchMode = true
            setItemsCanFocus(false)
            isVerticalScrollBarEnabled = false
            divider = ColorDrawable(0xff34483e.toInt())
            dividerHeight = context.dp(1)
            nextFocusLeftId = id
            nextFocusRightId = id
            nextFocusDownId = id
            nextFocusUpId = id
            selector = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_focused, android.R.attr.state_window_focused),
                    context.border(0x33375848, MINT, 10))
                addState(intArrayOf(android.R.attr.state_pressed), context.border(0x33375848, MINT, 10))
                addState(intArrayOf(), ColorDrawable(Color.TRANSPARENT))
            }
            setDrawSelectorOnTop(true)
            this.adapter = adapter
            setOnItemClickListener { _, _, index, _ -> select(adapter.getItem(index)) }
        }
        val surface = panelSurface().apply {
            addView(title, -1, -2)
            space(16)
            addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        dockPanel(surface, queueButton)
        queueList = list
        queueTitle = title
        queueAdapter = adapter
    }

    private fun panelSurface() = context.column().apply {
        background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
            intArrayOf(0xff172723.toInt(), 0xff101a18.toInt()))
        setPadding(context.dp(24), context.dp(28), context.dp(24), context.dp(20))
    }

    private fun dockPanel(surface: View, anchor: View) {
        val windowWidth = width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
        val railWidth = minOf(context.dp(460), (windowWidth * .39f).toInt()).coerceAtLeast(1)
        val rail = FrameLayout(context).apply {
            addView(surface, LayoutParams(-1, -1))
            addView(View(context).apply {
                setBackgroundColor(0xff3e5950.toInt())
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LayoutParams(context.dp(1), -1, Gravity.START))
        }
        sidePanel = rail
        sideAnchor = anchor
        playerArea.descendantFocusability = FOCUS_BLOCK_DESCENDANTS
        playerArea.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        resizePlayer(railWidth)
        addView(rail, LayoutParams(railWidth, -1, Gravity.END))
    }

    private fun resizePlayer(inset: Int) {
        playerArea.layoutParams = (playerArea.layoutParams as LayoutParams).apply { marginEnd = inset }
    }

    private inner class QueueAdapter : BaseAdapter() {
        private var tracks = emptyList<LibraryItem>()
        var currentId = ""
            private set

        fun replace(items: List<LibraryItem>, playing: String) {
            tracks = items
            currentId = playing
            notifyDataSetChanged()
        }

        override fun getCount() = tracks.size
        override fun getItem(position: Int) = tracks[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row = convertView as? QueueRow ?: QueueRow()
            row.bind(position, getItem(position), getItem(position).id == currentId)
            return row
        }
    }

    private inner class QueueRow : LinearLayout(this@MusicPlaybackView.context) {
        private val order = context.label("", 15, SECONDARY, true)
        private val name = context.label("", 19).limitLines(1)
        private val artist = context.label("", 15, SECONDARY).limitLines(1)

        init {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = context.dp(63)
            setPadding(context.dp(12), 0, context.dp(12), 0)
            addView(order, context.dp(40), -2)
            addView(name, LinearLayout.LayoutParams(0, -2, 1f))
            artist.gravity = Gravity.END
            addView(artist, LinearLayout.LayoutParams(0, -2, .38f).apply { marginStart = context.dp(12) })
        }

        fun bind(position: Int, item: LibraryItem, current: Boolean) {
            order.text = if (current) "▶" else (position + 1).toString()
            order.setTextColor(if (current) MINT else SECONDARY)
            name.text = item.name
            name.setTextColor(if (current) MINT else Color.WHITE)
            artist.text = item.artist
            setBackgroundColor(if (current) 0xff21382e.toInt() else Color.TRANSPARENT)
            contentDescription = listOfNotNull(item.name, item.artist.takeIf(String::isNotBlank),
                "正在播放".takeIf { current }).joinToString("，")
        }
    }

    private fun connectRow(buttons: List<View>) {
        buttons.forEachIndexed { index, button ->
            button.nextFocusLeftId = (buttons.getOrNull(index - 1) ?: button).id
            button.nextFocusRightId = (buttons.getOrNull(index + 1) ?: button).id
            button.nextFocusUpId = timeline.id
            button.nextFocusDownId = button.id
        }
    }

    private fun TextView.limitLines(count: Int) = apply {
        maxLines = count
        ellipsize = TextUtils.TruncateAt.END
    }

    private companion object { const val SECONDARY = 0xffb4c7bd.toInt() }
}
