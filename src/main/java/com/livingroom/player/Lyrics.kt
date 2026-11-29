package com.livingroom.player

import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

internal data class LyricLine(val time: Long, val text: String)

private val stamp = Regex("""\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?]""")
private val offsetTag = Regex("""(?i)\[offset:\s*([+-]?\d+)\s*]""")

internal fun parseLyrics(bytes: ByteArray): List<LyricLine> {
    val content = runCatching {
        Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes)).toString()
    }.getOrElse { bytes.toString(charset("GB18030")) }.removePrefix("\uFEFF")
    val offset = offsetTag.find(content)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
    return content.lineSequence().flatMap { line ->
        val text = stamp.replace(line, "").trim()
        if (text.isBlank()) emptySequence() else stamp.findAll(line).mapNotNull { match ->
            val (_, minutes, seconds, fraction) = match.groupValues
            if (seconds.toInt() >= 60) null else {
                val time = minutes.toLong() * 60_000 + seconds.toInt() * 1000 + fraction.padEnd(3, '0').toInt()
                LyricLine((time - offset.coerceIn(-3_600_000, 3_600_000)).coerceAtLeast(0), text)
            }
        }
    }.sortedBy(LyricLine::time).toList()
}
