package com.livingroom.player

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import java.io.File

private const val MAX_COVER_BYTES = 6 * 1024 * 1024

internal fun readAudioArtwork(context: Context, track: LibraryItem, stopped: () -> Boolean): Bitmap? {
    if (stopped()) return null
    val embedded = runCatching {
        when (track.uri.scheme) {
            "file", "content" -> MediaMetadataRetriever().use { media ->
                media.setDataSource(context, track.uri)
                media.embeddedPicture
            }
            "smb" -> readSmbMediaAt(context, Uri.parse(track.source), track.uri) { size, read ->
                readContainerMetadata(size, MAX_COVER_BYTES, stopped, read) { it.embeddedPicture }
            }
            else -> null
        }
    }.getOrNull()
    if (stopped()) return null
    val cover = embedded?.let(::decodeAudioArtwork)
    if (cover != null) return cover
    val path = track.localPath.ifBlank { track.uri.path.takeIf { track.uri.scheme == "file" }.orEmpty() }
    val directory = path.takeIf(String::isNotBlank)?.let(::File)?.parentFile ?: return null
    for (name in listOf("cover.jpg", "folder.jpg", "cover.png", "folder.png")) {
        if (stopped()) break
        val file = File(directory, name)
        if (!file.isFile || file.length() !in 1..MAX_COVER_BYTES.toLong()) continue
        val image = runCatching { file.inputStream().use { decodeAudioArtwork(it.readLimited(MAX_COVER_BYTES)) } }.getOrNull()
        if (image != null) return image
    }
    return null
}

private fun decodeAudioArtwork(bytes: ByteArray): Bitmap? {
    if (bytes.size !in 1..MAX_COVER_BYTES) return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 1100) sample *= 2
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
}
