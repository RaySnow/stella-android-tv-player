package com.livingroom.player

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.text.TextUtils
import android.text.util.Linkify
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.Locale

@SuppressLint("ViewConstructor")
internal class VideoPlaybackControls(
    context: Context,
    info: VideoMetadata
) : FrameLayout(context) {
    data class Option(
        val label: String,
        val value: String? = null,
        val selected: Boolean = false,
        val click: (() -> Unit)? = null
    )

    val timeline = context.playbackTimeline()
    val clock = context.label("", 14, MINT)
    private val playTriangle = context.getDrawable(R.drawable.playback_triangle)
    private val paused = context.label("", 32).apply {
        gravity = Gravity.CENTER
        foregroundGravity = Gravity.CENTER
        foreground = playTriangle
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        background = context.border(0xb0151918.toInt(), 0x669af3d1, 40)
    }
    private val bottom = context.column()
    private val shortcuts = context.row()
    private var panel: View? = null
    private var panelBack: (() -> Unit)? = null
    private var originatingShortcut: View? = null
    val inPanel get() = panel != null
    val inTransport get() = !inPanel && (findFocus() == null || timeline.hasFocus())

    init {
        val side = context.dp(38)
        val metadata = listOfNotNull(info.year?.toString(), info.season?.let { "第 ${it} 季" },
            info.episode?.let { "第 ${it} 集" }, info.episodeTitle).joinToString(" · ")
        bottom.apply {
            setPadding(side, context.dp(40), side, context.dp(24))
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.TRANSPARENT, 0xdc080b0a.toInt(), 0xff080b0a.toInt()))
            addView(context.label(info.title, 27, bold = true).singleLine())
            if (metadata.isNotEmpty()) {
                space(3)
                addView(context.label(metadata, 14, 0xffc4ceca.toInt()).singleLine())
            }
            space(6)
            val progressRow = context.row()
            progressRow.addView(timeline, LinearLayout.LayoutParams(0, context.dp(42), 1f).apply {
                marginEnd = context.dp(10)
            })
            clock.gravity = Gravity.END
            progressRow.addView(clock)
            addView(progressRow)
            space(8)
            addView(shortcuts)
        }
        addView(paused, LayoutParams(context.dp(70), context.dp(70), Gravity.CENTER))
        addView(bottom, LayoutParams(-1, -2, Gravity.BOTTOM))
    }

    fun addShortcut(title: String, click: () -> Unit) {
        if (shortcuts.childCount > 0) shortcuts.space(9)
        val shortcut = context.action(title, click = click).apply {
            id = generateViewId()
            nextFocusUpId = timeline.id
            minHeight = context.dp(39)
        }
        if (shortcuts.childCount == 0) timeline.nextFocusDownId = shortcut.id
        shortcuts.addView(shortcut)
    }

    fun renderPauseIndicator(visible: Boolean, ended: Boolean) {
        paused.visibility = if (visible) VISIBLE else GONE
        val symbol = if (ended) "↻" else ""
        if (paused.text != symbol) paused.text = symbol
        val icon = playTriangle.takeUnless { ended }
        if (paused.foreground !== icon) paused.foreground = icon
    }

    fun showPanel(title: String, options: List<Option>, focusIndex: Int = -1, back: (() -> Unit)? = null) {
        val surface = panelSurface(title)
        val choices = context.column()
        val rows = options.map { option ->
            val choice = context.row().apply {
                id = generateViewId()
                minimumHeight = context.dp(46)
                setPadding(context.dp(12), context.dp(5), context.dp(12), context.dp(5))
                background = if (option.click != null) context.focusBackground(option.selected, 0xff212a26.toInt())
                    else context.border(0xff212a26.toInt(), Color.TRANSPARENT)
                option.click?.let {
                    isFocusable = true
                    setOnClickListener { _ -> it() }
                }
                addView(context.label(option.label, 16, if (option.selected) MINT else Color.WHITE).apply {
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(0, -2, 1f))
                option.value?.let { addView(context.label(it, 14, 0xffc4ceca.toInt()).singleLine()) }
            }
            choices.addView(choice, -1, -2)
            choices.space(6)
            choice
        }
        val close = context.action("返回") { dismissPanel() }.apply { id = generateViewId() }
        choices.addView(close, -1, -2)
        surface.addView(ScrollView(context).apply {
            isFocusable = false
            addView(choices)
        }, LinearLayout.LayoutParams(-1, 0, 1f))
        displayPanel(surface, panelWidth(400), back)
        val focusableRows = rows.filter { it.isFocusable } + close
        focusableRows.forEachIndexed { index, row ->
            row.nextFocusUpId = (focusableRows.getOrNull(index - 1) ?: row).id
            row.nextFocusDownId = (focusableRows.getOrNull(index + 1) ?: row).id
            row.nextFocusLeftId = row.id
            row.nextFocusRightId = row.id
        }
        val focus = rows.getOrNull(focusIndex)?.takeIf { it.isFocusable }
            ?: rows.zip(options).firstOrNull { (row, option) -> row.isFocusable && option.selected }?.first
            ?: focusableRows.first()
        focus.requestFocus()
    }

    fun showFilmInformation(info: VideoMetadata): ImageView {
        val width = panelWidth(690)
        val poster = ImageView(context).apply {
            setImageResource(R.drawable.library_empty_snow)
            scaleType = ImageView.ScaleType.CENTER_CROP
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val details = context.column().apply {
            addView(context.label(info.title, 22, bold = true))
            val release = info.date ?: info.year?.toString()
            val rating = info.rating?.let { "${info.ratingSource ?: "NFO"} ${String.format(Locale.ROOT, "%.1f", it)}" }
            val summary = (listOfNotNull(release, rating) + info.genres).joinToString(" · ")
            if (summary.isNotEmpty()) {
                space(8)
                addView(context.label(summary, 14, MINT))
            }
            fun section(title: String, text: String) {
                space(14)
                addView(context.label(title, 16, bold = true))
                space(4)
                addView(context.label(text, 15).apply { setLineSpacing(context.dp(4).toFloat(), 1f) })
            }
            val catalog = when (info.catalogUrl?.let(Uri::parse)?.host) {
                "www.tvmaze.com" -> "TVmaze"
                "www.wikidata.org" -> "Wikidata"
                "www.omdbapi.com" -> "OMDb"
                else -> null
            }
            info.overview?.let { section(if (catalog == "Wikidata") "影片简介" else "剧情简介", it) }
            if (info.cast.isNotEmpty()) section("演员", info.cast.joinToString("\n") {
                if (it.role == null) it.name else "${it.name}  ·  ${it.role}"
            })
            if (info.overview == null && info.cast.isEmpty()) {
                space(14)
                addView(context.label("暂无简介和演员资料", 14, MUTED))
            }
            val credits = listOfNotNull(catalog?.let { "资料来源 · $it · ${info.catalogUrl}" },
                info.posterCredit?.let { "海报 · $it" })
            if (credits.isNotEmpty()) {
                space(14)
                addView(context.label(credits.joinToString("\n"), 12, MUTED).apply {
                    Linkify.addLinks(this, Linkify.WEB_URLS)
                })
            }
        }
        val scroll = ScrollView(context).apply {
            id = generateViewId()
            isFocusable = true
            descendantFocusability = FOCUS_BEFORE_DESCENDANTS
            defaultFocusHighlightEnabled = false
            nextFocusLeftId = id
            nextFocusRightId = id
            addView(context.row().apply {
                gravity = Gravity.TOP
                val posterWidth = minOf(context.dp(155), (width - context.dp(40)).coerceAtLeast(0) / 3)
                if (posterWidth > 0) {
                    addView(poster, posterWidth, posterWidth * 3 / 2)
                    space(16)
                }
                addView(details, LinearLayout.LayoutParams(0, -2, 1f))
            })
        }
        val close = context.action("返回") { dismissPanel() }.apply {
            id = generateViewId()
            nextFocusUpId = scroll.id
            nextFocusLeftId = id
            nextFocusRightId = id
            nextFocusDownId = id
        }
        scroll.nextFocusDownId = close.id
        val surface = panelSurface("影片信息").apply {
            addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
            space(10)
            addView(close, -1, -2)
        }
        displayPanel(surface, width, back = null)
        scroll.requestFocus()
        return poster
    }

    private fun panelSurface(title: String) = context.column().apply {
        val inset = context.dp(20)
        setPadding(inset, inset, inset, inset)
        background = context.border(0xf5151b19.toInt(), 0xff37453f.toInt(), 16)
        addView(context.label(title, 23, bold = true).singleLine())
        space(14)
    }

    private fun panelWidth(preferred: Int): Int = minOf(context.dp(preferred),
        (width.takeIf { it > 0 } ?: context.resources.displayMetrics.widthPixels) - context.dp(40)).coerceAtLeast(1)

    private fun displayPanel(surface: View, width: Int, back: (() -> Unit)?) {
        if (!inPanel) originatingShortcut = findFocus()?.takeUnless { it === timeline }
        panel?.let(::removeView)
        val inset = context.dp(20)
        addView(surface, LayoutParams(width, -1, Gravity.END or Gravity.TOP).apply {
            topMargin = inset
            bottomMargin = inset
            marginEnd = inset
        })
        panel = surface
        panelBack = back
        bottom.visibility = INVISIBLE
    }

    fun dismissPanel() {
        val back = panelBack
        if (back != null) back() else resetPanel(restoreShortcut = true)
    }

    fun resetPanel(restoreShortcut: Boolean = false) {
        panel?.let(::removeView)
        panel = null
        panelBack = null
        bottom.visibility = VISIBLE
        val target = if (restoreShortcut) originatingShortcut ?: timeline else timeline
        originatingShortcut = null
        if (visibility == VISIBLE) target.requestFocus()
    }

    private fun TextView.singleLine() = apply {
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }
}
