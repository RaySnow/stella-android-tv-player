package com.livingroom.player

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException

internal class HomePosters(private val context: Context) {
    private val prefs = context.getSharedPreferences("home_posters", Context.MODE_PRIVATE)
    private val folder = File(context.cacheDir, "home-posters")

    data class Artwork(val token: String, val origin: String, val bytes: ByteArray)

    fun prepare(item: LibraryItem, token: String, settings: TmdbSettings): Artwork? {
        val poster = item.videoInfo.poster ?: return null
        val bitmap = readVideoPoster(context, item.source, poster, settings) ?: return null
        val bytes = encode(bitmap) ?: return null
        return Artwork(token, origin(item), bytes)
    }

    fun store(artwork: Artwork) {
        val name = "${artwork.bytes.sha256()}.jpg"
        val file = File(folder, name)
        if (!file.isFile) {
            folder.mkdirs()
            writePosterBytes(file, artwork.bytes)
        }
        val previous = entry(artwork.token)
        if (previous != null && previous.optString("origin") == artwork.origin && previous.optString("file") == name) return
        val row = JSONObject().put("origin", artwork.origin).put("file", name)
        prefs.edit().putString("art/${artwork.token}", row.toString()).apply()
    }

    fun uri(item: LibraryItem, token: String): Uri {
        val row = entry(token)
        val name = row?.takeIf { item.videoInfo.poster != null && it.optString("origin") == origin(item) }
            ?.optString("file")?.takeIf { posterName.matches(it) && File(folder, it).isFile }
        return Uri.Builder().scheme("content").authority("${context.packageName}.home-posters")
            .appendPath(name ?: fallbackName).build()
    }

    fun keepPublished(tokens: Set<String>, names: Set<String>) {
        allowPublished(names)
        folder.listFiles().orEmpty().filter { posterName.matches(it.name) && it.name !in names }.forEach(File::delete)
        val edit = prefs.edit()
        prefs.all.keys.filter { it.startsWith("art/") && it.substringAfter('/') !in tokens }.forEach(edit::remove)
        edit.apply()
    }

    fun publishedNames(): Set<String> = prefs.getStringSet("published", emptySet()).orEmpty()

    fun allowPublished(names: Set<String>) {
        prefs.edit().putStringSet("published", names).apply()
    }

    fun prepareFallback() {
        val destination = File(folder, fallbackName)
        if (destination.isFile) return
        folder.mkdirs()
        val bitmap = BitmapFactory.decodeResource(context.resources, R.drawable.library_empty_snow)
        writePosterBytes(destination, encode(bitmap) ?: error("Could not encode the preview fallback"))
    }

    fun publishedFile(uri: Uri): File? {
        if (uri.authority != "${context.packageName}.home-posters" || uri.query != null ||
            uri.fragment != null || uri.pathSegments.size != 1) return null
        val name = uri.lastPathSegment ?: return null
        if (name != fallbackName &&
            (!posterName.matches(name) || name !in publishedNames())) return null
        return File(folder, name).takeIf(File::isFile)
    }

    fun origin(item: LibraryItem): String = "${item.source}/${item.videoInfo.poster}".toByteArray().sha256()

    private fun encode(bitmap: Bitmap): ByteArray? = ByteArrayOutputStream().use {
        if (bitmap.compress(Bitmap.CompressFormat.JPEG, 85, it)) it.toByteArray() else null
    }

    private fun entry(token: String): JSONObject? = prefs.getString("art/$token", null)?.let { JSONObject(it) }

    private companion object {
        val posterName = Regex("[0-9a-f]{64}\\.jpg")
        const val fallbackName = "stella.jpg"
    }
}

class HomePosterProvider : ContentProvider() {
    override fun onCreate() = true

    private fun file(uri: Uri): File? = HomePosters(requireNotNull(context)).publishedFile(uri)

    override fun getType(uri: Uri): String? = file(uri)?.let { "image/jpeg" }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw FileNotFoundException()
        return ParcelFileDescriptor.open(file(uri) ?: throw FileNotFoundException(), ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?,
                       order: String?): Cursor? {
        val published = file(uri) ?: return null
        val columns = (projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE))
            .filter { it == OpenableColumns.DISPLAY_NAME || it == OpenableColumns.SIZE }
        return MatrixCursor(columns.toTypedArray(), 1).apply {
            addRow(columns.map { if (it == OpenableColumns.DISPLAY_NAME) published.name else published.length() })
        }
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri = throw UnsupportedOperationException()
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?): Int = throw UnsupportedOperationException()
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?): Int =
        throw UnsupportedOperationException()
}
