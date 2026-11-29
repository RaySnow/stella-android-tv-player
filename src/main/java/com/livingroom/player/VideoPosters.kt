package com.livingroom.player

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.AtomicFile
import java.io.File
import java.net.URL
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

private val posterCacheLock = Any()
private val cacheName = Regex("[0-9a-f]{64}")
private const val POSTER_LIMIT = 6 * 1024 * 1024
private val tmdbPoster = Regex("/t/p/w500/[a-zA-Z0-9_-]+\\.(jpg|png)")
private val tvmazePoster = Regex("/uploads/images/(medium_portrait|original_untouched)/[0-9]+/[0-9]+\\.(jpg|png)")

internal fun remotePosterProvider(uri: Uri): String? {
    if (uri.scheme != "https" || uri.query != null || uri.fragment != null) return null
    val path = uri.encodedPath.orEmpty()
    return when {
        uri.encodedAuthority == "image.tmdb.org" && tmdbPoster.matches(path) -> "TMDB"
        uri.encodedAuthority == "static.tvmaze.com" && tvmazePoster.matches(path) -> "TVmaze"
        uri.encodedAuthority in setOf("m.media-amazon.com", "ia.media-imdb.com") &&
            path.startsWith("/images/M/") && (path.endsWith(".jpg") || path.endsWith(".png")) -> "OMDb"
        uri.encodedAuthority in setOf("upload.wikimedia.org", "thumb.wikimedia.org") &&
            path.startsWith("/wikipedia/commons/") -> "Wikimedia Commons"
        else -> null
    }
}

internal fun readVideoPoster(context: Context, source: String, uri: Uri, settings: TmdbSettings): Bitmap? {
    if (uri.scheme != "https") {
        return readLibraryCompanion(context, source, uri) { decodeVideoPoster(it.readLimited(POSTER_LIMIT)) }
    }
    val provider = remotePosterProvider(uri) ?: return null
    val directory = File(context.cacheDir, "tmdb-posters").apply { mkdirs() }
    val cached = File(directory, uri.toString().toByteArray().sha256())
    val existing = synchronized(posterCacheLock) {
        cached.takeIf { it.isFile && it.length() in 1L..POSTER_LIMIT.toLong() }?.let {
            it.setLastModified(System.currentTimeMillis())
            it.readBytes()
        }
    }
    existing?.let(::decodeVideoPoster)?.let { return it }
    if (provider != "TMDB" || settings.token.isBlank()) return null
    val bytes = downloadTmdbPoster(uri, settings) ?: return null
    val bitmap = decodeVideoPoster(bytes) ?: return null
    runCatching {
        synchronized(posterCacheLock) {
            writePosterBytes(cached, bytes)
            directory.listFiles().orEmpty().filter { it.name.matches(cacheName) }
                .sortedByDescending(File::lastModified).drop(64).forEach(File::delete)
        }
    }
    return bitmap
}

internal fun testTmdbPoster(uri: Uri, settings: TmdbSettings): Boolean {
    val bytes = downloadTmdbPoster(uri, settings) ?: return false
    val image = decodeVideoPoster(bytes) ?: return false
    image.recycle()
    return true
}

private fun downloadTmdbPoster(uri: Uri, settings: TmdbSettings): ByteArray? {
    if (remotePosterProvider(uri) != "TMDB") return null
    val connection = URL("${settings.imageBase}/w500/${uri.lastPathSegment}").openConnection() as HttpsURLConnection
    return try {
        connection.instanceFollowRedirects = false
        connection.setRequestProperty("User-Agent", CATALOG_USER_AGENT)
        connection.connectTimeout = 5000
        connection.readTimeout = 5000
        if (connection.responseCode != 200) return null
        connection.inputStream.use { it.readLimited(POSTER_LIMIT) }
    } finally {
        connection.disconnect()
    }
}

internal fun ByteArray.sha256(): String = MessageDigest.getInstance("SHA-256").digest(this)
    .joinToString("") { "%02x".format(it) }

internal fun writePosterBytes(path: File, data: ByteArray) {
    val file = AtomicFile(path)
    val output = file.startWrite()
    try {
        output.write(data)
        file.finishWrite(output)
    } catch (error: Exception) {
        file.failWrite(output)
        throw error
    }
}

private fun decodeVideoPoster(bytes: ByteArray): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 900) sample *= 2
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size,
        BitmapFactory.Options().apply { inSampleSize = sample })
}
