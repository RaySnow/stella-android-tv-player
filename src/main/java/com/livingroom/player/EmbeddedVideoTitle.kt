package com.livingroom.player

import android.content.Context
import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.SystemClock
import java.nio.charset.CharacterCodingException

internal fun embeddedVideoTitle(context: Context, item: LibraryItem, stopped: () -> Boolean): String? {
    if (stopped()) return null
    return when (item.uri.scheme) {
        "smb" -> readSmbVideoTitle(context, Uri.parse(item.source), item.uri, stopped)
        "file", "content" -> {
            val extension = item.localPath.ifEmpty { item.uri.lastPathSegment.orEmpty() }.extension()
            val matroska = extension == "mkv" || extension == "webm"
            val title = if (matroska) context.contentResolver.openInputStream(item.uri)?.use { input ->
                val buffer = ByteArray(MATROSKA_HEADER_BYTES)
                var count = 0
                while (count < buffer.size && !stopped()) {
                    val read = input.read(buffer, count, buffer.size - count)
                    if (read <= 0) break
                    count += read
                }
                matroskaTitle(buffer, count)
            } else null
            title ?: MediaMetadataRetriever().use { media ->
                media.setDataSource(context, item.uri)
                media.title()
            }
        }
        else -> null
    }
}

internal fun readVideoTitle(size: Long, stopped: () -> Boolean,
                            read: (Long, ByteArray, Int, Int) -> Int): String? {
    // A container may keep its metadata near the end. Random reads avoid fetching the video in full.
    val until = SystemClock.elapsedRealtime() + 8_000L
    val signature = ByteArray(4)
    val signatureRead = if (size >= signature.size && !stopped()) read(0, signature, 0, signature.size) else -1
    if (signatureRead == signature.size && ebmlValue(signature, 0, signature.size, false)?.first == EBML_HEADER) {
        val buffer = ByteArray(minOf(MATROSKA_HEADER_BYTES.toLong(), size).toInt())
        signature.copyInto(buffer)
        var count = signature.size
        while (count < buffer.size && !stopped() && SystemClock.elapsedRealtime() < until) {
            val readCount = read(count.toLong(), buffer, count, buffer.size - count)
            if (readCount <= 0) break
            count += readCount
        }
        matroskaTitle(buffer, count)?.let { return it }
    }
    return readContainerMetadata(size, 2 * 1024 * 1024, stopped, read, until) { it.title() }
}

internal fun <T> readContainerMetadata(
    size: Long,
    budget: Int,
    stopped: () -> Boolean,
    read: (Long, ByteArray, Int, Int) -> Int,
    until: Long = SystemClock.elapsedRealtime() + 8_000L,
    extract: (MediaMetadataRetriever) -> T
): T {
    val source = object : MediaDataSource() {
        private var remaining = budget

        @Synchronized
        override fun readAt(position: Long, buffer: ByteArray, offset: Int, length: Int): Int {
            if (length == 0) return 0
            if (position < 0 || position >= size || remaining == 0 || stopped() ||
                SystemClock.elapsedRealtime() >= until) return -1
            val requested = minOf(length, remaining, (size - position).coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
            val count = read(position, buffer, offset, requested)
            if (count <= 0) return -1
            remaining -= count
            return count
        }

        override fun getSize() = size
        override fun close() = Unit
    }
    return MediaMetadataRetriever().use { media ->
        media.setDataSource(source)
        extract(media)
    }
}

private const val MATROSKA_HEADER_BYTES = 96 * 1024
private const val EBML_HEADER = 0x1A45DFA3L

private fun matroskaTitle(buffer: ByteArray, count: Int): String? {
    if (ebmlValue(buffer, 0, count, false)?.first != EBML_HEADER) return null
    val segment = ebmlChild(buffer, 0, count, 0x18538067L) ?: return null
    val info = ebmlChild(buffer, segment.first, segment.last + 1, 0x1549A966L) ?: return null
    val title = ebmlChild(buffer, info.first, info.last + 1, 0x7BA9L, allowPartial = false) ?: return null
    if (title.count() !in 2..960) return null
    return try {
        buffer.decodeToString(title.first, title.last + 1, throwOnInvalidSequence = true).usableTitle()
    } catch (_: CharacterCodingException) {
        null
    }
}

private fun ebmlChild(buffer: ByteArray, start: Int, end: Int, expected: Long, allowPartial: Boolean = true): IntRange? {
    var at = start
    while (at < end) {
        val (id, afterId) = ebmlValue(buffer, at, end, false) ?: return null
        val (length, body) = ebmlValue(buffer, afterId, end, true) ?: return null
        val complete = length >= 0 && length <= end - body
        val next = if (complete) body + length.toInt() else end
        if (id == expected) return (body until next).takeIf { complete || allowPartial }
        at = next
    }
    return null
}

private fun ebmlValue(buffer: ByteArray, at: Int, end: Int, size: Boolean): Pair<Long, Int>? {
    if (at >= end) return null
    val first = buffer[at].toInt() and 0xff
    if (first == 0) return null
    val width = Integer.numberOfLeadingZeros(first) - 23
    if (width > (if (size) 8 else 4) || width > end - at) return null
    var value = (if (size) first and (0xff ushr width) else first).toLong()
    for (i in at + 1 until at + width) value = (value shl 8) or (buffer[i].toLong() and 0xff)
    if (size && value == (1L shl (7 * width)) - 1) value = -1
    return value to (at + width)
}

private fun MediaMetadataRetriever.title() = extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)?.usableTitle()

private fun String.usableTitle() = trim().takeIf {
    it.length in 2..240 && it.none(Char::isISOControl) &&
        normalizedTitle(it) !in setOf("video", "movie", "untitled", "sample", "视频", "电影")
}
