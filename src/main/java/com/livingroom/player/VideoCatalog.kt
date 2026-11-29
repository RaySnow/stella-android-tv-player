package com.livingroom.player

import java.text.Collator
import java.time.LocalDate
import java.util.Locale

internal enum class VideoOrder(val label: String) {
    NAME("按名称"),
    IMPORTED("按导入时间"),
    RELEASED("按影片时间"),
    RATING("按评分")
}

internal data class VideoCatalogEntry(
    val item: LibraryItem,
    val episodes: List<LibraryItem> = emptyList()
) {
    val key = if (episodes.isEmpty()) item.id else item.videoInfo.seriesKey
    val imported = episodes.maxOfOrNull(LibraryItem::added) ?: item.added
    val released = releaseDay(item.videoInfo) ?: episodes.firstNotNullOfOrNull { releaseDay(it.videoInfo) }
    val rating = item.videoInfo.rating ?: episodes.firstNotNullOfOrNull { it.videoInfo.rating }

    private fun releaseDay(info: VideoMetadata): LocalDate? =
        info.date?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            ?: info.year?.takeIf { it in 1..9999 }?.let { LocalDate.of(it, 1, 1) }
}

internal fun videoCatalog(items: List<LibraryItem>, kind: VideoKind, order: VideoOrder): List<VideoCatalogEntry> {
    val matches = items.filter { !it.audio && it.videoInfo.kind == kind }
    val entries = if (kind == VideoKind.SERIES) {
        matches.sortedByDescending(LibraryItem::added).groupBy { it.videoInfo.seriesKey }.values.map { episodes ->
            VideoCatalogEntry(episodes.firstOrNull { it.videoInfo.poster != null } ?: episodes.first(), episodes)
        }
    } else matches.map { VideoCatalogEntry(it) }

    val collator = Collator.getInstance(Locale.SIMPLIFIED_CHINESE)
    val byName = Comparator<VideoCatalogEntry> { left, right ->
        collator.compare(left.item.videoInfo.title, right.item.videoInfo.title)
    }.thenBy(VideoCatalogEntry::key)
    val comparator = when (order) {
        VideoOrder.NAME -> byName
        VideoOrder.IMPORTED -> compareByDescending(VideoCatalogEntry::imported).then(byName)
        VideoOrder.RELEASED -> compareBy(nullsLast(reverseOrder()), VideoCatalogEntry::released).then(byName)
        VideoOrder.RATING -> compareBy(nullsLast(reverseOrder()), VideoCatalogEntry::rating).then(byName)
    }
    return entries.sortedWith(comparator)
}

internal fun orderedSeriesEpisodes(episodes: List<LibraryItem>): List<LibraryItem> = episodes.sortedWith(
    compareBy<LibraryItem> { it.videoInfo.season ?: Int.MAX_VALUE }
        .thenBy { it.videoInfo.episode ?: Int.MAX_VALUE }.thenBy { it.name }
)
