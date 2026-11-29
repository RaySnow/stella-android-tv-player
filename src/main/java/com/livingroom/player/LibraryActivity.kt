package com.livingroom.player

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.ViewOutlineProvider
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridView
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.lifecycle.Observer
import androidx.work.WorkInfo
import androidx.work.WorkManager
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.roundToInt

class LibraryActivity : Activity() {
    private enum class LibraryTab(val title: String, val videoKind: VideoKind? = null) {
        MOVIES("电影", VideoKind.MOVIE), SERIES("电视剧", VideoKind.SERIES), MUSIC("音乐"), RECENT("最近"),
        IMPORTS("最近导入"), UNIDENTIFIED("未识别"), FILES("片源管理")
    }

    private lateinit var library: MediaLibrary
    private val catalogWorker = Executors.newSingleThreadExecutor()
    private lateinit var metadata: MetadataDialogs
    private lateinit var artwork: LibraryArtwork
    private val tabs = listOf(LibraryTab.RECENT) + LibraryTab.entries.filterNot {
        it == LibraryTab.RECENT || it == LibraryTab.IMPORTS
    }
    private enum class MusicTab(val label: String) {
        FAVORITES("收藏"), RECENT("最近播放"), SAVED("播放列表"), SONGS("歌曲"), ALBUMS("专辑"), ARTISTS("歌手")
    }

    private var tab = LibraryTab.RECENT
    private var musicTab = MusicTab.SAVED
    private var query = ""
    private var group: String? = null
    private var selecting = false
    private val selected = mutableSetOf<String>()
    private var items = emptyList<LibraryItem>()
    private var unavailable = emptySet<String>()
    private var scanning = false
    private lateinit var refreshButton: ImageButton
    private val scanWork by lazy { WorkManager.getInstance(this).getWorkInfosByTagLiveData(LibraryScans.REQUEST_TAG) }
    private val scanObserver = Observer<List<WorkInfo>> { work ->
        val busy = work.any { !it.state.isFinished }
        if (scanning != busy) {
            scanning = busy
            if (tab == LibraryTab.FILES || (tab.videoKind != null && catalogGrid == null)) {
                draw(currentFocus?.tag as? String)
            } else updateRefreshButton()
        }
    }
    private val updateFromLibrary = Runnable {
        items = library.indexed()
        unavailable = library.offlineSources()
        if (tab == LibraryTab.MUSIC && currentFocus is EditText) renderMusicResults()
        else if (!refreshCatalogGrid()) draw(currentFocus?.tag as? String ?: "tab:$tab")
    }
    private val updateRecentMusic = Runnable {
        if (tab == LibraryTab.MUSIC && musicTab == MusicTab.RECENT) renderMusicResults(currentFocus?.tag as? String)
    }
    private val indexListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key?.startsWith("progress/") == true && tab == LibraryTab.MUSIC && musicTab == MusicTab.RECENT) {
            window.decorView.removeCallbacks(updateRecentMusic)
            window.decorView.post(updateRecentMusic)
        }
        if (key == MediaLibrary.INDEX_KEY || key == MediaLibrary.OFFLINE_KEY ||
            key?.startsWith("videoLookup/") == true || key?.startsWith("videoDetails/") == true ||
            key?.startsWith(MediaLibrary.PUBLIC_LOOKUP_PREFIX) == true) {
            window.decorView.removeCallbacks(updateFromLibrary)
            window.decorView.post(updateFromLibrary)
        }
    }
    private var opened = false
    private var returningFromSystemUi = false
    private var shownSource: String? = null
    private var body: ScrollView? = null
    private var catalogGrid: GridView? = null
    private lateinit var content: LinearLayout
    private var musicResults: LinearLayout? = null
    private var musicPane: MusicNowPlayingPane? = null
    private var musicBrowseFocus: String? = null
    private val musicListener: (MusicPlaybackSession.State?) -> Unit = { state ->
        if (tab == LibraryTab.MUSIC) {
            val current = state ?: lastMusicState()
            if ((current != null) != (musicPane != null)) draw(currentFocus?.tag as? String)
            else if (current != null) updateMusicPane(current, state != null)
        }
    }
    private val focusTargets = mutableMapOf<String, View>()
    private var firstVideoAction: View? = null
    private var screenWidth = 0
    private var wideScreen = true
    private val libraryInset: Int get() = (screenWidth * .038f).roundToInt()
    private val shelfWidth: Int get() = screenWidth - 2 * libraryInset

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        immersive()
        library = MediaLibrary(this)
        metadata = MetadataDialogs(this, library, catalogWorker, ::refreshMetadata)
        artwork = LibraryArtwork(this) { library.tmdbSettings }
        tab = state?.let { LibraryTab.entries.getOrNull(it.getInt("tab", -1)) } ?: when (intent.action) {
            RecentImportsChannel.OPEN_LIBRARY -> LibraryTab.IMPORTS
            OPEN_MUSIC -> LibraryTab.MUSIC
            else -> LibraryTab.RECENT
        }
        musicTab = MusicTab.entries.firstOrNull { it.name == state?.getString("musicTab") }
            ?: listOf(MusicTab.SAVED, MusicTab.SONGS, MusicTab.ALBUMS, MusicTab.ARTISTS)
                .getOrNull(state?.getInt("music") ?: 0) ?: MusicTab.SAVED
        query = state?.getString("query").orEmpty()
        group = state?.getString("group")
        items = library.indexed()
        unavailable = library.offlineSources()
        draw("tab:$tab")
        LibraryScans.clearLegacySchedules(applicationContext)
    }

    override fun onStart() {
        super.onStart()
        MusicPlaybackSession.observe(musicListener)
        library.observe(indexListener)
        scanWork.observeForever(scanObserver)
        updateFromLibrary.run()
        if (!opened && !returningFromSystemUi) scan()
    }

    override fun onStop() {
        MusicPlaybackSession.remove(musicListener)
        scanWork.removeObserver(scanObserver)
        library.stopObserving(indexListener)
        window.decorView.removeCallbacks(updateFromLibrary)
        window.decorView.removeCallbacks(updateRecentMusic)
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == OPEN_MUSIC && tab != LibraryTab.MUSIC) selectLibraryTab(LibraryTab.MUSIC)
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (!opened && !returningFromSystemUi) MusicPlaybackSession.player?.pauseMusicForLibraryExit()
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        MusicPlaybackSession.player?.closeMusic()
        super.onBackPressed()
    }

    override fun onResume() {
        super.onResume()
        immersive()
        returningFromSystemUi = false
        if (opened) {
            opened = false
            if (tab != LibraryTab.MUSIC) draw(currentFocus?.tag as? String)
        }
    }

    override fun onSaveInstanceState(out: Bundle) {
        out.putInt("tab", tab.ordinal)
        out.putString("musicTab", musicTab.name)
        out.putString("query", query)
        out.putString("group", group)
        super.onSaveInstanceState(out)
    }

    private fun draw(focus: String? = null) {
        val scrollY = body?.scrollY ?: 0
        val previousEntry = catalogGrid?.selectedItem as? VideoCatalogEntry
        val bounds = windowManager.currentWindowMetrics.bounds
        screenWidth = bounds.width()
        wideScreen = bounds.width() >= bounds.height()
        focusTargets.clear()
        musicResults = null
        musicPane = null
        firstVideoAction = null
        body = null
        catalogGrid = null
        val root = column().apply {
            setBackgroundColor(Color.BLACK)
            setPadding(libraryInset, ui(12), libraryInset, 0)
        }
        addNavigation(root)
        val home = tab == LibraryTab.RECENT
        val navigationGap = if (home || tab.videoKind != null) 12 else 14
        val bottomPadding = if (home) 8 else 24
        gap(root, navigationGap)
        val kind = tab.videoKind
        val entries = kind?.let { videoCatalog(items, it, library.videoOrder(it)) }.orEmpty()
        if (entries.isNotEmpty()) {
            addCatalogGrid(root, entries, previousEntry?.takeIf { focus == "catalog:$tab" }?.key)
        } else {
            val scroller = ScrollView(this).apply {
                isFillViewport = false
                clipToPadding = false
            }
            body = scroller
            content = column().apply { setPadding(0, 0, 0, ui(bottomPadding)) }
            scroller.addView(content)
            if (tab == LibraryTab.MUSIC) {
                val split = row().apply { gravity = Gravity.TOP }
                val live = MusicPlaybackSession.state
                val current = live ?: lastMusicState()
                if (current != null) {
                    val width = minOf(shelfWidth * .32f, bounds.height() * .45f).roundToInt().coerceAtLeast(1)
                    val pane = MusicNowPlayingPane(this, width, ::openMusicQueue, ::toggleMusicAndOpen,
                        { stepMusic(-1) }, { stepMusic(1) })
                    musicPane = pane
                    split.addView(pane, LinearLayout.LayoutParams(width, -2).apply { marginEnd = ui(28) })
                    connectMusicPane(pane)
                    updateMusicPane(current, live != null)
                }
                split.addView(scroller, LinearLayout.LayoutParams(0, -1, 1f))
                root.addView(split, LinearLayout.LayoutParams(-1, 0, 1f))
            } else root.addView(scroller, LinearLayout.LayoutParams(-1, 0, 1f))
            when (tab) {
                LibraryTab.RECENT -> recentPage(bounds.height() - ui(12) - ui(40) - ui(navigationGap) - ui(bottomPadding))
                LibraryTab.MOVIES, LibraryTab.SERIES -> emptyVideoPage(tab.title, tab.title)
                LibraryTab.MUSIC -> musicPage()
                LibraryTab.IMPORTS -> videoShelf(content, LibraryTab.IMPORTS.title, library.recentVideos(items),
                    false, "添加文件来源后，视频会出现在这里")
                LibraryTab.UNIDENTIFIED -> videoShelf(content, "未识别", items.filter { !it.audio && it.videoInfo.kind == VideoKind.UNKNOWN }
                    .sortedByDescending(LibraryItem::added),
                    false, "没有待识别的视频")
                LibraryTab.FILES -> filesPage()
            }
        }
        setContentView(root)
        firstVideoAction?.let { first ->
            if (first.id == View.NO_ID) first.id = View.generateViewId()
            tabs.forEach { focusTargets["tab:$it"]?.nextFocusDownId = first.id }
            refreshButton.nextFocusDownId = first.id
            focusTargets["library:sort"]?.nextFocusDownId = first.id
        }
        (focusTargets[focus] ?: focusTargets["tab:$tab"] ?: focusTargets["tab:${LibraryTab.RECENT}"])?.requestFocus()
        if (focus?.startsWith("tab:") != true && focus?.startsWith("music:") != true) {
            body?.let { scroller -> scroller.post { scroller.scrollTo(0, scrollY) } }
        }
    }

    private fun addNavigation(root: LinearLayout) {
        val bar = row()
        val brand = row()
        val icon = FrameLayout(this).apply {
            background = rounded(MINT, 9)
            addView(ImageView(this@LibraryActivity).apply {
                setImageResource(R.drawable.library_clapperboard)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, FrameLayout.LayoutParams(ui(17), ui(17), Gravity.CENTER))
        }
        brand.addView(icon, LinearLayout.LayoutParams(ui(29), ui(29)))
        brand.addView(libraryLabel("Stella 影音", 15, bold = true), LinearLayout.LayoutParams(-2, -2).apply {
            marginStart = ui(7)
            marginEnd = ui(17)
        })
        bar.addView(brand)
        tabs.forEach { entry ->
            val active = tab == entry
            val caption = libraryLabel(entry.title, 15, if (active) Color.WHITE else MUTED).apply {
                gravity = Gravity.CENTER
                isSingleLine = true
                setPadding(ui(12), 0, ui(12), ui(4))
                if (entry == LibraryTab.FILES) {
                    val folder = getDrawable(R.drawable.library_folder)?.mutate()
                    folder?.setBounds(0, 0, ui(15), ui(15))
                    setCompoundDrawablesRelative(folder, null, null, null)
                    compoundDrawablePadding = ui(5)
                }
            }
            val item = FrameLayout(this).apply {
                id = View.generateViewId()
                isSelected = active
                isFocusable = true
                defaultFocusHighlightEnabled = false
                setOnClickListener { if (!active) selectLibraryTab(entry) }
                addView(caption, FrameLayout.LayoutParams(-2, -1))
                if (active) {
                    val indicator = View(this@LibraryActivity).apply { background = rounded(MINT, 2) }
                    addView(indicator, FrameLayout.LayoutParams(ui(19), ui(2), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
                }
                setOnFocusChangeListener { _, focused ->
                    caption.setTextColor(if (focused) MINT else if (active) Color.WHITE else MUTED)
                }
            }
            bar.addView(tracked(item, "tab:$entry"), LinearLayout.LayoutParams(-2, -1))
        }
        val header = row()
        header.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            isFocusable = false
            addView(bar, FrameLayout.LayoutParams(-2, -1))
        }, LinearLayout.LayoutParams(0, -1, 1f))
        refreshButton = tracked(ImageButton(this).apply {
            id = View.generateViewId()
            isFocusable = true
            setImageResource(R.drawable.library_refresh)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(ui(9), ui(9), ui(9), ui(9))
            background = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_focused), rounded(Color.rgb(26, 43, 38), 8).apply {
                    setStroke(ui(1), MINT)
                })
                addState(intArrayOf(), rounded(Color.rgb(20, 20, 20), 8))
            }
            setOnClickListener { if (!scanning) refreshLibrary() }
        }, "library:refresh")
        val sort = tab.videoKind?.let { kind ->
            tracked(libraryLabel("排序", 14, bold = true).apply {
                id = View.generateViewId()
                gravity = Gravity.CENTER
                isFocusable = true
                background = focusBackground(fill = Color.rgb(20, 20, 20))
                setOnClickListener { showVideoOrder(kind) }
            }, "library:sort").also {
                header.addView(it, LinearLayout.LayoutParams(ui(58), ui(36)).apply { marginStart = ui(10) })
                it.nextFocusRightId = refreshButton.id
            }
        }
        focusTargets["tab:${LibraryTab.FILES}"]?.let {
            it.nextFocusRightId = (sort ?: refreshButton).id
            (sort ?: refreshButton).nextFocusLeftId = it.id
        }
        if (sort != null) refreshButton.nextFocusLeftId = sort.id
        updateRefreshButton()
        header.addView(refreshButton, LinearLayout.LayoutParams(ui(40), ui(36)).apply { marginStart = ui(10) })
        root.addView(header, -1, ui(40))
    }

    private fun updateRefreshButton() {
        refreshButton.contentDescription = if (scanning) "正在扫描媒体库" else "刷新媒体库"
        refreshButton.imageAlpha = if (scanning) 128 else 255
    }

    private fun selectLibraryTab(entry: LibraryTab) {
        tab = entry
        draw("tab:$entry")
    }

    private fun showVideoOrder(kind: VideoKind) {
        val current = library.videoOrder(kind)
        AlertDialog.Builder(this).setTitle("排序")
            .setSingleChoiceItems(VideoOrder.entries.map(VideoOrder::label).toTypedArray(), current.ordinal) { dialog, index ->
                val selected = VideoOrder.entries[index]
                if (selected != current) {
                    library.saveVideoOrder(kind, selected)
                    refreshCatalogGrid(fromTop = true)
                }
                dialog.dismiss()
            }
            .setNegativeButton("取消", null).show().listView.setSelection(current.ordinal)
    }

    private fun addCatalogGrid(root: LinearLayout, entries: List<VideoCatalogEntry>, selectedKey: String?) {
        val columns = if (wideScreen) 6 else 3
        val spacing = ui(13)
        val width = (shelfWidth - spacing * (columns - 1)) / columns
        val grid = GridView(this).apply {
            id = View.generateViewId()
            numColumns = columns
            columnWidth = width
            horizontalSpacing = spacing
            verticalSpacing = ui(16)
            stretchMode = GridView.STRETCH_COLUMN_WIDTH
            isVerticalScrollBarEnabled = false
            setPadding(0, 0, 0, ui(24))
            clipToPadding = false
            setSelector(catalogFocusSelector())
            setDrawSelectorOnTop(true)
            nextFocusUpId = focusTargets["tab:$tab"]?.id ?: View.NO_ID
            adapter = CatalogAdapter(entries, width * 3 / 2)
            setOnKeyListener { _, key, event ->
                if (key != KeyEvent.KEYCODE_DPAD_DOWN || event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
                val next = selectedItemPosition + numColumns
                val last = count - 1
                if (selectedItemPosition < 0 || next <= last || selectedItemPosition / numColumns >= last / numColumns) {
                    return@setOnKeyListener false
                }
                setSelection(last)
                true
            }
            setOnItemClickListener { parent, _, position, _ ->
                val entry = parent.getItemAtPosition(position) as VideoCatalogEntry
                if (entry.episodes.isEmpty()) open(entry.item) else openSeries(entry.episodes)
            }
            setOnItemLongClickListener { parent, _, position, _ ->
                val item = (parent.getItemAtPosition(position) as VideoCatalogEntry).item
                metadata.actions(item) { open(item) }
                true
            }
        }
        root.addView(tracked(grid, "catalog:$tab"), LinearLayout.LayoutParams(-1, 0, 1f))
        catalogGrid = grid
        firstVideoAction = grid
        val index = entries.indexOfFirst { it.key == selectedKey }
        if (index >= 0) grid.setSelection(index)
    }

    private fun refreshCatalogGrid(fromTop: Boolean = false): Boolean {
        val kind = tab.videoKind ?: return false
        val grid = catalogGrid ?: return false
        val adapter = grid.adapter as CatalogAdapter
        val updated = videoCatalog(items, kind, library.videoOrder(kind))
        if (updated.isEmpty()) return false
        if (!fromTop && updated == adapter.entries) return true
        val index = grid.selectedItemPosition.takeIf { it >= 0 } ?: grid.firstVisiblePosition
        val anchor = adapter.entries.getOrNull(index)?.key
        adapter.entries = updated
        adapter.notifyDataSetChanged()
        val restored = updated.indexOfFirst { it.key == anchor }.takeIf { it >= 0 }
        grid.setSelection(if (fromTop) 0 else restored ?: index.coerceIn(0, updated.lastIndex))
        return true
    }

    private inner class CatalogAdapter(var entries: List<VideoCatalogEntry>, private val artHeight: Int) : BaseAdapter() {
        override fun getCount(): Int = entries.size
        override fun getItem(position: Int): VideoCatalogEntry = entries[position]
        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val entry = getItem(position)
            val image = coverImage()
            val card = videoCard(entry.item, false, image, artHeight, entry.episodes.size.takeIf { it > 0 },
                home = false, onOpen = null, recycled = convertView as? LinearLayout)
            image.post { if (image.isAttachedToWindow) artwork.load(entry.item, image) }
            return card
        }
    }

    private fun recentPage(availableHeight: Int) {
        fun lineHeight(size: Int, bold: Boolean = false): Int =
            libraryLabel("影片", size, bold = bold).apply {
                measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
            }.measuredHeight

        val rowGap = 10
        val captionHeight = ui(6) + lineHeight(HOME_TITLE_SIZE, true) + ui(3) + lineHeight(HOME_DETAIL_SIZE)
        // Leave room for taller fallback fonts in multilingual card captions.
        val artBudget = (availableHeight - captionHeight * 3 - ui(rowGap) * 2 - ui(10))
            .coerceAtLeast(ui(152))
        val historyHeight = (artBudget * .42f).roundToInt().coerceAtMost(shelfWidth * 9 / 16)
        val importHeight = ((artBudget - historyHeight) / 2).coerceAtMost(shelfWidth / 2)
        val imports = library.recentVideos(items)
        videoShelf(content, "最近播放", recent(items.filterNot(LibraryItem::audio)), true,
            "播放过的影片会出现在这里", coverHeight = historyHeight)
        gap(content, rowGap)
        videoShelf(content, "电影", imports.filter { it.videoInfo.kind == VideoKind.MOVIE }, false,
            "暂无导入的电影", coverHeight = importHeight)
        gap(content, rowGap)
        seriesShelf("电视剧", imports.filter { it.videoInfo.kind == VideoKind.SERIES }, importHeight)
    }

    private fun seriesShelf(title: String, rows: List<LibraryItem>, coverHeight: Int? = null) {
        val shows = rows.groupBy { it.videoInfo.seriesKey }
        val representatives = shows.values.map { episodes ->
            episodes.firstOrNull { it.videoInfo.poster != null } ?: episodes.first()
        }
        videoShelf(content, title, representatives, false, "暂无导入的电视剧", showGroups = shows,
            coverHeight = coverHeight, onOpen = { item ->
                openSeries(shows.getValue(item.videoInfo.seriesKey))
            })
    }

    private fun openSeries(episodes: List<LibraryItem>) {
        val ordered = orderedSeriesEpisodes(episodes).map { it to library.progress(it.id) }
        val resume = ordered.filter { (_, progress) -> progress.time > 0 }.maxByOrNull { it.second.played }
        val next = resume ?: ordered.firstOrNull { it.second.played == 0L } ?: ordered.firstOrNull()
        next?.let { open(it.first) }
    }

    private fun emptyVideoPage(title: String, category: String) {
        sectionTitle(content, title)
        gap(content, 4)
        val width = minOf((shelfWidth * .86f).roundToInt(), ui(540))
        content.addView(coverImage(), LinearLayout.LayoutParams(width, width * 9 / 16).apply {
            gravity = Gravity.CENTER_HORIZONTAL
        })
        gap(content, 13)
        content.addView(libraryLabel(if (scanning) "正在扫描…" else "暂无$category", 15, bold = true).apply {
            gravity = Gravity.CENTER
        }, -1, -2)
        gap(content, 10)
        val pendingRecognition = items.any { !it.audio && it.videoInfo.kind == VideoKind.UNKNOWN }
        val next = if (pendingRecognition) action("处理未识别影片") { selectLibraryTab(LibraryTab.UNIDENTIFIED) }
        else action("添加来源") { selectLibraryTab(LibraryTab.FILES) }
        firstVideoAction = tracked(next, "empty:video-action")
        content.addView(next,
            LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.CENTER_HORIZONTAL })
    }

    private fun recent(rows: List<LibraryItem>): List<LibraryItem> = rows
        .map { it to library.progress(it.id).played }
        .filter { it.second > 0 }.sortedByDescending { it.second }.map { it.first }

    private fun videoShelf(parent: LinearLayout, title: String, rows: List<LibraryItem>, landscape: Boolean,
                           empty: String = "", showGroups: Map<String, List<LibraryItem>> = emptyMap(),
                           coverHeight: Int? = null,
                           onOpen: (LibraryItem) -> Unit = ::open) {
        val home = coverHeight != null
        if (!home) sectionTitle(parent, title)
        if (rows.isEmpty()) {
            parent.addView(libraryLabel(if (scanning) "正在扫描…" else empty, if (home) HOME_TITLE_SIZE else 12, MUTED))
            return
        }
        val columns = if (landscape) (if (wideScreen) 3 else 2) else (if (wideScreen) 6 else 3)
        val spacing = ui(if (landscape) 16 else 13)
        val cardWidth = if (coverHeight == null) (shelfWidth - spacing * (columns - 1)) / columns
            else if (landscape) coverHeight * 16 / 9 else coverHeight * 3 / 4
        val artHeight = coverHeight ?: if (landscape) cardWidth * 9 / 16 else cardWidth * 3 / 2
        val strip = row().apply { gravity = Gravity.TOP }
        val thumbnails = rows.mapIndexed { index, item ->
            val image = coverImage()
            val card = videoCard(item, landscape, image, artHeight, showGroups[item.videoInfo.seriesKey]?.size, home, onOpen)
            if (firstVideoAction == null) firstVideoAction = card
            strip.addView(tracked(card, "$title:${item.id}"), LinearLayout.LayoutParams(cardWidth, -2).apply {
                if (index > 0) marginStart = spacing
            })
            image
        }
        val scroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            isFocusable = false
            addView(strip)
        }
        parent.addView(scroll, -1, -2)
        val requested = BooleanArray(rows.size)
        fun loadVisibleCovers() {
            if (scroll.width <= 0 || !scroll.isAttachedToWindow) return
            val stride = cardWidth + spacing
            val start = (scroll.scrollX / stride - 1).coerceAtLeast(0)
            val end = ((scroll.scrollX + scroll.width) / stride + 1).coerceAtMost(rows.lastIndex)
            for (index in start..end) {
                if (!requested[index]) {
                    requested[index] = true
                    artwork.load(rows[index], thumbnails[index])
                }
            }
        }
        scroll.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> loadVisibleCovers() }
        scroll.setOnScrollChangeListener { _, _, _, _, _ -> loadVisibleCovers() }
        scroll.post { loadVisibleCovers() }
    }

    private fun videoCard(item: LibraryItem, landscape: Boolean, image: ImageView, artHeight: Int,
                          groupSize: Int?, home: Boolean, onOpen: ((LibraryItem) -> Unit)?,
                          recycled: LinearLayout? = null): LinearLayout {
        val progress = library.progress(item.id)
        val percent = if (progress.length > 0) (100.0 * progress.time / progress.length).toInt().coerceIn(0, 100) else 0
        val frame = FrameLayout(this).apply {
            background = rounded(PANEL, 7)
            outlineProvider = ViewOutlineProvider.BACKGROUND
            clipToOutline = true
            addView(image, FrameLayout.LayoutParams(-1, -1))
            if (landscape && percent > 0) addView(coverProgress(percent),
                FrameLayout.LayoutParams(-1, ui(3), Gravity.BOTTOM))
        }
        val info = item.videoInfo
        val name = info.title
        val caption = libraryLabel(name, if (home) HOME_TITLE_SIZE else 13, bold = true).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val year = info.date?.takeIf { it.matches(releaseDate) } ?: info.year?.toString()
        val episode = groupSize?.let { "$it 集" } ?: listOfNotNull(
            info.season?.let { "第 ${it} 季" }, info.episode?.let { "第 ${it} 集" }
        ).joinToString(" · ").takeIf(String::isNotBlank)
        val rating = info.rating?.let { "${info.ratingSource ?: "NFO"} ${String.format(Locale.ROOT, "%.1f", it)}" }
        val detail = if (landscape && percent > 0) "已看 $percent%" else item.duration.takeIf { year == null && it > 0 }?.let(::formatTime)
        return (recycled ?: column()).apply {
            removeAllViews()
            if (onOpen != null) {
                isFocusable = true
                setOnClickListener { onOpen(item) }
                setOnLongClickListener { metadata.actions(item) { open(item) }; true }
            } else {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            }
            setOnFocusChangeListener { _, focused ->
                frame.foreground = if (focused) rounded(Color.TRANSPARENT, 7).apply { setStroke(ui(2), MINT) } else null
                caption.setTextColor(if (focused) MINT else Color.WHITE)
            }
            contentDescription = name
            addView(frame, -1, artHeight)
            gap(this, 6)
            addView(caption, -1, -2)
            val details = listOfNotNull(year, episode, rating, detail).joinToString(" · ")
            if (details.isNotEmpty() || onOpen == null) {
                gap(this, 3)
                addView(libraryLabel(details, if (home) HOME_DETAIL_SIZE else 11, MUTED).apply {
                    setSingleLine()
                    ellipsize = TextUtils.TruncateAt.END
                }, -1, -2)
            }
        }
    }

    private fun coverProgress(percent: Int) = FrameLayout(this).apply {
        setBackgroundColor(0x55FFFFFF)
        addView(View(this@LibraryActivity).apply {
            background = ClipDrawable(ColorDrawable(MINT), Gravity.START, ClipDrawable.HORIZONTAL)
                .apply { level = percent * 100 }
        }, FrameLayout.LayoutParams(-1, -1))
    }

    private fun coverImage() = ImageView(this).apply {
        setImageResource(R.drawable.library_empty_snow)
        scaleType = ImageView.ScaleType.CENTER_CROP
        background = rounded(PANEL, 7)
        outlineProvider = ViewOutlineProvider.BACKGROUND
        clipToOutline = true
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = ui(radius).toFloat()
    }

    private fun catalogFocusSelector() = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_focused, android.R.attr.state_window_focused),
            rounded(Color.TRANSPARENT, 7).apply { setStroke(ui(2), MINT) })
        addState(intArrayOf(), ColorDrawable(Color.TRANSPARENT))
    }

    private fun sectionTitle(parent: LinearLayout, title: String) {
        parent.addView(libraryLabel(title, 17, bold = true).apply {
            setAccessibilityHeading(true)
        })
        gap(parent, 8)
    }

    private fun libraryLabel(text: String, size: Int, color: Int = Color.WHITE, bold: Boolean = false) =
        label(text, size, color, bold).apply {
            includeFontPadding = false
            setTextSize(TypedValue.COMPLEX_UNIT_PX, ui(size) * resources.configuration.fontScale)
        }

    private fun gap(column: LinearLayout, size: Int) {
        column.addView(View(this), 1, ui(size))
    }

    private fun ui(size: Int): Int = (size * (screenWidth / 1280f).coerceAtLeast(.65f)).roundToInt().coerceAtLeast(1)

    private fun musicPage() {
        val categories = MusicTab.entries.map { page ->
            val selectPage = {
                if (musicTab != page) {
                    musicTab = page
                    group = null
                    query = ""
                    clearSelection()
                    draw("music:$page")
                }
            }
            val category = if (page == MusicTab.FAVORITES) {
                MusicIconButton(this, favoriteIcon(page == musicTab), page.label, click = selectPage)
            } else action(page.label, page == musicTab, click = selectPage)
            tracked(category, "music:$page").also { if (page == musicTab) firstVideoAction = it }
        }
        strip(content, categories)
        connectMusicRow(categories)
        content.space(13)
        val songs = items.filter(LibraryItem::audio)
        if (musicTab == MusicTab.ALBUMS || musicTab == MusicTab.ARTISTS) {
            val groups = songs.map(::groupOf).distinct().sorted()
            val filters = (listOf(null) + groups).map { value ->
                tracked(action(value ?: "全部", value == group) {
                    group = value
                    clearSelection()
                    musicPageRefresh("group:$value")
                }, "group:$value")
            }
            strip(content, filters)
            connectMusicRow(filters)
            content.space(12)
        }
        content.addView(label("搜索曲目", 15, MUTED))
        content.space(5)
        val search = EditText(this).apply {
            id = View.generateViewId()
            hint = "曲名、专辑或歌手"
            setText(query)
            setTextSize(17f)
            setSingleLine()
            imeOptions = EditorInfo.IME_ACTION_DONE
            configureMusicSearch(this)
            setPadding(dp(12), dp(4), dp(12), dp(4))
            background = focusBackground(fill = Color.BLACK)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    query = s.toString()
                    selected.clear()
                    renderMusicResults()
                }
                override fun afterTextChanged(s: Editable?) = Unit
            })
        }
        content.addView(tracked(search, "music:search"), LinearLayout.LayoutParams(-1, dp(48)))
        musicSearchPrevious()?.nextFocusDownId = search.id
        content.space(10)
        musicResults = column().also(content::addView)
        renderMusicResults()
    }

    private fun musicSearchPrevious(): View? = focusTargets["group:$group"] ?: focusTargets["music:$musicTab"]

    private fun configureMusicSearch(search: EditText) {
        val keyboard = getSystemService(InputMethodManager::class.java)
        search.showSoftInputOnFocus = false
        fun edit() {
            search.showSoftInputOnFocus = true
            keyboard.showSoftInput(search, InputMethodManager.SHOW_IMPLICIT)
        }
        search.setOnClickListener { edit() }
        search.setOnFocusChangeListener { _, focused ->
            if (!focused && search.showSoftInputOnFocus) {
                keyboard.hideSoftInputFromWindow(search.windowToken, 0)
                search.showSoftInputOnFocus = false
            }
        }
        search.setOnKeyListener { _, key, event ->
            if (search.rootWindowInsets?.isVisible(WindowInsets.Type.ime()) == true) return@setOnKeyListener false
            when (key) {
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    if (musicPane == null) return@setOnKeyListener false
                    if (event.action == KeyEvent.ACTION_DOWN) focusMusicPane(search)
                    true
                }
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                    if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
                    val target = if (key == KeyEvent.KEYCODE_DPAD_DOWN) focusTargets["music-action:select"]
                    else musicSearchPrevious()
                    target?.requestFocus() == true
                }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                    if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) edit()
                    true
                }
                else -> false
            }
        }
        search.setOnEditorActionListener { _, action, _ ->
            if (action != EditorInfo.IME_ACTION_DONE) return@setOnEditorActionListener false
            keyboard.hideSoftInputFromWindow(search.windowToken, 0)
            search.showSoftInputOnFocus = false
            focusTargets["music-action:select"]?.requestFocus()
            true
        }
    }

    private fun groupOf(item: LibraryItem) = if (musicTab == MusicTab.ALBUMS) item.album.ifBlank { "未知专辑" }
        else item.artist.ifBlank { "未知歌手" }

    private fun favoriteIcon(favorite: Boolean) = if (favorite) R.drawable.music_favorite_selected else R.drawable.music_favorite

    private fun connectMusicPane(pane: MusicNowPlayingPane) {
        tracked(pane.previousButton, "music:now-playing:previous")
        tracked(pane.playButton, "music:now-playing:play")
        tracked(pane.nextButton, "music:now-playing:next")
        tracked(pane.queueButton, "music:now-playing:queue")
        val tabId = focusTargets["tab:${LibraryTab.MUSIC}"]?.id ?: View.NO_ID
        pane.buttons.forEachIndexed { index, button ->
            button.nextFocusLeftId = (pane.buttons.getOrNull(index - 1) ?: button).id
            button.nextFocusRightId = (pane.buttons.getOrNull(index + 1) ?: button).id
            button.nextFocusUpId = tabId
            button.nextFocusDownId = button.id
        }
        pane.queueButton.setOnKeyListener { _, key, event ->
            if (key != KeyEvent.KEYCODE_DPAD_RIGHT) return@setOnKeyListener false
            if (event.action == KeyEvent.ACTION_DOWN) {
                val previous = focusTargets[musicBrowseFocus]?.takeIf { it.isEnabled && it.isFocusable }
                if (previous?.requestFocus() != true) focusTargets["music:$musicTab"]?.requestFocus()
            }
            true
        }
    }

    private fun focusMusicPane(from: View) {
        if (musicPane?.playButton?.requestFocus() == true) musicBrowseFocus = from.tag as? String
    }

    private fun connectMusicRow(views: List<View>) {
        val targets = views.filter { it.isEnabled && it.isFocusable }
        targets.forEach { if (it.id == View.NO_ID) it.id = View.generateViewId() }
        targets.forEachIndexed { index, view ->
            view.nextFocusRightId = targets.getOrNull(index + 1)?.id ?: View.NO_ID
            view.nextFocusLeftId = targets.getOrNull(index - 1)?.id ?: View.NO_ID
        }
        if (musicPane != null) targets.firstOrNull()?.setOnKeyListener { view, key, event ->
            if (key != KeyEvent.KEYCODE_DPAD_LEFT) return@setOnKeyListener false
            if (event.action == KeyEvent.ACTION_DOWN) focusMusicPane(view)
            true
        }
    }

    private fun renderMusicResults(focus: String? = null) {
        val parent = musicResults ?: return
        focusTargets.keys.removeAll { it.startsWith("song:") || it.startsWith("music-action:") }
        parent.removeAllViews()
        val queue = library.queue()
        val queued = queue.toSet()
        val songs = items.filter(LibraryItem::audio)
        val byId = songs.associateBy(LibraryItem::id)
        val remove = musicTab == MusicTab.SAVED
        val favorites = library.favorites()
        val favoriteIds = favorites.toSet()
        val current = when (musicTab) {
            MusicTab.SAVED -> queue.mapNotNull(byId::get)
            MusicTab.FAVORITES -> favorites.mapNotNull(byId::get)
            MusicTab.RECENT -> library.recentMusic(songs)
            else -> songs.sortedBy(LibraryItem::name)
        }
        val result = current.filter { item ->
            (group == null || group == groupOf(item)) &&
                listOf(item.name, item.album, item.artist).any { it.contains(query.trim(), ignoreCase = true) }
        }
        val verb = if (remove) "删除" else "添加"
        val queueIcon = if (remove) R.drawable.music_delete else R.drawable.music_add
        val controls = row()
        val searchId = focusTargets["music:search"]?.id ?: View.NO_ID
        controls.addView(label("筛选结果 · ${result.size} 首", 16, MUTED), LinearLayout.LayoutParams(0, -2, 1f))
        if (result.isNotEmpty()) {
            controls.addView(tracked(action("播放全部") { startMusic(result.first(), result, resume = false) },
                "music-action:play-all").apply { nextFocusUpId = searchId })
            controls.space(8)
        }
        controls.addView(tracked(action(if (selecting) "取消多选" else "多选", selecting) {
            selecting = !selecting
            selected.clear()
            renderMusicResults("music-action:select")
        }, "music-action:select").apply { nextFocusUpId = searchId })
        controls.space(8)
        val applicable = result.filter { (remove || it.id !in queued) && (!selecting || it.id in selected) }
        val bulkLabel = if (selecting) "${verb}所选（${selected.size}）" else "${verb}筛选结果"
        val updateSelection = {
            if (applicable.isNotEmpty()) {
                library.updateQueue(applicable.map(LibraryItem::id), remove)
                selected.clear()
                renderMusicResults("music-action:bulk")
            }
        }
        val bulk = MusicIconButton(this, queueIcon, bulkLabel, click = updateSelection)
        controls.addView(tracked(bulk, "music-action:bulk").apply {
            nextFocusUpId = searchId
            isEnabled = applicable.isNotEmpty()
            alpha = if (isEnabled) 1f else .48f
        })
        connectMusicRow((0 until controls.childCount).map(controls::getChildAt))
        parent.addView(controls)
        parent.space(9)
        if (result.isEmpty()) parent.addView(label(if (remove && queue.isEmpty()) "播放列表为空，可到歌曲、专辑或歌手添加"
            else if (scanning) "正在扫描…" else "没有匹配的曲目", 16, MUTED))
        for ((index, item) in result.withIndex()) {
            val line = row()
            val checked = item.id in selected
            val card = row().apply {
                isFocusable = true
                background = focusBackground(checked)
                setPadding(dp(13), dp(9), dp(13), dp(9))
                setOnClickListener {
                    if (selecting) {
                        if (!selected.add(item.id)) selected.remove(item.id)
                        renderMusicResults("song:${item.id}")
                    } else startMusic(item, result, resume = false)
                }
            }
            val description = column()
            description.addView(label(item.name, 18, if (checked) MINT else Color.WHITE, true))
            if (item.caption.isNotBlank()) description.addView(label(item.caption, 14, MUTED))
            card.addView(description, LinearLayout.LayoutParams(0, -2, 1f))
            if (item.duration > 0) card.addView(label(formatTime(item.duration), 15))
            line.addView(tracked(card, "song:${item.id}"), LinearLayout.LayoutParams(0, -2, 1f))
            line.space(7)
            if (!selecting && (remove || item.id !in queued)) {
                val updateEntry = {
                    library.updateQueue(listOf(item.id), remove)
                    val target = if (remove) result.getOrNull(index + 1) ?: result.getOrNull(index - 1) else item
                    renderMusicResults(target?.let { "song:${it.id}" } ?: "music-action:select")
                }
                val entry = MusicIconButton(this, queueIcon, verb, click = updateEntry).apply {
                    contentDescription = "$verb ${item.name}"
                }
                line.addView(tracked(entry, "song:action:${item.id}"), LinearLayout.LayoutParams(dp(54), -1))
            } else if (!selecting) {
                line.addView(ImageView(this).apply {
                    setImageResource(R.drawable.music_added)
                    setColorFilter(MUTED)
                    scaleType = ImageView.ScaleType.CENTER_INSIDE
                    contentDescription = "已添加 ${item.name}"
                }, dp(54), -1)
            } else {
                line.addView(label(if (checked) "已选" else "未选", 14, MUTED).apply { gravity = Gravity.CENTER }, dp(54), -1)
            }
            if (!selecting) {
                line.space(7)
                val favorite = item.id in favoriteIds
                line.addView(tracked(MusicIconButton(this, favoriteIcon(favorite), if (favorite) "取消收藏" else "收藏") {
                    library.toggleFavorite(item.id)
                    renderMusicResults(if (musicTab == MusicTab.FAVORITES && favorite) "music-action:select" else "song:favorite:${item.id}")
                }.apply { contentDescription = if (favorite) "取消收藏 ${item.name}" else "收藏 ${item.name}" },
                    "song:favorite:${item.id}"), LinearLayout.LayoutParams(dp(54), -1))
            }
            connectMusicRow((0 until line.childCount).map(line::getChildAt))
            parent.addView(line)
            parent.space(7)
        }
        focusTargets[focus]?.requestFocus()
    }

    private fun musicPageRefresh(focus: String) = draw(focus)

    private fun lastMusicState(): MusicPlaybackSession.State? {
        val track = library.recentMusic(items.filter(LibraryItem::audio)).firstOrNull() ?: return null
        val progress = library.progress(track.id)
        return MusicPlaybackSession.State(track, progress.time, progress.length, false, null)
    }

    private fun updateMusicPane(state: MusicPlaybackSession.State, live: Boolean) {
        val pane = musicPane ?: return
        if (pane.render(state, live)) {
            catalogWorker.execute {
                val cover = readAudioArtwork(this, state.track) { Thread.currentThread().isInterrupted }
                runOnUiThread {
                    if (!isDestroyed && musicPane === pane && pane.trackId == state.track.id) pane.setArtwork(cover)
                }
            }
        }
    }

    private fun historicalQueue(track: LibraryItem): List<LibraryItem> {
        val songs = items.filter(LibraryItem::audio)
        val byId = songs.associateBy(LibraryItem::id)
        val saved = library.musicPlaybackQueue().mapNotNull(byId::get)
        return if (saved.any { it.id == track.id }) saved else songs.sortedBy(LibraryItem::name)
    }

    private fun openMusicQueue() {
        if (MusicPlaybackSession.player != null) {
            openCurrentMusicActivity(showQueue = true)
        } else lastMusicState()?.track?.let { startMusic(it, historicalQueue(it), resume = true, showQueue = true) }
    }

    private fun toggleMusicAndOpen() {
        val active = MusicPlaybackSession.player
        if (active != null) {
            active.toggleMusicFromLibrary()
            openCurrentMusicActivity(showQueue = false)
        } else lastMusicState()?.track?.let { startMusic(it, historicalQueue(it), resume = true) }
    }

    private fun stepMusic(offset: Int) {
        val active = MusicPlaybackSession.player
        if (active != null) {
            active.stepMusicFromLibrary(offset)
            return
        }
        val current = lastMusicState()?.track ?: return
        val queue = historicalQueue(current)
        val index = queue.indexOfFirst { it.id == current.id }
        val next = queue.getOrNull(index + offset).takeIf { index >= 0 }
        if (next != null) startMusic(next, queue, resume = false, mini = true)
        else Toast.makeText(this, if (offset > 0) "没有下一首" else "没有上一首", Toast.LENGTH_SHORT).show()
    }

    private fun startMusic(track: LibraryItem, queue: List<LibraryItem>, resume: Boolean, mini: Boolean = false,
                           showQueue: Boolean = false) {
        val queueIds = queue.map(LibraryItem::id).ifEmpty { listOf(track.id) }
        library.saveMusicPlaybackQueue(queueIds)
        val active = MusicPlaybackSession.player
        if (active != null) {
            active.selectMusicFromLibrary(track, queueIds, resume)
            if (!mini) openCurrentMusicActivity(showQueue)
            return
        }
        opened = true
        startActivity(Intent(this, PlaybackActivity::class.java).setDataAndType(track.uri, "audio/*")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            .putExtra(PlaybackActivity.MUSIC_COLLECTION, true).putExtra(PlaybackActivity.MUSIC_MINI, mini)
            .putExtra(PlaybackActivity.MUSIC_SHOW_QUEUE, showQueue)
            .putExtra(PlaybackActivity.MUSIC_FROM_START, !resume))
    }

    private fun openCurrentMusicActivity(showQueue: Boolean) {
        opened = true
        startActivity(Intent(this, PlaybackActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
            .putExtra(PlaybackActivity.MUSIC_SHOW_QUEUE, showQueue))
    }

    private fun clearSelection() {
        selecting = false
        selected.clear()
    }

    private fun filesPage() {
        strip(content, listOf(
            action("添加本地目录") { picker(Intent.ACTION_OPEN_DOCUMENT_TREE, PICK_TREE) },
            action("添加 SMB 来源") { showSmb() },
            action("打开文件") { picker(Intent.ACTION_OPEN_DOCUMENT, PICK_FILE) },
            action("联网影片识别") { metadata.settings { scan(followCurrent = true) } }
        ))
        content.space(14)
        if (scanning) content.addView(row().apply {
            addView(label("正在扫描…", 16, MINT))
            space(9)
            addView(tracked(action("取消扫描") { LibraryScans.cancelCurrent(applicationContext) }, "files:cancel"))
        })
        val tableWidth = minOf(shelfWidth, ui(960))
        val categoryWidth = ui(78)
        val operationWidth = ui(78)
        val inset = ui(12)
        fun sourceIdentity(category: String, address: String, heading: Boolean = false) = row().apply {
            setPadding(inset, 0, inset, 0)
            val size = if (heading) 13 else 15
            addView(libraryLabel(category, size, MUTED, heading), categoryWidth, -2)
            addView(libraryLabel(address, size, if (heading) MUTED else Color.WHITE, heading).apply {
                isSingleLine = true
                ellipsize = TextUtils.TruncateAt.MIDDLE
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        fun addSourceLine(identity: View, operation: View?, height: Int) {
            content.addView(row().apply {
                addView(identity, LinearLayout.LayoutParams(0, -1, 1f))
                addView(operation ?: View(this@LibraryActivity), LinearLayout.LayoutParams(operationWidth, -1).apply {
                    marginStart = ui(8)
                })
            }, tableWidth, ui(height))
        }
        addSourceLine(sourceIdentity("类别", "地址", heading = true), libraryLabel("操作", 13, MUTED, true).apply {
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setPadding(inset, 0, inset, 0)
        }, 30)
        val sources = MediaLibrary.builtInSources + library.sources()
        for (source in sources) {
            val custom = source !in MediaLibrary.builtInSources
            val uri = Uri.parse(source)
            val category = if (uri.scheme == "smb") "SMB" else "本地"
            val address = library.sourceAddress(uri)
            val expanded = shownSource == source
            val identity = tracked(sourceIdentity(category, address).apply {
                id = View.generateViewId()
                isFocusable = true
                isSelected = expanded
                background = focusBackground(fill = PANEL)
                setOnClickListener {
                    shownSource = if (expanded) null else source
                    draw("source:$source")
                }
            }, "source:$source")
            val remove = if (custom) tracked(libraryLabel("移除", 14).apply {
                id = View.generateViewId()
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                setPadding(inset, 0, inset, 0)
                isFocusable = true
                background = focusBackground(fill = PANEL)
                contentDescription = "移除 $address"
                setOnClickListener { confirmSourceRemoval(uri, address) }
            }, "source:remove:$source") else null
            if (remove != null) {
                identity.nextFocusRightId = remove.id
                remove.nextFocusLeftId = identity.id
            }
            addSourceLine(identity, remove, 44)
            if (source in unavailable) content.addView(libraryLabel("来源暂时无法访问", 13, MUTED).apply {
                setPadding(inset + categoryWidth, ui(4), inset, 0)
            }, tableWidth, -2)
            gap(content, 8)
            if (expanded) items.filter { it.source == source }.forEach { item ->
                val file = tracked(action(item.name) { open(item) }.apply {
                    gravity = Gravity.START or Gravity.CENTER_VERTICAL
                    isSingleLine = true
                    ellipsize = TextUtils.TruncateAt.END
                }, "file:${item.id}")
                content.addView(file, LinearLayout.LayoutParams(tableWidth - categoryWidth, -2).apply {
                    marginStart = categoryWidth
                })
                gap(content, 4)
            }
        }
    }

    private fun confirmSourceRemoval(uri: Uri, address: String) {
        AlertDialog.Builder(this).setTitle("移除 $address？").setMessage("只从媒体库移除此来源。")
            .setNegativeButton("取消", null).setPositiveButton("移除") { _, _ ->
                library.removeSource(uri)
                if (uri.scheme == "smb") SmbCredentials(this).remove(uri)
                RecentImportsChannel.schedule(applicationContext, prepareArtwork = false)
                shownSource = null
                updateFromLibrary.run()
            }.show()
    }

    private fun showSmb() {
        val fields = column().apply { setPadding(dp(22), 0, dp(22), 0) }
        fun field(hint: String, type: Int) = EditText(this).apply {
            this.hint = hint
            setSingleLine()
            inputType = type
            fields.addView(this)
        }
        val address = field("smb://主机/共享目录", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        val user = field("账号（可留空）", InputType.TYPE_CLASS_TEXT)
        val password = field("密码", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        password.imeOptions = EditorInfo.IME_ACTION_DONE
        val dialog = AlertDialog.Builder(this).setTitle("添加 SMB 来源").setView(fields)
            .setNegativeButton("取消", null).setPositiveButton("添加", null).create()
        dialog.setOnShowListener {
            password.setOnEditorActionListener { _, action, _ ->
                if (action != EditorInfo.IME_ACTION_DONE) return@setOnEditorActionListener false
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
                true
            }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                runCatching {
                    val source = smbSource(address.text.toString())
                    SmbCredentials(this).save(source, user.text.toString(), password.text.toString())
                    library.addSource(source)
                }.onSuccess {
                    dialog.dismiss()
                    scan(followCurrent = true)
                }.onFailure { address.error = it.message ?: "无法保存来源" }
            }
        }
        dialog.show()
    }

    private fun scan(followCurrent: Boolean = false, retryUnmatched: Boolean = false) {
        LibraryScans.request(applicationContext, followCurrent, retryUnmatched)
    }

    private fun refreshMetadata() {
        items = library.indexed()
        RecentImportsChannel.schedule(applicationContext)
        if (tab == LibraryTab.MUSIC && currentFocus is EditText) renderMusicResults()
        else if (!refreshCatalogGrid()) draw(currentFocus?.tag as? String ?: "tab:$tab")
    }

    private fun refreshLibrary() {
        val permissions = library.missingMediaPermissions()
        if (permissions.isNotEmpty()) {
            returningFromSystemUi = true
            requestPermissions(permissions, PERMISSIONS)
        } else scan(followCurrent = true, retryUnmatched = true)
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<String>, grants: IntArray) {
        super.onRequestPermissionsResult(code, permissions, grants)
        if (code == PERMISSIONS) scan(followCurrent = true, retryUnmatched = true)
    }

    private fun picker(action: String, code: Int) {
        runCatching {
            val select = Intent(action).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
            if (action == Intent.ACTION_OPEN_DOCUMENT) select.setType("*/*").addCategory(Intent.CATEGORY_OPENABLE)
            returningFromSystemUi = true
            startActivityForResult(select, code)
        }.onFailure {
            returningFromSystemUi = false
            val directory = code == PICK_TREE
            pickLocalMedia(if (directory) "添加本地目录" else "打开文件", directory) { uri ->
                if (directory) {
                    library.addSource(uri)
                    scan(followCurrent = true)
                } else open(library.describe(uri, null))
            }
        }
    }

    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        super.onActivityResult(code, result, data)
        val uri = data?.data ?: return
        if (result != RESULT_OK) return
        if (code == PICK_TREE) {
            runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                .onSuccess { library.addSource(uri); scan(followCurrent = true) }
                .onFailure { Toast.makeText(this, "无法保留目录访问权限", Toast.LENGTH_SHORT).show() }
        } else if (code == PICK_FILE) open(library.describe(uri, contentResolver.getType(uri)))
    }

    private fun open(item: LibraryItem) {
        if (item.audio) {
            val byId = items.filter(LibraryItem::audio).associateBy(LibraryItem::id)
            val playlist = library.queue().mapNotNull(byId::get)
            startMusic(item, if (playlist.any { it.id == item.id }) playlist else listOf(item), resume = true)
            return
        }
        opened = true
        MusicPlaybackSession.player?.closeMusic()
        startActivity(Intent(this, PlaybackActivity::class.java).setDataAndType(item.uri, if (item.audio) "audio/*" else "video/*")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }

    private fun <T : View> tracked(view: T, key: String): T {
        view.tag = key
        focusTargets[key] = view
        return view
    }

    private fun strip(parent: LinearLayout, views: List<View>) {
        val strip = row().apply {
            clipChildren = false
            views.forEachIndexed { index, item ->
                if (index > 0) space(9)
                addView(item)
            }
        }
        parent.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            isFocusable = false
            addView(strip)
        })
    }

    override fun onDestroy() {
        catalogWorker.shutdownNow()
        artwork.close()
        super.onDestroy()
    }

    companion object {
        internal const val OPEN_MUSIC = "com.livingroom.player.OPEN_MUSIC"
        private const val HOME_TITLE_SIZE = 15
        private const val HOME_DETAIL_SIZE = 12
        private const val PICK_TREE = 101
        private const val PICK_FILE = 102
        private const val PERMISSIONS = 103
        private val releaseDate = Regex("""\d{4}-\d{2}-\d{2}""")
    }
}
